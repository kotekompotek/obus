package com.kotekompotek.obus.installer;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.kotekompotek.obus.patcher.ApkPatchEngine;
import com.kotekompotek.obus.patcher.ApkSignerUtil;
import com.kotekompotek.obus.patcher.ModSigningKey;
import com.kotekompotek.obus.patcher.PatchReport;
import com.kotekompotek.obus.patcher.PatchSpec;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public final class ModInstaller {
    public interface Progress {
        void log(String message);
    }

    public static final class SignedApk {
        public final File file;
        public final String installName;
        public final boolean base;

        SignedApk(File file, String installName, boolean base) {
            this.file = file;
            this.installName = installName;
            this.base = base;
        }
    }

    public List<SignedApk> patchAndSign(Context context, PatchSpec spec, Progress progress) throws Exception {
        PackageManager pm = context.getPackageManager();
        ApplicationInfo ai = pm.getApplicationInfo(spec.sourcePackage, 0);
        PackageInfo pi = pm.getPackageInfo(spec.sourcePackage, 0);
        progress.log("Found ONAY " + pi.versionName + " (" + pi.getLongVersionCode() + ")");
        if (spec.supportedVersionCodes.length > 0) {
            boolean supported = false;
            for (long versionCode : spec.supportedVersionCodes) {
                if (pi.getLongVersionCode() == versionCode) supported = true;
            }
            if (!supported) {
                throw new IllegalStateException("Unsupported ONAY version " + pi.versionName + " (" + pi.getLongVersionCode() + "); update the installer/patch bundle first");
            }
        }

        File work = new File(context.getFilesDir(), "patch-work");
        deleteRecursively(work);
        File unsignedDir = new File(work, "unsigned");
        File signedDir = new File(work, "signed");
        unsignedDir.mkdirs();
        signedDir.mkdirs();

        List<File> inputs = new ArrayList<>();
        File base = new File(ai.sourceDir);
        inputs.add(base);
        if (ai.splitSourceDirs != null) {
            for (String split : ai.splitSourceDirs) inputs.add(new File(split));
        }
        if (inputs.size() < 2) progress.log("Warning: no split APKs reported; installing base only");

        ModSigningKey key = new KeyManager(context).loadOrCreate();
        ApkPatchEngine engine = new ApkPatchEngine();
        List<SignedApk> result = new ArrayList<>();
        for (File input : inputs) {
            boolean isBase = input.equals(base);
            String name = input.getName();
            progress.log("Patching " + name + (isBase ? " (base)" : " (split)"));
            File unsigned = new File(unsignedDir, name);
            PatchReport report = engine.patchApk(input, unsigned, spec, isBase);
            for (String message : report.messages()) progress.log("  " + message);
            File signed = new File(signedDir, name);
            progress.log("Signing " + name);
            ApkSignerUtil.sign(unsigned, signed, key, 24);
            result.add(new SignedApk(signed, name, isBase));
        }
        return result;
    }

    public static String packageState(Context context, String packageName) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(packageName, 0);
            return pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "not installed";
        }
    }

    private static void deleteRecursively(File file) {
        if (!file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteRecursively(child);
        }
        file.delete();
    }
}
