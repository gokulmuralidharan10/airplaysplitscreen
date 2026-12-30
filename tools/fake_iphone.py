#!/usr/bin/env python3
"""Pretends to be an iPhone mirroring its screen, to test the receiver without one.

Runs the real handshake (pairing, FairPlay, encrypted H.264 over TCP) and sends
generated test patterns, changing shape halfway through like a phone being rotated.

    fake_iphone.py HOST PORT PLAYFAIR_LIB [--seconds N] [--fps N] [--adb]

PLAYFAIR_LIB is a shared library built from third_party/uxplay/lib/playfair. With
--adb the receiver is behind `adb forward`, so its video port is forwarded too.
Needs ffmpeg with libx264, and the Python "cryptography" package.
"""
import argparse
import ctypes
import hashlib
import os
import plistlib
import socket
import struct
import subprocess
import time

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey, X25519PublicKey
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes


def ctr(key, iv):
    return Cipher(algorithms.AES(key), modes.CTR(iv)).encryptor()


class Rtsp:
    def __init__(self, host, port):
        self.sock = socket.create_connection((host, port), timeout=30)
        self.file = self.sock.makefile("rb")
        self.cseq = 0

    def request(self, method, url, body=b"", content_type="application/octet-stream"):
        self.cseq += 1
        self.sock.sendall((
            f"{method} {url} RTSP/1.0\r\nCSeq: {self.cseq}\r\nUser-Agent: AirPlay/775.3.1\r\n"
            + (f"Content-Type: {content_type}\r\nContent-Length: {len(body)}\r\n" if body else "")
            + "\r\n").encode() + body)
        status = self.file.readline().decode().strip()
        headers = {}
        while (line := self.file.readline().strip()):
            key, _, value = line.decode().partition(":")
            headers[key.lower()] = value.strip()
        data = self.file.read(int(headers.get("content-length", 0)))
        assert " 200 " in status + " ", f"{method} {url}: {status}"
        return data

    def plist(self, method, url, value):
        data = self.request(method, url, plistlib.dumps(value, fmt=plistlib.FMT_BINARY),
                            "application/x-apple-binary-plist")
        return plistlib.loads(data) if data else None


def pair(rtsp):
    ours = Ed25519PrivateKey.generate()
    our_pk = ours.public_key().public_bytes_raw()
    server_pk = rtsp.request("POST", "/pair-setup", our_pk)
    ecdh = X25519PrivateKey.generate()
    our_ecdh = ecdh.public_key().public_bytes_raw()
    reply = rtsp.request("POST", "/pair-verify", b"\1\0\0\0" + our_ecdh + our_pk)
    their_ecdh, signature = reply[:32], reply[32:]
    secret = ecdh.exchange(X25519PublicKey.from_public_bytes(their_ecdh))
    cipher = ctr(hashlib.sha512(b"Pair-Verify-AES-Key" + secret).digest()[:16],
                 hashlib.sha512(b"Pair-Verify-AES-IV" + secret).digest()[:16])
    Ed25519PublicKey.from_public_bytes(server_pk).verify(cipher.update(signature), their_ecdh + our_ecdh)
    rtsp.request("POST", "/pair-verify", b"\0\0\0\0" + cipher.update(ours.sign(our_ecdh + their_ecdh)))
    return secret


def fairplay(rtsp, playfair):
    rtsp.request("POST", "/fp-setup", b"FPLY\3\1\1\0\0\0\0\4\2\0\0\xbb")
    # Any key message works: both sides run the same function over it.
    message = b"FPLY\3\1\3\0\0\0\0\x98\0" + os.urandom(151)
    rtsp.request("POST", "/fp-setup", message)
    wrapped = os.urandom(72)
    key = ctypes.create_string_buffer(16)
    playfair.playfair_decrypt(ctypes.create_string_buffer(message, 164),
                              ctypes.create_string_buffer(wrapped, 72), key)
    return wrapped, key.raw


def encode(width, height, seconds, fps):
    """Returns SPS, PPS and a list of frames, each a list of NAL units."""
    data = subprocess.run(
        ["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=s={width}x{height}:r={fps}:d={seconds}",
         "-c:v", "libx264", "-preset", "ultrafast", "-tune", "zerolatency", "-profile:v", "high",
         "-pix_fmt", "yuv420p", "-x264-params", "keyint=99999:sliced-threads=0:slices=1:aud=1",
         "-f", "h264", "-"], check=True, capture_output=True).stdout
    sps = pps = None
    frames = []
    for nal in data.replace(b"\0\0\0\1", b"\0\0\1").split(b"\0\0\1")[1:]:
        kind = nal[0] & 0x1F
        if kind == 9:
            frames.append([])
        elif kind == 7:
            sps = nal
        elif kind == 8:
            pps = nal
        elif kind in (1, 5):
            frames[-1].append(nal)
    return sps, pps, frames


