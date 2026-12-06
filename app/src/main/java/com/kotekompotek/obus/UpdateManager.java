package com.kotekompotek.obus;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** GitHub Releases based updater. Installation still requires the normal Android user prompt. */
public final class UpdateManager {
    public interface Callback {
        void onResult(UpdateInfo info, String error);
    }

    public static final class UpdateInfo {
        public boolean available;
        public String versionName;
        public int versionCode;
        public String apkUrl;
        public String releaseUrl;
        public String notes;
    }

    private final Context context;
    private final OkHttpClient client;

    public UpdateManager(Context context) {
        this.context = context.getApplicationContext();
        this.client = new OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    public void checkAsync(Callback callback) {
        new Thread(() -> {
            try {
                callback.onResult(check(), null);
            } catch (Exception e) {
                callback.onResult(null, e.getMessage());
            }
        }, "obus-update-check").start();
    }

    public UpdateInfo check() throws Exception {
        String repo = BuildConfig.UPDATE_REPOSITORY;
        Request request = new Request.Builder()
                .url("https://api.github.com/repos/" + repo + "/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "OBus-Android")
                .build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IllegalStateException("GitHub HTTP " + response.code());
            JSONObject root = new JSONObject(response.body().string());
            String tag = root.optString("tag_name", "");
            String clean = tag.startsWith("v") ? tag.substring(1) : tag;
            int plus = clean.indexOf('+');
            int releaseCode = plus >= 0 ? parseInt(clean.substring(plus + 1), 0) : 0;
            if (plus >= 0) clean = clean.substring(0, plus);

            String apk = null;
            JSONArray assets = root.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    String url = asset.optString("browser_download_url", null);
                    if (url != null && name.endsWith(".apk")) {
                        apk = url;
                        break;
                    }
                }
            }

            UpdateInfo info = new UpdateInfo();
            info.versionName = clean;
            info.versionCode = releaseCode;
            info.apkUrl = apk;
            info.releaseUrl = root.optString("html_url", null);
            info.notes = root.optString("body", "");
            boolean newerCode = releaseCode > BuildConfig.VERSION_CODE;
            boolean newerName = compareVersions(clean, BuildConfig.VERSION_NAME) > 0;
            info.available = apk != null && (newerCode || (releaseCode == 0 && newerName));
            return info;
        }
    }

    public void downloadAndInstall(UpdateInfo info, Callback callback) {
        new Thread(() -> {
            try {
                if (info == null || info.apkUrl == null) throw new IllegalStateException("APK asset missing");
                File dir = new File(context.getFilesDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Cannot create update directory");
                File apk = new File(dir, "obus-update.apk");
                Request request = new Request.Builder().url(info.apkUrl).header("User-Agent", "OBus-Android").build();
                try (Response response = client.newCall(request).execute()) {
                    if (!response.isSuccessful()) throw new IllegalStateException("Download HTTP " + response.code());
                    try (InputStream in = response.body().byteStream(); FileOutputStream out = new FileOutputStream(apk)) {
                        byte[] buffer = new byte[65536];
                        int n;
                        while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n);
                    }
                }
                install(apk);
                callback.onResult(info, null);
            } catch (Exception e) {
                callback.onResult(null, e.getMessage());
            }
        }, "obus-update-download").start();
    }

    private void install(File apk) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.getPackageManager().canRequestPackageInstalls()) {
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.getPackageName()));
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(settings);
            return;
        }
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apk);
        Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        intent.setData(uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
        context.startActivity(intent);
    }

    public String currentVersionLabel() {
        try {
            return BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int compareVersions(String a, String b) {
        String[] aa = a == null ? new String[0] : a.split("\\.");
        String[] bb = b == null ? new String[0] : b.split("\\.");
        int len = Math.max(aa.length, bb.length);
        for (int i = 0; i < len; i++) {
            int x = i < aa.length ? parseInt(aa[i], 0) : 0;
            int y = i < bb.length ? parseInt(bb[i], 0) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }
}
