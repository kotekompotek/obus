package com.kotekompotek.obus;

import android.content.Context;
import android.os.Build;
import android.util.Base64;
import okhttp3.*;
import okio.*;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Raw gRPC client for Onay API using OkHttp HTTP/2.
 * Implements gRPC wire protocol manually.
 */
public class OnayGrpcClient {
    private static final String HOST = "cdu-grpc-api-ukk.tha.kz";
    private static final int PORT = 443;
    private static final MediaType GRPC = MediaType.get("application/grpc+proto");
    private static final String BASE_URL = "https://" + HOST;

    private final Context context;
    private final DebugLogger logger;
    private final OkHttpClient client;
    private final AuthStore authStore;
    private final OnayAuthClient authClient;
    private List<RouteInfo> cachedRoutes = new ArrayList<>();

    public OnayGrpcClient(Context context, DebugLogger logger) {
        this.context = context.getApplicationContext();
        this.logger = logger;
        this.authStore = new AuthStore(context);
        this.authClient = new OnayAuthClient(context, logger);
        this.client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build();
    }

    private Headers buildHeaders(String path) {
        OnaySecrets.Secrets secrets = authClient.secrets();
        String authToken = authStore.getGrpcAuthToken();
        if (authToken == null || authToken.isEmpty()) {
            authToken = secrets.grpcFallbackToken;
        }

        Headers.Builder builder = new Headers.Builder()
            .add(":method", "POST")
            .add(":path", path)
            .add(":scheme", "https")
            .add(":authority", HOST)
            .add("content-type", "application/grpc")
            .add("te", "trailers")
            .add("x-ma-os", "1")
            .add("x-ma-version", secrets.onayVersion)
            .add("x-ma-factory", Build.MANUFACTURER)
            .add("x-ma-model", Build.MODEL)
            .add("x-ma-os-version", String.valueOf(Build.VERSION.SDK_INT))
            .add("accept-language", "ru");
        if (authToken != null && !authToken.isEmpty()) {
            builder.add("x-auth-token", authToken);
        }
        String deviceId = authStore.getDeviceId();
        if (deviceId != null && !deviceId.isEmpty()) {
            builder.add("x-ma-d", deviceId);
        }
        return builder.build();
    }

    private static class AuthException extends IOException {
        AuthException(String message) {
            super(message);
        }
    }

    /**
     * Encode a gRPC request body: 5-byte prefix + protobuf bytes
     */
    private byte[] grpcEncode(byte[] protobufBytes) {
        byte[] result = new byte[5 + protobufBytes.length];
        result[0] = 0; // no compression
        result[1] = (byte) ((protobufBytes.length >> 24) & 0xFF);
        result[2] = (byte) ((protobufBytes.length >> 16) & 0xFF);
        result[3] = (byte) ((protobufBytes.length >> 8) & 0xFF);
        result[4] = (byte) (protobufBytes.length & 0xFF);
        System.arraycopy(protobufBytes, 0, result, 5, protobufBytes.length);
        return result;
    }

    /**
     * Decode gRPC response: skip 5-byte prefix, return protobuf bytes
     */
    private byte[] grpcDecode(byte[] grpcBytes) {
        if (grpcBytes.length < 5) return new byte[0];
        int len = ((grpcBytes[1] & 0xFF) << 24) | ((grpcBytes[2] & 0xFF) << 16) |
                  ((grpcBytes[3] & 0xFF) << 8) | (grpcBytes[4] & 0xFF);
        if (len < 0 || len > grpcBytes.length - 5) return new byte[0];
        byte[] result = new byte[len];
        System.arraycopy(grpcBytes, 5, result, 0, len);
        return result;
    }

    /**
     * Manually encode protobuf varint
     */
    private static byte[] encodeVarint(long value) {
        List<Byte> bytes = new ArrayList<>();
        while (value > 0x7F) {
            bytes.add((byte) ((value & 0x7F) | 0x80));
            value >>= 7;
        }
        bytes.add((byte) value);
        byte[] result = new byte[bytes.size()];
        for (int i = 0; i < bytes.size(); i++) result[i] = bytes.get(i);
        return result;
    }

