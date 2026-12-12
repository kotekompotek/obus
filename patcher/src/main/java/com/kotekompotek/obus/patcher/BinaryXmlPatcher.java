package com.kotekompotek.obus.patcher;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal binary Android XML editor.
 *
 * This is intentionally not a general AXML writer. It preserves every XML node exactly as-is and
 * rewrites only the shared string pool. That is enough for package/authority renames and replacing
 * an androidx.startup initializer class without decoding/rebuilding resources with apktool.
 */
public final class BinaryXmlPatcher {
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int UTF8_FLAG = 0x00000100;
    private static final int NO_INDEX = 0xffffffff;
    private static final int TYPE_STRING = 0x03;

    private BinaryXmlPatcher() {
    }

    public static class Result {
        public final byte[] data;
        public final Map<String, String> replacements;

        Result(byte[] data, Map<String, String> replacements) {
            this.data = data;
            this.replacements = replacements;
        }
    }

    public static Result patchPackageAndInitializer(
            byte[] input,
            String sourcePackage,
            String targetPackage,
            boolean rewriteAuthorities,
            String replacedInitializer,
            String initializerClass) {
        ParsedXml xml = parse(input);
        Map<String, String> replacements = new HashMap<>();
        replacements.put(sourcePackage, targetPackage);
        if (replacedInitializer != null && initializerClass != null) {
            replacements.put(replacedInitializer, initializerClass);
        }
        if (rewriteAuthorities) {
            for (int index : collectAuthorityStringIndices(xml)) {
                String value = xml.strings.get(index);
                if (value.startsWith(sourcePackage)) {
                    replacements.put(value, targetPackage + value.substring(sourcePackage.length()));
                }
            }
        }
        return new Result(rewriteStringPool(xml, replacements), replacements);
    }

    private static class ParsedXml {
        final byte[] input;
        final int outerSize;
        final int poolOffset;
        final int poolHeaderSize;
        final int poolSize;
        final int stringCount;
        final int styleCount;
        final int flags;
        final int stringsStart;
        final int stylesStart;
        final boolean utf8;
        final List<String> strings;
        final byte[] styleOffsets;
        final byte[] styleData;
        final int afterPoolOffset;

        ParsedXml(
                byte[] input,
                int outerSize,
                int poolOffset,
                int poolHeaderSize,
                int poolSize,
                int stringCount,
                int styleCount,
                int flags,
                int stringsStart,
                int stylesStart,
                List<String> strings,
                byte[] styleOffsets,
                byte[] styleData,
                int afterPoolOffset) {
            this.input = input;
            this.outerSize = outerSize;
            this.poolOffset = poolOffset;
            this.poolHeaderSize = poolHeaderSize;
            this.poolSize = poolSize;
            this.stringCount = stringCount;
            this.styleCount = styleCount;
            this.flags = flags;
            this.stringsStart = stringsStart;
            this.stylesStart = stylesStart;
            this.utf8 = (flags & UTF8_FLAG) != 0;
            this.strings = strings;
            this.styleOffsets = styleOffsets;
            this.styleData = styleData;
            this.afterPoolOffset = afterPoolOffset;
        }
    }

    private static ParsedXml parse(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (data.length < 16 || u16(buf, 0) != RES_XML_TYPE) {
            throw new IllegalArgumentException("Not a binary Android XML document");
        }
        int outerSize = i32(buf, 4);
        int poolOffset = u16(buf, 2);
        if (u16(buf, poolOffset) != RES_STRING_POOL_TYPE) {
            throw new IllegalArgumentException("Binary XML does not start with a string pool");
        }
        int poolHeaderSize = u16(buf, poolOffset + 2);
        int poolSize = i32(buf, poolOffset + 4);
        int stringCount = i32(buf, poolOffset + 8);
        int styleCount = i32(buf, poolOffset + 12);
        int flags = i32(buf, poolOffset + 16);
        int stringsStart = i32(buf, poolOffset + 20);
        int stylesStart = i32(buf, poolOffset + 24);
        boolean utf8 = (flags & UTF8_FLAG) != 0;

        int offsetsBase = poolOffset + poolHeaderSize;
        int stringsBase = poolOffset + stringsStart;
        List<String> strings = new ArrayList<>(stringCount);
        for (int i = 0; i < stringCount; i++) {
            int rel = i32(buf, offsetsBase + i * 4);
            strings.add(readPoolString(data, stringsBase + rel, utf8));
        }

        int styleOffsetsPos = offsetsBase + stringCount * 4;
        byte[] styleOffsets = new byte[styleCount * 4];
        System.arraycopy(data, styleOffsetsPos, styleOffsets, 0, styleOffsets.length);
        byte[] styleData = new byte[0];
        if (styleCount > 0) {
            int styleDataStart = poolOffset + stylesStart;
            int styleDataLen = poolOffset + poolSize - styleDataStart;
            if (styleDataLen < 0) throw new IllegalArgumentException("Invalid style pool");
            styleData = new byte[styleDataLen];
            System.arraycopy(data, styleDataStart, styleData, 0, styleDataLen);
        }
        return new ParsedXml(
                data,
                outerSize,
                poolOffset,
                poolHeaderSize,
                poolSize,
                stringCount,
                styleCount,
                flags,
                stringsStart,
                stylesStart,
                strings,
                styleOffsets,
                styleData,
                poolOffset + poolSize);
    }

