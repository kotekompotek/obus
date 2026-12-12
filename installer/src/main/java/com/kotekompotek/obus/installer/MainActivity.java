package com.kotekompotek.obus.installer;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final String TARGET_PACKAGE = "com.kotekompotek.obus";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean working = new AtomicBoolean(false);
    private TextView status;
    private TextView log;
    private Button patchButton;
    private Button openButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        layout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("OBus Installer");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        layout.addView(title);

        status = new TextView(this);
        status.setPadding(0, dp(12), 0, dp(12));
        layout.addView(status);

        patchButton = new Button(this);
        patchButton.setText("Patch / update ONAY mod");
        patchButton.setOnClickListener(v -> patchNow());
        layout.addView(patchButton);

        openButton = new Button(this);
        openButton.setText("Open OBus");
        openButton.setOnClickListener(v -> openMod());
        layout.addView(openButton);

        Button updateButton = new Button(this);
        updateButton.setText("Check installer update");
        updateButton.setOnClickListener(v -> checkInstallerUpdate());
        layout.addView(updateButton);

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        log.setPadding(0, dp(12), 0, 0);
        layout.addView(log);

        scroll.addView(layout);
        setContentView(scroll);
        InstallResultReceiver.setCallback((success, message) -> append("Install result: " + (success ? "success" : "failure: " + message)));
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void patchNow() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            append("Permission required: allow this app to install unknown apps");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (!working.compareAndSet(false, true)) return;
        patchButton.setEnabled(false);
        new Thread(() -> {
            try {
                append("Loading patch bundle...");
                PatchRepository.LoadedPatch patch = new PatchRepository().loadBest(this);
                append("Using " + patch.source + ", patch v" + patch.spec.patchVersion + ", payload " + patch.spec.payloadDex.length + " bytes");
                if (patch.spec.minInstallerVersion > BuildConfig.VERSION_CODE) {
                    append("Patch requires installer v" + patch.spec.minInstallerVersion + "; update the installer first");
                    return;
                }
                List<ModInstaller.SignedApk> signed = new ModInstaller().patchAndSign(this, patch.spec, this::append);
                append("Patching/signing finished: " + signed.size() + " APKs");
                SplitInstallSession.install(this, signed);
                append("Install session committed; confirm installation in the system prompt");
                handler.postDelayed(this::refreshStatus, 1000);
            } catch (PackageManager.NameNotFoundException e) {
                append("Official ONAY (kz.onay) is not installed");
            } catch (Throwable t) {
                append("ERROR: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            } finally {
                working.set(false);
                handler.post(() -> {
                    patchButton.setEnabled(true);
                    refreshStatus();
                });
            }
        }, "obus-patcher").start();
    }

    private void checkInstallerUpdate() {
        new Thread(() -> {
            try {
                append("Checking installer update...");
                InstallerUpdateManager manager = new InstallerUpdateManager();
                InstallerUpdateManager.UpdateInfo info = manager.check(this);
                if (info.versionCode <= BuildConfig.VERSION_CODE) {
                    append("Installer is up to date (" + BuildConfig.VERSION_NAME + "+" + BuildConfig.VERSION_CODE + ")");
                    return;
                }
                append("Installer update available: " + info.versionName + "+" + info.versionCode + "; downloading...");
                java.io.File apk = manager.download(this, info);
                SplitInstallSession.installSingle(this, apk);
                append("Installer update committed; confirm installation in the system prompt");
            } catch (Throwable t) {
                append("Update check failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }, "obus-update-check").start();
    }

    private void openMod() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(TARGET_PACKAGE);
        if (launch != null) startActivity(launch);
        else append("OBus mod is not installed");
    }

    private void refreshStatus() {
        String onay = ModInstaller.packageState(this, "kz.onay");
        String mod = ModInstaller.packageState(this, TARGET_PACKAGE);
        status.setText("ONAY: " + onay + "\nOBus mod: " + mod);
    }

    private void append(String line) {
        handler.post(() -> log.append(line + "\n"));
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
