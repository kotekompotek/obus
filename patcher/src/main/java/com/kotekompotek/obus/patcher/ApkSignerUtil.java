package com.kotekompotek.obus.patcher;

import com.android.apksig.ApkSigner;

import java.io.File;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;

public final class ApkSignerUtil {
    private ApkSignerUtil() {
    }

    @SuppressWarnings("deprecation")
    public static void sign(File inputApk, File outputApk, ModSigningKey key, int minSdkVersion) throws Exception {
        List<X509Certificate> certs = Collections.singletonList(key.certificate);
        ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                "obus", key.privateKey, certs).build();
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setInputApk(inputApk)
                .setOutputApk(outputApk)
                .setMinSdkVersion(minSdkVersion)
                .setV1SigningEnabled(false)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setV4SigningEnabled(false)
                .build();
        signer.sign();
    }
}
