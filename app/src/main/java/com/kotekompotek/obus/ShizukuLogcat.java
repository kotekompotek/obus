package com.kotekompotek.obus;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;

public class ShizukuLogcat {
    private final DebugLogger logger;
    private Thread logcatThread;
    private volatile boolean running = false;

    public ShizukuLogcat(DebugLogger logger) {
        this.logger = logger;
    }

    public void start() {
        if (running) return;

        if (!Shizuku.pingBinder()) {
            logger.log("Shizuku: binder not available, skipping logcat");
            return;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            logger.log("Shizuku: permission not granted, skipping logcat");
            return;
        }

        running = true;
        logcatThread = new Thread(this::runLogcat, "shizuku-logcat");
        logcatThread.setDaemon(true);
        logcatThread.start();
    }

    public void stop() {
        running = false;
        if (logcatThread != null) logcatThread.interrupt();
    }

    private void runLogcat() {
        try {
            Method newProcess = Shizuku.class.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);

            try {
                Process clearProc = (Process) newProcess.invoke(null,
                    (Object) new String[]{"logcat", "-c"}, null, null);
                if (clearProc != null) clearProc.waitFor();
            } catch (Exception ignored) {}

            Process proc = (Process) newProcess.invoke(null,
                (Object) new String[]{"logcat", "-v", "time", "-s", "2GIS:*", "chromium:*", "ActivityManager:*", "*:S"},
                null, null);

            if (proc == null) {
                logger.log("Shizuku: failed to start logcat");
                running = false;
                return;
            }

            logger.log("Shizuku logcat started for 2GIS");
            InputStream is = proc.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(is));
            String line;

            while (running && !Thread.currentThread().isInterrupted()) {
                line = reader.readLine();
                if (line == null) break;
                if (line.isEmpty()) continue;
                logger.log("[2GIS] " + line);
            }

            reader.close();
            proc.destroy();
        } catch (Exception e) {
            if (running) logger.logError("Shizuku logcat error", e);
        }
        running = false;
    }
}
