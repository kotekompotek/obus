package com.kotekompotek.obus.patcher;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;

public final class ModSigningKey {
    public final PrivateKey privateKey;
    public final X509Certificate certificate;

    public ModSigningKey(PrivateKey privateKey, X509Certificate certificate) {
        this.privateKey = privateKey;
        this.certificate = certificate;
    }
}
