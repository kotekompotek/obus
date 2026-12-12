package com.kotekompotek.obus.patcher;

public final class PatchSpec {
    public final int format;
    public final int patchVersion;
    public final int minInstallerVersion;
    public final String sourcePackage;
    public final String targetPackage;
    public final String replacedInitializer;
    public final String initializerClass;
    public final boolean rewriteAuthorities;
    public final byte[] payloadDex;
    public final String payloadSha256;
    public final long[] supportedVersionCodes;

    public PatchSpec(
            int format,
            int patchVersion,
            int minInstallerVersion,
            String sourcePackage,
            String targetPackage,
            String replacedInitializer,
            String initializerClass,
            boolean rewriteAuthorities,
            byte[] payloadDex,
            String payloadSha256) {
        this(format, patchVersion, minInstallerVersion, sourcePackage, targetPackage,
                replacedInitializer, initializerClass, rewriteAuthorities, payloadDex, payloadSha256,
                new long[0]);
    }

    public PatchSpec(
            int format,
            int patchVersion,
            int minInstallerVersion,
            String sourcePackage,
            String targetPackage,
            String replacedInitializer,
            String initializerClass,
            boolean rewriteAuthorities,
            byte[] payloadDex,
            String payloadSha256,
            long[] supportedVersionCodes) {
        this.format = format;
        this.patchVersion = patchVersion;
        this.minInstallerVersion = minInstallerVersion;
        this.sourcePackage = sourcePackage;
        this.targetPackage = targetPackage;
        this.replacedInitializer = replacedInitializer;
        this.initializerClass = initializerClass;
        this.rewriteAuthorities = rewriteAuthorities;
        this.payloadDex = payloadDex;
        this.payloadSha256 = payloadSha256;
        this.supportedVersionCodes = supportedVersionCodes == null ? new long[0] : supportedVersionCodes;
    }
}
