package com.kotekompotek.obus.installer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

public final class InstallResultReceiver extends BroadcastReceiver {
    public interface Callback {
        void onInstallResult(boolean success, String message);
    }

    private static Callback callback;

    public static void setCallback(Callback cb) {
        callback = cb;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        boolean success = status == PackageInstaller.STATUS_SUCCESS;
        if (callback != null) callback.onInstallResult(success, message == null ? "status " + status : message);
    }
}
