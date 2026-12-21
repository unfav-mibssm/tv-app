package com.mibsam.tvplayer;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Small M3U reader for the iptv-org playlists. No Android code in here. */
final class M3u {
    static final class Channel {
        String name = "", url = "", group = "", userAgent = "", referrer = "";
        // Filled when the three playlists are joined, each like ";News;Kids;"
        String country = "", language = "", genre = "";
    }

    static List<Channel> parse(BufferedReader in) throws IOException {
        List<Channel> out = new ArrayList<>();
        Channel c = null;
        String line;
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.startsWith("#EXTINF")) {
                c = new Channel();
                int comma = nameComma(line);
                c.name = comma >= 0 ? line.substring(comma + 1).trim() : "";
                String head = comma >= 0 ? line.substring(0, comma) : line;
                c.group = attr(head, "group-title");
                c.userAgent = attr(head, "http-user-agent");
                c.referrer = attr(head, "http-referrer");
            } else if (c != null && line.startsWith("#EXTVLCOPT:http-user-agent=")) {
                c.userAgent = line.substring(line.indexOf('=') + 1);
            } else if (c != null && line.startsWith("#EXTVLCOPT:http-referrer=")) {
                c.referrer = line.substring(line.indexOf('=') + 1);
            } else if (c != null && !line.isEmpty() && !line.startsWith("#")) {
                c.url = line;
                if (c.name.isEmpty()) c.name = "Channel";
                out.add(c);
                c = null;
            }
        }
        return out;
    }

    // The channel name starts after the first comma that is not inside quotes
    private static int nameComma(String s) {
        boolean quoted = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ',' && !quoted) return i;
        }
        return s.lastIndexOf(',');
    }

    private static String attr(String s, String key) {
        int a = s.indexOf(key + "=\"");
        if (a < 0) return "";
        a += key.length() + 2;
        int b = s.indexOf('"', a);
        return b < 0 ? "" : s.substring(a, b).trim();
    }
}
