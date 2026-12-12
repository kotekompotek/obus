package com.kotekompotek.obus;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Dependency-free embedded HTTP server exposing the 2GIS-like API expected by the patched app. */
public final class ProxyHttpServer {
    private static final String TAG = "OBusModProxy";
    private static final int PORT = 8903;

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final OskemenBusClient oskemenClient = new OskemenBusClient();
    private volatile List<Map<String, Object>> cachedDevices = new ArrayList<>();
    private volatile int positionCount;
    private volatile long lastUpdate;
    private volatile String lastProviderError = "not polled yet";
    private volatile boolean running = true;

    ProxyHttpServer(Context context) {
    }

    void run() {
        Thread poller = new Thread(this::pollLoop, "obus-positions");
        poller.setDaemon(true);
        poller.start();
        try (ServerSocket serverSocket = new ServerSocket(PORT, 50, InetAddress.getByName("127.0.0.1"))) {
            serverSocket.setReuseAddress(true);
            Log.i(TAG, "Listening on 127.0.0.1:" + PORT);
            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    executor.submit(() -> handleClient(client));
                } catch (SocketException e) {
                    if (running) Log.w(TAG, "accept failed", e);
                }
            }
        } catch (Throwable t) {
            lastProviderError = "server: " + t.getClass().getSimpleName();
            Log.e(TAG, "HTTP server failed", t);
        }
    }

    private void pollLoop() {
        while (running) {
            try {
                List<OskemenBusClient.Vehicle> vehicles = oskemenClient.fetchVehicles();
                List<Map<String, Object>> converted = new ArrayList<>();
                for (OskemenBusClient.Vehicle v : vehicles) converted.add(convertVehicle(v));
                cachedDevices = converted;
                positionCount = converted.size();
                lastUpdate = System.currentTimeMillis();
                lastProviderError = null;
            } catch (Throwable t) {
                lastProviderError = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                Log.w(TAG, "position poll failed", t);
            }
            try {
                Thread.sleep(8000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private Map<String, Object> convertVehicle(OskemenBusClient.Vehicle v) {
        Map<String, Object> m = new HashMap<>();
        double now = System.currentTimeMillis() / 1000.0;
        m.put("x", v.lon);
        m.put("y", v.lat);
        m.put("azimuth", v.bearing);
        m.put("route_name", v.number);
        m.put("route_id", String.valueOf(v.routeId));
        m.put("direction_id", "oskemen_" + v.routeId);
        m.put("transport_type", "bus");
        m.put("geometry_way_part", 0.5);
        m.put("direction_length", 5000);
        m.put("device_id", v.vehicleId);
        m.put("speeds", Collections.singletonList(Collections.singletonMap("speed", v.speed)));
        m.put("geometries", Collections.emptyList());
        m.put("track_timestamp", now);
        m.put("update_timestamp", now);
        m.put("response_timestamp", now);
        return m;
    }

    private void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(10000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String requestLine = reader.readLine();
            if (requestLine == null) {
                socket.close();
                return;
            }
            String[] parts = requestLine.split(" ", 3);
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";
            String line;
            int contentLength = 0;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("content-length:")) {
                    try {
                        contentLength = Integer.parseInt(line.substring(15).trim());
                    } catch (Exception ignored) {
                    }
                }
            }
            StringBuilder body = new StringBuilder();
            if (contentLength > 0) {
                char[] buf = new char[contentLength];
                int total = 0;
                while (total < contentLength) {
                    int n = reader.read(buf, total, contentLength - total);
                    if (n < 0) break;
                    total += n;
                }
                body.append(buf, 0, total);
            }
            byte[] response = route(method, path).getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Content-Length: " + response.length + "\r\n\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            out.write(response);
            out.flush();
            socket.close();
        } catch (Throwable t) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private String route(String method, String path) {
        if ("OPTIONS".equals(method)) return "{}";
        if ("/v2/health".equals(path) || "/health".equals(path)) return healthJson();
        if ("/v2/points/has_bus_in_viewport".equals(path)) {
            return "{\"has_bus_in_viewport\":" + (!cachedDevices.isEmpty()) + "}";
        }
        if (path.startsWith("/v2/")) return viewportJson();
        return "{\"error\":\"not found\",\"path\":\"" + escapeJson(path) + "\"}";
    }

    private String healthJson() {
        StringBuilder sb = new StringBuilder("{");
        field(sb, "ok", true); sb.append(',');
        field(sb, "positions", positionCount); sb.append(',');
        field(sb, "lastUpdate", lastUpdate); sb.append(',');
        field(sb, "provider", "oskemenbus-public"); sb.append(',');
        field(sb, "providerError", lastProviderError); sb.append(',');
        field(sb, "onayAuthorized", AccountBridge.authorized()); sb.append(',');
        field(sb, "onayShortTokenPresent", AccountBridge.shortTokenPresent()); sb.append(',');
        field(sb, "onayDeviceIdPresent", AccountBridge.deviceIdPresent()); sb.append(',');
        field(sb, "onayPhonePresent", AccountBridge.phoneNumber() != null); sb.append(',');
        field(sb, "accountError", AccountBridge.lastError());
        sb.append('}');
        return sb.toString();
    }

    private String viewportJson() {
        List<Map<String, Object>> snapshot = cachedDevices;
        StringBuilder sb = new StringBuilder("{\"devices\":[");
        boolean first = true;
        for (Map<String, Object> d : snapshot) {
            if (!first) sb.append(',');
            first = false;
            sb.append(mapJson(d));
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String mapJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('\"').append(escapeJson(e.getKey())).append("\":");
            appendValue(sb, e.getValue());
        }
        sb.append('}');
        return sb.toString();
    }

    private static void appendValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof List) {
            sb.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) sb.append(',');
                first = false;
                appendValue(sb, item);
            }
            sb.append(']');
        } else if (value instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append('\"').append(escapeJson(String.valueOf(e.getKey()))).append("\":");
                appendValue(sb, e.getValue());
            }
            sb.append('}');
        } else {
            sb.append('\"').append(escapeJson(String.valueOf(value))).append('\"');
        }
    }

    private static void field(StringBuilder sb, String key, Object value) {
        sb.append('\"').append(escapeJson(key)).append("\":");
        appendValue(sb, value);
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}
