package vn.hao.phonecontrol;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.util.Arrays;

/**
 * Regression test cert ADB nhúng (lỗi 0.9.117
 * "CertificateException: Subject class type invalid").
 * Thuần JVM, không máy thật/emulator. Chạy:
 *   unzip -o libs/adb/sun-security-android-1.1.aar classes.jar -d /tmp/sunsec
 *   javac -cp /tmp/sunsec/classes.jar -d /tmp/adbcert-test \
 *     app/src/main/java/vn/hao/phonecontrol/AdbCertificate.java \
 *     tests/AdbCertificateTest.java
 *   java -cp /tmp/adbcert-test:/tmp/sunsec/classes.jar \
 *     vn.hao.phonecontrol.AdbCertificateTest
 */
public final class AdbCertificateTest {
    static int n = 0;
    static void check(String name, boolean cond) {
        if (!cond) throw new AssertionError(name);
        n++; System.out.println("PASS " + name);
    }

    public static void main(String[] args) throws Exception {
        // 1. Sinh cert: không còn "Subject class type invalid",
        //    parse lại bằng CertificateFactory, subject hợp lệ.
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        X509Certificate generated = AdbCertificate.selfSigned(pair);
        X509Certificate parsed =
                AdbCertificate.parse(generated.getEncoded());
        String subject = parsed.getSubjectX500Principal().getName();
        check("subject chứa CN=Aegis: " + subject,
                subject.contains("CN=Aegis"));
        check("issuer == subject (tự ký)",
                parsed.getIssuerX500Principal()
                        .equals(parsed.getSubjectX500Principal()));
        parsed.verify(parsed.getPublicKey());
        check("chữ ký tự ký verify được", true);
        parsed.checkValidity();
        check("cert còn hạn", true);
        check("sigAlg SHA256withRSA",
                parsed.getSigAlgName().toUpperCase()
                        .contains("SHA256WITHRSA"));
        check("serial dương", parsed.getSerialNumber().signum() > 0);
        AdbCertificate.validate(parsed, pair.getPrivate());
        check("validate cert+khóa khớp", true);

        File dir = Files.createTempDirectory("aegis-adbcert-test")
                .toFile();
        File unrelated = new File(dir, "keep-me.txt");
        Files.write(unrelated.toPath(),
                "user-data".getBytes(StandardCharsets.UTF_8));

        // 2. Lần đầu: CREATED, đủ 2 file; lần hai: LOADED,
        //    danh tính ổn định (ghép nối không bị phá).
        AdbCertificate.Identity first =
                AdbCertificate.loadOrCreate(dir);
        check("lần đầu CREATED",
                first.state == AdbCertificate.State.CREATED);
        check("đủ file key+cert",
                new File(dir, AdbCertificate.KEY_FILE).isFile()
                        && new File(dir, AdbCertificate.CERT_FILE)
                                .isFile());
        byte[] firstDer = first.certificate.getEncoded();
        AdbCertificate.Identity second =
                AdbCertificate.loadOrCreate(dir);
        check("lần hai LOADED",
                second.state == AdbCertificate.State.LOADED);
        check("cert ổn định giữa hai lần nạp",
                Arrays.equals(firstDer,
                        second.certificate.getEncoded()));

        // 3. Cert hỏng đã lưu: tự sinh lại, cert mới parse được,
        //    lần nạp sau ổn định, file lạ không bị đụng.
        Files.write(new File(dir, AdbCertificate.CERT_FILE).toPath(),
                "not-a-certificate".getBytes(StandardCharsets.UTF_8));
        AdbCertificate.Identity healed =
                AdbCertificate.loadOrCreate(dir);
        check("cert hỏng -> REGENERATED",
                healed.state == AdbCertificate.State.REGENERATED);
        check("lý do sinh lại có ghi", !healed.reason.isEmpty());
        check("cert mới khác cert cũ",
                !Arrays.equals(firstDer,
                        healed.certificate.getEncoded()));
        AdbCertificate.parse(healed.certificate.getEncoded());
        check("cert mới parse lại được", true);
        check("nạp sau khi lành: LOADED ổn định",
                AdbCertificate.loadOrCreate(dir).state
                        == AdbCertificate.State.LOADED);

        // 4. Khóa hỏng: tự sinh lại cả cặp.
        Files.write(new File(dir, AdbCertificate.KEY_FILE).toPath(),
                new byte[] {1, 2, 3});
        check("khóa hỏng -> REGENERATED",
                AdbCertificate.loadOrCreate(dir).state
                        == AdbCertificate.State.REGENERATED);

        // 5. Thiếu một file (danh tính cụt): tự sinh lại.
        check("xóa cert để test cụt",
                new File(dir, AdbCertificate.CERT_FILE).delete());
        AdbCertificate.Identity partial =
                AdbCertificate.loadOrCreate(dir);
        check("thiếu cert -> REGENERATED",
                partial.state == AdbCertificate.State.REGENERATED
                        && partial.reason.contains("cert_missing"));

        // 6. Cert hợp lệ nhưng của khóa khác (lệch cặp): sinh lại.
        File otherDir = Files.createTempDirectory("aegis-adbcert-other")
                .toFile();
        AdbCertificate.loadOrCreate(otherDir);
        Files.copy(new File(otherDir, AdbCertificate.CERT_FILE).toPath(),
                new File(dir, AdbCertificate.CERT_FILE).toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        AdbCertificate.Identity mismatched =
                AdbCertificate.loadOrCreate(dir);
        check("cert lệch khóa -> REGENERATED",
                mismatched.state == AdbCertificate.State.REGENERATED
                        && mismatched.reason.contains("mismatch"));

        // 7. Không xóa dữ liệu ngoài danh tính ADB của Aegis.
        check("file lạ còn nguyên",
                "user-data".equals(new String(
                        Files.readAllBytes(unrelated.toPath()),
                        StandardCharsets.UTF_8)));
        check("không để file .tmp sót",
                dir.list((d, name) -> name.endsWith(".tmp")).length
                        == 0);

        System.out.println("ALL PASS (" + n + " checks)");
    }
}
