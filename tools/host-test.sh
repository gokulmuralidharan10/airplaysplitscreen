#!/bin/sh
# Builds the native receiver for this computer and mirrors a test pattern to it.
# Set FDK_AAC to a libfdk-aac.so to send sound as well.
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

rm -f "$out/phone.log" "$out/log" "$out/stdin" && mkfifo "$out/stdin"
java -Djava.library.path="$out/native" -cp "$out/classes" com.splitcast.tv.HostTest \
    "$out/received.h264" "$out/key.pem" <"$out/stdin" >"$out/log" 2>&1 &
java_pid=$!
exec 3>"$out/stdin"
sleep 2
port=$(sed -n 's/^ADVERTISE _airplay._tcp \([0-9]*\) .*/\1/p' "$out/log" | tail -1)
python3 tools/fake_iphone.py 127.0.0.1 "$port" "$out/libplayfair.so" --seconds 2 ${FDK_AAC:+--audio "$FDK_AAC"} | tee -a "$out/phone.log"
printf x >&3 # drop all clients, then connect again on the same port
sleep 1
python3 tools/fake_iphone.py 127.0.0.1 "$port" "$out/libplayfair.so" --seconds 2 ${FDK_AAC:+--audio "$FDK_AAC"} | tee -a "$out/phone.log"
exec 3>&-
wait $java_pid
grep -E 'SOUND|ADVERTISE|SIZE|KEYFRAME|AUDIO|STOP|PAUSED|LOST|BACKWARDS|RESULT|Exception' "$out/log"
grep -q 'RESULT frames=240 sizes=4' "$out/log"
ffmpeg -v error -xerror -i "$out/received.h264" -f null - && echo "PASS: received video decodes cleanly"
python3 - "$out" <<'END'
import re, sys
sent = [tuple(map(int, m)) for m in re.findall(r"sent sound (\d+) (-?\d+)", open(sys.argv[1] + "/phone.log").read())]
count, total = map(int, re.search(r"SOUND packets=(\d+) hash=(-?\d+)", open(sys.argv[1] + "/log").read()).groups())
assert count == sum(n for n, _ in sent) and (total - sum(h for _, h in sent)) % 2**32 == 0, (sent, count, total)
print(f"PASS: all {count} sound packets arrived intact" if count else "no sound sent")
END