    private static String readPoolString(byte[] data, int offset, boolean utf8) {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (utf8) {
            IntRef p = new IntRef(offset);
            readUtf8Length(data, p);
            int byteLen = readUtf8Length(data, p);
            return new String(data, p.value, byteLen, StandardCharsets.UTF_8);
        }
        IntRef p = new IntRef(offset);
        int len = readUtf16Length(buf, p);
        return new String(data, p.value, len * 2, StandardCharsets.UTF_16LE);
    }

    private static class IntRef {
        int value;

        IntRef(int value) {
            this.value = value;
        }
    }

    private static int readUtf16Length(ByteBuffer buf, IntRef p) {
        int first = u16(buf, p.value);
        p.value += 2;
        if ((first & 0x8000) != 0) {
            int second = u16(buf, p.value);
            p.value += 2;
            return ((first & 0x7fff) << 16) | second;
        }
        return first;
    }

    private static int readUtf8Length(byte[] data, IntRef p) {
        int first = data[p.value++] & 0xff;
        if ((first & 0x80) != 0) {
            int second = data[p.value++] & 0xff;
            return ((first & 0x7f) << 7) | second;
        }
        return first;
    }

    private static Set<Integer> collectAuthorityStringIndices(ParsedXml xml) {
        Set<Integer> result = new HashSet<>();
        byte[] data = xml.input;
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int p = xml.afterPoolOffset;
        while (p + 8 <= data.length) {
            int type = u16(buf, p);
            int size = i32(buf, p + 4);
            if (size <= 0 || p + size > data.length) break;
            if (type == RES_XML_START_ELEMENT_TYPE) {
                int nameIndex = i32(buf, p + 20);
                int attrStart = u16(buf, p + 24);
                int attrSize = u16(buf, p + 26);
                int attrCount = u16(buf, p + 28);
                String element = stringAt(xml.strings, nameIndex);
                int attrBase = p + 16 + attrStart;
                for (int i = 0; i < attrCount; i++) {
                    int a = attrBase + i * attrSize;
                    int attrNameIndex = i32(buf, a + 4);
                    int rawValueIndex = i32(buf, a + 8);
                    int dataType = data[a + 15] & 0xff;
                    int dataIndex = i32(buf, a + 16);
                    String attrName = stringAt(xml.strings, attrNameIndex);
                    if ("provider".equals(element) && "authorities".equals(attrName)) {
                        if (rawValueIndex != NO_INDEX) {
                            result.add(rawValueIndex);
                        } else if (dataType == TYPE_STRING && dataIndex != NO_INDEX) {
                            result.add(dataIndex);
                        }
                    }
                }
            }
            p += size;
        }
        return result;
    }

    private static String stringAt(List<String> strings, int index) {
        return index >= 0 && index < strings.size() ? strings.get(index) : "";
    }

