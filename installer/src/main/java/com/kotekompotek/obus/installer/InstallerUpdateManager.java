package com.kotekompotek.obus.installer;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class InstallerUpdateManager {
    public static final class UpdateInfo {
        public int versionCode;
        public String versionName;
        public String apkUrl;
    }

    public UpdateInfo check(Context context) throws Exception {
        String api = "https://api.github.com/repos/" + BuildConfig.UPDATE_REPOSITORY + "/releases/latest";
        JSONObject release = new JSONObject(new String(readUrl(api), StandardCharsets.UTF_8));
        String tag = release.optString("tag_name", "");
        Matcher matcher = Pattern.compile("v?([^+]+)\\+(\\d+)").matcher(tag);
        if (!matcher.matches()) throw new IllegalStateException("Unexpected release tag " + tag);
        UpdateInfo info = new UpdateInfo();
        info.versionName = matcher.group(1);
        info.versionCode = Integer.parseInt(matcher.group(2));
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.optString("name", "");
            if (name.endsWith(".apk")) {
                info.apkUrl = asset.getString("browser_download_url");
                break;
            }
        }
        if (info.apkUrl == null) throw new IllegalStateException("Release has no APK asset");
        return info;
    }

    public File download(Context context, UpdateInfo info) throws Exception {
        File out = new File(context.getCacheDir(), "obus-installer-update.apk");
        HttpURLConnection conn = (HttpURLConnection) new URL(info.apkUrl).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "OBus-Installer");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
        try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
        }
        return out;
    }

    private static byte[] readUrl(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "OBus-Installer");
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        byte[] data = readAll(in);
        if (code < 200 || code >= 300) throw new IllegalStateException("GitHub HTTP " + code);
        return data;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }
}
