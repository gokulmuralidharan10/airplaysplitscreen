package com.splitcast.tv;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds other apps' audio sessions in the text of Android's audio service report. */
final class PlaybackDump {
    private static final int FIRST_APP_UID = 10000;
    private static final Pattern PLAYER = Pattern.compile("u/pid:(\\d+)/\\d+.*?\\bsessionId:(\\d+)");

    /** Sessions of every installed app but ours, playing or not. System sounds are left alone. */
    static Set<Integer> otherAppSessions(String dump, int ownUid) {
        Set<Integer> sessions = new LinkedHashSet<>();
        for (String line : dump.split("\n")) {
            if (!line.contains("AudioPlaybackConfiguration")) continue;
            Matcher m = PLAYER.matcher(line);
            if (!m.find()) continue;
            int uid = Integer.parseInt(m.group(1));
            int session = Integer.parseInt(m.group(2));
            if (uid % 100000 >= FIRST_APP_UID && uid != ownUid && session > 0) sessions.add(session);
        }
        return sessions;
    }

    private PlaybackDump() {}
}
