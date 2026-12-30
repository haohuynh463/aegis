#!/usr/bin/env bash
# Build APK debug bằng pipeline thủ công: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Dùng JDK 17 + Android SDK đã có trong ~/workspace/tools/android (không cần Gradle).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
# Local: ~/workspace/tools/android (jdk17 + sdk). Actions: setup-java
# đặt JAVA_HOME, ANDROID_HOME trỏ SDK runner. Một đường canonical.
TOOLS="${ANDROID_TOOLS:-$HOME/workspace/tools/android}"
if [ -x "$TOOLS/jdk17/bin/javac" ]; then
  export JAVA_HOME="$TOOLS/jdk17"
elif [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  echo "Không thấy JDK 17 (JAVA_HOME=$JAVA_HOME)" >&2; exit 127
fi
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$TOOLS/sdk}}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
SRC="$ROOT/app/src/main"
OUT="$ROOT/dist"
WORK="$ROOT/build-work"
APK="$OUT/phone-control-debug.apk"

# Progress canonical (aegis_progress.py): mỗi bước build tự phát
# agent=Code-Main + bước/% kiểm chứng lên icon/bubble, không nhớ gửi tay.
# Lỗi progress chỉ log, không chặn build. AEGIS_PROGRESS=0 tắt phát
# khi Hào/Lead cấm chạm máy trong đợt (vd chờ UI->Debug đạt).
BUILD_STEP=0
progress() { # step completed title
  BUILD_STEP="$1"
  python3 "$ROOT/aegis_progress.py" emit --agent Code-Main --state processing \
    --title "$3" --detail "Build APK 0.9.118 (versionCode 142): $3" \
    --done-detail "Build đang chạy" \
    --next-detail "Bước build tiếp theo hoặc UI/Debug kiểm" \
    --step 0 --total 0 --completed 0 >/dev/null \
    || echo "[build] progress FAIL step $1 (không chặn build)" >&2
}
progress_fail() {
  code=$?
  python3 "$ROOT/aegis_progress.py" emit --agent Code-Main --state stuck \
    --title "Build APK bị kẹt" --detail "Bước $BUILD_STEP/6 thoát mã $code" \
    --next-detail "Đọc log build, sửa lỗi rồi build lại" \
    --step 0 --total 0 --completed 0 \
    --error "build.sh bước $BUILD_STEP thoát mã $code" >/dev/null \
    || echo "[build] progress FAIL stuck (không chặn)" >&2
  exit "$code"
}
trap progress_fail ERR

rm -rf "$WORK"
mkdir -p "$WORK/res-compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$OUT"

progress 1 0 "Build: biên dịch tài nguyên"
echo "[1/6] aapt2 compile resources"
"$BT/aapt2" compile --dir "$SRC/res" -o "$WORK/res-compiled/res.zip"

progress 2 1 "Build: liên kết manifest/tài nguyên"
echo "[2/6] aapt2 link (manifest + resources -> APK khung + R.java)"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$SRC/AndroidManifest.xml" \
  --java "$WORK/gen" \
  --min-sdk-version 30 \
  --target-sdk-version 34 \
  --version-code 142 \
  --version-name "0.9.118" \
  -o "$WORK/unsigned.apk" \
  "$WORK/res-compiled/res.zip"

