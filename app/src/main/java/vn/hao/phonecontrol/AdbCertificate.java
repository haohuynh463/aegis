package vn.hao.phonecontrol;

import android.sun.security.x509.AlgorithmId;
import android.sun.security.x509.CertificateAlgorithmId;
import android.sun.security.x509.CertificateIssuerName;
import android.sun.security.x509.CertificateSerialNumber;
import android.sun.security.x509.CertificateSubjectName;
import android.sun.security.x509.CertificateValidity;
import android.sun.security.x509.CertificateVersion;
import android.sun.security.x509.CertificateX509Key;
import android.sun.security.x509.X500Name;
import android.sun.security.x509.X509CertImpl;
import android.sun.security.x509.X509CertInfo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

/**
 * Danh tính TLS cho ADB không dây nhúng: khóa RSA + chứng chỉ
 * tự ký, lưu trong thư mục riêng của Aegis (files/adb).
 *
 * Root cause lỗi 0.9.117 "CertificateException: Subject class
 * type invalid": bản sun-security-android 1.1 (fork OpenJDK mới)
 * yêu cầu X509CertInfo.SUBJECT là CertificateSubjectName và
 * ISSUER là CertificateIssuerName (wrapper quanh X500Name),
 * không nhận X500Name trần như API sun.security cũ. Code cũ
 * truyền thẳng X500Name nên sinh cert thất bại 100% trước khi
 * kịp ghi file, paired=false vĩnh viễn. DN "CN=Aegis, O=Hao,
 * C=VN" vốn hợp lệ, không phải lỗi DN/EKU/provider.
 *
 * Thuần Java (không Android API) để test JVM local bằng chính
 * jar sun-security đóng gói trong APK.
 *
 * Tự phục hồi: cert/key đã lưu mà parse/validate fail, thiếu
 * một trong hai, hoặc cert không khớp khóa -> sinh cặp mới,
 * chỉ ghi đè đúng hai file danh tính ADB của Aegis, không đụng
 * dữ liệu nào khác. Danh tính mới đồng nghĩa ghép nối cũ (nếu
 * có) hết hiệu lực: caller phải xóa cờ paired để Hào ghép lại
 * một lần, không báo paired giả.
 */
public final class AdbCertificate {
    static final String KEY_FILE = "adb_key.pkcs8";
    static final String CERT_FILE = "adb_cert.der";
    static final String SUBJECT_DN = "CN=Aegis, O=Hao, C=VN";

    public enum State { LOADED, CREATED, REGENERATED }

    public static final class Identity {
        public final PrivateKey privateKey;
        public final X509Certificate certificate;
        public final State state;
        /** Lý do sinh lại (rỗng khi LOADED/CREATED), không chứa khóa. */
        public final String reason;

        Identity(PrivateKey k, X509Certificate c, State s, String r) {
            privateKey = k; certificate = c; state = s; reason = r;
        }
    }

    private AdbCertificate() {}

