package com.ex2tools.iv.plugin;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;

/** Platform-ключ и сертификат из assets/plugin для подписи патченного плагина. */
public final class SystemUiPluginKeys {

    private SystemUiPluginKeys() {
    }

    public static PrivateKey privateKey(Context c) throws Exception {
        byte[] bytes;
        try (InputStream in = c.getAssets().open("plugin/platform.pk8")) {
            bytes = readAll(in);
        }
        return KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(bytes));
    }

    public static X509Certificate certificate(Context c) throws Exception {
        try (InputStream in = c.getAssets().open("plugin/platform.x509.der")) {
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(in);
        } catch (Exception e) {
            try (InputStream in = c.getAssets().open("plugin/platform.x509.pem")) {
                return (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(in);
            }
        }
    }

    public static boolean keyMatchesCert(PrivateKey key, X509Certificate cert) {
        try {
            byte[] data = "ex2tools-plugin-key-check".getBytes("UTF-8");
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(key);
            signer.update(data);
            byte[] sig = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(cert.getPublicKey());
            verifier.update(data);
            return verifier.verify(sig);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean packageSignedWithCert(Context c, String pkg, X509Certificate cert) {
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            if (info.signatures == null || info.signatures.length == 0) return false;
            return Arrays.equals(info.signatures[0].toByteArray(), cert.getEncoded());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean archiveSignedWithCert(Context c, String apkPath, X509Certificate cert) {
        try {
            PackageInfo info = c.getPackageManager()
                    .getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES);
            if (info == null || info.signatures == null || info.signatures.length == 0) return false;
            return Arrays.equals(info.signatures[0].toByteArray(), cert.getEncoded());
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (InputStream input = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
