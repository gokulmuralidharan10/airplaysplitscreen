package com.splitcast.tv;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Decodes a DNS-SD TXT record: length-prefixed "key=value" strings. */
final class TxtRecord {
    static Map<String, String> parse(byte[] txt) {
        Map<String, String> result = new LinkedHashMap<>();
        int pos = 0;
        while (pos < txt.length) {
            int len = Math.min(txt[pos++] & 0xff, txt.length - pos);
            String item = new String(txt, pos, len, StandardCharsets.UTF_8);
            int eq = item.indexOf('=');
            if (eq > 0) result.put(item.substring(0, eq), item.substring(eq + 1));
            pos += len;
        }
        return result;
    }

    private TxtRecord() {}
}