    /**
     * Encode protobuf field: tag + wire type + value
     */
    private static byte[] encodeField(int fieldNumber, byte[] value) {
        int tag = (fieldNumber << 3) | 2; // wire type 2 = length-delimited
        byte[] tagBytes = encodeVarint(tag);
        byte[] lenBytes = encodeVarint(value.length);
        byte[] result = new byte[tagBytes.length + lenBytes.length + value.length];
        System.arraycopy(tagBytes, 0, result, 0, tagBytes.length);
        System.arraycopy(lenBytes, 0, result, tagBytes.length, lenBytes.length);
        System.arraycopy(value, 0, result, tagBytes.length + lenBytes.length, value.length);
        return result;
    }

    private static byte[] encodeVarintField(int fieldNumber, long value) {
        int tag = (fieldNumber << 3) | 0; // wire type 0 = varint
        byte[] tagBytes = encodeVarint(tag);
        byte[] valBytes = encodeVarint(value);
        byte[] result = new byte[tagBytes.length + valBytes.length];
        System.arraycopy(tagBytes, 0, result, 0, tagBytes.length);
        System.arraycopy(valBytes, 0, result, tagBytes.length, valBytes.length);
        return result;
    }

    private static byte[] encodeDoubleField(int fieldNumber, double value) {
        int tag = (fieldNumber << 3) | 1; // wire type 1 = 64-bit
        byte[] tagBytes = encodeVarint(tag);
        ByteBuffer buf = ByteBuffer.allocate(8);
        buf.putDouble(value);
        byte[] valBytes = buf.array();
        byte[] result = new byte[tagBytes.length + 8];
        System.arraycopy(tagBytes, 0, result, 0, tagBytes.length);
        System.arraycopy(valBytes, 0, result, tagBytes.length, 8);
        return result;
    }

    private static byte[] concat(byte[]... arrays) {
        int total = 0;
        for (byte[] a : arrays) total += a.length;
        byte[] result = new byte[total];
        int pos = 0;
        for (byte[] a : arrays) {
            System.arraycopy(a, 0, result, pos, a.length);
            pos += a.length;
        }
        return result;
    }

    /**
     * Build ListSimpleRoutesRequest protobuf
     */
    private byte[] buildListSimpleRoutesRequest() {
        // Empty request - no date field needed
        return new byte[0];
    }

    /**
     * Build PositionService ListRequest protobuf
     */
    private byte[] buildPositionListRequest(List<Long> routeIds) {
        // message ListRequest {
        //     google.protobuf.Timestamp LocatedAfter = 1;
        //     repeated int64 Routes = 2;
        // }
        List<byte[]> fields = new ArrayList<>();

        // Routes (field 2, varint, packed)
        List<byte[]> routeFields = new ArrayList<>();
        for (long id : routeIds) {
            routeFields.add(encodeVarint(id));
        }
        byte[] packedRoutes = concat(routeFields.toArray(new byte[0][]));
        byte[] tagRoutes = encodeVarint((2 << 3) | 2); // field 2, length-delimited (packed)
        byte[] lenRoutes = encodeVarint(packedRoutes.length);
        fields.add(concat(tagRoutes, lenRoutes, packedRoutes));

        return concat(fields.toArray(new byte[0][]));
    }

    /**
     * Call a gRPC method using raw HTTP/2
     */
    private byte[] grpcCall(String path, byte[] requestProto) throws IOException {
        byte[] grpcBody = grpcEncode(requestProto);

        Request request = new Request.Builder()
            .url(BASE_URL + path)
            .headers(buildHeaders(path))
            .post(RequestBody.create(GRPC, grpcBody))
            .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                if (response.code() == 401 || response.code() == 403) {
                    throw new AuthException("gRPC authorization failed: HTTP " + response.code());
                }
                throw new IOException("gRPC call failed: " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("Empty response body");

            byte[] respBytes = body.bytes();

            // gRPC response may have multiple messages concatenated
            // Extract the first message
            if (respBytes.length >= 5) {
                return grpcDecode(respBytes);
            }
            return new byte[0];
        }
    }