    /**
     * Nạp danh tính đã lưu nếu còn hợp lệ; hỏng/thiếu/lệch thì
     * sinh mới và ghi đè hai file danh tính. Cert sinh mới luôn
     * được parse lại bằng CertificateFactory + validate trước
     * khi ghi, nên không bao giờ lưu cert hỏng xuống đĩa.
     */
    public static Identity loadOrCreate(File dir) throws Exception {
        if (!dir.exists() && !dir.mkdirs())
            throw new IllegalStateException("adb_key_dir_create_failed");
        File keyFile = new File(dir, KEY_FILE);
        File certFile = new File(dir, CERT_FILE);
        boolean hasKey = keyFile.isFile();
        boolean hasCert = certFile.isFile();
        if (hasKey && hasCert) {
            try {
                PrivateKey key = KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(
                                readAll(keyFile)));
                X509Certificate cert = parse(readAll(certFile));
                validate(cert, key);
                return new Identity(key, cert, State.LOADED, "");
            } catch (Exception e) {
                return create(dir, keyFile, certFile, State.REGENERATED,
                        "stored_identity_invalid:" + describe(e));
            }
        }
        if (!hasKey && !hasCert)
            return create(dir, keyFile, certFile, State.CREATED, "");
        return create(dir, keyFile, certFile, State.REGENERATED,
                hasKey ? "stored_cert_missing" : "stored_key_missing");
    }

    private static Identity create(File dir, File keyFile, File certFile,
            State state, String reason) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair pair = gen.generateKeyPair();
        X509Certificate cert = selfSigned(pair);
        // Parse lại từ DER như đường nạp từ đĩa + validate đầy đủ
        // trước khi ghi: cert trả về luôn là bản CertificateFactory
        // chuẩn mà TLS stack dùng, không phải X509CertImpl nội bộ.
        X509Certificate parsed = parse(cert.getEncoded());
        validate(parsed, pair.getPrivate());
        writeAtomic(dir, keyFile, pair.getPrivate().getEncoded());
        writeAtomic(dir, certFile, parsed.getEncoded());
        return new Identity(pair.getPrivate(), parsed, state, reason);
    }

    static X509Certificate selfSigned(KeyPair pair) throws Exception {
        // Lùi 1 ngày phòng lệch đồng hồ, hạn 10 năm như bản cũ.
        long nowMs = System.currentTimeMillis();
        Date start = new Date(nowMs - 24L * 3600 * 1000);
        Date expiry = new Date(nowMs + 10L * 365 * 24 * 3600 * 1000);
        BigInteger serial;
        SecureRandom random = new SecureRandom();
        do { serial = new BigInteger(63, random); }
        while (serial.signum() == 0);
        X500Name name = new X500Name(SUBJECT_DN);
        X509CertInfo info = new X509CertInfo();
        info.set(X509CertInfo.VALIDITY,
                new CertificateValidity(start, expiry));
        info.set(X509CertInfo.SERIAL_NUMBER,
                new CertificateSerialNumber(serial));
        // Điểm sửa root cause: wrapper, không phải X500Name trần.
        info.set(X509CertInfo.SUBJECT, new CertificateSubjectName(name));
        info.set(X509CertInfo.ISSUER, new CertificateIssuerName(name));
        info.set(X509CertInfo.KEY,
                new CertificateX509Key(pair.getPublic()));
        info.set(X509CertInfo.VERSION,
                new CertificateVersion(CertificateVersion.V3));
        info.set(X509CertInfo.ALGORITHM_ID, new CertificateAlgorithmId(
                new AlgorithmId(AlgorithmId.sha256WithRSAEncryption_oid)));
        X509CertImpl cert = new X509CertImpl(info);
        cert.sign(pair.getPrivate(), "SHA256withRSA");
        return cert;
    }

    static X509Certificate parse(byte[] der) throws Exception {
        try (InputStream in = new ByteArrayInputStream(der)) {
            return (X509Certificate) CertificateFactory
                    .getInstance("X.509").generateCertificate(in);
        }
    }

    /** Cert phải tự ký hợp lệ, còn hạn, đúng subject, khớp khóa. */
    static void validate(X509Certificate cert, PrivateKey key)
            throws Exception {
        cert.checkValidity();
        String subject = cert.getSubjectX500Principal().getName();
        if (!subject.contains("CN=Aegis"))
            throw new IllegalStateException(
                    "adb_cert_subject_invalid:" + subject);
        if (!cert.getIssuerX500Principal()
                .equals(cert.getSubjectX500Principal()))
            throw new IllegalStateException("adb_cert_not_self_issued");
        cert.verify(cert.getPublicKey());
        if (!keyMatches(cert, key))
            throw new IllegalStateException("adb_cert_key_mismatch");
    }

    private static boolean keyMatches(X509Certificate cert,
            PrivateKey key) throws Exception {
        if (key instanceof RSAPrivateCrtKey
                && cert.getPublicKey() instanceof RSAPublicKey) {
            RSAPrivateCrtKey priv = (RSAPrivateCrtKey) key;
            RSAPublicKey pub = (RSAPublicKey) cert.getPublicKey();
            return priv.getModulus().equals(pub.getModulus())
                    && priv.getPublicExponent()
                            .equals(pub.getPublicExponent());
        }
        byte[] challenge = "aegis-adb-cert-key-check"
                .getBytes("UTF-8");
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(challenge);
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(cert.getPublicKey());
        verifier.update(challenge);
        return verifier.verify(signer.sign());
    }

    private static String describe(Exception e) {
        String msg = e.getMessage();
        return e.getClass().getSimpleName()
                + (msg == null ? "" : ":" + msg);
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** Ghi tmp cùng thư mục + sync + rename: không để file cụt. */
    private static void writeAtomic(File dir, File target, byte[] bytes)
            throws Exception {
        File tmp = new File(dir, target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        // Khóa riêng chỉ app đọc được (filesDir đã riêng, thêm 600).
        tmp.setReadable(false, false); tmp.setReadable(true, true);
        tmp.setWritable(false, false); tmp.setWritable(true, true);
        if (!tmp.renameTo(target)) {
            // rename đè thất bại (hiếm): xóa đúng file đích rồi thử lại.
            if (target.exists() && !target.delete())
                throw new IllegalStateException(
                        "adb_identity_replace_failed:" + target.getName());
            if (!tmp.renameTo(target))
                throw new IllegalStateException(
                        "adb_identity_rename_failed:" + target.getName());
        }
    }
}
