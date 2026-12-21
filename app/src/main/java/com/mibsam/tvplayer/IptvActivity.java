package com.mibsam.tvplayer;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;

public class IptvActivity extends Activity {
    private static final String BASE = "https://iptv-org.github.io/iptv/";
    private static final String[] TABS = {"Country", "Language", "Genre", "Favourites"};
    private static final String[] FILES = {"index.country.m3u", "index.language.m3u", "index.category.m3u"};
    private static final int FAV = 3;
    private static final long CACHE_MS = 24L * 60 * 60 * 1000;
    private static final int C_ACCENT = 0xFFFF8800;

    // The player reads these to switch channels with CH+ / CH-
    static List<M3u.Channel> playing = new ArrayList<>();
    static int playingIndex = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Collator collator = Collator.getInstance(Locale.ENGLISH);
    private SharedPreferences prefs;

    private final TextView[] tabViews = new TextView[TABS.length];
    private EditText search;
    private TextView status;
    private ListView groupList, channelList;
    private ArrayAdapter<String> groupAdapter;
    private ArrayAdapter<M3u.Channel> channelAdapter;

    private int tab = 0;
    private boolean restore = true;
    private int loadId = 0; // ignores results of an older download
    private final List<String> groupNames = new ArrayList<>();
    private Map<String, List<M3u.Channel>> groups = new HashMap<>();
    private final List<M3u.Channel> shown = new ArrayList<>();
    private final List<M3u.Channel> favourites = new ArrayList<>();
    private final Set<String> favUrls = new HashSet<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        collator.setStrength(Collator.PRIMARY);
        prefs = getSharedPreferences("tvcast", MODE_PRIVATE);
        loadFavourites();
        buildUi();
        openTab(prefs.getInt("iptv_tab", 0));
        tabViews[tab].requestFocus();
    }

    // ===================== UI =====================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private StateListDrawable focusBg() {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(0xFF5A3A10));
        d.addState(new int[]{}, new ColorDrawable(0xFF1B1B1B));
        return d;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0E0E);
        root.setPadding(dp(24), dp(16), dp(24), dp(16));

        LinearLayout top = new LinearLayout(this);
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            TextView t = new TextView(this);
            t.setText(TABS[i]);
            t.setTextSize(17);
            t.setTextColor(Color.WHITE);
            t.setPadding(dp(16), dp(10), dp(16), dp(10));
            t.setFocusable(true);
            t.setClickable(true);
            t.setBackground(focusBg());
            t.setOnClickListener(v -> openTab(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(8), 0);
            top.addView(t, lp);
            tabViews[i] = t;
        }
        search = new EditText(this);
        search.setHint("Search channels");
        search.setSingleLine(true);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xFF808080);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                showChannels();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        top.addView(search, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(top);

        status = new TextView(this);
        status.setTextColor(0xFFB0B0B0);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        LinearLayout lists = new LinearLayout(this);
        groupList = new ListView(this);
        groupList.setSelector(new ColorDrawable(0x66FF8800));
        groupList.setDrawSelectorOnTop(true);
        groupAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, groupNames) {
            @Override
            public View getView(int pos, View old, ViewGroup parent) {
                TextView t = row(old);
                String g = getItem(pos);
                t.setText(g + "  (" + groups.get(g).size() + ")");
                return t;
            }
        };
        groupList.setAdapter(groupAdapter);
        groupList.setOnItemClickListener((p, v, pos, id) -> {
            prefs.edit().putString("iptv_group" + tab, groupNames.get(pos)).apply();
            search.setText("");
            showChannels();
            channelList.requestFocus();
            channelList.setSelection(0);
        });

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

        lists.addView(groupList, new LinearLayout.LayoutParams(0, -1, 0.35f));
        lists.addView(channelList, new LinearLayout.LayoutParams(0, -1, 0.65f));
        root.addView(lists, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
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

    // ===================== Tabs and lists =====================

    private void openTab(int index) {
        tab = index;
        prefs.edit().putInt("iptv_tab", tab).apply();
        for (int i = 0; i < tabViews.length; i++) tabViews[i].setTextColor(i == tab ? C_ACCENT : Color.WHITE);
        groups = new HashMap<>();
        groupNames.clear();
        groupAdapter.notifyDataSetChanged();
        groupList.setVisibility(tab == FAV ? View.GONE : View.VISIBLE);
        search.setText("");
        loadId++;
        if (tab == FAV) {
            showChannels();
            return;
        }
        shown.clear();
        channelAdapter.notifyDataSetChanged();
        status.setText("Loading channels...");
        final int myLoad = loadId;
        final String name = FILES[tab];
        new Thread(() -> {
            try {
                final Map<String, List<M3u.Channel>> result = load(name);
                handler.post(() -> {
                    if (myLoad == loadId) showGroups(result);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    if (myLoad == loadId) status.setText("Could not load channels. Press OK on the tab to retry. (" + e.getMessage() + ")");
                });
            }
        }).start();
    }

    private void showGroups(Map<String, List<M3u.Channel>> result) {
        groups = result;
        groupNames.clear();
        groupNames.addAll(result.keySet());
        Collections.sort(groupNames, (a, b) -> {
            boolean ua = a.equals("Undefined"), ub = b.equals("Undefined");
            if (ua != ub) return ua ? 1 : -1; // "Undefined" goes last
            return collator.compare(a, b);
        });
        groupAdapter.notifyDataSetChanged();
        showChannels();
        int at = groupNames.indexOf(selectedGroup());
        if (at >= 0) groupList.setSelection(at);
    }

    private String selectedGroup() {
        String g = prefs.getString("iptv_group" + tab, "");
        if (groups.containsKey(g)) return g;
        return groupNames.isEmpty() ? "" : groupNames.get(0);
    }

    private void showChannels() {
        if (channelAdapter == null) return;
        String q = search.getText().toString().trim().toLowerCase(Locale.ENGLISH);
        shown.clear();
        if (tab == FAV) {
            for (M3u.Channel c : favourites) if (matches(c, q)) shown.add(c);
            Collections.sort(shown, byName());
        } else if (!q.isEmpty()) {
            Set<String> seen = new HashSet<>();
            for (List<M3u.Channel> list : groups.values())
                for (M3u.Channel c : list) if (matches(c, q) && seen.add(c.url)) shown.add(c);
            Collections.sort(shown, byName());
        } else {
            List<M3u.Channel> list = groups.get(selectedGroup());
            if (list != null) shown.addAll(list); // already sorted
        }
        channelAdapter.notifyDataSetChanged();
        restorePosition();
        if (tab == FAV && favourites.isEmpty()) status.setText("No favourites yet. Hold OK on a channel to add it.");
        else status.setText((q.isEmpty() && tab != FAV ? selectedGroup() + "  -  " : "") + shown.size()
                + " channels      OK play    Hold OK favourite");
    }

    // After watching, come back to the same channel in the list
    private void restorePosition() {
        if (!restore || playingIndex >= playing.size()) return;
        String url = playing.get(playingIndex).url;
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).url.equals(url)) {
                restore = false;
                final int at = i;
                channelList.post(() -> {
                    channelList.requestFocus();
                    channelList.setSelection(at);
                });
                return;
            }
        }
    }

    private boolean matches(M3u.Channel c, String q) {
        return q.isEmpty() || c.name.toLowerCase(Locale.ENGLISH).contains(q);
    }

    private Comparator<M3u.Channel> byName() {
        return (a, b) -> collator.compare(a.name, b.name);
    }

    private void play(int pos) {
        playing = new ArrayList<>(shown);
        playingIndex = pos;
        setResult(RESULT_OK, new Intent());
        finish();
    }

    // ===================== Download (cached for one day) =====================

    private Map<String, List<M3u.Channel>> load(String name) throws Exception {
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
        Map<String, List<M3u.Channel>> map = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            for (M3u.Channel c : M3u.parse(in)) {
                for (String g : (c.group.isEmpty() ? "Undefined" : c.group).split(";")) {
                    List<M3u.Channel> list = map.get(g);
                    if (list == null) map.put(g, list = new ArrayList<>());
                    list.add(c);
                }
            }
        }
        if (map.isEmpty()) {
            file.delete();
            throw new Exception("empty playlist");
        }
        for (List<M3u.Channel> list : map.values()) Collections.sort(list, byName());
        return map;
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
        if (tab == FAV) showChannels();
        else channelAdapter.notifyDataSetChanged();
    }
}
