#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../libs/shizuku"
for a in api provider aidl shared; do
  f="$a-13.1.5.aar"
  [ -f "$f" ] || curl -fsSL -o "$f" "https://repo1.maven.org/maven2/dev/rikka/shizuku/$a/13.1.5/$f"
done
sha256sum -c SHA256SUMS
