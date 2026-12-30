#!/bin/sh
# Rebuilds the OpenSSL crypto library in third_party/openssl.
# Usage: ANDROID_NDK_ROOT=... tools/build-openssl.sh /path/to/openssl-3.5.5
set -eu
src=$(cd "$1" && pwd)
dest=$(cd "$(dirname "$0")/../app/src/main/cpp/third_party/openssl" && pwd)
host=$(uname -s | tr 'A-Z' 'a-z')-x86_64
PATH=$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$host/bin:$PATH
for pair in arm64-v8a:android-arm64 armeabi-v7a:android-arm; do
    abi=${pair%%:*}
    work=$(mktemp -d)
    cd "$work"
    perl "$src/Configure" "${pair##*:}" -D__ANDROID_API__=28 no-shared no-tests no-apps no-docs \
        no-engine no-dso no-module no-legacy no-quic no-ml-kem no-ml-dsa no-slh-dsa
    make build_generated
    make -j4 libcrypto.a
    llvm-strip --strip-debug libcrypto.a
    mkdir -p "$dest/lib/$abi" "$dest/include/$abi/openssl"
    cp libcrypto.a "$dest/lib/$abi/"
    cp "$src"/include/openssl/*.h include/openssl/*.h "$dest/include/$abi/openssl/"
done
