package com.kotekompotek.obus.installer;

import android.content.Context;

import com.kotekompotek.obus.patcher.PatchSpec;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class PatchRepository {
    private static final String REMOTE_URL = "https://github.com/kotekompotek/obus/releases/latest/download/obus-patch.zip";

    public static class LoadedPatch {
        public final PatchSpec spec;
        public final String source;
        public LoadedPatch(PatchSpec spec, String source) {
            this.spec = spec;
            this.source = source;
        }
    }

    public LoadedPatch loadBest(Context context) {
        Exception remoteError = null;
        try {
            File zip = new File(context.getCacheDir(), "obus-patch-remote.zip");
            download(REMOTE_URL, zip);
            return new LoadedPatch(readZip(zip), "GitHub remote patch");
        } catch (Exception e) {
            remoteError = e;
        }
        try {
            return new LoadedPatch(readZip(context.getAssets().open("patch/obus-patch.zip")), "bundled patch (remote unavailable: " + remoteError.getClass().getSimpleName() + ")");
        } catch (Exception e) {
            throw new IllegalStateException("No usable patch bundle", e);
        }
    }

    private static void download(String url, File out) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "OBus-Installer");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
        try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
            copy(in, fos);
        } finally {
            conn.disconnect();
        }
    }

    private PatchSpec readZip(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            return readZip(in);
        }
    }

    private PatchSpec readZip(InputStream input) throws Exception {
        byte[] patchJson = null;
        byte[] payloadDex = null;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if ("patch.json".equals(e.getName())) patchJson = readAll(zip);
                if ("payload.dex".equals(e.getName())) payloadDex = readAll(zip);
            }
        }
        if (patchJson == null) throw new IOException("patch.json missing");
        if (payloadDex == null) throw new IOException("payload.dex missing");
        JSONObject j = new JSONObject(new String(patchJson, "UTF-8"));
        String expectedSha = j.optString("payloadSha256", "");
        if (!expectedSha.isEmpty() && !sha256(payloadDex).equalsIgnoreCase(expectedSha)) {
            throw new IOException("payload.dex SHA-256 mismatch");
        }
        long[] supportedVersions = new long[0];
        org.json.JSONArray targets = j.optJSONArray("targets");
        if (targets != null && targets.length() > 0) {
            supportedVersions = new long[targets.length()];
            for (int i = 0; i < targets.length(); i++) {
                supportedVersions[i] = targets.getJSONObject(i).getLong("versionCode");
            }
        }
        return new PatchSpec(
                j.optInt("format", 1),
                j.optInt("patchVersion", 1),
                j.optInt("minInstallerVersion", 1),
                j.getString("sourcePackage"),
                j.getString("targetPackage"),
                j.getString("replacedInitializer"),
                j.getString("initializerClass"),
                j.optBoolean("rewriteAuthorities", true),
                payloadDex,
                expectedSha,
                supportedVersions);
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] raw = digest.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(in, out);
        return out.toByteArray();
    }

    private static void copy(InputStream in, java.io.OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }
}
