package com.kotekompotek.obus.patcher;

import com.android.tools.build.apkzlib.zfile.ZFiles;
import com.android.tools.build.apkzlib.zip.AlignmentRules;
import com.android.tools.build.apkzlib.zip.StoredEntry;
import com.android.tools.build.apkzlib.zip.ZFile;
import com.android.tools.build.apkzlib.zip.ZFileOptions;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Applies the semantic OBus patch to one APK or split APK using apkzlib. */
public final class ApkPatchEngine {
    private static final String MANIFEST = "AndroidManifest.xml";

    public PatchReport patchApk(File inputApk, File outputApk, PatchSpec spec, boolean baseApk) throws IOException {
        if (!inputApk.isFile()) throw new IOException("Input APK does not exist: " + inputApk);
        File parent = outputApk.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create output directory: " + parent);
        }
        Files.copy(inputApk.toPath(), outputApk.toPath(), StandardCopyOption.REPLACE_EXISTING);

        PatchReport report = new PatchReport(outputApk, baseApk);
        ZFileOptions options = new ZFileOptions()
                .setAlignmentRule(AlignmentRules.compose(
                        AlignmentRules.constantForSuffix(".so", 4096),
                        AlignmentRules.constant(4)))
                .setCoverEmptySpaceUsingExtraField(true);

        try (ZFile zf = ZFiles.apk(outputApk, options)) {
            StoredEntry manifestEntry = zf.get(MANIFEST);
            if (manifestEntry == null) throw new IOException("APK has no AndroidManifest.xml");
            byte[] originalManifest = manifestEntry.read();
            BinaryXmlPatcher.Result patched = BinaryXmlPatcher.patchPackageAndInitializer(
                    originalManifest,
                    spec.sourcePackage,
                    spec.targetPackage,
                    spec.rewriteAuthorities,
                    baseApk ? spec.replacedInitializer : null,
                    baseApk ? spec.initializerClass : null);
            replace(zf, MANIFEST, patched.data, true);
            report.messages.add("manifest strings patched: " + patched.replacements.size());

            if (baseApk) {
                if (!patched.replacements.containsKey(spec.replacedInitializer)) {
                    throw new IOException("Startup initializer injection point not found: " + spec.replacedInitializer);
                }
                String dexName = nextDexName(zf);
                replace(zf, dexName, spec.payloadDex, true);
                report.messages.add("payload added as " + dexName);
            }
            zf.realign();
        }
        return report;
    }

    private static void replace(ZFile zf, String name, byte[] bytes, boolean mayCompress) throws IOException {
        StoredEntry old = zf.get(name);
        if (old != null) old.delete();
        zf.add(name, new ByteArrayInputStream(bytes), mayCompress);
    }

    private static String nextDexName(ZFile zf) {
        for (int i = 1; i < 1000; i++) {
            String name = i == 1 ? "classes.dex" : "classes" + i + ".dex";
            if (zf.get(name) == null) return name;
        }
        throw new IllegalStateException("No free classesN.dex slot");
    }
}
