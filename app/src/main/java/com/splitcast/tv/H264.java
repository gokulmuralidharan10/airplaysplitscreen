package com.splitcast.tv;

import java.util.Arrays;

/** Just enough H.264 parsing to find the decoder setup at the front of a key frame. */
final class H264 {
    private static final int SPS = 7;
    private static final int PPS = 8;

    /** The leading SPS and PPS (each with its start code), or null if the frame has none. */
    static byte[][] parameterSets(byte[] frame) {
        if (nalType(frame, 0) != SPS) return null;
        int pps = nextStartCode(frame, 4);
        if (nalType(frame, pps) != PPS) return null;
        int end = nextStartCode(frame, pps + 4);
        return new byte[][] {Arrays.copyOfRange(frame, 0, pps), Arrays.copyOfRange(frame, pps, end)};
    }

    private static int nalType(byte[] data, int start) {
        if (start + 4 >= data.length || nextStartCode(data, start) != start) return -1;
        return data[start + 4] & 0x1f;
    }

    /** Offset of the next 4-byte start code at or after {@code from}, or the array length. */
    private static int nextStartCode(byte[] data, int from) {
        for (int i = from; i + 3 < data.length; i++) {
            if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1) return i;
        }
        return data.length;
    }

    private H264() {}
}
