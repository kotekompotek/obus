package com.kotekompotek.obus;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Minimal client for the ONAY account API used to obtain transport tokens. */
public final class OnayAuthClient {
    private static final String API_BASE = "https://nwqsr0rz5earuiy2t8z8.tha.kz/v1/external/";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final Context context;
    private final DebugLogger logger;
    private final AuthStore store;
    private final OkHttpClient client;

    public OnayAuthClient(Context context, DebugLogger logger) {
        this.context = context.getApplicationContext();
        this.logger = logger;
        this.store = new AuthStore(context);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build();
    }

    public static final class LoginResult {
        public boolean success;
        public boolean needsVerification;
        public String verificationHash;
        public String message;
        public String deviceId;
    }

    public synchronized LoginResult signIn(String phone, String password) {
        LoginResult result = new LoginResult();
        try {
            OnaySecrets.Secrets secrets = OnaySecrets.load(context, logger);
            if (!secrets.hasApplicationToken()) {
                result.message = secrets.error != null ? secrets.error : "Не удалось извлечь application token ONAY";
                return result;
            }

            JSONObject body = new JSONObject();
            body.put("phoneNumber", phone);
            body.put("password", password);
            body.put("pushToken", "123456");
            body.put("deviceOs", "1");

            Request request = new Request.Builder()
                    .url(API_BASE + "user/sign-in")
                    .put(RequestBody.create(body.toString(), JSON))
                    .headers(headers(secrets))
                    .build();

            try (Response response = client.newCall(request).execute()) {
                String text = response.body() != null ? response.body().string() : "";
                JSONObject root;
                try {
                    root = new JSONObject(text);
                } catch (JSONException e) {
                    result.message = "HTTP " + response.code();
                    return result;
                }

                if (!root.optBoolean("success", false)) {
                    int code = root.optInt("code", -1);
                    result.message = firstString(root, "message");
                    if (result.message == null) result.message = firstString(root, "title");
                    if (result.message == null) result.message = "ONAY rejected sign-in" + (response.isSuccessful() ? "" : " (HTTP " + response.code() + ")");
                    if (code == 12) {
                        String hash = requestSmsHash(phone, secrets);
                        if (hash != null) {
                            result.needsVerification = true;
                            result.verificationHash = hash;
                            result.message = "Новое устройство: введите SMS-код из ONAY";
                        }
                    }
                    return result;
                }

                String shortToken = recursiveString(root, "shortToken");
                String userToken = recursiveString(root, "token");
                String deviceId = recursiveString(root, "d");
                String responsePhone = recursiveString(root, "phoneNumber");
                if (responsePhone == null || responsePhone.isEmpty()) responsePhone = phone;

                if (shortToken == null || shortToken.isEmpty()) {
                    result.message = "Ответ ONAY не содержит shortToken";
                    log("Sign-in response did not contain a transport token");
                    return result;
                }

                store.saveCredentials(phone, password);
                store.saveAuth(responsePhone, shortToken, userToken, deviceId);
                result.success = true;
                result.deviceId = deviceId;
                result.message = "Вход выполнен";
                log("ONAY sign-in successful; transport token stored locally");
                return result;
            }
        } catch (IOException e) {
            result.message = "Сеть: " + e.getMessage();
        } catch (Exception e) {
            result.message = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        log("Sign-in error: " + result.message);
        return result;
    }

    /** Confirm a new device with the SMS code, then repeat sign-in as the official app does. */
    public synchronized LoginResult confirmSmsAndSignIn(String phone, String password, String hash, String code) {
        LoginResult result = new LoginResult();
        try {
            OnaySecrets.Secrets secrets = OnaySecrets.load(context, logger);
            HttpUrl url = HttpUrl.get(API_BASE + "confirm/" + hash).newBuilder()
                    .addQueryParameter("code", code)
                    .build();
            Request request = new Request.Builder().url(url).get().headers(headers(secrets)).build();
            try (Response response = client.newCall(request).execute()) {
                String text = response.body() != null ? response.body().string() : "";
                JSONObject root = new JSONObject(text);
                if (!response.isSuccessful() || !root.optBoolean("success", false)) {
                    result.message = firstString(root, "message");
                    if (result.message == null) result.message = "SMS-код не принят";
                    return result;
                }
                String deviceId = recursiveString(root, "d");
                if (deviceId != null) {
                    store.saveAuth(phone, null, null, deviceId);
                }
            }
            return signIn(phone, password);
        } catch (Exception e) {
            result.message = e.getClass().getSimpleName() + ": " + e.getMessage();
            return result;
        }
    }

    private String requestSmsHash(String phone, OnaySecrets.Secrets secrets) {
        try {
            JSONObject body = new JSONObject();
            body.put("phoneNumber", phone);
            Request request = new Request.Builder()
                    .url(API_BASE + "confirm")
                    .put(RequestBody.create(body.toString(), JSON))
                    .headers(headers(secrets))
                    .build();
            try (Response response = client.newCall(request).execute()) {
                String text = response.body() != null ? response.body().string() : "";
                JSONObject root = new JSONObject(text);
                if (!response.isSuccessful() || !root.optBoolean("success", false)) {
                    log("SMS confirmation request rejected: HTTP " + response.code());
                    return null;
                }
                return recursiveString(root, "hash");
            }
        } catch (Exception e) {
            log("SMS confirmation request failed: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Re-login using locally encrypted credentials. Never logs credentials or token values. */
    public synchronized boolean refreshIfPossible() {
        String phone = store.getPhone();
        String password = store.getPassword();
        if (phone == null || password == null) {
            log("No stored ONAY credentials for token refresh");
            return false;
        }
        log("Refreshing ONAY transport token");
        return signIn(phone, password).success;
    }

    public OnaySecrets.Secrets secrets() {
        return OnaySecrets.load(context, logger);
    }

    public AuthStore store() {
        return store;
    }

    private Headers headers(OnaySecrets.Secrets secrets) {
        Headers.Builder builder = new Headers.Builder()
                .add("X-Application-Token", "Bearer " + secrets.applicationToken)
                .add("X-Ma-Os", "1")
                .add("X-Ma-Version", secrets.onayVersion)
                .add("X-Ma-Factory", Build.MANUFACTURER)
                .add("X-Ma-Model", Build.MODEL)
                .add("X-Ma-Os-Version", String.valueOf(Build.VERSION.SDK_INT))
                .add("Accept-Language", "ru")
                .add("Content-Type", "application/json");
        String deviceId = store.getDeviceId();
        if (deviceId != null && !deviceId.isEmpty()) builder.add("X-Ma-D", deviceId);
        return builder.build();
    }

    private static String firstString(JSONObject object, String key) {
        String value = object.optString(key, null);
        return value == null || value.isEmpty() || "null".equals(value) ? null : value;
    }

    private static String recursiveString(Object object, String wantedKey) {
        if (object instanceof JSONObject) {
            JSONObject json = (JSONObject) object;
            for (Iterator<String> it = json.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = json.opt(key);
                if (wantedKey.equalsIgnoreCase(key) && value instanceof String) {
                    String s = (String) value;
                    if (!s.isEmpty() && !"null".equals(s)) return s;
                }
                String nested = recursiveString(value, wantedKey);
                if (nested != null) return nested;
            }
        } else if (object instanceof JSONArray) {
            JSONArray array = (JSONArray) object;
            for (int i = 0; i < array.length(); i++) {
                String nested = recursiveString(array.opt(i), wantedKey);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private void log(String message) {
        if (logger != null) logger.log("Auth: " + message);
    }
}
