package com.kotekompotek.obus;

import android.util.Log;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class DebugLogger {
    private static final String TAG = "OBus";
    private static DebugLogger instance;
    private PrintWriter writer;
    private File logFile;
    private static final long MAX_SIZE = 99900; // ~99.9 KB

    public static synchronized DebugLogger get(File downloadsDir) {
        if (instance == null) {
            instance = new DebugLogger(downloadsDir);
        }
        return instance;
    }

    private DebugLogger(File downloadsDir) {
        logFile = new File(downloadsDir, "obus_log.txt");
        try {
            writer = new PrintWriter(new FileWriter(logFile, true), true);
            log("=== OBus started ===");
        } catch (Exception e) {
            Log.e(TAG, "Cannot create log file", e);
        }
    }

    public synchronized void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = "[" + ts + "] " + msg;
        Log.d(TAG, msg);
        if (writer != null) {
            writer.println(line);
            writer.flush();
            rotateIfNeeded();
        }
    }

    private void rotateIfNeeded() {
        if (logFile != null && logFile.exists() && logFile.length() > MAX_SIZE) {
            try {
                writer.close();
                File old = new File(logFile.getParent(), "onay_proxy_old.txt");
                if (old.exists()) old.delete();
                logFile.renameTo(old);
                writer = new PrintWriter(new FileWriter(logFile, true), true);
                writer.println("[" + new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()) + "] === Log rotated ===");
                writer.flush();
            } catch (Exception ignored) {}
        }
    }

    public void logError(String msg, Throwable t) {
        log("ERROR: " + msg + (t != null ? " - " + t.getMessage() : ""));
        if (t != null && writer != null) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            writer.println(sw.toString());
        }
    }

    public void logRequest(String method, String path, String body) {
        log("HTTP " + method + " " + path + (body != null ? " body=" + body.substring(0, Math.min(200, body.length())) : ""));
    }

    public void logPositions(int count) {
        log("Positions update: " + count + " vehicles");
    }

    public String getLogContent() {
        try {
            BufferedReader reader = new BufferedReader(new FileReader(logFile));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return "Cannot read log";
        }
    }

    public File getLogFile() {
        return logFile;
    }
}
