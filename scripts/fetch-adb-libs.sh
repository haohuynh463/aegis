#!/usr/bin/env bash
# ADB nhúng thay Shizuku (Hào chốt 30/12/2026): libadb-android
# 3.1.1 (Apache-2.0 option, battle-tested trong App Manager) +
# spake2-android 2.2.1 (LGPL-3.0, SPAKE2 pairing) +
# sun-security-android 1.1 + conscrypt-android 2.5.3 (Apache-2.0,
# TLS 1.3) + bcprov 1.81 (MIT-style, chứng chỉ X509).
# Nguồn chính thức JitPack (build từ tag GitHub MuntashirAkon) /
# Maven Central; SHA-256 pin trong libs/adb/SHA256SUMS, sai hash
# là dừng build (cổng virus dependency).
set -euo pipefail
cd "$(dirname "$0")/../libs/adb"
dl() { [ -f "$1" ] || curl -fsSL -o "$1" "$2"; }
dl libadb-android-3.1.1.aar \
  "https://jitpack.io/com/github/MuntashirAkon/libadb-android/3.1.1/libadb-android-3.1.1.aar"
dl spake2-android-2.2.1.aar \
  "https://jitpack.io/com/github/MuntashirAkon/spake2-java/spake2-android/2.2.1/spake2-android-2.2.1.aar"
dl sun-security-android-1.1.aar \
  "https://jitpack.io/com/github/MuntashirAkon/sun-security-android/1.1/sun-security-android-1.1.aar"
dl conscrypt-android-2.5.3.aar \
  "https://repo1.maven.org/maven2/org/conscrypt/conscrypt-android/2.5.3/conscrypt-android-2.5.3.aar"
dl bcprov-jdk15to18-1.81.jar \
  "https://repo1.maven.org/maven2/org/bouncycastle/bcprov-jdk15to18/1.81/bcprov-jdk15to18-1.81.jar"
sha256sum -c SHA256SUMS
