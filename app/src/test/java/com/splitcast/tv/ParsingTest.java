package com.splitcast.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Map;

public class ParsingTest {
    @Test public void splitsParameterSetsFromKeyFrame() {
        byte[] frame = {0, 0, 0, 1, 0x67, 9, 9, 0, 0, 0, 1, 0x68, 7, 0, 0, 0, 1, 0x65, 1, 2};
        byte[][] sets = H264.parameterSets(frame);
        assertArrayEquals(new byte[] {0, 0, 0, 1, 0x67, 9, 9}, sets[0]);
        assertArrayEquals(new byte[] {0, 0, 0, 1, 0x68, 7}, sets[1]);
    }

    @Test public void ordinaryOrBrokenFramesHaveNoParameterSets() {
        assertNull(H264.parameterSets(new byte[] {0, 0, 0, 1, 0x41, 1, 2, 3}));
        assertNull(H264.parameterSets(new byte[] {0, 0, 0, 1, 0x67, 1, 2, 3}));
        assertNull(H264.parameterSets(new byte[] {0, 0}));
        assertNull(H264.parameterSets(new byte[0]));
    }

    @Test public void parsesTxtRecord() {
        byte[] txt = "\u0005pw=no\u0006a=b=cd\u0009trunc=1".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Map<String, String> m = TxtRecord.parse(txt);
        assertEquals("no", m.get("pw"));
        assertEquals("b=cd", m.get("a"));
        assertEquals("1", m.get("trunc"));
    }
}
