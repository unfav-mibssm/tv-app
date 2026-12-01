package com.mibsam.tvplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public class MainActivity extends Activity {
    private static final String DB_BASE = "https://tvappmibsam-default-rtdb.asia-southeast1.firebasedatabase.app";
    private String pairingCode;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout homeLayout;
    private FrameLayout playerLayout;
    private FrameLayout osdOverlay;
    private VLCVideoLayout videoLayout;
    private ListView listView;
    private TextView emptyHint;

    private TextView nowPlayingTitle;
    private TextView nowPlayingBadge;
    private TextView timeCurrent;
    private TextView timeTotal;
    private TextView centerToast;
    private SeekBar seekBar;
    private Button btnPlayPause;
    private Button btnAudio;
    private Button btnSub;
    private Button btnBack;

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private final List<VideoItem> videoItems = new ArrayList<>();
    private VideoAdapter adapter;
    private int selectedIndex = 0;

    private boolean isOsdVisible = false;
    private boolean isSeeking = false;

    static class VideoItem {
        String title, url, srt;
        long timestamp;
    }

    private final Runnable hideOsdRunnable = this::hideOsd;
    private final Runnable hideToastRunnable = () -> centerToast.setVisibility(View.GONE);

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerLayout.getVisibility() == View.VISIBLE && mediaPlayer != null) {
                long time = mediaPlayer.getTime();
                long length = mediaPlayer.getLength();
                if (length > 0 && !isSeeking) {
                    int progress = (int) ((time * 1000L) / length);
                    seekBar.setProgress(progress);
                    timeCurrent.setText(formatDuration(time));
                    timeTotal.setText(formatDuration(length));
                }
                btnPlayPause.setText(mediaPlayer.isPlaying() ? "❚❚   Pause" : "▶   Play");
            }
            handler.postDelayed(this, 350);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pairingCode = String.valueOf(1000 + new Random().nextInt(9000));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#060911"));

        // ================= MODERN HOME SCREEN =================
        homeLayout = new LinearLayout(this);
        homeLayout.setOrientation(LinearLayout.HORIZONTAL);

        // Left Panel: Modern Pairing Card (34%)
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER);
        sidebar.setBackgroundColor(Color.parseColor("#0B111E"));
        sidebar.setPadding(38, 38, 38, 38);

        TextView badgeApp = new TextView(this);
        badgeApp.setText("●  TV CAST");
        badgeApp.setTextColor(Color.parseColor("#38BDF8"));
        badgeApp.setTextSize(14);
        badgeApp.setTypeface(null, Typeface.BOLD);
        badgeApp.setPadding(22, 8, 22, 8);
        badgeApp.setBackground(makeBoxDrawable("#112036", "#1E3A5F", 50, 2));

        TextView hint = new TextView(this);
        hint.setText("Send links from your phone");
        hint.setTextColor(Color.parseColor("#94A3B8"));
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-2, -2);
        hintLp.setMargins(0, 26, 0, 6);
        hint.setLayoutParams(hintLp);

        TextView urlText = new TextView(this);
        urlText.setText("unfav-mibssm.github.io/tv");
        urlText.setTextColor(Color.WHITE);
        urlText.setTextSize(18);
        urlText.setTypeface(null, Typeface.BOLD);
        urlText.setGravity(Gravity.CENTER);

        TextView codeView = new TextView(this);
        codeView.setText(pairingCode);
        codeView.setTextColor(Color.parseColor("#38BDF8"));
        codeView.setTextSize(56);
        codeView.setTypeface(null, Typeface.BOLD);
        codeView.setBackground(makeBoxDrawable("#0F172A", "#38BDF8", 24, 3));
        codeView.setPadding(46, 20, 46, 20);
        LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(-2, -2);
        codeLp.setMargins(0, 26, 0, 26);
        codeView.setLayoutParams(codeLp);

        TextView subHint = new TextView(this);
        subHint.setText("▲ ▼ Select video   •   ENTER Play");
        subHint.setTextColor(Color.parseColor("#64748B"));
        subHint.setTextSize(13);
        subHint.setGravity(Gravity.CENTER);

        sidebar.addView(badgeApp);
        sidebar.addView(hint);
        sidebar.addView(urlText);
        sidebar.addView(codeView);
        sidebar.addView(subHint);

        // Right Panel: Inbox Queue (66%)
        LinearLayout inbox = new LinearLayout(this);
        inbox.setOrientation(LinearLayout.VERTICAL);
        inbox.setPadding(42, 36, 42, 36);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(-1, -2);
        hrLp.setMargins(0, 0, 0, 22);
        headerRow.setLayoutParams(hrLp);

        TextView header = new TextView(this);
        header.setText("Recent Videos");
        header.setTextColor(Color.WHITE);
        header.setTextSize(28);
        header.setTypeface(null, Typeface.BOLD);

        TextView subHeader = new TextView(this);
        subHeader.setText("Newest First");
        subHeader.setTextColor(Color.parseColor("#38BDF8"));
        subHeader.setTextSize(14);
        subHeader.setGravity(Gravity.END);

        headerRow.addView(header, new LinearLayout.LayoutParams(0, -2, 1f));
        headerRow.addView(subHeader);
        inbox.addView(headerRow);

        emptyHint = new TextView(this);
        emptyHint.setText("Waiting for videos from your phone...");
        emptyHint.setTextColor(Color.parseColor("#64748B"));
        emptyHint.setTextSize(18);
        emptyHint.setPadding(0, 40, 0, 0);
        inbox.addView(emptyHint);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(14);
        listView.setItemsCanFocus(false);
        listView.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        listView.setSelector(android.R.color.transparent);
        adapter = new VideoAdapter();
        listView.setAdapter(adapter);

        listView.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectedIndex = pos;
                adapter.notifyDataSetChanged();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        listView.setOnItemClickListener((p, v, pos, id) -> {
            selectedIndex = pos;
            adapter.notifyDataSetChanged();
            playVideo(videoItems.get(pos));
        });

        inbox.addView(listView, new LinearLayout.LayoutParams(-1, -1));

        homeLayout.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 0.34f));
        homeLayout.addView(inbox, new LinearLayout.LayoutParams(0, -1, 0.66f));

        // ================= MODERN VLC-STYLE PLAYER =================
        playerLayout = new FrameLayout(this);
        playerLayout.setBackgroundColor(Color.BLACK);
        playerLayout.setVisibility(View.GONE);

        videoLayout = new VLCVideoLayout(this);
        videoLayout.setOnClickListener(v -> toggleOsd());
        playerLayout.addView(videoLayout, new FrameLayout.LayoutParams(-1, -1));

        // Floating Center Action Toast (shows "-10s", "+10s", "Pause", "+2:00")
        centerToast = new TextView(this);
        centerToast.setTextColor(Color.WHITE);
        centerToast.setTextSize(26);
        centerToast.setTypeface(null, Typeface.BOLD);
        centerToast.setPadding(38, 18, 38, 18);
        centerToast.setBackground(makeBoxDrawable("#CC0B111E", "#38BDF8", 50, 3));
        centerToast.setVisibility(View.GONE);
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        playerLayout.addView(centerToast, toastLp);

        // Full OSD Overlay (Top Gradient + Bottom Floating Glass Card)
        osdOverlay = new FrameLayout(this);
        osdOverlay.setVisibility(View.GONE);

        // Top Gradient Header
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(makeGradient(Color.parseColor("#E6060911"), Color.TRANSPARENT));
        topBar.setPadding(40, 28, 40, 44);

        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.VERTICAL);

        nowPlayingTitle = new TextView(this);
        nowPlayingTitle.setText("Video Title");
        nowPlayingTitle.setTextColor(Color.WHITE);
        nowPlayingTitle.setTextSize(24);
        nowPlayingTitle.setTypeface(null, Typeface.BOLD);
        nowPlayingTitle.setSingleLine(true);

        nowPlayingBadge = new TextView(this);
        nowPlayingBadge.setText("VLC Hardware Engine  •  Press ▲▼ to select Timeline or Controls");
        nowPlayingBadge.setTextColor(Color.parseColor("#38BDF8"));
        nowPlayingBadge.setTextSize(13);

        titleGroup.addView(nowPlayingTitle);
        titleGroup.addView(nowPlayingBadge);
        topBar.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1f));

        btnBack = makeModernPillButton("✕   Exit");
        btnBack.setOnClickListener(v -> stopPlayback());
        topBar.addView(btnBack);

        // Bottom Floating Modern Glass Control Dock
        LinearLayout bottomDock = new LinearLayout(this);
        bottomDock.setOrientation(LinearLayout.VERTICAL);
        bottomDock.setBackground(makeBoxDrawable("#E00B111E", "#263349", 24, 2));
        bottomDock.setPadding(32, 22, 32, 22);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        dockLp.setMargins(36, 0, 36, 28);
        bottomDock.setLayoutParams(dockLp);

        // Row 1: Focusable Timeline Progress Bar + Timestamps
        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(8, 6, 8, 6);

        timeCurrent = new TextView(this);
        timeCurrent.setText("00:00");
        timeCurrent.setTextColor(Color.parseColor("#38BDF8"));
        timeCurrent.setTextSize(16);
        timeCurrent.setTypeface(null, Typeface.BOLD);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(true);
        seekBar.setFocusableInTouchMode(true);
        styleModernSeekBar(seekBar, false);

        // Highlight the timeline clearly when remote focuses on it
        seekBar.setOnFocusChangeListener((v, hasFocus) -> {
            styleModernSeekBar(seekBar, hasFocus);
            if (hasFocus) {
                showCenterToast("Timeline Selected: ◀ ▶ Scrub Minutes");
                resetOsdTimer();
            }
        });

        // Handle Left/Right scrubbing when Progress Bar is selected
        seekBar.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    scrubMinutes(-2);
                    resetOsdTimer();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    scrubMinutes(2);
                    resetOsdTimer();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    resetOsdTimer();
                    return true;
                }
            }
            return false;
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mediaPlayer.getLength() > 0) {
                    long target = (mediaPlayer.getLength() * progress) / 1000L;
                    timeCurrent.setText(formatDuration(target));
                }
            }
            @Override
            public void onStartTrackingTouch(SeekBar sb) { isSeeking = true; resetOsdTimer(); }
            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                if (mediaPlayer.getLength() > 0) {
                    mediaPlayer.setTime((mediaPlayer.getLength() * sb.getProgress()) / 1000L);
                }
                isSeeking = false;
                resetOsdTimer();
            }
        });

        timeTotal = new TextView(this);
        timeTotal.setText("00:00");
        timeTotal.setTextColor(Color.parseColor("#94A3B8"));
        timeTotal.setTextSize(16);

        seekRow.addView(timeCurrent);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, -2, 1f);
        sbLp.setMargins(20, 0, 20, 0);
        seekRow.addView(seekBar, sbLp);
        seekRow.addView(timeTotal);

        bottomDock.addView(seekRow);

        // Row 2: Clean Control Buttons
        LinearLayout controlsRow = new LinearLayout(this);
        controlsRow.setOrientation(LinearLayout.HORIZONTAL);
        controlsRow.setGravity(Gravity.CENTER_VERTICAL);
        controlsRow.setPadding(0, 14, 0, 0);

        btnPlayPause = makeModernPillButton("❚❚   Pause");
        btnPlayPause.setOnClickListener(v -> { togglePlayPause(); resetOsdTimer(); });

        Button btnRew = makeModernPillButton("↺   -10s");
        btnRew.setOnClickListener(v -> { skipSeconds(-10); resetOsdTimer(); });

        Button btnFwd = makeModernPillButton("+10s   ↻");
        btnFwd.setOnClickListener(v -> { skipSeconds(10); resetOsdTimer(); });

        View spacer = new View(this);

        btnAudio = makeModernPillButton("♫   Audio");
        btnAudio.setOnClickListener(v -> { resetOsdTimer(); showTrackDialog(true); });

        btnSub = makeModernPillButton("CC   Subtitles");
        btnSub.setOnClickListener(v -> { resetOsdTimer(); showTrackDialog(false); });

        controlsRow.addView(btnPlayPause);
        controlsRow.addView(btnRew);
        controlsRow.addView(btnFwd);
        controlsRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        controlsRow.addView(btnAudio);
        controlsRow.addView(btnSub);

        bottomDock.addView(controlsRow);

        osdOverlay.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        osdOverlay.addView(bottomDock);

        playerLayout.addView(osdOverlay, new FrameLayout.LayoutParams(-1, -1));

        root.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));
        root.addView(playerLayout, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // Init LibVLC with official MediaCodec HW acceleration for smooth 1080p x265
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=2500");
        options.add("--codec=mediacodec_ndk,mediacodec_jni,all");
        options.add("--vout=android-display");
        options.add("--no-mediacodec-dr");
        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);

        startPolling();
        handler.post(progressRunnable);
    }

    private void styleModernSeekBar(SeekBar sb, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(focused ? Color.parseColor("#475569") : Color.parseColor("#1E293B"));
        bg.setCornerRadius(12);
        if (focused) bg.setStroke(2, Color.parseColor("#38BDF8"));

        GradientDrawable prog = new GradientDrawable();
        prog.setColor(focused ? Color.parseColor("#7DD3FC") : Color.parseColor("#38BDF8"));
        prog.setCornerRadius(12);
        ClipDrawable clip = new ClipDrawable(prog, Gravity.LEFT, ClipDrawable.HORIZONTAL);

        LayerDrawable layer = new LayerDrawable(new Drawable[]{bg, clip});
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        sb.setProgressDrawable(layer);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        int size = focused ? 32 : 22;
        thumb.setSize(size, size);
        thumb.setColor(focused ? Color.parseColor("#38BDF8") : Color.WHITE);
        thumb.setStroke(4, Color.WHITE);
        sb.setThumb(thumb);
    }

    private GradientDrawable makeGradient(int topColor, int bottomColor) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
    }

    private Button makeModernPillButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(14);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setAllCaps(false);
        btn.setPadding(26, 12, 26, 12);
        btn.setFocusable(true);
        btn.setBackground(makePillDrawable());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(8, 0, 8, 0);
        btn.setLayoutParams(lp);
        return btn;
    }

    private GradientDrawable makeBoxDrawable(String fillHex, String strokeHex, int radius, int strokeWidth) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setStroke(strokeWidth, Color.parseColor(strokeHex));
        gd.setCornerRadius(radius);
        return gd;
    }

    private StateListDrawable makePillDrawable() {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, makeBoxDrawable("#0284C7", "#7DD3FC", 50, 4));
        sld.addState(new int[]{android.R.attr.state_pressed}, makeBoxDrawable("#0369A1", "#7DD3FC", 50, 4));
        sld.addState(new int[]{}, makeBoxDrawable("#162033", "#334155", 50, 2));
        return sld;
    }

    class VideoAdapter extends BaseAdapter {
        @Override public int getCount() { return videoItems.size(); }
        @Override public Object getItem(int pos) { return videoItems.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            VideoItem item = videoItems.get(pos);
            boolean isSelected = (pos == selectedIndex);

            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(24, 22, 24, 22);

            if (isSelected) {
                card.setBackground(makeBoxDrawable("#132742", "#38BDF8", 16, 4));
            } else {
                card.setBackground(makeBoxDrawable("#0F1626", "#1E293B", 16, 2));
            }

            View indicator = new View(MainActivity.this);
            indicator.setBackgroundColor(isSelected ? Color.parseColor("#38BDF8") : Color.TRANSPARENT);
            LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(8, 48);
            indLp.setMargins(0, 0, 20, 0);
            card.addView(indicator, indLp);

            LinearLayout textCol = new LinearLayout(MainActivity.this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(MainActivity.this);
            title.setText((isSelected ? "▶  " : "") + item.title);
            title.setTextColor(isSelected ? Color.parseColor("#38BDF8") : Color.WHITE);
            title.setTextSize(20);
            title.setTypeface(null, Typeface.BOLD);

            String timeStr = new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(item.timestamp));
            TextView meta = new TextView(MainActivity.this);
            meta.setText("Sent at " + timeStr + "  •  " + item.url);
            meta.setTextColor(isSelected ? Color.parseColor("#E2E8F0") : Color.parseColor("#94A3B8"));
            meta.setTextSize(13);
            meta.setSingleLine(true);

            textCol.addView(title);
            textCol.addView(meta);
            card.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

            if (item.srt != null && !item.srt.isEmpty()) {
                TextView badge = new TextView(MainActivity.this);
                badge.setText("CC / SRT");
                badge.setTextColor(Color.parseColor("#38BDF8"));
                badge.setTextSize(12);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setPadding(16, 8, 16, 8);
                badge.setBackground(makeBoxDrawable("#09111E", "#38BDF8", 20, 2));
                card.addView(badge);
            }
            return card;
        }
    }

    private void startPolling() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                fetchVideos();
                handler.postDelayed(this, 3000);
            }
        }, 1000);
    }

    private void fetchVideos() {
        new Thread(() -> {
            try {
                URL url = new URL(DB_BASE + "/rooms/" + pairingCode + "/videos.json");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String raw = sb.toString();
                if (raw.equals("null") || raw.isEmpty()) return;

                JSONObject obj = new JSONObject(raw);
                List<VideoItem> fetched = new ArrayList<>();
                Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    JSONObject itemObj = obj.getJSONObject(keys.next());
                    VideoItem item = new VideoItem();
                    item.title = itemObj.optString("title", "Video");
                    item.url = itemObj.optString("url", "");
                    item.srt = itemObj.optString("srt", "");
                    item.timestamp = itemObj.optLong("timestamp", 0);
                    fetched.add(item);
                }

                Collections.sort(fetched, (a, b) -> Long.compare(b.timestamp, a.timestamp));

                handler.post(() -> {
                    boolean wasEmpty = videoItems.isEmpty();
                    videoItems.clear();
                    videoItems.addAll(fetched);
                    emptyHint.setVisibility(videoItems.isEmpty() ? View.VISIBLE : View.GONE);
                    if (selectedIndex >= videoItems.size()) selectedIndex = 0;
                    adapter.notifyDataSetChanged();
                    if (wasEmpty && !videoItems.isEmpty()) {
                        listView.requestFocus();
                        listView.setSelection(0);
                    }
                });
            } catch (Exception ignored) {}
        }).start();
    }

    private void playVideo(VideoItem item) {
        homeLayout.setVisibility(View.GONE);
        playerLayout.setVisibility(View.VISIBLE);
        nowPlayingTitle.setText(item.title);
        seekBar.setProgress(0);
        timeCurrent.setText("00:00");
        timeTotal.setText("00:00");

        Media media = new Media(libVLC, Uri.parse(item.url));
        media.setHWDecoderEnabled(true, true);
        media.addOption(":codec=mediacodec_ndk,mediacodec_jni,all");
        media.addOption(":no-mediacodec-dr");

        if (item.srt != null && !item.srt.isEmpty()) {
            try {
                File srtFile = new File(getCacheDir(), "sub.srt");
                FileOutputStream fos = new FileOutputStream(srtFile);
                fos.write(item.srt.getBytes(StandardCharsets.UTF_8));
                fos.close();
                media.addSlave(new Media.Slave(Media.Slave.Type.Subtitle, 4, Uri.fromFile(srtFile).toString()));
            } catch (Exception ignored) {}
        }

        mediaPlayer.setMedia(media);
        media.release();
        mediaPlayer.play();

        showOsd();
    }

    private void showCenterToast(String msg) {
        centerToast.setText(msg);
        centerToast.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideToastRunnable);
        handler.postDelayed(hideToastRunnable, 1400);
    }

    private void showOsd() {
        osdOverlay.setVisibility(View.VISIBLE);
        isOsdVisible = true;
        btnPlayPause.requestFocus();
        resetOsdTimer();
    }

    private void hideOsd() {
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
    }

    private void toggleOsd() {
        if (isOsdVisible) hideOsd();
        else showOsd();
    }

    private void resetOsdTimer() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.postDelayed(hideOsdRunnable, 4500);
    }

    private void togglePlayPause() {
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            btnPlayPause.setText("▶   Play");
            showCenterToast("❚❚  Paused");
        } else {
            mediaPlayer.play();
            btnPlayPause.setText("❚❚   Pause");
            showCenterToast("▶  Playing");
        }
    }

    private void skipSeconds(int deltaSec) {
        long length = mediaPlayer.getLength();
        if (length <= 0) return;
        long next = mediaPlayer.getTime() + (deltaSec * 1000L);
        if (next < 0) next = 0;
        if (next > length) next = length;
        mediaPlayer.setTime(next);
        showCenterToast((deltaSec < 0 ? "↺  " : "↻  +") + deltaSec + "s   (" + formatDuration(next) + ")");
    }

    private void scrubMinutes(int deltaMin) {
        long length = mediaPlayer.getLength();
        if (length <= 0) return;
        // Scrub by 2 minutes (or 5% of video if shorter than 40 mins)
        long stepMs = Math.max(60_000L, Math.min(deltaMin * 60_000L, length / 20L));
        if (deltaMin < 0) stepMs = -stepMs;

        long next = mediaPlayer.getTime() + stepMs;
        if (next < 0) next = 0;
        if (next > length) next = length;
        mediaPlayer.setTime(next);

        int progress = (int) ((next * 1000L) / length);
        seekBar.setProgress(progress);
        timeCurrent.setText(formatDuration(next));
        showCenterToast((deltaMin < 0 ? "⏪  " : "⏩  ") + formatDuration(next) + " / " + formatDuration(length));
    }

    private String formatDuration(long ms) {
        long totalSec = ms / 1000;
        long hrs = totalSec / 3600;
        long mins = (totalSec % 3600) / 60;
        long secs = totalSec % 60;
        if (hrs > 0) return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs);
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    private void showTrackDialog(boolean isAudio) {
        MediaPlayer.TrackDescription[] tracks = isAudio ? mediaPlayer.getAudioTracks() : mediaPlayer.getSpuTracks();
        if (tracks == null || tracks.length == 0) return;

        String[] names = new String[tracks.length];
        for (int i = 0; i < tracks.length; i++) names[i] = tracks[i].name;

        new AlertDialog.Builder(this)
            .setTitle(isAudio ? "Select Audio Language" : "Select Subtitle Track")
            .setItems(names, (d, which) -> {
                if (isAudio) mediaPlayer.setAudioTrack(tracks[which].id);
                else mediaPlayer.setSpuTrack(tracks[which].id);
                resetOsdTimer();
            }).show();
    }

    private void stopPlayback() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.removeCallbacks(hideToastRunnable);
        centerToast.setVisibility(View.GONE);
        mediaPlayer.stop();
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
        playerLayout.setVisibility(View.GONE);
        homeLayout.setVisibility(View.VISIBLE);
        listView.requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();

        if (homeLayout.getVisibility() == View.VISIBLE && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!videoItems.isEmpty()) {
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    selectedIndex = (selectedIndex + 1) % videoItems.size();
                    listView.setSelection(selectedIndex);
                    adapter.notifyDataSetChanged();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    selectedIndex = (selectedIndex - 1 + videoItems.size()) % videoItems.size();
                    listView.setSelection(selectedIndex);
                    adapter.notifyDataSetChanged();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    playVideo(videoItems.get(selectedIndex));
                    return true;
                }
            }
        }

        if (playerLayout.getVisibility() == View.VISIBLE && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_PROG_RED) {
                showOsd();
                showTrackDialog(true);
                return true;
            }
            if (code == KeyEvent.KEYCODE_PROG_GREEN) {
                showOsd();
                showTrackDialog(false);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                skipSeconds(-10);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                skipSeconds(10);
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
                stopPlayback();
                return true;
            }

            // When player controls are hidden:
            // Left = -10s, Right = +10s, Enter = Play/Pause, Up/Down = Open Player Dock
            if (!isOsdVisible) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    skipSeconds(-10);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    skipSeconds(10);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_MENU) {
                    showOsd();
                    return true;
                }
            } else {
                resetOsdTimer();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (playerLayout.getVisibility() == View.VISIBLE) {
            if (isOsdVisible) hideOsd();
            else stopPlayback();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        mediaPlayer.release();
        libVLC.release();
    }
}