class Video:
    def __init__(self, sock, key, stream_id):
        self.sock = sock
        self.cipher = ctr(hashlib.sha512(f"AirPlayStreamKey{stream_id}".encode() + key).digest()[:16],
                          hashlib.sha512(f"AirPlayStreamIV{stream_id}".encode() + key).digest()[:16])

    def _packet(self, kind, option, when, payload, size=(0, 0)):
        header = bytearray(128)
        struct.pack_into("<I4sQ", header, 0, len(payload), bytes([kind, 0]) + option, int(when * 2**32))
        for offset in (16, 40, 56):
            struct.pack_into("<ff", header, offset, *size)
        self.sock.sendall(bytes(header) + payload)

    def config(self, when, size, sps, pps):
        self._packet(1, b"\x16\x01", when, b"\1" + sps[1:4] + b"\xff\xe1" + struct.pack(">H", len(sps)) + sps
                     + b"\1" + struct.pack(">H", len(pps)) + pps, size)

    def frame(self, when, nals):
        plain = b"".join(struct.pack(">I", len(n)) + n for n in nals)
        self._packet(0, b"\0\0", when, self.cipher.update(plain))  # one key stream for all packets


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("host")
    parser.add_argument("port", type=int)
    parser.add_argument("playfair")
    parser.add_argument("--seconds", type=int, default=5, help="length of each half")
    parser.add_argument("--fps", type=int, default=30)
    parser.add_argument("--adb", action="store_true")
    parser.add_argument("--drop", action="store_true", help="vanish instead of disconnecting politely")
    args = parser.parse_args()

    clips = [((w, h), encode(w, h, args.seconds, args.fps)) for w, h in ((498, 1080), (1920, 1080))]
    rtsp = Rtsp(args.host, args.port)
    info = plistlib.loads(rtsp.request("GET", "/info"))
    print("receiver:", info["name"], info["displays"][0]["widthPixels"], "x", info["displays"][0]["heightPixels"])
    secret = pair(rtsp)
    wrapped, key = fairplay(rtsp, ctypes.CDLL(args.playfair))
    key = hashlib.sha512(key + secret).digest()[:16]
    url = "rtsp://receiver/1"
    rtsp.plist("SETUP", url, {
        "ekey": wrapped, "eiv": os.urandom(16), "deviceID": "02:00:00:00:00:01", "model": "iPhone0,0",
        "name": "Fake iPhone", "timingProtocol": "NTP", "timingPort": 9})
    rtsp.request("RECORD", url)
    rtsp.plist("SETUP", url, {"streams": [
        {"type": 96, "ct": 8, "spf": 480, "audioFormat": 0x1000000, "controlPort": 9, "usingScreen": True}]})
    stream_id = 1234567890123
    reply = rtsp.plist("SETUP", url, {"streams": [{"type": 110, "streamConnectionID": stream_id}]})
    port = reply["streams"][0]["dataPort"]
    if args.adb:
        subprocess.run(["adb", "forward", f"tcp:{port}", f"tcp:{port}"], check=True, stdout=subprocess.DEVNULL)
    print("video port", port)

    video = Video(socket.create_connection((args.host, port), timeout=30), key, stream_id)
    start = time.monotonic()
    sent = 0
    for size, (sps, pps, frames) in clips:
        for i, nals in enumerate(frames):
            when = 1000 + sent / args.fps
            if i == 0:
                video.config(when, size, sps, pps)
            video.frame(when, nals)
            sent += 1
            if sent % (2 * args.fps) == 0:
                rtsp.request("POST", "/feedback")
            time.sleep(max(0, start + sent / args.fps - time.monotonic()))
        print(f"sent {len(frames)} frames at {size[0]}x{size[1]}", flush=True)
    if not args.drop:
        rtsp.plist("TEARDOWN", url, {"streams": [{"type": 110}]})
        rtsp.plist("TEARDOWN", url, {"streams": [{"type": 96}]})
        rtsp.plist("TEARDOWN", url, {})
    print("done")


if __name__ == "__main__":
    main()