    private static byte[] rewriteStringPool(ParsedXml xml, Map<String, String> requested) {
        Map<String, String> effective = new HashMap<>();
        for (Map.Entry<String, String> e : requested.entrySet()) {
            if (xml.strings.contains(e.getKey())) {
                effective.put(e.getKey(), e.getValue());
            }
        }

        List<String> outputStrings = new ArrayList<>(xml.strings.size());
        for (String s : xml.strings) {
            outputStrings.add(effective.getOrDefault(s, s));
        }

        ByteArrayOutputStream encodedStrings = new ByteArrayOutputStream();
        int[] offsets = new int[outputStrings.size()];
        for (int i = 0; i < outputStrings.size(); i++) {
            offsets[i] = encodedStrings.size();
            writePoolString(encodedStrings, outputStrings.get(i), xml.utf8);
        }
        int stringDataLen = encodedStrings.size();
        int stringsStart = xml.poolHeaderSize + outputStrings.size() * 4 + xml.styleCount * 4;
        while ((stringsStart + stringDataLen) % 4 != 0) {
            encodedStrings.write(0);
            stringDataLen++;
        }

        int headerSize = xml.poolHeaderSize;
        ByteArrayOutputStream pool = new ByteArrayOutputStream();
        writeU16(pool, RES_STRING_POOL_TYPE);
        writeU16(pool, headerSize);
        writeU32(pool, 0);
        writeU32(pool, outputStrings.size());
        writeU32(pool, xml.styleCount);
        writeU32(pool, xml.flags);
        writeU32(pool, stringsStart);
        writeU32(pool, xml.styleCount == 0 ? 0 : stringsStart + stringDataLen);
        while (pool.size() < headerSize) pool.write(0);
        for (int offset : offsets) writeU32(pool, offset);
        pool.write(xml.styleOffsets, 0, xml.styleOffsets.length);
        byte[] stringBytes = encodedStrings.toByteArray();
        pool.write(stringBytes, 0, stringBytes.length);
        if (xml.styleCount > 0) pool.write(xml.styleData, 0, xml.styleData.length);

        byte[] poolBytes = pool.toByteArray();
        int poolSize = poolBytes.length;
        poolBytes[4] = (byte) (poolSize & 0xff);
        poolBytes[5] = (byte) ((poolSize >>> 8) & 0xff);
        poolBytes[6] = (byte) ((poolSize >>> 16) & 0xff);
        poolBytes[7] = (byte) ((poolSize >>> 24) & 0xff);

        int delta = poolSize - xml.poolSize;
        ByteArrayOutputStream out = new ByteArrayOutputStream(xml.input.length + Math.max(delta, 0) + 16);
        writeU16(out, RES_XML_TYPE);
        writeU16(out, xml.poolOffset);
        writeU32(out, xml.outerSize + delta);
        out.write(xml.input, 8, xml.poolOffset - 8);
        out.write(poolBytes, 0, poolBytes.length);
        out.write(xml.input, xml.afterPoolOffset, xml.input.length - xml.afterPoolOffset);
        return out.toByteArray();
    }

    private static void writePoolString(ByteArrayOutputStream out, String value, boolean utf8) {
        if (utf8) {
            byte[] raw = value.getBytes(StandardCharsets.UTF_8);
            writeUtf8Length(out, value.length());
            writeUtf8Length(out, raw.length);
            out.write(raw, 0, raw.length);
            out.write(0);
            return;
        }
        writeUtf16Length(out, value.length());
        byte[] raw = value.getBytes(StandardCharsets.UTF_16LE);
        out.write(raw, 0, raw.length);
        out.write(0);
        out.write(0);
    }

    private static void writeUtf16Length(ByteArrayOutputStream out, int len) {
        if (len < 0x8000) {
            writeU16(out, len);
        } else {
            writeU16(out, 0x8000 | (len >>> 16));
            writeU16(out, len & 0xffff);
        }
    }

    private static void writeUtf8Length(ByteArrayOutputStream out, int len) {
        if (len < 0x80) {
            out.write(len);
        } else {
            out.write(0x80 | (len >>> 7));
            out.write(len & 0x7f);
        }
    }

    private static int u16(ByteBuffer buf, int pos) {
        return buf.getShort(pos) & 0xffff;
    }

    private static int i32(ByteBuffer buf, int pos) {
        return buf.getInt(pos);
    }

    private static void writeU16(ByteArrayOutputStream out, int v) {
        out.write(v & 0xff);
        out.write((v >>> 8) & 0xff);
    }

    private static void writeU32(ByteArrayOutputStream out, long v) {
        out.write((int) (v & 0xff));
        out.write((int) ((v >>> 8) & 0xff));
        out.write((int) ((v >>> 16) & 0xff));
        out.write((int) ((v >>> 24) & 0xff));
    }
}