progress 3 2 "Build: biên dịch Java"
echo "[3/6] javac (ADB nhúng libadb-android 3.1.1, xem libs/adb/LICENSES.md)"
# Dependency pin SHA-256: thiếu/sai thì fetch từ nguồn chính thức.
bash "$ROOT/scripts/fetch-adb-libs.sh"
mkdir -p "$WORK/libs"
for aar in "$ROOT"/libs/adb/*.aar; do
  name="$(basename "$aar" .aar)"
  mkdir -p "$WORK/libs/$name"
  unzip -oq "$aar" classes.jar -d "$WORK/libs/$name"
  unzip -oq "$aar" 'jni/*' -d "$WORK/libs/$name" 2>/dev/null || true
done
cp "$ROOT"/libs/adb/*.jar "$WORK/libs/"
# D8 (build-tools 34) NPE trên MethodParameters name_index=0 của
# enum libadb/spake2: gỡ thuộc tính hỏng khỏi bản copy build-work
# (jar gốc libs/adb đã pin SHA-256 không đụng). Xem script.
# shellcheck disable=SC2046
python3 "$ROOT/scripts/strip_null_method_parameters.py" \
  $(find "$WORK/libs" -name '*.jar' | sort)
ADB_JARS="$(find "$WORK/libs" -name '*.jar' | sort | paste -sd: -)"
find "$SRC/java" "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
# sherpa-onnx Java API (nếu đã chuẩn bị)
if [ -d "$ROOT/local-ai/components/java-api" ]; then
  find "$ROOT/local-ai/components/java-api" -name '*.java' >> "$WORK/sources.txt"
fi
"$JAVA_HOME/bin/javac" --release 11 -encoding UTF-8 \
  -classpath "$ANDROID_JAR:$ADB_JARS" \
  -d "$WORK/classes" \
  @"$WORK/sources.txt"

progress 4 3 "Build: tạo classes.dex"
echo "[4/6] d8 -> classes.dex"
# shellcheck disable=SC2046
"$BT/d8" --min-api 30 --lib "$ANDROID_JAR" --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') $(find "$WORK/libs" -name '*.jar' | sort)

progress 5 4 "Build: đóng gói + zipalign"
echo "[5/6] đóng gói + zipalign"
cp "$WORK/unsigned.apk" "$WORK/packaged.apk"
# classes*.dex: min-api 30 native multidex; hiện 1 dex nhưng
# thêm dependency vượt 64K method refs thì không được rơi dex phụ.
(cd "$WORK/dex" && zip -q "$WORK/packaged.apk" classes*.dex)
# Native ADB (conscrypt/spake2) arm64 + x86_64 luôn đóng gói:
# máy thật arm64, emulator x86_64 đều chạy được ghép/nối ADB.
mkdir -p "$WORK/native/lib/arm64-v8a" "$WORK/native/lib/x86_64"
for abi in arm64-v8a x86_64; do
  find "$WORK/libs" -path "*/jni/$abi/*.so" \
    -exec cp {} "$WORK/native/lib/$abi/" \;
done
# Native arm64 llama + sherpa-onnx (AEGIS_NO_NATIVE=1 bỏ phần này
# cho emulator, native ADB ở trên vẫn giữ).
if [ -d "$SRC/jniLibs/arm64-v8a" ] && [ "${AEGIS_NO_NATIVE:-0}" != "1" ]; then
  cp "$SRC"/jniLibs/arm64-v8a/*.so "$WORK/native/lib/arm64-v8a/" 2>/dev/null || true
fi
(cd "$WORK/native" && zip -q -r "$WORK/packaged.apk" lib)
ls -lh "$WORK/native/lib/arm64-v8a/" "$WORK/native/lib/x86_64/"
"$BT/zipalign" -f -p 4 "$WORK/packaged.apk" "$WORK/aligned.apk"

progress 6 5 "Build: ký + kiểm chứng APK"
echo "[6/6] ký debug + verify"
KEYSTORE="$ROOT/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Phone Control Debug,O=Hao,C=VN" >/dev/null
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$APK" "$WORK/aligned.apk"
"$BT/apksigner" verify --verbose "$APK"

trap - ERR
# Xong build chưa phải xong toàn luồng: processing 6/6, không done
# giữa luồng (UI/Debug/cài còn phía sau tự phát bước của mình).
progress 6 6 "Build xong APK, chờ UI/Debug"
# Agent hệ thống xong việc build: OFFLINE trong Danh sách AI
# (presence lane, không đổi pha chính chờ UI/Debug). Lỗi build
# đã emit stuck qua trap progress_fail.
python3 "$ROOT/aegis_progress.py" presence --agent Code-Main \
  --presence offline --title "Code-Main xong build APK 0.9.118" \
  --detail "Chờ UI/Debug kiểm" --step 0 --total 0 --completed 0 \
  >/dev/null || true
echo
echo "APK: $APK"
ls -l "$APK"
sha256sum "$APK"
