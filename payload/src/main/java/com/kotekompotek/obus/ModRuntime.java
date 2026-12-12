package com.kotekompotek.obus;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ModRuntime {
    private static final String TAG = "OBusMod";
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private static volatile ProxyHttpServer server;

    private ModRuntime() {
    }

    public static void start(Context context) {
        if (!isMainProcess(context)) {
            Log.i(TAG, "Skipping secondary process");
            return;
        }
        if (!STARTED.compareAndSet(false, true)) return;
        Log.i(TAG, "OBus mod runtime starting");
        Thread serverThread = new Thread(() -> {
            try {
                server = new ProxyHttpServer(context.getApplicationContext());
                server.run();
            } catch (Throwable t) {
                Log.e(TAG, "Proxy server failed", t);
            }
        }, "obus-proxy");
        serverThread.setDaemon(true);
        serverThread.start();

        Thread accountThread = new Thread(new AccountBridge(context.getApplicationContext())::monitor, "obus-account");
        accountThread.setDaemon(true);
        accountThread.start();
    }

    public static ProxyHttpServer server() {
        return server;
    }

    private static boolean isMainProcess(Context context) {
        String process = null;
        if (Build.VERSION.SDK_INT >= 28) {
            process = Application.getProcessName();
        } else {
            try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
                String raw = reader.readLine();
                if (raw != null) {
                    int zero = raw.indexOf('\0');
                    process = zero >= 0 ? raw.substring(0, zero) : raw;
                }
            } catch (Throwable ignored) {
            }
        }
        return process == null || process.equals(context.getPackageName());
    }
}
