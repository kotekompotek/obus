package com.kotekompotek.obus;

import android.app.*;
import android.content.Intent;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.util.Log;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class ProxyService extends Service {
    private static final String TAG = "OBus";
    private static final String CHANNEL_ID = "onay_proxy";
    private static final int NOTIFICATION_ID = 1001;
    private static final int PORT = 8903;

    private ExecutorService executor;
    private ServerSocket serverSocket;
    private OnayGrpcClient grpcClient;
    private DebugLogger logger;
    private ShizukuLogcat shizukuLogcat;
    private AtomicBoolean running = new AtomicBoolean(false);
    private volatile List<Map<String, Object>> cachedDevices = new ArrayList<>();
    private volatile long lastUpdate = 0;
    private volatile int positionCount = 0;

    private static DebugLogger staticLogger;
    public static void setStaticLogger(DebugLogger l) { staticLogger = l; }
    private volatile int routeCount = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "onCreate");
        createNotificationChannel();
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        logger = DebugLogger.get(downloads);
        executor = Executors.newFixedThreadPool(4);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "onStartCommand");
        startForeground(NOTIFICATION_ID, buildNotification("Starting..."));

        if (running.compareAndSet(false, true)) {
            executor.submit(this::runProxy);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running.set(false);
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception e) {}
        if (shizukuLogcat != null) shizukuLogcat.stop();
        if (grpcClient != null) grpcClient.shutdown();
        if (executor != null) executor.shutdownNow();
        logger.log("=== OBus stopped ===");
        super.onDestroy();
    }

    private void runProxy() {
        try {
            logger.log("Starting gRPC client...");
            grpcClient = new OnayGrpcClient(this, logger);

            logger.log("Loading route data from Onay...");
            List<OnayGrpcClient.RouteInfo> routes = grpcClient.fetchRoutes();
            routeCount = routes.size();
            logger.log("Loaded " + routeCount + " routes");

            for (OnayGrpcClient.RouteInfo r : routes) {
                logger.log("  Route " + r.id + ": " + r.name);
            }

            logger.log("Starting HTTP server on port " + PORT + "...");
            serverSocket = new ServerSocket(PORT);
            serverSocket.setReuseAddress(true);

            executor.submit(this::positionPoller);
            updateNotification("Running - " + routeCount + " routes");

            shizukuLogcat = new ShizukuLogcat(logger);
            shizukuLogcat.start();

            logger.log("=== Proxy ready! ===");
            while (running.get()) {
                try {
                    Socket client = serverSocket.accept();
                    executor.submit(() -> handleClient(client));
                } catch (SocketException e) {
                    if (running.get()) logger.logError("Accept error", e);
                }
            }
        } catch (Exception e) {
            logger.logError("Proxy fatal error", e);
        }
    }

    private void positionPoller() {
        while (running.get()) {
            try {
                List<OnayGrpcClient.DeviceInfo> onayPositions = grpcClient.fetchPositions();
                List<Map<String, Object>> converted = new ArrayList<>();
                for (OnayGrpcClient.DeviceInfo d : onayPositions) {
                    converted.add(convertTo2GIS(d));
                }
                synchronized (cachedDevices) {
                    cachedDevices = converted;
                    lastUpdate = System.currentTimeMillis();
                }
                positionCount = converted.size();
                if (positionCount > 0) {
                    updateNotification("LIVE - " + positionCount + " buses, " + routeCount + " routes");
                } else {
                    updateNotification("No buses online - " + routeCount + " routes loaded");
                }
            } catch (Exception e) {
                logger.logError("Position poll error", e);
            }
            try { Thread.sleep(8000); } catch (InterruptedException e) { break; }
        }
    }

    private Map<String, Object> convertTo2GIS(OnayGrpcClient.DeviceInfo d) {
        Map<String, Object> m = new HashMap<>();
        m.put("x", d.lon);
        m.put("y", d.lat);
        m.put("azimuth", d.bearing);
        m.put("route_name", d.routeName);
        m.put("route_id", String.valueOf(d.routeId));
        m.put("direction_id", "onay_" + d.routeId + "_" + d.dirIndex);
        m.put("transport_type", "bus");
        m.put("geometry_way_part", 0.5);
        m.put("direction_length", 5000);
        m.put("device_id", d.deviceId);
        m.put("speeds", Collections.singletonList(Collections.singletonMap("speed", 0)));
        m.put("geometries", Collections.emptyList());
        m.put("track_timestamp", d.timestamp > 0 ? d.timestamp : System.currentTimeMillis() / 1000.0);
        m.put("update_timestamp", System.currentTimeMillis() / 1000.0);
        m.put("response_timestamp", System.currentTimeMillis() / 1000.0);
        return m;
    }

    private void handleClient(Socket socket) {
        try {
            logger.log("Connection from " + socket.getRemoteSocketAddress());
            socket.setSoTimeout(10000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
            String requestLine = reader.readLine();
            if (requestLine == null) { socket.close(); return; }

            String[] parts = requestLine.split(" ", 3);
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";

            String line;
            int contentLength = 0;
            List<String> headers = new ArrayList<>();
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                headers.add(line);
                if (line.toLowerCase().startsWith("content-length:")) {
                    try { contentLength = Integer.parseInt(line.substring(15).trim()); } catch (Exception e) {}
                }
            }

            StringBuilder body = new StringBuilder();
            if (contentLength > 0) {
                char[] buf = new char[contentLength];
                int totalRead = 0;
                while (totalRead < contentLength) {
                    int r = reader.read(buf, totalRead, contentLength - totalRead);
                    if (r < 0) break;
                    totalRead += r;
                }
                body.append(buf, 0, totalRead);
            }

            logger.logRequest(method, path, body.length() > 0 ? body.toString() : null);

            String responseBody = route(method, path, body.toString());
            byte[] respBytes = responseBody.getBytes("UTF-8");

            OutputStream out = socket.getOutputStream();
            PrintWriter pw = new PrintWriter(out);
            pw.print("HTTP/1.1 200 OK\r\n");
            pw.print("Content-Type: application/json; charset=utf-8\r\n");
            pw.print("Access-Control-Allow-Origin: *\r\n");
            pw.print("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
            pw.print("Access-Control-Allow-Headers: Content-Type\r\n");
            pw.print("Content-Length: " + respBytes.length + "\r\n");
            pw.print("\r\n");
            pw.flush();
            out.write(respBytes);
            out.flush();

            reader.close();
            socket.close();
        } catch (Exception e) {
            logger.logError("Client handler error", e);
            try { socket.close(); } catch (Exception ex) {}
        }
    }

    private String route(String method, String path, String body) {
        if (method.equals("OPTIONS")) return "{}";

        if (path.equals("/v2/points/viewport") || path.equals("/v2/points/directions")) {
            return handleViewport(body);
        }
        if (path.equals("/v2/points/has_bus_in_viewport")) {
            return handleHasBus(body);
        }
        if (path.equals("/v2/health") || path.equals("/health")) {
            return "{\"ok\":true,\"positions\":" + positionCount +
                   ",\"routes\":" + routeCount + "}";
        }
        if (path.startsWith("/v2/")) {
            return handleViewport(body);
        }
        return "{\"error\":\"not found\",\"path\":\"" + path + "\"}";
    }

    private String handleViewport(String body) {
        synchronized (cachedDevices) {
            StringBuilder sb = new StringBuilder("{\"devices\":[");
            boolean first = true;
            for (Map<String, Object> d : cachedDevices) {
                if (!first) sb.append(",");
                first = false;
                sb.append(deviceToJson(d));
            }
            sb.append("]}");
            return sb.toString();
        }
    }

    private String handleHasBus(String body) {
        boolean has;
        synchronized (cachedDevices) {
            has = !cachedDevices.isEmpty();
        }
        return "{\"has_bus_in_viewport\":" + has + "}";
    }

    private String deviceToJson(Map<String, Object> d) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : d.entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("\"").append(escapeJson(e.getKey())).append("\":");
            Object v = e.getValue();
            if (v instanceof Number) sb.append(v);
            else if (v instanceof Boolean) sb.append(v);
            else if (v instanceof List) {
                sb.append("[");
                boolean fe = true;
                for (Object item : (List<?>) v) {
                    if (!fe) sb.append(",");
                    fe = false;
                    if (item instanceof Map) {
                        sb.append("{");
                        boolean fi = true;
                        for (Map.Entry<?, ?> ie : ((Map<?, ?>) item).entrySet()) {
                            if (!fi) sb.append(",");
                            fi = false;
                            sb.append("\"").append(escapeJson(String.valueOf(ie.getKey()))).append("\":");
                            Object iv = ie.getValue();
                            if (iv instanceof Number) sb.append(iv);
                            else sb.append("\"").append(escapeJson(String.valueOf(iv))).append("\"");
                        }
                        sb.append("}");
                    }
                }
                sb.append("]");
            }
            else sb.append("\"").append(escapeJson(String.valueOf(v))).append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "ONAY Proxy",
                NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Onay to 2GIS data proxy");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        return b
            .setContentTitle("OBus")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(text));
        }
    }
}
