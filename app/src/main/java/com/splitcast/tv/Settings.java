package com.splitcast.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;

import java.security.SecureRandom;

/** Saved choices. */
final class Settings {
    private final SharedPreferences prefs;

    Settings(Context context) {
        prefs = context.getSharedPreferences("splitcast", Context.MODE_PRIVATE);
    }

    WindowLayout.Preset preset() {
        try {
            return WindowLayout.Preset.valueOf(prefs.getString("preset", ""));
        } catch (IllegalArgumentException e) {
            return WindowLayout.Preset.SIDE_RIGHT;
        }
    }

    /** Choosing a preset also clears any manual moving and resizing. */
    void setPreset(WindowLayout.Preset preset) {
        prefs.edit().putString("preset", preset.name())
                .remove("scale").remove("dx").remove("dy").apply();
    }

    float scale() {
        return prefs.getFloat("scale", 1f);
    }

    void setScale(double scale) {
        prefs.edit().putFloat("scale", (float) scale).apply();
    }

    float dx() {
        return prefs.getFloat("dx", 0f);
    }

    float dy() {
        return prefs.getFloat("dy", 0f);
    }

    void setOffset(double dx, double dy) {
        prefs.edit().putFloat("dx", (float) dx).putFloat("dy", (float) dy).apply();
    }

    /** The TV alone by default, so the phone doesn't talk over the show. */
    SoundMode soundMode() {
        try {
            return SoundMode.valueOf(prefs.getString("soundMode", ""));
        } catch (IllegalArgumentException e) {
            return SoundMode.TV;
        }
    }

    void setSoundMode(SoundMode mode) {
        prefs.edit().putString("soundMode", mode.name()).apply();
    }

    /**
     * Software decoding is the default: many TVs have a single protected video decoder, and
     * opening a second hardware one can stop the streaming app that is using it.
     */
    boolean softwareDecoder() {
        return prefs.getBoolean("softwareDecoder", true);
    }

    void setSoftwareDecoder(boolean on) {
        prefs.edit().putBoolean("softwareDecoder", on).apply();
    }

    boolean fullHd() {
        return prefs.getBoolean("fullHd", true);
    }

    void setFullHd(boolean on) {
        prefs.edit().putBoolean("fullHd", on).apply();
    }

    String receiverName() {
        return "SplitCast " + Build.MODEL;
    }

    /** A made-up but stable device address; apps can't read the real one. */
    byte[] hardwareAddress() {
        String saved = prefs.getString("hwAddress", null);
        if (saved != null) return Base64.decode(saved, Base64.NO_WRAP);
        byte[] address = new byte[6];
        new SecureRandom().nextBytes(address);
        address[0] = (byte) ((address[0] & 0xfc) | 0x02); // locally administered, unicast
        prefs.edit().putString("hwAddress", Base64.encodeToString(address, Base64.NO_WRAP)).apply();
        return address;
    }
}
