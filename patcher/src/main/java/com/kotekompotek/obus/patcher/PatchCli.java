package com.kotekompotek.obus.patcher;

import java.io.File;
import java.nio.file.Files;

/** Small host-side smoke-test entry point; not used by the Android installer UI. */
public final class PatchCli {
    private PatchCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            throw new IllegalArgumentException("usage: PatchCli <input.apk> <output.apk> <payload.dex> <base:true|false> <patch.json>");
        }
        File input = new File(args[0]);
        File output = new File(args[1]);
        byte[] payload = Files.readAllBytes(new File(args[2]).toPath());
        boolean base = Boolean.parseBoolean(args[3]);
        PatchSpec spec = new PatchSpec(
                1,
                1,
                1,
                "kz.onay",
                "com.kotekompotek.obus",
                "androidx.profileinstaller.ProfileInstallerInitializer",
                "com.kotekompotek.obus.ObusInitializer",
                true,
                payload,
                "");
        PatchReport report = new ApkPatchEngine().patchApk(input, output, spec, base);
        System.out.println(report.outputApk + " base=" + report.baseApk);
        for (String message : report.messages()) System.out.println("  " + message);
    }
}
