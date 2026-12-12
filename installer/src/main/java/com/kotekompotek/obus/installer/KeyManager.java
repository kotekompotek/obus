package com.kotekompotek.obus.installer;

import android.content.Context;

import com.kotekompotek.obus.patcher.ModSigningKey;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

/** Generates and preserves the device-local mod signing key. It never leaves installer private storage. */
public final class KeyManager {
    private final File keyFile;

    public KeyManager(Context context) {
        keyFile = new File(context.getFilesDir(), "mod-signing-key.bin");
    }

    public synchronized ModSigningKey loadOrCreate() throws Exception {
        if (keyFile.isFile()) return load();
        ModSigningKey key = generate();
        save(key);
        return key;
    }

    private ModSigningKey load() throws Exception {
        try (DataInputStream in = new DataInputStream(new FileInputStream(keyFile))) {
            int version = in.readInt();
            if (version != 1) throw new IllegalStateException("Unsupported key file version");
            byte[] keyBytes = new byte[in.readInt()];
            in.readFully(keyBytes);
            byte[] certBytes = new byte[in.readInt()];
            in.readFully(certBytes);
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(certBytes));
            return new ModSigningKey(key, cert);
        }
    }

    private void save(ModSigningKey key) throws Exception {
        byte[] keyBytes = key.privateKey.getEncoded();
        byte[] certBytes = key.certificate.getEncoded();
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(keyFile))) {
            out.writeInt(1);
            out.writeInt(keyBytes.length);
            out.write(keyBytes);
            out.writeInt(certBytes.length);
            out.write(certBytes);
        }
    }

    private ModSigningKey generate() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair pair = gen.generateKeyPair();
        long now = System.currentTimeMillis();
        Date before = new Date(now - 86400000L);
        Date after = new Date(now + 10000L * 86400000L);
        X500Name name = new X500Name("CN=OBus Local Mod");
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                name,
                new BigInteger(64, new SecureRandom()),
                before,
                after,
                name,
                pair.getPublic());
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate());
        X509CertificateHolder holder = builder.build(signer);
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(holder.getEncoded()));
        return new ModSigningKey(pair.getPrivate(), cert);
    }
}
