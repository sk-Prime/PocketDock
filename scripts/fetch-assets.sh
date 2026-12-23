#!/usr/bin/env sh
set -eu

M=app/src/main
X=https://cdn.jsdelivr.net/npm
P=https://github.com/EMERLADD/proot-distro-nolib/releases/download/v1.3.0

mkdir -p "$M/jniLibs/arm64-v8a" "$M/assets/term"

curl -fL -o "$M/jniLibs/arm64-v8a/libpdn.so" "$P/libpdn.so"
curl -fL -o "$M/jniLibs/arm64-v8a/libproot-loader.so" "$P/libproot-loader.so"
curl -fL -o /tmp/pocketdock-SHA256SUMS "$P/SHA256SUMS"
grep 'libpdn.so' /tmp/pocketdock-SHA256SUMS | awk '{print $1"  libpdn.so"}' > /tmp/pocketdock-check.txt
grep 'libproot-loader.so' /tmp/pocketdock-SHA256SUMS | awk '{print $1"  libproot-loader.so"}' >> /tmp/pocketdock-check.txt
(cd "$M/jniLibs/arm64-v8a" && sha256sum -c /tmp/pocketdock-check.txt)

curl -fL -o "$M/assets/term/xterm.js" "$X/xterm@5.3.0/lib/xterm.js"
curl -fL -o "$M/assets/term/xterm.css" "$X/xterm@5.3.0/css/xterm.css"
curl -fL -o "$M/assets/term/fit.js" "$X/xterm-addon-fit@0.8.0/lib/xterm-addon-fit.js"

echo "Assets fetched."
