package com.splitcast.tv;

/** What to hear while mirroring. */
enum SoundMode {
    TV("TV only"),
    BOTH("TV and phone"),
    PHONE("phone only");

    final String label;

    SoundMode(String label) {
        this.label = label;
    }

    SoundMode next() {
        return values()[(ordinal() + 1) % values().length];
    }

    boolean playsPhone() {
        return this != TV;
    }
}
