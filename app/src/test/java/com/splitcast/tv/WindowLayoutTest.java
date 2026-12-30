package com.splitcast.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.splitcast.tv.WindowLayout.Preset;

import org.junit.Test;

public class WindowLayoutTest {
    private static WindowLayout tv(Preset preset, int w, int h, double scale, double dx, double dy) {
        return WindowLayout.compute(preset, 1920, 1080, w, h, scale, dx, dy);
    }

    @Test public void portraitPhoneIsAFullHeightPanelAgainstTheEdge() {
        WindowLayout l = tv(Preset.SIDE_RIGHT, 498, 1080, 1, 0, 0);
        assertEquals(1080, l.height);
        assertEquals(498, l.width);
        assertEquals(1920 - 498, l.x);
        assertEquals(0, l.y);
        assertEquals(0, tv(Preset.SIDE_LEFT, 498, 1080, 1, 0, 0).x);
    }

    @Test public void landscapePhoneTakesHalfTheWidthCentred() {
        WindowLayout l = tv(Preset.SIDE_RIGHT, 1920, 1080, 1, 0, 0);
        assertEquals(960, l.width);
        assertEquals(540, l.height);
        assertEquals(270, l.y);
    }

    @Test public void halfScreenCoversExactlyHalfAndKeepsPictureShape() {
        WindowLayout l = tv(Preset.HALF_LEFT, 498, 1080, 2, 0.5, 0.5);
        assertEquals(0, l.x);
        assertEquals(960, l.width);
        assertEquals(1080, l.height);
        assertEquals(498, l.videoWidth);
        assertEquals(960, tv(Preset.HALF_RIGHT, 498, 1080, 1, 0, 0).x);
    }

    @Test public void windowNeverLeavesTheScreen() {
        int[][] sources = {{498, 1080}, {1080, 498}, {1920, 1080}, {810, 1080}, {0, 0}};
        for (Preset p : Preset.values()) {
            for (int[] s : sources) {
                for (double scale : new double[] {WindowLayout.MIN_SCALE, 1, WindowLayout.MAX_SCALE}) {
                    for (double d : new double[] {-1, 0, 1}) {
                        WindowLayout l = tv(p, s[0], s[1], scale, d, d);
                        assertTrue(p + " " + scale, l.x >= 0 && l.y >= 0
                                && l.x + l.width <= 1920 && l.y + l.height <= 1080);
                        assertTrue(l.videoWidth <= l.width && l.videoHeight <= l.height);
                    }
                }
            }
        }
    }
}
