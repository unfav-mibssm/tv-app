package com.mibsam.tvplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;

public class IptvActivity extends Activity {
    private static final String BASE = "https://iptv-org.github.io/iptv/";
    private static final String[] FILES = {"index.country.m3u", "index.language.m3u", "index.category.m3u"};
    private static final String[] FILTERS = {"Country", "Language", "Genre"};
    private static final long CACHE_MS = 24L * 60 * 60 * 1000;
    private static final int PAGE = 20;

    // The player reads these to switch channels with CH+ / CH-
    static List<M3u.Channel> playing = new ArrayList<>();
    static int playingIndex = 0;

    // Kept while the app is open, so coming back from a channel is instant
    private static List<M3u.Channel> all;
    private static long allTime;
    private static String query = "";
    private static boolean favOnly = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Collator collator = Collator.getInstance(Locale.ENGLISH);
    private SharedPreferences prefs;

    private final String[] chosen = {"", "", ""}; // "" means All
    private final TextView[] buttons = new TextView[6]; // country, language, genre, favourites, search, clear
    private TextView status;
    private ListView channelList;
    private ArrayAdapter<M3u.Channel> channelAdapter;

    private boolean loading = false;
    private boolean restore = true;
    private final List<M3u.Channel> shown = new ArrayList<>();
    private final List<M3u.Channel> favourites = new ArrayList<>();
    private final Set<String> favUrls = new HashSet<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        collator.setStrength(Collator.PRIMARY);
        prefs = getSharedPreferences("tvcast", MODE_PRIVATE);
        for (int i = 0; i < 3; i++) chosen[i] = prefs.getString("iptv_filter" + i, "");
        loadFavourites();
        buildUi();
        buttons[0].requestFocus();
        if (all != null && System.currentTimeMillis() - allTime < CACHE_MS) refresh();
        else loadAll();
    }

    // ===================== UI =====================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private StateListDrawable focusBg() {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(0xFF8A4A00));
        d.addState(new int[]{}, new ColorDrawable(0xFF1B1B1B));
        return d;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0E0E);
        root.setPadding(dp(24), dp(16), dp(24), dp(16));

        LinearLayout top = new LinearLayout(this);
        for (int i = 0; i < buttons.length; i++) {
            final int index = i;
            TextView t = new TextView(this);
            t.setTextSize(15);
            t.setTextColor(Color.WHITE);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(8), dp(10), dp(8), dp(10));
            t.setFocusable(true);
            t.setClickable(true);
            t.setBackground(focusBg());
            t.setOnClickListener(v -> press(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, i < 3 || i == 4 ? 1.3f : 0.8f);
            lp.setMargins(0, 0, dp(6), 0);
            top.addView(t, lp);
            buttons[i] = t;
        }
        root.addView(top);

        status = new TextView(this);
        status.setTextColor(0xFFB0B0B0);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        channelList = new ListView(this);
        channelList.setSelector(new ColorDrawable(0x66FF8800));
        channelList.setDrawSelectorOnTop(true);
        channelAdapter = new ArrayAdapter<M3u.Channel>(this, android.R.layout.simple_list_item_1, shown) {
            @Override
            public View getView(int pos, View old, ViewGroup parent) {
                TextView t = row(old);
                M3u.Channel c = getItem(pos);
                t.setText((favUrls.contains(c.url) ? "\u2605  " : "") + c.name);
                return t;
            }
        };
        channelList.setAdapter(channelAdapter);
        channelList.setOnItemClickListener((p, v, pos, id) -> play(pos));
        channelList.setOnItemLongClickListener((p, v, pos, id) -> {
            toggleFavourite(shown.get(pos));
            return true;
        });
        root.addView(channelList, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        updateButtons();
    }

    private TextView row(View old) {
        TextView t = (TextView) old;
        if (t == null) {
            t = new TextView(this);
            t.setTextColor(Color.WHITE);
            t.setTextSize(17);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
        }
        return t;
    }

    private void updateButtons() {
        for (int i = 0; i < 3; i++) buttons[i].setText(FILTERS[i] + ": " + (chosen[i].isEmpty() ? "All" : chosen[i]));
        buttons[3].setText(favOnly ? "\u2605 Only" : "\u2605 Off");
        buttons[4].setText(query.isEmpty() ? "Search" : "Search: " + query);
        buttons[5].setText("Clear");
    }

    // ===================== Remote keys =====================

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (channelList.hasFocus() && !shown.isEmpty()) {
            boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT;
            boolean fav = code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MENU;
            boolean down = code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN
                    || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
            boolean up = code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_PAGE_UP
                    || code == KeyEvent.KEYCODE_MEDIA_REWIND;
            if (left || fav || up || down) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    int at = Math.max(0, channelList.getSelectedItemPosition());
                    if (left) buttons[0].requestFocus();
                    else if (fav) {
                        if (e.getRepeatCount() == 0) toggleFavourite(shown.get(Math.min(at, shown.size() - 1)));
                    } else {
                        channelList.setSelection(Math.max(0, Math.min(shown.size() - 1, at + (down ? PAGE : -PAGE))));
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    // BACK from the list jumps to the filters; BACK again leaves Live TV
    @Override
    public void onBackPressed() {
        if (channelList.hasFocus()) buttons[0].requestFocus();
        else super.onBackPressed();
    }

    // ===================== Filters and search =====================

    private void press(int index) {
        if (all == null) {
            if (!loading) loadAll(); // retry after an error
            return;
        }
        if (index < 3) pickFilter(index);
        else if (index == 3) {
            favOnly = !favOnly;
            refresh();
        } else if (index == 4) askSearch();
        else {
            for (int i = 0; i < 3; i++) setFilter(i, "");
            query = "";
            favOnly = false;
            refresh();
        }
    }

    private void setFilter(int i, String value) {
        chosen[i] = value;
        prefs.edit().putString("iptv_filter" + i, value).apply();
    }

    private static String field(M3u.Channel c, int i) {
        return i == 0 ? c.country : i == 1 ? c.language : c.genre;
    }

    // skip = the filter whose list we are building (-1 = apply all of them)
    private boolean matches(M3u.Channel c, String q, int skip) {
        for (int i = 0; i < 3; i++)
            if (i != skip && !chosen[i].isEmpty() && !field(c, i).contains(";" + chosen[i] + ";")) return false;
        if (favOnly && !favUrls.contains(c.url)) return false;
        return q.isEmpty() || c.name.toLowerCase(Locale.ENGLISH).contains(q);
    }

    // Only offers choices that still have channels with the other filters
    private void pickFilter(final int which) {
        String q = query.toLowerCase(Locale.ENGLISH);
        Map<String, Integer> counts = new HashMap<>();
        for (M3u.Channel c : all) {
            if (!matches(c, q, which)) continue;
            for (String v : field(c, which).split(";")) {
                if (v.isEmpty()) continue;
                Integer n = counts.get(v);
                counts.put(v, n == null ? 1 : n + 1);
            }
        }
        final List<String> values = new ArrayList<>(counts.keySet());
        Collections.sort(values, (a, b) -> {
            boolean ua = a.equals("Undefined"), ub = b.equals("Undefined");
            if (ua != ub) return ua ? 1 : -1;
            return collator.compare(a, b);
        });
        String[] labels = new String[values.size() + 1];
        labels[0] = "All";
        for (int i = 0; i < values.size(); i++) labels[i + 1] = values.get(i) + "  (" + counts.get(values.get(i)) + ")";
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle(FILTERS[which])
                .setSingleChoiceItems(labels, values.indexOf(chosen[which]) + 1, (d, i) -> {
                    setFilter(which, i == 0 ? "" : values.get(i - 1));
                    d.dismiss();
                    refresh();
                })
                .show();
    }

    private void askSearch() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(query);
        input.setSelection(query.length());
        input.setTextColor(Color.BLACK);
        input.setBackgroundColor(Color.WHITE);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        final AlertDialog dialog = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_DARK)
                .setTitle("Search channels")
                .setView(input)
                .setPositiveButton("Search", (d, i) -> search(input))
                .setNegativeButton("Cancel", null)
                .create();
        input.setOnEditorActionListener((v, action, event) -> {
            search(input);
            dialog.dismiss();
            return true;
        });
        // Keep the box near the top so the on-screen keyboard does not cover it
        dialog.getWindow().setGravity(Gravity.TOP);
        dialog.show();
    }

    private void search(EditText input) {
        query = input.getText().toString().trim();
        refresh();
    }

    private void refresh() {
        updateButtons();
        if (all == null) return;
        String q = query.toLowerCase(Locale.ENGLISH);
        shown.clear();
        for (M3u.Channel c : all) if (matches(c, q, -1)) shown.add(c); // "all" is already A to Z
        channelAdapter.notifyDataSetChanged();
        channelList.setSelection(0);
        status.setText(shown.size() + " channels     OK play    RIGHT favourite    LEFT/BACK filters    CH+/- jump");
        restorePosition();
    }

    // After watching, come back to the same channel in the list
    private void restorePosition() {
        if (!restore) return;
        restore = false;
        if (playingIndex >= playing.size()) return;
        String url = playing.get(playingIndex).url;
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).url.equals(url)) {
                final int at = i;
                channelList.post(() -> {
                    channelList.requestFocus();
                    channelList.setSelection(at);
                });
                return;
            }
        }
    }

    private void play(int pos) {
        playing = new ArrayList<>(shown);
        playingIndex = pos;
        setResult(RESULT_OK, new Intent());
        finish();
    }

    // ===================== Download and join the three lists =====================

    private void loadAll() {
        loading = true;
        status.setText("Loading channels (first time can take a few minutes)...");
        new Thread(() -> {
            try {
                Map<String, M3u.Channel> map = new LinkedHashMap<>();
                for (int i = 0; i < FILES.length; i++) {
                    final int step = i + 1;
                    handler.post(() -> status.setText("Loading channel list " + step + " of 3..."));
                    addList(map, i);
                }
                final List<M3u.Channel> result = new ArrayList<>(map.values());
                for (M3u.Channel c : result) {
                    if (c.country.isEmpty()) c.country = ";Undefined;";
                    if (c.language.isEmpty()) c.language = ";Undefined;";
                    if (c.genre.isEmpty()) c.genre = ";Undefined;";
                }
                Collections.sort(result, (a, b) -> collator.compare(a.name, b.name));
                handler.post(() -> {
                    all = result;
                    allTime = System.currentTimeMillis();
                    loading = false;
                    refresh();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    loading = false;
                    status.setText("Could not load channels. Press OK on a filter to retry. " + e);
                });
            }
        }).start();
    }

    private void addList(Map<String, M3u.Channel> map, int kind) throws Exception {
        String name = FILES[kind];
        File file = new File(getCacheDir(), name);
        if (!file.exists() || System.currentTimeMillis() - file.lastModified() > CACHE_MS) {
            try {
                download(BASE + name, file);
            } catch (Exception first) {
                try {
                    downloadIpv4(BASE + name, file); // some networks have broken IPv6
                } catch (Exception e) {
                    if (!file.exists()) throw e; // otherwise use the old copy
                }
            }
        }
        List<M3u.Channel> list;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            list = M3u.parse(in);
        }
        if (list.isEmpty()) {
            file.delete();
            throw new Exception("empty playlist");
        }
        for (M3u.Channel found : list) {
            M3u.Channel c = map.get(found.url);
            if (c == null) map.put(found.url, c = found);
            String tags = field(c, kind);
            for (String g : (found.group.isEmpty() ? "Undefined" : found.group).split(";")) {
                if (tags.isEmpty()) tags = ";";
                if (!tags.contains(";" + g + ";")) tags += g + ";";
            }
            tags = tags.intern(); // many channels share the same text
            if (kind == 0) c.country = tags;
            else if (kind == 1) c.language = tags;
            else c.genre = tags;
        }
    }

    private void download(String address, File target) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        if (conn instanceof javax.net.ssl.HttpsURLConnection) {
            ((javax.net.ssl.HttpsURLConnection) conn).setSSLSocketFactory(OldTvTls.create());
        }
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        File part = File.createTempFile("m3u", ".part", getCacheDir());
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            part.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
        if (!part.renameTo(target)) throw new Exception("cannot save playlist");
    }

    // Same download, but connecting only to the server's IPv4 addresses
    private void downloadIpv4(String address, File target) throws Exception {
        URL url = new URL(address);
        String host = url.getHost();
        Socket plain = null;
        Exception last = new Exception("no IPv4 address for " + host);
        for (InetAddress ip : InetAddress.getAllByName(host)) {
            if (!(ip instanceof Inet4Address)) continue;
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(ip, 443), 15000);
                plain = s;
                break;
            } catch (Exception e) {
                last = e;
                s.close();
            }
        }
        if (plain == null) throw last;
        plain.setSoTimeout(30000);

        File part = File.createTempFile("m3u", ".part", getCacheDir());
        try (SSLSocket tls = (SSLSocket) OldTvTls.create().createSocket(plain, host, 443, true)) {
            tls.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.getSession()))
                throw new Exception("wrong certificate");
            tls.getOutputStream().write(("GET " + url.getFile() + " HTTP/1.0\r\nHost: " + host
                    + "\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
            InputStream in = new BufferedInputStream(tls.getInputStream());
            String status = headerLine(in), line;
            if (!status.contains(" 200")) throw new Exception(status);
            long expected = -1, got = 0;
            while (!(line = headerLine(in)).isEmpty()) {
                if (line.toLowerCase(Locale.US).startsWith("content-length:"))
                    expected = Long.parseLong(line.substring(15).trim());
            }
            try (OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    got += n;
                }
            }
            if (expected >= 0 && got != expected) throw new Exception("download incomplete");
            if (!part.renameTo(target)) throw new Exception("cannot save playlist");
        } finally {
            part.delete(); // does nothing after a successful rename
            plain.close();
        }
    }

    private static String headerLine(InputStream in) throws Exception {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\n') if (c != '\r') b.append((char) c);
        return b.toString();
    }

    // ===================== Favourites =====================

    private void loadFavourites() {
        try {
            JSONArray a = new JSONArray(prefs.getString("iptv_fav", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                M3u.Channel c = new M3u.Channel();
                c.name = o.optString("n");
                c.url = o.optString("u");
                c.userAgent = o.optString("a");
                c.referrer = o.optString("r");
                favourites.add(c);
                favUrls.add(c.url);
            }
        } catch (Exception ignored) {
        }
    }

    private void toggleFavourite(M3u.Channel c) {
        boolean removed = favUrls.remove(c.url);
        if (removed) {
            for (int i = favourites.size() - 1; i >= 0; i--)
                if (favourites.get(i).url.equals(c.url)) favourites.remove(i);
        } else {
            favUrls.add(c.url);
            favourites.add(c);
        }
        JSONArray a = new JSONArray();
        try {
            for (M3u.Channel f : favourites)
                a.put(new JSONObject().put("n", f.name).put("u", f.url).put("a", f.userAgent).put("r", f.referrer));
        } catch (Exception ignored) {
        }
        prefs.edit().putString("iptv_fav", a.toString()).apply();
        Toast.makeText(this, removed ? "Removed from favourites" : "Added to favourites", Toast.LENGTH_SHORT).show();
        int at = channelList.getSelectedItemPosition();
        if (favOnly) {
            refresh();
            channelList.setSelection(Math.max(0, Math.min(at, shown.size() - 1)));
        } else channelAdapter.notifyDataSetChanged();
    }
}
