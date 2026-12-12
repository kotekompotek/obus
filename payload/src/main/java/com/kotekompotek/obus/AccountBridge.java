package com.kotekompotek.obus;

import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Waits for the stock app Dagger graph and reads account state through the app's own public
 * AccountManager methods. The raw tokens never leave the mod process and are not written to logs.
 */
public final class AccountBridge {
    private static final String TAG = "OBusModAuth";
    private final Context context;

    private static volatile boolean authorized;
    private static volatile boolean shortTokenPresent;
    private static volatile boolean deviceIdPresent;
    private static volatile String phoneNumber;
    private static volatile String lastError = "waiting";

    AccountBridge(Context context) {
        this.context = context.getApplicationContext();
    }

    void monitor() {
        while (true) {
            try {
                readOnce();
                lastError = null;
            } catch (Throwable t) {
                authorized = false;
                shortTokenPresent = false;
                deviceIdPresent = false;
                lastError = t.getClass().getSimpleName();
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void readOnce() throws Exception {
        Class<?> appClass = Class.forName("kz.onay.OnayApp");
        Object app = appClass.getMethod("get").invoke(null);
        if (app == null) throw new IllegalStateException("OnayApp not ready");
        Object manager = appClass.getMethod("getAccountManager").invoke(app);
        if (manager == null) throw new IllegalStateException("AccountManager not ready");

        Method isAuthorized = manager.getClass().getMethod("isAuthorized");
        boolean auth = Boolean.TRUE.equals(isAuthorized.invoke(manager));
        authorized = auth;
        if (!auth) {
            shortTokenPresent = false;
            deviceIdPresent = false;
            phoneNumber = null;
            return;
        }

        String shortToken = stringInvoke(manager, "getShortToken");
        String deviceId = stringInvoke(manager, "getDeviceId");
        phoneNumber = stringInvoke(manager, "getPhoneNumber");
        shortTokenPresent = shortToken != null && !shortToken.isEmpty();
        deviceIdPresent = deviceId != null && !deviceId.isEmpty();
        Log.i(TAG, "ONAY account available, shortToken=" + shortTokenPresent);
    }

    private static String stringInvoke(Object target, String method) {
        try {
            Object value = target.getClass().getMethod(method).invoke(target);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean authorized() {
        return authorized;
    }

    public static boolean shortTokenPresent() {
        return shortTokenPresent;
    }

    public static boolean deviceIdPresent() {
        return deviceIdPresent;
    }

    public static String phoneNumber() {
        return phoneNumber;
    }

    public static String lastError() {
        return lastError;
    }
}
