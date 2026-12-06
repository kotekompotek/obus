package com.kotekompotek.obus;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Persistent authentication state for the user's own ONAY account. */
public final class AuthStore {
    private static final String PREFS = "onay_auth";
    private static final String KEY_ALIAS = "obus_login_key";

    private final SharedPreferences prefs;

    public AuthStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized void saveCredentials(String phone, String password) {
        prefs.edit()
                .putString("phone", phone)
                .putString("password_enc", encrypt(password))
                .apply();
    }

    public synchronized void saveAuth(String phone, String shortToken, String userToken, String deviceId) {
        SharedPreferences.Editor e = prefs.edit();
        if (phone != null) e.putString("phone", phone);
        if (shortToken != null) e.putString("short_token", shortToken);
        if (userToken != null) e.putString("user_token", userToken);
        if (deviceId != null) e.putString("device_id", deviceId);
        e.apply();
    }

    public synchronized String getPhone() {
        return prefs.getString("phone", null);
    }

    public synchronized String getPassword() {
        String encrypted = prefs.getString("password_enc", null);
        return encrypted == null ? null : decrypt(encrypted);
    }

    public synchronized boolean canReLogin() {
        return getPhone() != null && getPassword() != null;
    }

    public synchronized String getShortToken() {
        return prefs.getString("short_token", null);
    }

    public synchronized String getUserToken() {
        return prefs.getString("user_token", null);
    }

    public synchronized String getDeviceId() {
        return prefs.getString("device_id", null);
    }

    /** ONAY transport tokens are transmitted as shortToken + "_" + phoneNumber. */
    public synchronized String getGrpcAuthToken() {
        String shortToken = getShortToken();
        String phone = getPhone();
        if (shortToken == null || shortToken.isEmpty()) return null;
        if (phone == null || phone.isEmpty() || shortToken.endsWith("_" + phone)) return shortToken;
        return shortToken + "_" + phone;
    }

    public synchronized boolean isSignedIn() {
        return getShortToken() != null && getPhone() != null;
    }

    public synchronized void clear() {
        prefs.edit().clear().apply();
    }

    private static String encrypt(String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] data = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    private static String decrypt(String encoded) {
        try {
            String[] parts = encoded.split(":", 2);
            if (parts.length != 2) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
