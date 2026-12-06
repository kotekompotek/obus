package com.kotekompotek.obus;

import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Date;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.security.cert.Certificate;

public class CertManager {
    private static final String TAG = "CertManager";
    private static CertManager instance;
    private X509Certificate caCert;
    private PrivateKey caPrivateKey;
    private KeyPair caKeyPair;

    public static synchronized CertManager getInstance() {
        if (instance == null) {
            instance = new CertManager();
        }
        return instance;
    }

    private CertManager() {
        try {
            generateCA();
        } catch (Exception e) {
            Log.e(TAG, "Failed to generate CA", e);
            throw new RuntimeException("Failed to generate CA: " + e.getMessage(), e);
        }
    }

    private void generateCA() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048, new SecureRandom());
        caKeyPair = kpg.generateKeyPair();
        caPrivateKey = caKeyPair.getPrivate();

        try {
            generateWithBC();
        } catch (Throwable t) {
            Log.w(TAG, "BC provider failed, trying fallback", t);
            generateWithDefaultProvider();
        }
    }

    private void generateWithBC() throws Exception {
        Security.addProvider(new BouncyCastleProvider());

        X500Name issuer = new X500Name("CN=OBus CA");
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());

        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            issuer, serial,
            new Date(System.currentTimeMillis() - 86400000L),
            new Date(System.currentTimeMillis() + 365L * 86400000L),
            issuer, caKeyPair.getPublic()
        );

        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
            .setProvider("BC")
            .build(caPrivateKey);

        caCert = new JcaX509CertificateConverter()
            .setProvider("BC")
            .getCertificate(builder.build(signer));
    }

    private void generateWithDefaultProvider() throws Exception {
        X500Name issuer = new X500Name("CN=OBus CA");
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());

        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            issuer, serial,
            new Date(System.currentTimeMillis() - 86400000L),
            new Date(System.currentTimeMillis() + 365L * 86400000L),
            issuer, caKeyPair.getPublic()
        );

        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
            .build(caPrivateKey);

        caCert = new JcaX509CertificateConverter()
            .getCertificate(builder.build(signer));
    }

    public synchronized X509Certificate generateCertForDomain(String domain) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048, new SecureRandom());
        KeyPair domainKeyPair = kpg.generateKeyPair();

        try {
            return generateDomainCertBC(domain, domainKeyPair);
        } catch (Throwable t) {
            return generateDomainCertDefault(domain, domainKeyPair);
        }
    }

    private X509Certificate generateDomainCertBC(String domain, KeyPair domainKeyPair) throws Exception {
        X500Name issuer = new X500Name("CN=OBus CA");
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());

        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            issuer, serial,
            new Date(System.currentTimeMillis() - 86400000L),
            new Date(System.currentTimeMillis() + 365L * 86400000L),
            new X500Name("CN=" + domain),
            domainKeyPair.getPublic()
        );

        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
            .setProvider("BC")
            .build(caPrivateKey);

        return new JcaX509CertificateConverter()
            .setProvider("BC")
            .getCertificate(builder.build(signer));
    }

    private X509Certificate generateDomainCertDefault(String domain, KeyPair domainKeyPair) throws Exception {
        X500Name issuer = new X500Name("CN=OBus CA");
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());

        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            issuer, serial,
            new Date(System.currentTimeMillis() - 86400000L),
            new Date(System.currentTimeMillis() + 365L * 86400000L),
            new X500Name("CN=" + domain),
            domainKeyPair.getPublic()
        );

        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
            .build(caPrivateKey);

        return new JcaX509CertificateConverter()
            .getCertificate(builder.build(signer));
    }

    public SSLContext createSSLContext(String domain) throws Exception {
        X509Certificate domainCert = generateCertForDomain(domain);

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setKeyEntry("key", caPrivateKey, new char[0],
            new Certificate[]{domainCert, caCert});

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, new char[0]);

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(kmf.getKeyManagers(), null, new SecureRandom());
        return sslContext;
    }

    public SSLSocketFactory createSSLSocketFactory(String domain) throws Exception {
        return createSSLContext(domain).getSocketFactory();
    }

    public X509Certificate getCaCert() {
        return caCert;
    }
}
