package com.kotekompotek.obus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.ProxyInfo;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import android.app.Service;
import android.os.IBinder;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

public class CaptureVpnService extends android.net.VpnService {
    private static final String TAG = "OBusVPN";
    private static final String CHANNEL_ID = "onay_vpn";
    private static final int NOTIFICATION_ID = 2;
    private static final String VPN_ADDRESS = "10.0.0.2";
    private static final String VPN_ROUTE = "0.0.0.0";
    private static final String TARGET_PACKAGE = "ru.dublgis.dgismobile";
    private static final int PROXY_PORT = 8901;

    private ParcelFileDescriptor vpnInterface;
    private LocalHttpProxy httpProxy;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (vpnInterface != null) {
            Log.d(TAG, "VPN already running");
            return START_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification());
        startVpn();
        return START_STICKY;
    }

    private void startVpn() {
        try {
            DebugLogger dbgLogger = DebugLogger.get(getDownloadDir());
            ProxyService.setStaticLogger(dbgLogger);
            httpProxy = new LocalHttpProxy(PROXY_PORT, dbgLogger);
            httpProxy.start();

            Thread.sleep(500);

            startProxyService();

            android.net.VpnService.Builder builder = new android.net.VpnService.Builder();
            builder.setSession("OBus VPN");
            builder.addAddress(VPN_ADDRESS, 32);
            builder.addRoute(VPN_ROUTE, 0);
            builder.addDnsServer("8.8.8.8");
            builder.addDnsServer("8.8.4.4");
            builder.setMtu(1500);

            try {
                builder.addAllowedApplication(TARGET_PACKAGE);
                Log.d(TAG, "Filtering only: " + TARGET_PACKAGE);
            } catch (Exception e) {
                Log.w(TAG, "addAllowedApplication failed, capturing all traffic", e);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", PROXY_PORT));
                Log.d(TAG, "Using system proxy: 127.0.0.1:" + PROXY_PORT);
            }

            vpnInterface = builder.establish();
            Log.d(TAG, "VPN started successfully");
        } catch (Exception e) {
            Log.e(TAG, "Failed to start VPN", e);
            stopSelf();
        }
    }

    private void startProxyService() {
        try {
            Intent serviceIntent = new Intent(this, ProxyService.class);
            startForegroundService(serviceIntent);
            Log.d(TAG, "ProxyService started");
        } catch (Exception e) {
            Log.e(TAG, "Failed to start ProxyService", e);
        }
    }

    @Override
    public void onDestroy() {
        if (httpProxy != null) httpProxy.stop();
        try {
            if (vpnInterface != null) {
                vpnInterface.close();
                vpnInterface = null;
            }
        } catch (Exception ignored) {}

        stopService(new Intent(this, ProxyService.class));
        super.onDestroy();
        Log.d(TAG, "VPN stopped");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "OBus VPN",
                NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent stopIntent = new Intent(this, CaptureVpnService.class);
        stopIntent.setAction("STOP");
        PendingIntent stopPending = PendingIntent.getService(this, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE);

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nb = new Notification.Builder(this, CHANNEL_ID);
        } else {
            nb = new Notification.Builder(this);
        }
        nb.setContentTitle("OBus VPN Active")
            .setContentText("Intercepting 2GIS traffic")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openPending)
            .addAction(new Notification.Action.Builder(
                null, "Stop", stopPending).build())
            .setOngoing(true);

        return nb.build();
    }

    private java.io.File getDownloadDir() {
        return getExternalFilesDir(null);
    }
}