    /**
     * Call a gRPC server-streaming method
     */
    private List<byte[]> grpcStreamCall(String path, byte[] requestProto) throws IOException {
        byte[] grpcBody = grpcEncode(requestProto);

        Request request = new Request.Builder()
            .url(BASE_URL + path)
            .headers(buildHeaders(path))
            .post(RequestBody.create(GRPC, grpcBody))
            .build();

        List<byte[]> messages = new ArrayList<>();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                if (response.code() == 401 || response.code() == 403) {
                    throw new AuthException("gRPC authorization failed: HTTP " + response.code());
                }
                throw new IOException("gRPC stream failed: " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) return messages;

            byte[] respBytes = body.bytes();

            // Parse multiple length-prefixed messages
            int offset = 0;
            while (offset + 5 <= respBytes.length) {
                boolean compressed = (respBytes[offset] != 0);
                int msgLen = ((respBytes[offset + 1] & 0xFF) << 24) |
                             ((respBytes[offset + 2] & 0xFF) << 16) |
                             ((respBytes[offset + 3] & 0xFF) << 8) |
                             (respBytes[offset + 4] & 0xFF);
                if (msgLen < 0 || offset + 5 + msgLen > respBytes.length) break;
                byte[] msg = new byte[msgLen];
                System.arraycopy(respBytes, offset + 5, msg, 0, msgLen);
                messages.add(msg);
                offset += 5 + msgLen;
            }
        }
        return messages;
    }

    private byte[] grpcCallWithRefresh(String path, byte[] requestProto) throws IOException {
        try {
            return grpcCall(path, requestProto);
        } catch (AuthException e) {
            if (authClient.refreshIfPossible()) {
                return grpcCall(path, requestProto);
            }
            throw e;
        }
    }

    private List<byte[]> grpcStreamCallWithRefresh(String path, byte[] requestProto) throws IOException {
        try {
            return grpcStreamCall(path, requestProto);
        } catch (AuthException e) {
            if (authClient.refreshIfPossible()) {
                return grpcStreamCall(path, requestProto);
            }
            throw e;
        }
    }

    /**
     * Parse a varint from bytes, return [value, newOffset]
     */
    private static long[] parseVarint(byte[] data, int offset) {
        long result = 0;
        int shift = 0;
        while (offset < data.length) {
            byte b = data[offset++];
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return new long[]{result, offset};
    }

    /**
     * Fetch routes from Onay
     */
    public List<RouteInfo> fetchRoutes() {
        try {
            logger.log("Fetching routes from Onay...");
            byte[] request = buildListSimpleRoutesRequest();
            byte[] response = grpcCallWithRefresh("/route.RouteService/ListSimpleRoutes", request);

            // Parse ListSimpleRoutesResponse
            // message ListSimpleRoutesResponse { repeated SimpleRoute routes = 1; }
            List<RouteInfo> routes = parseSimpleRoutesResponse(response);
            cachedRoutes = routes;
            logger.log("Fetched " + routes.size() + " routes from Onay");
            return routes;
        } catch (Exception e) {
            logger.logError("fetchRoutes failed", e);
            return cachedRoutes;
        }
    }

    /**
     * Parse ListSimpleRoutesResponse protobuf
     */
    private List<RouteInfo> parseSimpleRoutesResponse(byte[] data) {
        List<RouteInfo> routes = new ArrayList<>();
        int offset = 0;
        while (offset < data.length) {
            long[] tagResult = parseVarint(data, offset);
            long tag = tagResult[0];
            offset = (int) tagResult[1];
            int fieldNumber = (int) (tag >> 3);
            int wireType = (int) (tag & 0x7);

            if (fieldNumber == 1 && wireType == 2) {
                // Length-delimited: SimpleRoute
                long[] lenResult = parseVarint(data, offset);
                int len = (int) lenResult[0];
                offset = (int) lenResult[1];
                if (offset + len <= data.length) {
                    byte[] routeData = new byte[len];
                    System.arraycopy(data, offset, routeData, 0, len);
                    routes.add(parseSimpleRoute(routeData));
                    offset += len;
                } else {
                    break;
                }
            } else if (wireType == 0) {
                offset = (int) parseVarint(data, offset)[1];
            } else if (wireType == 1) {
                offset += 8;
            } else if (wireType == 2) {
                long[] lenResult = parseVarint(data, offset);
                offset = (int) lenResult[1] + (int) lenResult[0];
            } else if (wireType == 5) {
                offset += 4;
            } else {
                break;
            }
        }
        return routes;
    }

    /**
     * Parse a SimpleRoute message
     * message SimpleRoute {
     *     int64 id = 1;
     *     int64 type_id = 3;
     *     map<string, string> Name = 4;
     *     int64 stop_id_from = 5;
     *     int64 stop_id_to = 6;
     *     Int64Value MainRouteId = 7;
     * }
     */
    private static int routeDumpCount = 0;

    private RouteInfo parseSimpleRoute(byte[] data) {
        long id = 0;
        String name = "?";
        int offset = 0;

        if (routeDumpCount < 3) {
            StringBuilder hex = new StringBuilder();
            int maxDump = Math.min(data.length, 300);
            for (int i = 0; i < maxDump; i++) {
                hex.append(String.format("%02x ", data[i]));
            }
            logger.log("  SimpleRoute#" + routeDumpCount + " raw(" + data.length + "): " + hex.toString());
            routeDumpCount++;
        }

        while (offset < data.length) {
            long[] tagResult = parseVarint(data, offset);
            long tag = tagResult[0];
            offset = (int) tagResult[1];
            int fieldNumber = (int) (tag >> 3);
            int wireType = (int) (tag & 0x7);

            if (wireType == 2) {
                long[] lenResult = parseVarint(data, offset);
                int len = (int) lenResult[0];
                offset = (int) lenResult[1];

                if (fieldNumber == 4) {
                    if (logger != null && id == 0) {
                        StringBuilder hex = new StringBuilder();
                        int maxDump = Math.min(len, 80);
                        for (int i = 0; i < maxDump; i++) {
                            hex.append(String.format("%02x ", data[offset + i]));
                        }
                        logger.log("  field4 hex(" + len + "): " + hex.toString());
                    }
                    String entryName = parseMapEntry(data, offset, len);
                    if (entryName != null) {
                        name = entryName;
                    }
                }
                offset += len;
            } else if (wireType == 0) {
                long[] valResult = parseVarint(data, offset);
                long val = valResult[0];
                offset = (int) valResult[1];
                if (fieldNumber == 1) id = val;
            } else if (wireType == 1) {
                offset += 8;
            } else if (wireType == 5) {
                offset += 4;
            } else {
                break;
            }
        }

        return new RouteInfo(id, name);
    }

    /**
     * Parse a single MapEntry to extract key and value.
     * MapEntry for map<string, string> contains:
     *   field 1 (string key)
     *   field 2 (string value)
     */
    private String parseMapEntry(byte[] data, int startOffset, int length) {
        int offset = startOffset;
        int end = startOffset + length;
        String key = null;
        String val = null;

        while (offset < end) {
            long[] tagResult = parseVarint(data, offset);
            long tag = tagResult[0];
            offset = (int) tagResult[1];
            int fieldNumber = (int) (tag >> 3);
            int wireType = (int) (tag & 0x7);

            if (wireType == 2) {
                long[] lenResult = parseVarint(data, offset);
                int len = (int) lenResult[0];
                offset = (int) lenResult[1];

                if (fieldNumber == 1) {
                    key = new String(data, offset, len, StandardCharsets.UTF_8);
                } else if (fieldNumber == 2) {
                    val = new String(data, offset, len, StandardCharsets.UTF_8);
                }
                offset += len;
            } else if (wireType == 0) {
                offset = (int) parseVarint(data, offset)[1];
            } else if (wireType == 1) {
                offset += 8;
            } else {
                break;
            }
        }

        if ("ru".equals(key) && val != null) return val;
        return null;
    }

    /**
     * Fetch positions from Onay
     */
    public List<DeviceInfo> fetchPositions() {
        try {
            if (cachedRoutes.isEmpty()) {
                fetchRoutes();
            }
            if (cachedRoutes.isEmpty()) {
                return new ArrayList<>();
            }

            List<Long> routeIds = new ArrayList<>();
            for (RouteInfo r : cachedRoutes) {
                routeIds.add(r.id);
            }

            logger.log("Fetching positions for " + routeIds.size() + " routes...");
            byte[] request = buildPositionListRequest(routeIds);
            List<byte[]> messages = grpcStreamCallWithRefresh("/position.PositionService/List", request);

            List<DeviceInfo> devices = new ArrayList<>();
            for (byte[] msg : messages) {
                DeviceInfo info = parsePosition(msg);
                if (info != null) {
                    // Find route name
                    for (RouteInfo r : cachedRoutes) {
                        if (r.id == info.routeId) {
                            info.routeName = r.name;
                            break;
                        }
                    }
                    devices.add(info);
                }
            }
            logger.logPositions(devices.size());
            return devices;
        } catch (Exception e) {
            logger.logError("fetchPositions failed", e);
            return new ArrayList<>();
        }
    }

    /**
     * Parse a Position protobuf
     * message Position {
     *     int64 DeviceId = 1;
     *     int64 RouteId = 2;
     *     int32 DirectionIndex = 3;
     *     Point ActualPoint = 4;
     *     Point RoutePoint = 5;
     * }
     */
    private DeviceInfo parsePosition(byte[] data) {
        DeviceInfo info = new DeviceInfo();
        int offset = 0;

        while (offset < data.length) {
            long[] tagResult = parseVarint(data, offset);
            long tag = tagResult[0];
            offset = (int) tagResult[1];
            int fieldNumber = (int) (tag >> 3);
            int wireType = (int) (tag & 0x7);

            if (wireType == 2) {
                long[] lenResult = parseVarint(data, offset);
                int len = (int) lenResult[0];
                offset = (int) lenResult[1];

                if (fieldNumber == 4 && offset + len <= data.length) {
                    // ActualPoint
                    PointInfo point = parsePoint(data, offset, len);
                    info.lat = point.latitude;
                    info.lon = point.longitude;
                    info.bearing = point.bearing;
                    info.timestamp = point.timestamp;
                }
                offset += len;
            } else if (wireType == 0) {
                long[] valResult = parseVarint(data, offset);
                long val = valResult[0];
                offset = (int) valResult[1];
                if (fieldNumber == 1) info.deviceId = val;
                else if (fieldNumber == 2) info.routeId = val;
                else if (fieldNumber == 3) info.dirIndex = (int) val;
            } else if (wireType == 1) {
                offset += 8;
            } else if (wireType == 5) {
                offset += 4;
            } else {
                break;
            }
        }

        return (info.deviceId != 0 || info.routeId != 0) ? info : null;
    }

    private static class PointInfo {
        double latitude, longitude, bearing;
        double timestamp;
    }

    /**
     * Parse Point protobuf
     * message Point {
     *     double Latitude = 1;
     *     double Longitude = 2;
     *     double Bearing = 3;
     *     Int32Value LineIndex = 4;
     *     Timestamp Timestamp = 5;
     *     double OffsetDistance = 6;
     * }
     */
    private PointInfo parsePoint(byte[] data, int startOffset, int length) {
        PointInfo p = new PointInfo();
        int offset = startOffset;
        int end = startOffset + length;

        while (offset < end) {
            long[] tagResult = parseVarint(data, offset);
            long tag = tagResult[0];
            offset = (int) tagResult[1];
            int fieldNumber = (int) (tag >> 3);
            int wireType = (int) (tag & 0x7);

            if (wireType == 1 && offset + 8 <= end) {
                long bits = ((long) data[offset] & 0xFF) | (((long) data[offset + 1] & 0xFF) << 8) |
                            (((long) data[offset + 2] & 0xFF) << 16) | (((long) data[offset + 3] & 0xFF) << 24) |
                            (((long) data[offset + 4] & 0xFF) << 32) | (((long) data[offset + 5] & 0xFF) << 40) |
                            (((long) data[offset + 6] & 0xFF) << 48) | (((long) data[offset + 7] & 0xFF) << 56);
                double val = Double.longBitsToDouble(bits);
                if (fieldNumber == 1) p.latitude = val;
                else if (fieldNumber == 2) p.longitude = val;
                else if (fieldNumber == 3) p.bearing = val;
                else if (fieldNumber == 6) p.timestamp = val;
                offset += 8;
            } else if (wireType == 2) {
                long[] lenResult = parseVarint(data, offset);
                int len = (int) lenResult[0];
                offset = (int) lenResult[1] + len;
            } else if (wireType == 0) {
                offset = (int) parseVarint(data, offset)[1];
            } else {
                break;
            }
        }
        return p;
    }

    public void shutdown() {
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }

    public static class RouteInfo {
        public final long id;
        public final String name;
        public RouteInfo(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class DeviceInfo {
        public double lat, lon;
        public double bearing;
        public long routeId;
        public String routeName;
        public int dirIndex;
        public long deviceId;
        public double timestamp;
    }
}
