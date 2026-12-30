#!/bin/sh
# Builds the native receiver for this computer and mirrors a test pattern to it.
# Needs cmake, a JDK, OpenSSL headers, ffmpeg and Python's "cryptography" package.
set -eu
cd "$(dirname "$0")/.."
out=${1:-build/host-test}
mkdir -p "$out"
out=$(cd "$out" && pwd)
cpp=app/src/main/cpp
cmake -S $cpp -B "$out/native" -DCMAKE_BUILD_TYPE=RelWithDebInfo ${SANITIZE:+-DCMAKE_C_FLAGS=-fsanitize=address} >"$out/cmake.log"
cmake --build "$out/native" -j4 >>"$out/cmake.log"
cc -shared -fPIC -w -o "$out/libplayfair.so" $cpp/third_party/uxplay/lib/playfair/*.c
src=app/src/main/java/com/splitcast/tv
javac -d "$out/classes" $src/NativeServer.java $src/TxtRecord.java $src/H264.java tools/host/com/splitcast/tv/HostTest.java

rm -f "$out/log" "$out/stdin" && mkfifo "$out/stdin"
java -Djava.library.path="$out/native" -cp "$out/classes" com.splitcast.tv.HostTest \
    "$out/received.h264" "$out/key.pem" <"$out/stdin" >"$out/log" 2>&1 &
java_pid=$!
exec 3>"$out/stdin"
sleep 2
port=$(sed -n 's/^ADVERTISE _airplay._tcp \([0-9]*\) .*/\1/p' "$out/log" | tail -1)
python3 tools/fake_iphone.py 127.0.0.1 "$port" "$out/libplayfair.so" --seconds 2
printf x >&3 # drop all clients, then connect again on the same port
sleep 1
python3 tools/fake_iphone.py 127.0.0.1 "$port" "$out/libplayfair.so" --seconds 2
exec 3>&-
wait $java_pid
grep -E 'ADVERTISE|SIZE|KEYFRAME|AUDIO|STOP|PAUSED|LOST|BACKWARDS|RESULT|Exception' "$out/log"
grep -q 'RESULT frames=240 sizes=4' "$out/log"
ffmpeg -v error -xerror -i "$out/received.h264" -f null - && echo "PASS: received video decodes cleanly"
