# ADB nhúng — dependency, nguồn, giấy phép (cổng virus 30/12/2026)

Thay Shizuku/Hail: Aegis tự là ADB client ghép một lần với adbd
của chính máy qua Gỡ lỗi không dây (SPAKE2 + TLS 1.3), shell
UID 2000, tự nối lại qua mDNS `_adb-tls-connect._tcp`.

| Artifact | Phiên bản | Nguồn chính thức | Giấy phép |
|---|---|---|---|
| libadb-android | 3.1.1 | JitPack build từ tag GitHub MuntashirAkon/libadb-android | GPL-3.0-or-later OR Apache-2.0 — Aegis dùng Apache-2.0 |
| spake2-android | 2.2.1 | JitPack, MuntashirAkon/spake2-java | LGPL-3.0 (dùng nguyên bản, không sửa; nguồn tại repo trên) |
| sun-security-android | 1.1 | JitPack, MuntashirAkon/sun-security-android | Apache-2.0 / GPL-2.0+Classpath (OpenJDK) |
| conscrypt-android | 2.5.3 | Maven Central org.conscrypt | Apache-2.0 |
| bcprov-jdk15to18 | 1.81 | Maven Central org.bouncycastle | MIT-style Bouncy Castle licence |

SHA-256 pin: `SHA256SUMS` cạnh file này; `scripts/fetch-adb-libs.sh`
tải + kiểm hash, sai là dừng. Không commit AAR/JAR vào repo.
Khóa ADB của Aegis sinh tại máy, lưu files riêng của app, không
đi qua relay/GitHub/log.
