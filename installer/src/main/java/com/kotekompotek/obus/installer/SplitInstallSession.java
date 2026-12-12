package com.kotekompotek.obus.installer;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

public final class SplitInstallSession {
    public static void installSingle(Context context, java.io.File apk) throws Exception {
        java.util.List<ModInstaller.SignedApk> one = new java.util.ArrayList<>();
        one.add(new ModInstaller.SignedApk(apk, "base.apk", true));
        install(context, one);
    }

    public static void install(Context context, List<ModInstaller.SignedApk> apks) throws Exception {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            for (ModInstaller.SignedApk apk : apks) {
                OutputStream out = session.openWrite(apk.installName, 0, apk.file.length());
                try (InputStream in = new FileInputStream(apk.file)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                session.fsync(out);
                out.close();
            }
            Intent intent = new Intent(context, InstallResultReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(context, 4201, intent, flags);
            session.commit(pending.getIntentSender());
        } finally {
            session.close();
        }
    }
}
