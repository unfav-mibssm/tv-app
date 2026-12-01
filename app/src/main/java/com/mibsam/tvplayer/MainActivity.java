package com.mibsam.tvplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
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

    // VLC-style palette
    private static final int C_BG = 0xFF0E0E0E;
    private static final int C_SIDE = 0xFF151515;
    private static final int C_CARD = 0xFF1B1B1B;
    private static final int C_CARD_SEL = 0xFF2B1D0A;
    private static final int C_ACCENT = 0xFFFF8800;
    private static final int C_TEXT2 = 0xFFB0B0B0;

    // Decoder modes: 0 = Auto (VLC decides, falls back to software), 1 = Hardware, 2 = Software
    private static final String[] DECODER_NAMES = {"Auto", "Hardware", "Software"};
    private static final String[] SUB_NAMES = {"Small", "Normal", "Large", "Huge"};
    private static final int[] SUB_VALUES = {21, 16, 13, 10}; // freetype-rel-fontsize (smaller number = bigger text)
    private static final String[] ASPECT_NAMES = {"Default", "16:9", "4:3", "21:9"};
    private static final String[] ASPECT_VALUES = {null, "16:9", "4:3", "21:9"};
    private static final String[] ZOOM_NAMES = {"Fit", "Crop", "Stretch", "100%"};
    private static final MediaPlayer.ScaleType[] ZOOM_VALUES = {
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
            MediaPlayer.ScaleType.SURFACE_FILL,
            MediaPlayer.ScaleType.SURFACE_ORIGINAL};

    private String pairingCode;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private LinearLayout homeLayout;
    private FrameLayout playerLayout;
    private FrameLayout osdOverlay;
    private VLCVideoLayout videoLayout;
    private ListView listView;
    private TextView emptyHint;

    private TextView nowPlayingTitle;
    private TextView timeCurrent;
    private TextView timeTotal;
    private TextView centerToast;
    private TextView bufferText;
    private TimelineView timeline;
    private IconView btnPlayPause;
    private TextView chipAudio, chipSub, chipAspect, chipZoom, chipSubSize, chipDecoder;

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private final List<VideoItem> videoItems = new ArrayList<>();
    private VideoAdapter adapter;
    private int selectedIndex = 0;

    private boolean isOsdVisible = false;
    private boolean isSeeking = false;
    private long pendingSeekTarget = -1;
    private int tick = 0;

    private VideoItem currentItem;
    private long resumeStartMs = 0;
    private boolean resumeApplied = true;
    private boolean showResumeToast = false;
    private int voutCount = 0;

    private int decoderMode = 0;
    private int subSizeIdx = 1;
    private int aspectIdx = 0;
    private int zoomIdx = 0;

    static class VideoItem {
        String title, url, srt;
        long timestamp;
    }

    private final Runnable hideOsdRunnable = this::hideOsd;
    private final Runnable hideToastRunnable = () -> centerToast.setVisibility(View.GONE);

    private final Runnable applySeekRunnable = new Runnable() {
        @Override
        public void run() {
            if (pendingSeekTarget >= 0) {
                mediaPlayer.setTime(pendingSeekTarget);
                pendingSeekTarget = -1;
            }
            isSeeking = false;
        }
    };

    // If a video track exists but nothing is drawn (black screen + audio), switch to software decoding.
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerLayout.getVisibility() != View.VISIBLE || currentItem == null) return;
            if (decoderMode != 2 && mediaPlayer.getVideoTracksCount() > 0 && voutCount == 0) {
                decoderMode = 2;
                prefs.edit().putInt("decoder", decoderMode).apply();
                updateChips();
                showCenterToast("No picture - switched to Software decoder");
                restartCurrent();
            }
        }
    };

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerLayout.getVisibility() == View.VISIBLE && mediaPlayer != null) {
                long time = mediaPlayer.getTime();
                long length = mediaPlayer.getLength();
                if (length > 0 && !isSeeking) {
                    timeline.setProgress((float) time / (float) length);
                    timeCurrent.setText(formatDuration(time));
                    timeTotal.setText(formatDuration(length));
                }
                btnPlayPause.setType(mediaPlayer.isPlaying() ? IconView.PAUSE : IconView.PLAY);
                tick++;
                if (tick % 14 == 0) saveResume();
            }
            handler.postDelayed(this, 350);
        }
    };

    // ===================== Small custom views (no font/icon dependency, works on Android 4.4) =====================

    class IconView extends View {
        static final int PLAY = 0, PAUSE = 1, REW = 2, FWD = 3;
        private int type;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        IconView(Context c, int type) {
            super(c);
            this.type = type;
            setFocusable(true);
            setClickable(true);
        }

        void setType(int t) {
            if (t != type) {
                type = t;
                invalidate();
            }
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f;
            boolean f = isFocused() || isPressed();
            p.setStyle(Paint.Style.FILL);
            p.setColor(f ? C_ACCENT : 0x33FFFFFF);
            c.drawCircle(cx, cy, r, p);
            p.setColor(Color.WHITE);
            float s = r * 0.42f;
            path.reset();
            switch (type) {
                case PLAY:
                    path.moveTo(cx - s * 0.7f, cy - s);
                    path.lineTo(cx - s * 0.7f, cy + s);
                    path.lineTo(cx + s, cy);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE:
                    c.drawRect(cx - s * 0.8f, cy - s, cx - s * 0.2f, cy + s, p);
                    c.drawRect(cx + s * 0.2f, cy - s, cx + s * 0.8f, cy + s, p);
                    break;
                case REW:
                    for (int i = 0; i < 2; i++) {
                        float tip = cx - s + i * s;
                        path.moveTo(tip, cy);
                        path.lineTo(tip + s, cy - s * 0.8f);
                        path.lineTo(tip + s, cy + s * 0.8f);
                        path.close();
                    }
                    c.drawPath(path, p);
                    break;
                case FWD:
                    for (int i = 0; i < 2; i++) {
                        float tip = cx + i * s;
                        path.moveTo(tip, cy);
                        path.lineTo(tip - s, cy - s * 0.8f);
                        path.lineTo(tip - s, cy + s * 0.8f);
                        path.close();
                    }
                    c.drawPath(path, p);
                    break;
            }
        }
    }

    class TimelineView extends View {
        private float progress = 0f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        TimelineView(Context c) {
            super(c);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        void setProgress(float v) {
            progress = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            boolean f = isFocused();
            float h = dp(f ? 8 : 5);
            float thumbR = dp(f ? 11 : 7);
            float cy = getHeight() / 2f;
            float left = thumbR, right = getWidth() - thumbR;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x44FFFFFF);
            rect.set(left, cy - h / 2, right, cy + h / 2);
            c.drawRoundRect(rect, h / 2, h / 2, p);
            float x = left + (right - left) * progress;
            p.setColor(C_ACCENT);
            rect.set(left, cy - h / 2, x, cy + h / 2);
            c.drawRoundRect(rect, h / 2, h / 2, p);
            p.setColor(f ? Color.WHITE : C_ACCENT);
            c.drawCircle(x, cy, thumbR, p);
        }
    }

    // ===================== Activity =====================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("tvcast", MODE_PRIVATE);
        decoderMode = prefs.getInt("decoder", 0);
        subSizeIdx = prefs.getInt("subsize", 1);
        pairingCode = String.valueOf(1000 + new Random().nextInt(9000));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);

        buildHome();
        buildPlayer();

        root.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));
        root.addView(playerLayout, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // LibVLC: no forced codec / vout options. VLC picks the best decoder itself.
        // (mediacodec_ndk does not exist on Android 4.4, forcing it caused the black screen.)
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=3000");
        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        // 3rd argument = true: enables the subtitle surface (needed to see subtitles)
        mediaPlayer.attachViews(videoLayout, null, true, false);
        mediaPlayer.setEventListener(event -> {
            final int type = event.type;
            final float buf = (type == MediaPlayer.Event.Buffering) ? event.getBuffering() : 100f;
            final int vouts = (type == MediaPlayer.Event.Vout) ? (int) event.getVoutCount() : -1;
            handler.post(() -> onPlayerEvent(type, buf, vouts));
        });

        updateChips();
        startPolling();
        handler.post(progressRunnable);
    }

    private void buildHome() {
        homeLayout = new LinearLayout(this);
        homeLayout.setOrientation(LinearLayout.HORIZONTAL);

        // ---- Left: pairing panel ----
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER);
        sidebar.setBackgroundColor(C_SIDE);
        sidebar.setPadding(dp(24), dp(24), dp(24), dp(24));

        TextView appName = new TextView(this);
        appName.setText("TV CAST");
        appName.setTextColor(C_ACCENT);
        appName.setTextSize(26);
        appName.setTypeface(null, Typeface.BOLD);
        appName.setGravity(Gravity.CENTER);

        TextView hint = new TextView(this);
        hint.setText("Open this page on your phone");
        hint.setTextColor(C_TEXT2);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-2, -2);
        hintLp.setMargins(0, dp(22), 0, dp(4));
        hint.setLayoutParams(hintLp);

        TextView urlText = new TextView(this);
        urlText.setText("unfav-mibssm.github.io/tv");
        urlText.setTextColor(Color.WHITE);
        urlText.setTextSize(18);
        urlText.setTypeface(null, Typeface.BOLD);
        urlText.setGravity(Gravity.CENTER);

        TextView codeLabel = new TextView(this);
        codeLabel.setText("and enter this code");
        codeLabel.setTextColor(C_TEXT2);
        codeLabel.setTextSize(15);
        codeLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(-2, -2);
        clLp.setMargins(0, dp(18), 0, 0);
        codeLabel.setLayoutParams(clLp);

        TextView codeView = new TextView(this);
        codeView.setText(pairingCode);
        codeView.setTextColor(C_ACCENT);
        codeView.setTextSize(52);
        codeView.setTypeface(null, Typeface.BOLD);
        codeView.setGravity(Gravity.CENTER);
        codeView.setBackground(makeBox(0xFF101010, C_ACCENT, 14, 2));
        codeView.setPadding(dp(28), dp(8), dp(28), dp(8));
        LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(-2, -2);
        codeLp.setMargins(0, dp(10), 0, dp(20));
        codeView.setLayoutParams(codeLp);

        TextView subHint = new TextView(this);
        subHint.setText("UP / DOWN  select      OK  play");
        subHint.setTextColor(0xFF707070);
        subHint.setTextSize(13);
        subHint.setGravity(Gravity.CENTER);

        sidebar.addView(appName);
        sidebar.addView(hint);
        sidebar.addView(urlText);
        sidebar.addView(codeLabel);
        sidebar.addView(codeView);
        sidebar.addView(subHint);

        // ---- Right: video list ----
        LinearLayout inbox = new LinearLayout(this);
        inbox.setOrientation(LinearLayout.VERTICAL);
        inbox.setPadding(dp(28), dp(22), dp(28), dp(22));

        TextView header = new TextView(this);
        header.setText("Videos");
        header.setTextColor(Color.WHITE);
        header.setTextSize(28);
        header.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.setMargins(0, 0, 0, dp(14));
        inbox.addView(header, hLp);

        emptyHint = new TextView(this);
        emptyHint.setText("Waiting for videos from your phone...");
        emptyHint.setTextColor(0xFF707070);
        emptyHint.setTextSize(18);
        emptyHint.setPadding(0, dp(20), 0, 0);
        inbox.addView(emptyHint);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(dp(8));
        listView.setItemsCanFocus(false);
        listView.setSelector(android.R.color.transparent);
        listView.setVerticalScrollBarEnabled(false);
        adapter = new VideoAdapter();
        listView.setAdapter(adapter);

        listView.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectedIndex = pos;
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        listView.setOnItemClickListener((p, v, pos, id) -> {
            selectedIndex = pos;
            adapter.notifyDataSetChanged();
            playVideo(videoItems.get(pos));
        });
        inbox.addView(listView, new LinearLayout.LayoutParams(-1, -1));

        homeLayout.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 0.34f));
        homeLayout.addView(inbox, new LinearLayout.LayoutParams(0, -1, 0.66f));
    }

    private void buildPlayer() {
        playerLayout = new FrameLayout(this);
        playerLayout.setBackgroundColor(Color.BLACK);
        playerLayout.setVisibility(View.GONE);

        videoLayout = new VLCVideoLayout(this);
        videoLayout.setOnClickListener(v -> toggleOsd());
        playerLayout.addView(videoLayout, new FrameLayout.LayoutParams(-1, -1));

        // Floating toast (seek position, pause, etc)
        centerToast = new TextView(this);
        centerToast.setTextColor(Color.WHITE);
        centerToast.setTextSize(22);
        centerToast.setTypeface(null, Typeface.BOLD);
        centerToast.setGravity(Gravity.CENTER);
        centerToast.setPadding(dp(24), dp(12), dp(24), dp(12));
        centerToast.setBackground(makeBox(0xCC000000, C_ACCENT, 30, 2));
        centerToast.setVisibility(View.GONE);
        playerLayout.addView(centerToast, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        bufferText = new TextView(this);
        bufferText.setTextColor(Color.WHITE);
        bufferText.setTextSize(18);
        bufferText.setPadding(dp(18), dp(8), dp(18), dp(8));
        bufferText.setBackground(makeBox(0xAA000000, 0x00000000, 20, 0));
        bufferText.setVisibility(View.GONE);
        FrameLayout.LayoutParams bufLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bufLp.setMargins(0, dp(90), 0, 0);
        playerLayout.addView(bufferText, bufLp);

        osdOverlay = new FrameLayout(this);
        osdOverlay.setVisibility(View.GONE);

        // ---- Top bar: title ----
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.VERTICAL);
        topBar.setBackground(gradient(0xCC000000, 0x00000000));
        topBar.setPadding(dp(30), dp(18), dp(30), dp(36));
        nowPlayingTitle = new TextView(this);
        nowPlayingTitle.setTextColor(Color.WHITE);
        nowPlayingTitle.setTextSize(22);
        nowPlayingTitle.setTypeface(null, Typeface.BOLD);
        nowPlayingTitle.setSingleLine(true);
        topBar.addView(nowPlayingTitle);

        // ---- Bottom bar ----
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackground(gradient(0x00000000, 0xE6000000));
        bottomBar.setPadding(dp(30), dp(40), dp(30), dp(16));

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        timeCurrent = new TextView(this);
        timeCurrent.setText("00:00");
        timeCurrent.setTextColor(Color.WHITE);
        timeCurrent.setTextSize(15);
        timeCurrent.setTypeface(null, Typeface.BOLD);

        timeline = new TimelineView(this);
        timeline.setId(100);
        timeline.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekBy(-10000, event.getRepeatCount());
                    resetOsdTimer();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekBy(10000, event.getRepeatCount());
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

        timeTotal = new TextView(this);
        timeTotal.setText("00:00");
        timeTotal.setTextColor(C_TEXT2);
        timeTotal.setTextSize(15);

        seekRow.addView(timeCurrent);
        LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(0, dp(30), 1f);
        tlLp.setMargins(dp(12), 0, dp(12), 0);
        seekRow.addView(timeline, tlLp);
        seekRow.addView(timeTotal);
        bottomBar.addView(seekRow, new LinearLayout.LayoutParams(-1, -2));

        // Transport row: rewind / play-pause / forward
        LinearLayout transport = new LinearLayout(this);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(0, dp(8), 0, dp(6));

        IconView btnRew = new IconView(this, IconView.REW);
        btnRew.setId(103);
        btnRew.setOnClickListener(v -> {
            skipSeconds(-10);
            resetOsdTimer();
        });
        btnPlayPause = new IconView(this, IconView.PAUSE);
        btnPlayPause.setId(101);
        btnPlayPause.setOnClickListener(v -> {
            togglePlayPause();
            resetOsdTimer();
        });
        IconView btnFwd = new IconView(this, IconView.FWD);
        btnFwd.setId(104);
        btnFwd.setOnClickListener(v -> {
            skipSeconds(10);
            resetOsdTimer();
        });

        timeline.setNextFocusDownId(101);
        btnRew.setNextFocusUpId(100);
        btnPlayPause.setNextFocusUpId(100);
        btnFwd.setNextFocusUpId(100);

        transport.addView(btnRew, iconLp(46, 14));
        transport.addView(btnPlayPause, iconLp(58, 14));
        transport.addView(btnFwd, iconLp(46, 14));
        bottomBar.addView(transport, new LinearLayout.LayoutParams(-1, -2));

        // Options row
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER);

        chipAudio = makeChip("Audio");
        chipAudio.setOnClickListener(v -> showTrackDialog(true));
        chipSub = makeChip("Subtitles");
        chipSub.setOnClickListener(v -> showTrackDialog(false));
        chipAspect = makeChip("");
        chipAspect.setOnClickListener(v -> cycleAspect());
        chipZoom = makeChip("");
        chipZoom.setOnClickListener(v -> cycleZoom());
        chipSubSize = makeChip("");
        chipSubSize.setOnClickListener(v -> cycleSubSize());
        chipDecoder = makeChip("");
        chipDecoder.setOnClickListener(v -> cycleDecoder());

        chips.addView(chipAudio);
        chips.addView(chipSub);
        chips.addView(chipAspect);
        chips.addView(chipZoom);
        chips.addView(chipSubSize);
        chips.addView(chipDecoder);
        bottomBar.addView(chips, new LinearLayout.LayoutParams(-1, -2));

        osdOverlay.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        osdOverlay.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        playerLayout.addView(osdOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    // ===================== UI helpers =====================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams iconLp(int sizeDp, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.setMargins(dp(marginDp), 0, dp(marginDp), 0);
        return lp;
    }

    private GradientDrawable gradient(int top, int bottom) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
    }

    private GradientDrawable makeBox(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        if (strokeDp > 0) gd.setStroke(dp(strokeDp), stroke);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private TextView makeChip(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(13);
        t.setTypeface(null, Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(7), dp(14), dp(7));
        t.setFocusable(true);
        t.setClickable(true);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, makeBox(C_ACCENT, C_ACCENT, 18, 0));
        sld.addState(new int[]{android.R.attr.state_pressed}, makeBox(C_ACCENT, C_ACCENT, 18, 0));
        sld.addState(new int[]{}, makeBox(0x33FFFFFF, 0x00000000, 18, 0));
        t.setBackground(sld);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(4), dp(4), dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private void updateChips() {
        chipAspect.setText("Aspect: " + ASPECT_NAMES[aspectIdx]);
        chipZoom.setText("Zoom: " + ZOOM_NAMES[zoomIdx]);
        chipSubSize.setText("Sub size: " + SUB_NAMES[subSizeIdx]);
        chipDecoder.setText("Decoder: " + DECODER_NAMES[decoderMode]);
    }

    class VideoAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return videoItems.size();
        }

        @Override
        public Object getItem(int pos) {
            return videoItems.get(pos);
        }

        @Override
        public long getItemId(int pos) {
            return pos;
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            VideoItem item = videoItems.get(pos);
            boolean sel = (pos == selectedIndex);

            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setBackground(sel ? makeBox(C_CARD_SEL, C_ACCENT, 10, 2) : makeBox(C_CARD, 0xFF262626, 10, 1));

            View bar = new View(MainActivity.this);
            bar.setBackgroundColor(sel ? C_ACCENT : Color.TRANSPARENT);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(4), dp(36));
            barLp.setMargins(0, 0, dp(12), 0);
            card.addView(bar, barLp);

            LinearLayout col = new LinearLayout(MainActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(MainActivity.this);
            title.setText(item.title);
            title.setTextColor(sel ? C_ACCENT : Color.WHITE);
            title.setTextSize(18);
            title.setTypeface(null, Typeface.BOLD);
            title.setSingleLine(true);

            String timeStr = new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(item.timestamp));
            TextView meta = new TextView(MainActivity.this);
            meta.setText("Sent " + timeStr + "  -  " + item.url);
            meta.setTextColor(sel ? 0xFFE0E0E0 : 0xFF808080);
            meta.setTextSize(12);
            meta.setSingleLine(true);

            col.addView(title);
            col.addView(meta);
            card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

            long saved = getSavedPos(item.url);
            if (saved > 0) {
                card.addView(makeBadge("Resume " + formatDuration(saved)));
            }
            if (item.srt != null && !item.srt.isEmpty()) {
                card.addView(makeBadge("SUB"));
            }
            return card;
        }

        private TextView makeBadge(String text) {
            TextView b = new TextView(MainActivity.this);
            b.setText(text);
            b.setTextColor(C_ACCENT);
            b.setTextSize(11);
            b.setTypeface(null, Typeface.BOLD);
            b.setPadding(dp(10), dp(4), dp(10), dp(4));
            b.setBackground(makeBox(0xFF101010, C_ACCENT, 12, 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(dp(8), 0, 0, 0);
            b.setLayoutParams(lp);
            return b;
        }
    }

    // ===================== Video list polling =====================

    private void startPolling() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (homeLayout.getVisibility() == View.VISIBLE) fetchVideos();
                handler.postDelayed(this, 3000);
            }
        }, 1000);
    }

    private void fetchVideos() {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(DB_BASE + "/rooms/" + pairingCode + "/videos.json");
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String raw = sb.toString().trim();
                final List<VideoItem> fetched = new ArrayList<>();
                if (!raw.equals("null") && !raw.isEmpty()) {
                    JSONObject obj = new JSONObject(raw);
                    Iterator<String> keys = obj.keys();
                    while (keys.hasNext()) {
                        JSONObject itemObj = obj.getJSONObject(keys.next());
                        VideoItem item = new VideoItem();
                        item.url = itemObj.optString("url", "").trim();
                        item.title = cleanTitle(itemObj.optString("title", ""), item.url);
                        item.srt = itemObj.optString("srt", "");
                        item.timestamp = itemObj.optLong("timestamp", 0);
                        if (!item.url.isEmpty()) fetched.add(item);
                    }
                    Collections.sort(fetched, (a, b) -> Long.compare(b.timestamp, a.timestamp));
                }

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
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private String cleanTitle(String title, String url) {
        if (title != null && !title.trim().isEmpty() && !title.equals("Video")) return title.trim();
        try {
            String seg = Uri.parse(url).getLastPathSegment();
            if (seg != null && !seg.isEmpty()) return Uri.decode(seg);
        } catch (Exception ignored) {
        }
        return "Video";
    }

    // ===================== Playback =====================

    private void playVideo(VideoItem item) {
        aspectIdx = 0;
        zoomIdx = 0;
        updateChips();
        long saved = getSavedPos(item.url);
        showResumeToast = saved > 0;
        startMedia(item, saved);
    }

    private void restartCurrent() {
        if (currentItem == null) return;
        long pos = Math.max(0, mediaPlayer.getTime());
        showResumeToast = false;
        startMedia(currentItem, pos);
    }

    private void startMedia(VideoItem item, long startMs) {
        currentItem = item;
        resumeStartMs = startMs;
        resumeApplied = startMs <= 3000;
        voutCount = 0;

        homeLayout.setVisibility(View.GONE);
        playerLayout.setVisibility(View.VISIBLE);
        playerLayout.setKeepScreenOn(true);
        nowPlayingTitle.setText(item.title);
        timeline.setProgress(0f);
        timeCurrent.setText("00:00");
        timeTotal.setText("00:00");

        Media media = new Media(libVLC, Uri.parse(item.url));
        if (decoderMode == 0) {
            media.setHWDecoderEnabled(true, false);   // Auto: hardware if it works, otherwise software
        } else if (decoderMode == 1) {
            media.setHWDecoderEnabled(true, true);    // Force hardware
        } else {
            media.setHWDecoderEnabled(false, false);  // Software
            media.addOption(":avcodec-skiploopfilter=4");
            media.addOption(":avcodec-fast");
        }
        media.addOption(":network-caching=3000");
        media.addOption(":http-reconnect=true");
        media.addOption(":http-user-agent=VLC/3.0.20 LibVLC/3.0.20");
        media.addOption(":freetype-rel-fontsize=" + SUB_VALUES[subSizeIdx]);

        if (item.srt != null && !item.srt.isEmpty()) {
            try {
                File srtFile = new File(getCacheDir(), "sub.srt");
                FileOutputStream fos = new FileOutputStream(srtFile);
                fos.write(item.srt.getBytes(StandardCharsets.UTF_8));
                fos.close();
                media.addSlave(new Media.Slave(Media.Slave.Type.Subtitle, 4, Uri.fromFile(srtFile).toString()));
            } catch (Exception ignored) {
            }
        }

        mediaPlayer.setMedia(media);
        media.release();
        mediaPlayer.play();

        handler.removeCallbacks(watchdogRunnable);
        handler.postDelayed(watchdogRunnable, 9000);
        showOsd();
    }

    private void onPlayerEvent(int type, float buffering, int vouts) {
        switch (type) {
            case MediaPlayer.Event.Playing:
                if (!resumeApplied && resumeStartMs > 3000) {
                    resumeApplied = true;
                    mediaPlayer.setTime(resumeStartMs);
                    if (showResumeToast) showCenterToast("Resumed at " + formatDuration(resumeStartMs));
                }
                applyVideoSettings();
                bufferText.setVisibility(View.GONE);
                break;
            case MediaPlayer.Event.Vout:
                voutCount = Math.max(vouts, 0);
                applyVideoSettings();
                break;
            case MediaPlayer.Event.Buffering:
                if (buffering < 100f) {
                    bufferText.setText("Buffering " + (int) buffering + "%");
                    bufferText.setVisibility(View.VISIBLE);
                } else {
                    bufferText.setVisibility(View.GONE);
                }
                break;
            case MediaPlayer.Event.EndReached:
                if (currentItem != null) prefs.edit().remove(resumeKey(currentItem.url)).apply();
                stopPlayback();
                break;
            case MediaPlayer.Event.EncounteredError:
                if (decoderMode != 2 && currentItem != null) {
                    decoderMode = 2;
                    prefs.edit().putInt("decoder", decoderMode).apply();
                    updateChips();
                    showCenterToast("Error - trying Software decoder");
                    restartCurrent();
                } else {
                    showCenterToast("Cannot play this video");
                }
                break;
        }
    }

    private void applyVideoSettings() {
        try {
            mediaPlayer.setAspectRatio(ASPECT_VALUES[aspectIdx]);
            mediaPlayer.setVideoScale(ZOOM_VALUES[zoomIdx]);
        } catch (Exception ignored) {
        }
    }

    private void cycleAspect() {
        aspectIdx = (aspectIdx + 1) % ASPECT_NAMES.length;
        applyVideoSettings();
        updateChips();
        showCenterToast("Aspect: " + ASPECT_NAMES[aspectIdx]);
        resetOsdTimer();
    }

    private void cycleZoom() {
        zoomIdx = (zoomIdx + 1) % ZOOM_NAMES.length;
        applyVideoSettings();
        updateChips();
        showCenterToast("Zoom: " + ZOOM_NAMES[zoomIdx]);
        resetOsdTimer();
    }

    private void cycleSubSize() {
        subSizeIdx = (subSizeIdx + 1) % SUB_NAMES.length;
        prefs.edit().putInt("subsize", subSizeIdx).apply();
        updateChips();
        showCenterToast("Subtitle size: " + SUB_NAMES[subSizeIdx]);
        restartCurrent(); // size is applied when the media (re)starts, position is kept
    }

    private void cycleDecoder() {
        decoderMode = (decoderMode + 1) % DECODER_NAMES.length;
        prefs.edit().putInt("decoder", decoderMode).apply();
        updateChips();
        showCenterToast("Decoder: " + DECODER_NAMES[decoderMode]);
        restartCurrent();
    }

    private void showTrackDialog(final boolean isAudio) {
        final MediaPlayer.TrackDescription[] tracks = isAudio ? mediaPlayer.getAudioTracks() : mediaPlayer.getSpuTracks();
        if (tracks == null || tracks.length == 0) {
            showCenterToast(isAudio ? "No audio tracks" : "No subtitles");
            return;
        }
        int current = isAudio ? mediaPlayer.getAudioTrack() : mediaPlayer.getSpuTrack();
        String[] names = new String[tracks.length];
        int checked = -1;
        for (int i = 0; i < tracks.length; i++) {
            names[i] = tracks[i].name;
            if (tracks[i].id == current) checked = i;
        }
        handler.removeCallbacks(hideOsdRunnable);
        new AlertDialog.Builder(this)
                .setTitle(isAudio ? "Audio track" : "Subtitle track")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    if (isAudio) mediaPlayer.setAudioTrack(tracks[which].id);
                    else mediaPlayer.setSpuTrack(tracks[which].id);
                    d.dismiss();
                })
                .setOnDismissListener(d -> resetOsdTimer())
                .show();
    }

    private void togglePlayPause() {
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            btnPlayPause.setType(IconView.PLAY);
            showCenterToast("Paused");
        } else {
            mediaPlayer.play();
            btnPlayPause.setType(IconView.PAUSE);
            showCenterToast("Playing");
        }
    }

    private void skipSeconds(int deltaSec) {
        seekBy(deltaSec * 1000L, 0);
    }

    // Seeks are debounced: holding LEFT/RIGHT moves a target (faster the longer you hold),
    // and the player jumps once you stop. Much smoother on network streams.
    private void seekBy(long deltaMs, int repeat) {
        long length = mediaPlayer.getLength();
        if (length <= 0) return;
        if (pendingSeekTarget < 0) pendingSeekTarget = mediaPlayer.getTime();
        long mult = repeat > 12 ? 8 : (repeat > 5 ? 4 : (repeat > 2 ? 2 : 1));
        pendingSeekTarget += deltaMs * mult;
        if (pendingSeekTarget < 0) pendingSeekTarget = 0;
        if (pendingSeekTarget > length - 1000) pendingSeekTarget = Math.max(0, length - 1000);
        isSeeking = true;
        timeline.setProgress((float) pendingSeekTarget / (float) length);
        timeCurrent.setText(formatDuration(pendingSeekTarget));
        timeTotal.setText(formatDuration(length));
        showCenterToast(formatDuration(pendingSeekTarget) + " / " + formatDuration(length));
        handler.removeCallbacks(applySeekRunnable);
        handler.postDelayed(applySeekRunnable, 450);
    }

    private void stopPlayback() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.removeCallbacks(hideToastRunnable);
        handler.removeCallbacks(watchdogRunnable);
        handler.removeCallbacks(applySeekRunnable);
        pendingSeekTarget = -1;
        isSeeking = false;
        saveResume();
        centerToast.setVisibility(View.GONE);
        bufferText.setVisibility(View.GONE);
        mediaPlayer.stop();
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
        playerLayout.setKeepScreenOn(false);
        playerLayout.setVisibility(View.GONE);
        homeLayout.setVisibility(View.VISIBLE);
        currentItem = null;
        adapter.notifyDataSetChanged();
        listView.requestFocus();
    }

    // ===================== Resume =====================

    private String resumeKey(String url) {
        return "pos_" + Integer.toHexString(url.hashCode());
    }

    private long getSavedPos(String url) {
        return prefs.getLong(resumeKey(url), 0);
    }

    private void saveResume() {
        if (currentItem == null || mediaPlayer == null || isSeeking) return;
        long t = mediaPlayer.getTime();
        long len = mediaPlayer.getLength();
        if (len <= 0) return;
        if (t > 10000 && t < len * 0.95) {
            prefs.edit().putLong(resumeKey(currentItem.url), t).apply();
        } else if (t >= len * 0.95 || t <= 3000) {
            if (t >= len * 0.95) prefs.edit().remove(resumeKey(currentItem.url)).apply();
        }
    }

    // ===================== OSD =====================

    private void showCenterToast(String msg) {
        centerToast.setText(msg);
        centerToast.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideToastRunnable);
        handler.postDelayed(hideToastRunnable, 1300);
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
        handler.postDelayed(hideOsdRunnable, 5000);
    }

    private String formatDuration(long ms) {
        long totalSec = Math.max(0, ms) / 1000;
        long hrs = totalSec / 3600;
        long mins = (totalSec % 3600) / 60;
        long secs = totalSec % 60;
        if (hrs > 0) return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    // ===================== Remote control =====================

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;

        if (homeLayout.getVisibility() == View.VISIBLE && down) {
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

        if (playerLayout.getVisibility() == View.VISIBLE && down) {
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
            if (code == KeyEvent.KEYCODE_PROG_YELLOW) {
                cycleAspect();
                return true;
            }
            if (code == KeyEvent.KEYCODE_PROG_BLUE) {
                cycleZoom();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                    || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                togglePlayPause();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekBy(-10000, event.getRepeatCount());
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekBy(10000, event.getRepeatCount());
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
                stopPlayback();
                return true;
            }

            if (!isOsdVisible) {
                // Controls hidden: LEFT/RIGHT seek, OK pause/play, UP/DOWN/MENU show controls
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekBy(-10000, event.getRepeatCount());
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekBy(10000, event.getRepeatCount());
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                        || code == KeyEvent.KEYCODE_MENU) {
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
    protected void onPause() {
        super.onPause();
        if (playerLayout != null && playerLayout.getVisibility() == View.VISIBLE && mediaPlayer != null) {
            saveResume();
            mediaPlayer.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        mediaPlayer.setEventListener(null);
        mediaPlayer.stop();
        mediaPlayer.detachViews();
        mediaPlayer.release();
        libVLC.release();
    }
}
