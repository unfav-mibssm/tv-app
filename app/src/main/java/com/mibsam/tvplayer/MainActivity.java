package com.mibsam.tvplayer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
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
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.videolan.libvlc.Dialog;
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

    // Video scale / aspect. One value drives the picture layout (this is how VLC for Android does it).
    private static final MediaPlayer.ScaleType[] SCALE_VALUES = {
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,   // 0 best fit
            MediaPlayer.ScaleType.SURFACE_16_9,       // 1
            MediaPlayer.ScaleType.SURFACE_4_3,        // 2
            MediaPlayer.ScaleType.SURFACE_FILL,       // 3 stretch
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN, // 4 crop to fill
            MediaPlayer.ScaleType.SURFACE_ORIGINAL};  // 5 100%
    private static final String[] SCALE_LABELS = {"AUTO", "16:9", "4:3", "FILL", "CROP", "100%"};
    private static final String[] ASPECT_NAMES = {"Best fit", "16:9", "4:3", "Stretch to screen"};
    private static final int[] ASPECT_MAP = {0, 1, 2, 3};
    private static final String[] ZOOM_NAMES = {"Fit to screen", "Zoom to fill (crop)", "Original size"};
    private static final int[] ZOOM_MAP = {0, 4, 5};

    private static final String[] SPEED_NAMES = {"0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x"};
    private static final float[] SPEED_VALUES = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};

    // More buffer = smoother playback on slow internet (but a longer wait before the video starts)
    private static final String[] BUFFER_NAMES = {"Normal (3 s)", "Large (8 s)", "Huge (20 s)"};
    private static final int[] BUFFER_VALUES = {3000, 8000, 20000};

    interface PickListener {
        void onPick(int index);
    }

    private static final int REQ_LIVE = 7;
    private static final int LIVE_TIMEOUT_MS = 25000;
    private TextView liveButton;
    private boolean viewsAttached = false; // video surface connected to the player
    private boolean pendingLive = false;   // a channel was picked, play it once this screen is back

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
    private TextView infoToast;
    private TimelineView timeline;
    private GlyphButton btnPlayPause;
    private GlyphButton btnAspect;

    // VLC-style feedback icons (replace the old "Playing" / "Paused" texts)
    private GlyphButton iconCenter, iconRew, iconFwd;
    private SpinnerView spinner;
    private LinearLayout miniSeek;
    private TimelineView miniTimeline;
    private TextView miniCur, miniTot;

    // Popup menu (audio / subtitles / aspect / ...)
    private LinearLayout menuPanel;
    private boolean menuVisible = false;
    private View menuOpener;
    private final List<View> menuRows = new ArrayList<>();

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private final List<VideoItem> videoItems = new ArrayList<>();
    private VideoAdapter adapter;
    private int selectedIndex = 0;

    private boolean isOsdVisible = false;
    private boolean isSeeking = false;
    private boolean showRemaining = false;
    private long pendingSeekTarget = -1;
    private int tick = 0;

    private VideoItem currentItem;
    private long resumeStartMs = 0;
    private boolean resumeApplied = true;
    private boolean showResumeToast = false;
    private int voutCount = 0;

    private int decoderMode = 0;          // saved choice (Auto by default)
    private boolean softwareFallback = false; // temporary, only for the current video
    private int subSizeIdx = 1;
    private int scaleIdx = 0;
    private int speedIdx = 2;
    private int bufferIdx = 0;

    // Keep the user's chosen audio / subtitle track when the video restarts (size / decoder change)
    private boolean pendingRestore = false;
    private int restoreAudioId = -99;
    private int restoreSpuId = -99;
    private int restoreAttempt = 0;
    private volatile String lastVlcError = "";

    static class VideoItem {
        String title, url, srt;
        String hdUrl = "", audioUrl = "", source = ""; // YouTube: separate HD video + audio streams
        final List<String> qLabels = new ArrayList<>(), qUrls = new ArrayList<>();   // YouTube video qualities
        final List<String> aLabels = new ArrayList<>(), aUrls = new ArrayList<>();   // YouTube audio languages
        int qIdx = -1, aIdx = -1;
        boolean useBasic = false;                       // set when the HD pair fails -> use the standard stream
        long timestamp;
        boolean live = false;                           // IPTV channel
        String userAgent = "", referrer = "";           // some channels need these
    }

    // A dead stream often just keeps loading, so give up after a while
    private final Runnable liveTimeoutRunnable = () -> {
        if (currentItem != null && currentItem.live) {
            spinner.setVisibility(View.GONE);
            mediaPlayer.stop();
            showCenterToast("Channel unavailable - press UP / DOWN for another");
        }
    };

    private final Runnable hideOsdRunnable = this::hideOsd;
    private final Runnable hideToastRunnable = () -> infoToast.setVisibility(View.GONE);
    private final Runnable hideMiniRunnable = () -> miniSeek.setVisibility(View.GONE);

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

    private final Runnable restoreTracksRunnable = new Runnable() {
        @Override
        public void run() {
            if (!pendingRestore || currentItem == null) return;
            try {
                if (restoreAudioId != -99) mediaPlayer.setAudioTrack(restoreAudioId);
                if (restoreSpuId != -99) mediaPlayer.setSpuTrack(restoreSpuId);
            } catch (Exception ignored) {
            }
            restoreAttempt++;
            if (restoreAttempt < 3) handler.postDelayed(this, 1200);
            else pendingRestore = false;
        }
    };

    // If a video track exists but nothing is drawn (black screen + audio), use software decoding for this video.
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerLayout.getVisibility() != View.VISIBLE || currentItem == null) return;
            if (effectiveDecoder() != 2 && mediaPlayer.getVideoTracksCount() > 0 && voutCount == 0) {
                softwareFallback = true;
                showCenterToast("No picture - using software decoder");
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
                    updateTimes(time, length);
                }
                btnPlayPause.setType(mediaPlayer.isPlaying() ? GlyphButton.PAUSE : GlyphButton.PLAY);
                tick++;
                if (tick % 14 == 0) saveResume();
            }
            handler.postDelayed(this, 350);
        }
    };

    // ===================== Custom drawn views (no icon assets, works on Android 4.4) =====================

    class GlyphButton extends View {
        static final int BACK = 0, ASPECT = 1, ZOOM = 2, AA = 3, GEAR = 4, AUDIO = 5, CC = 6,
                REW = 7, FWD = 8, PLAY = 9, PAUSE = 10;
        private int type;
        private String label = "";
        private final boolean round, accent, bare;
        private final float den;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Path path = new Path();

        GlyphButton(Context c, int type, boolean round, boolean accent, boolean bare) {
            super(c);
            this.type = type;
            this.round = round;
            this.accent = accent;
            this.bare = bare;
            den = c.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            soft.setStyle(Paint.Style.FILL_AND_STROKE);
            soft.setStrokeJoin(Paint.Join.ROUND);
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTypeface(Typeface.DEFAULT_BOLD);
            if (!bare) {
                setFocusable(true);
                setClickable(true);
            }
        }

        void setType(int t) {
            if (t != type) {
                type = t;
                invalidate();
            }
        }

        void setLabel(String s) {
            if (!s.equals(label)) {
                label = s;
                invalidate();
            }
        }

        @Override
        protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
            invalidate();
        }

        private void centerText(Canvas c, String s, float x, float cy, float size) {
            txt.setTextSize(size);
            Paint.FontMetrics fm = txt.getFontMetrics();
            c.drawText(s, x, cy - (fm.ascent + fm.descent) / 2f, txt);
        }

        private void softPath(Canvas c, float r) {
            soft.setStrokeWidth(r * 2f);
            c.drawPath(path, soft);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f, m = Math.min(w, h);
            boolean f = isFocused() || isPressed();

            if (!bare) {
                float sw = den * 3f;
                rf.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                float rad = round ? m / 2f : m * 0.30f;
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(accent ? C_ACCENT : (f ? 0xFF3A2A12 : 0xB0202020));
                c.drawRoundRect(rf, rad, rad, fill);
                if (f) {
                    line.setStrokeWidth(sw);
                    line.setColor(accent ? Color.WHITE : C_ACCENT);
                    c.drawRoundRect(rf, rad, rad, line);
                }
            }

            int ink = (!bare && !accent && f) ? C_ACCENT : Color.WHITE;
            line.setColor(ink);
            line.setStrokeWidth(den * 2.2f);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(ink);
            soft.setColor(ink);
            txt.setColor(ink);
            path.reset();
            float u = m * 0.25f;

            switch (type) {
                case BACK:
                    c.drawLine(cx + u, cy, cx - u, cy, line);
                    path.moveTo(cx - u + u * 0.85f, cy - u * 0.85f);
                    path.lineTo(cx - u, cy);
                    path.lineTo(cx - u + u * 0.85f, cy + u * 0.85f);
                    c.drawPath(path, line);
                    break;
                case ASPECT:
                    rf.set(cx - u * 1.6f, cy - u * 1.05f, cx + u * 1.6f, cy + u * 0.95f);
                    c.drawRoundRect(rf, u * 0.3f, u * 0.3f, line);
                    c.drawLine(cx - u * 0.6f, cy + u * 1.4f, cx + u * 0.6f, cy + u * 1.4f, line);
                    centerText(c, label, cx, cy - u * 0.05f, u * (label.length() > 4 ? 0.7f : 0.85f));
                    break;
                case ZOOM:
                    c.drawCircle(cx - u * 0.25f, cy - u * 0.25f, u * 0.9f, line);
                    c.drawLine(cx + u * 0.4f, cy + u * 0.4f, cx + u * 1.15f, cy + u * 1.15f, line);
                    break;
                case AA:
                    centerText(c, "Aa", cx, cy, u * 1.9f);
                    break;
                case GEAR:
                    c.drawCircle(cx, cy, u * 0.65f, line);
                    c.drawCircle(cx, cy, u * 0.25f, line);
                    line.setStrokeWidth(den * 3.4f);
                    for (int i = 0; i < 8; i++) {
                        c.save();
                        c.rotate(i * 45f, cx, cy);
                        c.drawLine(cx, cy - u * 0.95f, cx, cy - u * 1.3f, line);
                        c.restore();
                    }
                    break;
                case AUDIO: {
                    float hr = u * 0.4f;
                    float lx = cx - u * 0.75f, ly = cy + u * 0.8f;
                    float rx = cx + u * 0.7f, ry = cy + u * 0.5f;
                    c.drawCircle(lx, ly, hr, fill);
                    c.drawCircle(rx, ry, hr, fill);
                    c.drawLine(lx + hr * 0.85f, ly, lx + hr * 0.85f, cy - u * 0.95f, line);
                    c.drawLine(rx + hr * 0.85f, ry, rx + hr * 0.85f, cy - u * 1.25f, line);
                    line.setStrokeWidth(den * 3.6f);
                    c.drawLine(lx + hr * 0.85f, cy - u * 0.95f, rx + hr * 0.85f, cy - u * 1.25f, line);
                    break;
                }
                case CC:
                    rf.set(cx - u * 1.3f, cy - u * 1.0f, cx + u * 1.3f, cy + u * 1.0f);
                    c.drawRoundRect(rf, u * 0.35f, u * 0.35f, line);
                    centerText(c, "CC", cx, cy, u * 1.0f);
                    break;
                case REW: {
                    float th = m * 0.20f, tw = m * 0.27f, r = m * 0.035f;
                    for (int i = 0; i < 2; i++) {
                        float tip = cx - tw + i * tw;
                        path.moveTo(tip + r, cy);
                        path.lineTo(tip + tw * 0.9f - r, cy - th + r);
                        path.lineTo(tip + tw * 0.9f - r, cy + th - r);
                        path.close();
                    }
                    softPath(c, r);
                    break;
                }
                case FWD: {
                    float th = m * 0.20f, tw = m * 0.27f, r = m * 0.035f;
                    for (int i = 0; i < 2; i++) {
                        float tip = cx + tw - i * tw;
                        path.moveTo(tip - r, cy);
                        path.lineTo(tip - tw * 0.9f + r, cy - th + r);
                        path.lineTo(tip - tw * 0.9f + r, cy + th - r);
                        path.close();
                    }
                    softPath(c, r);
                    break;
                }
                case PLAY: {
                    float wP = m * 0.34f, hP = m * 0.21f, r = m * 0.035f, sx = m * 0.025f;
                    path.moveTo(cx - wP / 2 + sx + r, cy - hP + r);
                    path.lineTo(cx - wP / 2 + sx + r, cy + hP - r);
                    path.lineTo(cx + wP / 2 + sx - r, cy);
                    path.close();
                    softPath(c, r);
                    break;
                }
                case PAUSE: {
                    float bw = m * 0.105f, gap = m * 0.13f, bh = m * 0.40f;
                    float rad = bw * 0.4f;
                    rf.set(cx - gap / 2 - bw, cy - bh / 2, cx - gap / 2, cy + bh / 2);
                    c.drawRoundRect(rf, rad, rad, fill);
                    rf.set(cx + gap / 2, cy - bh / 2, cx + gap / 2 + bw, cy + bh / 2);
                    c.drawRoundRect(rf, rad, rad, fill);
                    break;
                }
            }
        }
    }

    class SpinnerView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float angle = 0f;

        SpinnerView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), m = Math.min(w, h);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x99000000);
            c.drawCircle(w / 2f, h / 2f, m / 2f, p);
            float inset = m * 0.24f;
            r.set(w / 2f - m / 2f + inset, h / 2f - m / 2f + inset, w / 2f + m / 2f - inset, h / 2f + m / 2f - inset);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(4));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0x33FFFFFF);
            c.drawArc(r, 0, 360, false, p);
            p.setColor(C_ACCENT);
            c.drawArc(r, angle, 100, false, p);
            angle = (angle + 9f) % 360f;
            if (getVisibility() == VISIBLE) postInvalidateOnAnimation();
        }
    }

    class RadioDot extends View {
        private final boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        RadioDot(Context c, boolean on) {
            super(c);
            this.on = on;
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f - dp(2);
            if (on) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(C_ACCENT);
                c.drawCircle(cx, cy, r, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(0xFF8C7A66);
                c.drawCircle(cx, cy, r, p);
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
            float h = dp(f ? 6 : 4);
            float thumbR = dp(f ? 10 : 7);
            float cy = getHeight() / 2f;
            float left = thumbR, right = getWidth() - thumbR;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66FFFFFF);
            rect.set(left, cy - h / 2, right, cy + h / 2);
            c.drawRoundRect(rect, h / 2, h / 2, p);
            float x = left + (right - left) * progress;
            p.setColor(C_ACCENT);
            rect.set(left, cy - h / 2, x, cy + h / 2);
            c.drawRoundRect(rect, h / 2, h / 2, p);
            c.drawCircle(x, cy, thumbR, p);
            if (f) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(Color.WHITE);
                c.drawCircle(x, cy, thumbR, p);
            }
        }
    }

    // ===================== Activity =====================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("tvcast", MODE_PRIVATE);
        // "decoder_v2": old saved values (from the previous version's automatic fallback) are ignored -> Auto
        decoderMode = prefs.getInt("decoder_v2", 0);
        subSizeIdx = prefs.getInt("subsize", 1);
        showRemaining = prefs.getBoolean("remaining", false);
        bufferIdx = Math.max(0, Math.min(BUFFER_VALUES.length - 1, prefs.getInt("buffer", 0)));
        pairingCode = String.valueOf(1000 + new Random().nextInt(9000));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_BG);

        buildHome();
        buildPlayer();

        root.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));
        root.addView(playerLayout, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        initVlc();
        updateGlyphs();
        startPolling();
        handler.post(progressRunnable);
    }

    // The subtitle size is a LibVLC-wide option, so changing it means building a fresh LibVLC (VLC does the same).
    private void initVlc() {
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=3000");
        options.add("--freetype-rel-fontsize=" + SUB_VALUES[subSizeIdx]);
        libVLC = new LibVLC(this, options);

        // VLC asks "Insecure site, accept the certificate?" when a server's certificate is not trusted.
        // Old TVs (Android 4.4) do not know newer certificate authorities, so without an answer VLC refuses
        // the stream ("cannot play"). Accept it automatically. Also remember VLC's own error text.
        Dialog.setCallbacks(libVLC, new Dialog.Callbacks() {
            @Override
            public void onDisplay(Dialog.ErrorMessage dialog) {
                lastVlcError = dialog.getText() != null ? dialog.getText() : "";
            }

            @Override
            public void onDisplay(Dialog.LoginDialog dialog) {
                dialog.dismiss();
            }

            @Override
            public void onDisplay(Dialog.QuestionDialog dialog) {
                dialog.postAction(1); // 1 = "Accept"
            }

            @Override
            public void onDisplay(Dialog.ProgressDialog dialog) {
            }

            @Override
            public void onCanceled(Dialog dialog) {
            }

            @Override
            public void onProgressUpdate(Dialog.ProgressDialog dialog) {
            }
        });

        mediaPlayer = new MediaPlayer(libVLC);
        // 3rd argument = true: enables the subtitle surface (needed to see subtitles)
        mediaPlayer.attachViews(videoLayout, null, true, false);
        viewsAttached = true;
        mediaPlayer.setEventListener(event -> {
            final int type = event.type;
            final float buf = (type == MediaPlayer.Event.Buffering) ? event.getBuffering() : 100f;
            final int vouts = (type == MediaPlayer.Event.Vout) ? (int) event.getVoutCount() : -1;
            handler.post(() -> onPlayerEvent(type, buf, vouts));
        });
    }

    private void releaseVlc() {
        try {
            mediaPlayer.setEventListener(null);
            mediaPlayer.stop();
            viewsAttached = false;
            mediaPlayer.detachViews();
            mediaPlayer.release();
            libVLC.release();
        } catch (Exception ignored) {
        }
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
        subHint.setText("UP / DOWN  select      OK  play      LEFT  Live TV");
        subHint.setTextColor(0xFF707070);
        subHint.setTextSize(13);
        subHint.setGravity(Gravity.CENTER);

        sidebar.addView(appName);
        sidebar.addView(hint);
        sidebar.addView(urlText);
        sidebar.addView(codeLabel);
        sidebar.addView(codeView);
        sidebar.addView(subHint);

        liveButton = new TextView(this);
        liveButton.setText("LIVE TV");
        liveButton.setTextColor(Color.WHITE);
        liveButton.setTextSize(18);
        liveButton.setTypeface(null, Typeface.BOLD);
        liveButton.setGravity(Gravity.CENTER);
        liveButton.setPadding(dp(28), dp(10), dp(28), dp(10));
        liveButton.setFocusable(true);
        liveButton.setClickable(true);
        StateListDrawable liveBg = new StateListDrawable();
        liveBg.addState(new int[]{android.R.attr.state_focused}, makeBox(C_ACCENT, Color.WHITE, 12, 2));
        liveBg.addState(new int[]{}, makeBox(0xFF101010, C_ACCENT, 12, 1));
        liveButton.setBackground(liveBg);
        liveButton.setOnClickListener(v -> openLiveTv());
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(-2, -2);
        liveLp.setMargins(0, dp(18), 0, 0);
        sidebar.addView(liveButton, liveLp);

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

    private LinearLayout.LayoutParams btnLp(int wDp, int hDp, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(wDp), dp(hDp));
        lp.setMargins(dp(marginDp), 0, dp(marginDp), 0);
        return lp;
    }

    private GlyphButton makeFlashIcon(int type) {
        GlyphButton g = new GlyphButton(this, type, true, false, false);
        g.setFocusable(false);
        g.setClickable(false);
        g.setVisibility(View.GONE);
        return g;
    }

    private void buildPlayer() {
        playerLayout = new FrameLayout(this);
        playerLayout.setBackgroundColor(Color.BLACK);
        playerLayout.setVisibility(View.GONE);

        videoLayout = new VLCVideoLayout(this);
        videoLayout.setOnClickListener(v -> toggleOsd());
        playerLayout.addView(videoLayout, new FrameLayout.LayoutParams(-1, -1));

        // Buffering spinner
        spinner = new SpinnerView(this);
        spinner.setVisibility(View.GONE);
        playerLayout.addView(spinner, new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER));

        // Feedback icons: play/pause in the middle, rewind / forward on the sides (like VLC)
        iconCenter = makeFlashIcon(GlyphButton.PAUSE);
        playerLayout.addView(iconCenter, new FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER));
        iconRew = makeFlashIcon(GlyphButton.REW);
        FrameLayout.LayoutParams rewLp = new FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER_VERTICAL | Gravity.LEFT);
        rewLp.setMargins(dp(150), 0, 0, 0);
        playerLayout.addView(iconRew, rewLp);
        iconFwd = makeFlashIcon(GlyphButton.FWD);
        FrameLayout.LayoutParams fwdLp = new FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        fwdLp.setMargins(0, 0, dp(150), 0);
        playerLayout.addView(iconFwd, fwdLp);

        // Small info pill (aspect, speed, resume ...)
        infoToast = new TextView(this);
        infoToast.setTextColor(Color.WHITE);
        infoToast.setTextSize(16);
        infoToast.setTypeface(null, Typeface.BOLD);
        infoToast.setGravity(Gravity.CENTER);
        infoToast.setPadding(dp(20), dp(9), dp(20), dp(9));
        infoToast.setBackground(makeBox(0xCC000000, 0x00000000, 24, 0));
        infoToast.setVisibility(View.GONE);
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        toastLp.setMargins(0, dp(96), 0, 0);
        playerLayout.addView(infoToast, toastLp);

        // Mini seek bar: shown while seeking with the controls hidden
        miniSeek = new LinearLayout(this);
        miniSeek.setOrientation(LinearLayout.HORIZONTAL);
        miniSeek.setGravity(Gravity.CENTER_VERTICAL);
        miniSeek.setBackground(gradient(0x00000000, 0xB0000000));
        miniSeek.setPadding(dp(36), dp(26), dp(36), dp(18));
        miniSeek.setVisibility(View.GONE);
        miniCur = new TextView(this);
        miniCur.setTextColor(Color.WHITE);
        miniCur.setTextSize(16);
        miniTimeline = new TimelineView(this);
        miniTimeline.setFocusable(false);
        miniTimeline.setFocusableInTouchMode(false);
        miniTot = new TextView(this);
        miniTot.setTextColor(0xFFCCCCCC);
        miniTot.setTextSize(16);
        miniSeek.addView(miniCur);
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(0, dp(26), 1f);
        mtLp.setMargins(dp(14), 0, dp(14), 0);
        miniSeek.addView(miniTimeline, mtLp);
        miniSeek.addView(miniTot);
        playerLayout.addView(miniSeek, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        osdOverlay = new FrameLayout(this);
        osdOverlay.setVisibility(View.GONE);

        // ---------- Top bar: [back] | title ........ [aspect] [zoom] [Aa] [settings] ----------
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(gradient(0xB0000000, 0x00000000));
        topBar.setPadding(dp(28), dp(18), dp(28), dp(34));

        GlyphButton btnBack = new GlyphButton(this, GlyphButton.BACK, false, false, false);
        btnBack.setId(201);
        btnBack.setOnClickListener(v -> stopPlayback());
        topBar.addView(btnBack, btnLp(60, 50, 0));

        View divider = new View(this);
        divider.setBackgroundColor(0x66FFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(dp(1), dp(28));
        divLp.setMargins(dp(16), 0, dp(16), 0);
        topBar.addView(divider, divLp);

        nowPlayingTitle = new TextView(this);
        nowPlayingTitle.setTextColor(Color.WHITE);
        nowPlayingTitle.setTextSize(22);
        nowPlayingTitle.setSingleLine(true);
        nowPlayingTitle.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(nowPlayingTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        btnAspect = new GlyphButton(this, GlyphButton.ASPECT, false, false, false);
        btnAspect.setId(202);
        btnAspect.setOnClickListener(v -> openAspectMenu());
        GlyphButton btnZoom = new GlyphButton(this, GlyphButton.ZOOM, false, false, false);
        btnZoom.setId(203);
        btnZoom.setOnClickListener(v -> openZoomMenu());
        GlyphButton btnAa = new GlyphButton(this, GlyphButton.AA, false, false, false);
        btnAa.setId(204);
        btnAa.setOnClickListener(v -> openSubSizeMenu());
        GlyphButton btnGear = new GlyphButton(this, GlyphButton.GEAR, false, false, false);
        btnGear.setId(205);
        btnGear.setOnClickListener(v -> openSettingsMenu());

        topBar.addView(btnAspect, btnLp(60, 50, 5));
        topBar.addView(btnZoom, btnLp(60, 50, 5));
        topBar.addView(btnAa, btnLp(60, 50, 5));
        topBar.addView(btnGear, btnLp(60, 50, 5));

        // ---------- Bottom bar ----------
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackground(gradient(0x00000000, 0xD0000000));
        bottomBar.setPadding(dp(28), dp(46), dp(28), dp(16));

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        timeCurrent = new TextView(this);
        timeCurrent.setText("00:00");
        timeCurrent.setTextColor(Color.WHITE);
        timeCurrent.setTextSize(16);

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

        // OK on this label: switch between total time (44:20) and remaining time (-31:46)
        timeTotal = new TextView(this);
        timeTotal.setId(211);
        timeTotal.setText("00:00");
        timeTotal.setTextColor(Color.WHITE);
        timeTotal.setTextSize(16);
        timeTotal.setGravity(Gravity.CENTER);
        timeTotal.setMinWidth(dp(76));
        timeTotal.setPadding(dp(8), dp(4), dp(8), dp(4));
        timeTotal.setFocusable(true);
        timeTotal.setClickable(true);
        StateListDrawable ttBg = new StateListDrawable();
        ttBg.addState(new int[]{android.R.attr.state_focused}, makeBox(0x55FF8800, C_ACCENT, 10, 2));
        ttBg.addState(new int[]{}, makeBox(0x00000000, 0x00000000, 10, 0));
        timeTotal.setBackground(ttBg);
        timeTotal.setOnClickListener(v -> {
            showRemaining = !showRemaining;
            prefs.edit().putBoolean("remaining", showRemaining).apply();
            long len = mediaPlayer.getLength();
            if (len > 0) updateTimes(isSeeking && pendingSeekTarget >= 0 ? pendingSeekTarget : mediaPlayer.getTime(), len);
            resetOsdTimer();
        });

        seekRow.addView(timeCurrent);
        LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(0, dp(28), 1f);
        tlLp.setMargins(dp(14), 0, dp(10), 0);
        seekRow.addView(timeline, tlLp);
        seekRow.addView(timeTotal);
        bottomBar.addView(seekRow, new LinearLayout.LayoutParams(-1, -2));

        // Controls row: [audio][cc]  .....  [rew] (pause) [fwd]  .....
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(0, dp(8), 0, 0);

        LinearLayout leftGroup = new LinearLayout(this);
        leftGroup.setOrientation(LinearLayout.HORIZONTAL);
        leftGroup.setGravity(Gravity.CENTER_VERTICAL | Gravity.LEFT);
        GlyphButton btnAudio = new GlyphButton(this, GlyphButton.AUDIO, false, false, false);
        btnAudio.setId(206);
        btnAudio.setOnClickListener(v -> openTrackMenu(true));
        GlyphButton btnCc = new GlyphButton(this, GlyphButton.CC, false, false, false);
        btnCc.setId(207);
        btnCc.setOnClickListener(v -> openTrackMenu(false));
        leftGroup.addView(btnAudio, btnLp(66, 52, 0));
        leftGroup.addView(btnCc, btnLp(66, 52, 12));

        LinearLayout centerGroup = new LinearLayout(this);
        centerGroup.setOrientation(LinearLayout.HORIZONTAL);
        centerGroup.setGravity(Gravity.CENTER);
        GlyphButton btnRew = new GlyphButton(this, GlyphButton.REW, false, false, false);
        btnRew.setId(208);
        btnRew.setOnClickListener(v -> {
            skipSeconds(-10);
            resetOsdTimer();
        });
        btnPlayPause = new GlyphButton(this, GlyphButton.PAUSE, true, true, false);
        btnPlayPause.setId(209);
        btnPlayPause.setOnClickListener(v -> {
            togglePlayPause();
            resetOsdTimer();
        });
        GlyphButton btnFwd = new GlyphButton(this, GlyphButton.FWD, false, false, false);
        btnFwd.setId(210);
        btnFwd.setOnClickListener(v -> {
            skipSeconds(10);
            resetOsdTimer();
        });
        centerGroup.addView(btnRew, btnLp(74, 52, 14));
        centerGroup.addView(btnPlayPause, btnLp(72, 72, 14));
        centerGroup.addView(btnFwd, btnLp(74, 52, 14));

        controls.addView(leftGroup, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(centerGroup, new LinearLayout.LayoutParams(-2, -2));
        controls.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        bottomBar.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        // Focus navigation
        timeline.setNextFocusUpId(202);
        timeline.setNextFocusDownId(209);
        btnBack.setNextFocusDownId(100);
        btnAspect.setNextFocusDownId(100);
        btnZoom.setNextFocusDownId(100);
        btnAa.setNextFocusDownId(100);
        btnGear.setNextFocusDownId(100);
        btnAudio.setNextFocusUpId(100);
        btnCc.setNextFocusUpId(100);
        btnRew.setNextFocusUpId(100);
        btnPlayPause.setNextFocusUpId(100);
        btnFwd.setNextFocusUpId(211);
        timeTotal.setNextFocusLeftId(100);
        timeTotal.setNextFocusDownId(210);

        osdOverlay.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        osdOverlay.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        playerLayout.addView(osdOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    // ===================== UI helpers =====================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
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

    private void updateGlyphs() {
        if (btnAspect != null) btnAspect.setLabel(SCALE_LABELS[scaleIdx]);
    }

    private void updateTimes(long t, long len) {
        timeCurrent.setText(formatDuration(t));
        timeTotal.setText(showRemaining ? "-" + formatDuration(Math.max(0, len - t)) : formatDuration(len));
    }

    // Briefly show a round icon (and fade it out), like the VLC play / pause / seek feedback
    private void flash(final View v) {
        Object old = v.getTag();
        if (old instanceof Runnable) handler.removeCallbacks((Runnable) old);
        boolean shown = v.getVisibility() == View.VISIBLE && v.getAlpha() > 0.5f;
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        v.setAlpha(1f);
        if (!shown) {
            v.setScaleX(0.8f);
            v.setScaleY(0.8f);
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
        } else {
            v.setScaleX(1f);
            v.setScaleY(1f);
        }
        Runnable r = () -> v.animate().alpha(0f).setDuration(280)
                .withEndAction(() -> v.setVisibility(View.GONE)).start();
        v.setTag(r);
        handler.postDelayed(r, 650);
    }

    private void showMiniSeek(long t, long len) {
        miniSeek.setVisibility(View.VISIBLE);
        miniTimeline.setProgress(len > 0 ? (float) t / (float) len : 0f);
        miniCur.setText(formatDuration(t));
        miniTot.setText(formatDuration(len));
        handler.removeCallbacks(hideMiniRunnable);
        handler.postDelayed(hideMiniRunnable, 1600);
    }

    // ===================== Popup menus (like the VLC audio / subtitle panels) =====================

    private void showMenu(String title, int iconType, String[] labels, int selected, boolean fromTop,
                          final PickListener listener) {
        hideMenu(false);
        if (menuOpener == null) menuOpener = getCurrentFocus();

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(makeBox(0xF2261B10, 0xFF3D2B17, 16, 1));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.setMinimumWidth(dp(300));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(6), 0, 0, 0);
        head.addView(new GlyphButton(this, iconType, false, false, true), new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView ht = new TextView(this);
        ht.setText(title);
        ht.setTextColor(Color.WHITE);
        ht.setTextSize(20);
        ht.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(-2, -2);
        htLp.setMargins(dp(12), 0, 0, 0);
        head.addView(ht, htLp);
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        View div = new View(this);
        div.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(-1, 1);
        divLp.setMargins(0, dp(10), 0, dp(8));
        panel.addView(div, divLp);

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        menuRows.clear();
        for (int i = 0; i < labels.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), 0, dp(12), 0);
            row.setFocusable(true);
            row.setClickable(true);
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_focused}, makeBox(0x40FF8800, C_ACCENT, 10, 2));
            bg.addState(new int[]{android.R.attr.state_pressed}, makeBox(0x40FF8800, C_ACCENT, 10, 2));
            bg.addState(new int[]{}, makeBox(0x00000000, 0x00000000, 10, 0));
            row.setBackground(bg);

            row.addView(new RadioDot(this, i == selected), new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(17);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, -2, 1f);
            tvLp.setMargins(dp(14), 0, 0, 0);
            row.addView(tv, tvLp);

            final int idx = i;
            row.setOnClickListener(v -> {
                hideMenu(false);
                listener.onPick(idx);
                if (!menuVisible) restoreOpenerFocus();
            });
            rows.addView(row, new LinearLayout.LayoutParams(-1, dp(46)));
            menuRows.add(row);
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(rows, new ViewGroup.LayoutParams(-1, -2));
        panel.addView(sv, new LinearLayout.LayoutParams(-1, Math.min(labels.length * dp(46), dp(276))));

        FrameLayout.LayoutParams lp;
        if (fromTop) {
            lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
            lp.setMargins(0, dp(92), dp(30), 0);
        } else {
            lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
            lp.setMargins(dp(30), 0, 0, dp(160));
        }
        osdOverlay.addView(panel, lp);
        menuPanel = panel;
        menuVisible = true;
        handler.removeCallbacks(hideOsdRunnable);
        if (!menuRows.isEmpty()) menuRows.get(selected >= 0 && selected < menuRows.size() ? selected : 0).requestFocus();
    }

    private void hideMenu(boolean restoreFocus) {
        if (menuPanel != null) {
            osdOverlay.removeView(menuPanel);
            menuPanel = null;
        }
        menuVisible = false;
        menuRows.clear();
        if (restoreFocus) restoreOpenerFocus();
    }

    private void restoreOpenerFocus() {
        if (menuOpener != null) menuOpener.requestFocus();
        menuOpener = null;
        resetOsdTimer();
    }

    private void moveMenuFocus(int dir) {
        if (menuRows.isEmpty()) return;
        int cur = 0;
        for (int i = 0; i < menuRows.size(); i++) {
            if (menuRows.get(i).isFocused()) cur = i;
        }
        int next = Math.max(0, Math.min(menuRows.size() - 1, cur + dir));
        menuRows.get(next).requestFocus();
    }

    private void openTrackMenu(final boolean isAudio) {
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
        showMenu(isAudio ? "Audio" : "Subtitles", isAudio ? GlyphButton.AUDIO : GlyphButton.CC,
                names, checked, false, which -> {
                    pendingRestore = false; // user chose by hand: stop auto-restoring old choice
                    handler.removeCallbacks(restoreTracksRunnable);
                    if (isAudio) mediaPlayer.setAudioTrack(tracks[which].id);
                    else mediaPlayer.setSpuTrack(tracks[which].id);
                });
    }

    private int indexOf(int[] map, int v) {
        for (int i = 0; i < map.length; i++) if (map[i] == v) return i;
        return -1;
    }

    private void openAspectMenu() {
        showMenu("Aspect ratio", GlyphButton.ASPECT, ASPECT_NAMES, indexOf(ASPECT_MAP, scaleIdx), true, i -> {
            scaleIdx = ASPECT_MAP[i];
            applyVideoSettings();
            updateGlyphs();
            showCenterToast(ASPECT_NAMES[i]);
        });
    }

    private void openZoomMenu() {
        showMenu("Zoom", GlyphButton.ZOOM, ZOOM_NAMES, indexOf(ZOOM_MAP, scaleIdx), true, i -> {
            scaleIdx = ZOOM_MAP[i];
            applyVideoSettings();
            updateGlyphs();
            showCenterToast(ZOOM_NAMES[i]);
        });
    }

    private void openSubSizeMenu() {
        showMenu("Subtitle size", GlyphButton.AA, SUB_NAMES, subSizeIdx, true, this::applySubtitleSize);
    }

    private void openSettingsMenu() {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        VideoItem it = currentItem;

        // YouTube options first (only for YouTube videos)
        if (it != null && it.qUrls.size() > 1) {
            String q = (it.qIdx >= 0 && it.qIdx < it.qLabels.size()) ? it.qLabels.get(it.qIdx) : "Auto";
            labels.add("Video quality: " + q);
            actions.add(this::openQualityMenu);
        }
        if (it != null && it.aUrls.size() > 1) {
            String a = (it.aIdx >= 0 && it.aIdx < it.aLabels.size()) ? it.aLabels.get(it.aIdx) : "Default";
            labels.add("Audio language: " + a);
            actions.add(this::openYtAudioMenu);
        }
        labels.add("Network buffer: " + BUFFER_NAMES[bufferIdx]);
        actions.add(this::openBufferMenu);
        labels.add("Decoder: " + DECODER_NAMES[decoderMode]);
        actions.add(this::openDecoderMenu);
        labels.add("Playback speed: " + SPEED_NAMES[speedIdx]);
        actions.add(this::openSpeedMenu);

        showMenu("Settings", GlyphButton.GEAR, labels.toArray(new String[0]), -1, true, i -> actions.get(i).run());
    }

    // Restart at the same spot without trying to restore the old audio/subtitle track
    private void restartFresh() {
        if (currentItem == null) return;
        long pos = Math.max(0, mediaPlayer.getTime());
        pendingRestore = false;
        showResumeToast = false;
        startMedia(currentItem, pos);
    }

    private void openQualityMenu() {
        final VideoItem it = currentItem;
        if (it == null || it.qUrls.isEmpty()) return;
        showMenu("Video quality", GlyphButton.GEAR, it.qLabels.toArray(new String[0]), it.qIdx, true, i -> {
            if (i == it.qIdx && !it.useBasic) return;
            it.qIdx = i;
            it.hdUrl = it.qUrls.get(i);
            it.useBasic = false;
            showCenterToast("Quality " + it.qLabels.get(i));
            restartFresh();
        });
    }

    private void openYtAudioMenu() {
        final VideoItem it = currentItem;
        if (it == null || it.aUrls.isEmpty()) return;
        showMenu("Audio language", GlyphButton.AUDIO, it.aLabels.toArray(new String[0]), it.aIdx, true, i -> {
            if (i == it.aIdx) return;
            it.aIdx = i;
            it.audioUrl = it.aUrls.get(i);
            showCenterToast(it.aLabels.get(i));
            restartFresh();
        });
    }

    private void openBufferMenu() {
        showMenu("Network buffer", GlyphButton.GEAR, BUFFER_NAMES, bufferIdx, true, i -> {
            if (i == bufferIdx) return;
            bufferIdx = i;
            prefs.edit().putInt("buffer", bufferIdx).apply();
            showCenterToast("Buffer: " + BUFFER_NAMES[i]);
            restartCurrent();
        });
    }

    private void openDecoderMenu() {
        showMenu("Decoder", GlyphButton.GEAR, DECODER_NAMES, decoderMode, true, i -> {
            if (i == decoderMode && !softwareFallback) return;
            decoderMode = i;
            softwareFallback = false;
            prefs.edit().putInt("decoder_v2", decoderMode).apply();
            showCenterToast("Decoder: " + DECODER_NAMES[i]);
            restartCurrent();
        });
    }

    private void openSpeedMenu() {
        showMenu("Playback speed", GlyphButton.GEAR, SPEED_NAMES, speedIdx, true, i -> {
            speedIdx = i;
            applyVideoSettings();
            showCenterToast("Speed " + SPEED_NAMES[i]);
        });
    }

    // ===================== Home list =====================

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
            if ("youtube".equals(item.source)) {
                card.addView(makeBadge("YouTube"));
            }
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
                        item.hdUrl = itemObj.optString("hdUrl", "").trim();
                        item.audioUrl = itemObj.optString("audioUrl", "").trim();
                        item.source = itemObj.optString("source", "");
                        item.qIdx = itemObj.optInt("qi", -1);
                        item.aIdx = itemObj.optInt("ai", -1);
                        JSONArray qa = itemObj.optJSONArray("qualities");
                        if (qa != null) {
                            for (int k = 0; k < qa.length(); k++) {
                                JSONObject o = qa.optJSONObject(k);
                                if (o == null || o.optString("u", "").isEmpty()) continue;
                                item.qUrls.add(o.optString("u"));
                                item.qLabels.add(o.optString("h", "?") + "p");
                            }
                        }
                        JSONArray aa = itemObj.optJSONArray("audios");
                        if (aa != null) {
                            for (int k = 0; k < aa.length(); k++) {
                                JSONObject o = aa.optJSONObject(k);
                                if (o == null || o.optString("u", "").isEmpty()) continue;
                                item.aUrls.add(o.optString("u"));
                                item.aLabels.add(o.optString("n", "Track " + (k + 1)));
                            }
                        }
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
                    if (wasEmpty && !videoItems.isEmpty() && !liveButton.isFocused()) {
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

    // ===================== Live TV =====================

    private void openLiveTv() {
        startActivityForResult(new Intent(this, IptvActivity.class), REQ_LIVE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_LIVE && result == RESULT_OK) pendingLive = true;
    }

    // Android destroys the video surface when another screen covers this one. Without
    // reconnecting it, the next video has sound but a black picture.
    @Override
    protected void onStart() {
        super.onStart();
        if (mediaPlayer != null && !viewsAttached) {
            mediaPlayer.attachViews(videoLayout, null, true, false);
            viewsAttached = true;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mediaPlayer != null && viewsAttached) {
            mediaPlayer.detachViews();
            viewsAttached = false;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingLive) {
            pendingLive = false;
            playChannel(IptvActivity.playingIndex);
        }
    }

    private void playChannel(int index) {
        int n = IptvActivity.playing.size();
        if (n == 0) return;
        IptvActivity.playingIndex = ((index % n) + n) % n;
        M3u.Channel c = IptvActivity.playing.get(IptvActivity.playingIndex);
        VideoItem item = new VideoItem();
        item.title = c.name;
        item.url = c.url;
        item.srt = "";
        item.live = true;
        item.userAgent = c.userAgent;
        item.referrer = c.referrer;
        scaleIdx = 0;
        speedIdx = 2;
        softwareFallback = false;
        pendingRestore = false;
        showResumeToast = false;
        lastVlcError = "";
        updateGlyphs();
        startMedia(item, 0);
    }

    // ===================== Playback =====================

    private int effectiveDecoder() {
        return softwareFallback ? 2 : decoderMode;
    }

    private void playVideo(VideoItem item) {
        scaleIdx = 0;
        speedIdx = 2;
        softwareFallback = false;
        pendingRestore = false;
        updateGlyphs();
        long saved = getSavedPos(item.url);
        showResumeToast = saved > 0;
        startMedia(item, saved);
    }

    // Remember which audio / subtitle track the person picked, so a restart does not reset them
    private void captureTracks() {
        restoreAudioId = -99;
        restoreSpuId = -99;
        if (mediaPlayer.getLength() <= 0) return;
        int a = mediaPlayer.getAudioTrack();
        if (a >= 0) restoreAudioId = a;
        MediaPlayer.TrackDescription[] spu = mediaPlayer.getSpuTracks();
        if (spu != null && spu.length > 0) restoreSpuId = mediaPlayer.getSpuTrack();
        pendingRestore = (restoreAudioId != -99 || restoreSpuId != -99);
    }

    private void restartCurrent() {
        if (currentItem == null) return;
        long pos = Math.max(0, mediaPlayer.getTime());
        captureTracks();
        showResumeToast = false;
        startMedia(currentItem, pos);
    }

    private void applySubtitleSize(int idx) {
        if (idx == subSizeIdx) return;
        subSizeIdx = idx;
        prefs.edit().putInt("subsize", subSizeIdx).apply();
        showCenterToast("Subtitle size: " + SUB_NAMES[idx]);
        if (currentItem == null) return;
        long pos = Math.max(0, mediaPlayer.getTime());
        captureTracks();
        releaseVlc();
        initVlc();               // new LibVLC with the new subtitle size
        showResumeToast = false;
        startMedia(currentItem, pos);
    }

    private void startMedia(VideoItem item, long startMs) {
        hideMenu(false);
        menuOpener = null;
        currentItem = item;
        if (item.live) startMs = 0; // live streams have no position to resume
        handler.removeCallbacks(liveTimeoutRunnable);
        if (item.live) handler.postDelayed(liveTimeoutRunnable, LIVE_TIMEOUT_MS);
        resumeStartMs = startMs;
        resumeApplied = startMs <= 3000;
        voutCount = 0;

        homeLayout.setVisibility(View.GONE);
        playerLayout.setVisibility(View.VISIBLE);
        playerLayout.setKeepScreenOn(true);
        nowPlayingTitle.setText(item.title);
        timeline.setProgress(0f);
        timeCurrent.setText("00:00");
        timeTotal.setText(showRemaining ? "-00:00" : "00:00");
        miniSeek.setVisibility(View.GONE);

        // YouTube items can carry a separate HD video stream + audio stream (played together)
        boolean useHd = !item.useBasic && !item.hdUrl.isEmpty();
        Media media = new Media(libVLC, Uri.parse(useHd ? item.hdUrl : item.url));
        int mode = effectiveDecoder();
        if (mode == 0) {
            media.setHWDecoderEnabled(true, false);   // Auto: hardware if it works, otherwise software
        } else if (mode == 1) {
            media.setHWDecoderEnabled(true, true);    // Force hardware
        } else {
            media.setHWDecoderEnabled(false, false);  // Software
            media.addOption(":avcodec-skiploopfilter=4");
            media.addOption(":avcodec-fast");
        }
        media.addOption(":network-caching=" + BUFFER_VALUES[bufferIdx]);
        media.addOption(":http-reconnect=true");
        media.addOption(":http-user-agent=" + (item.userAgent.isEmpty() ? "VLC/3.0.20 LibVLC/3.0.20" : item.userAgent));
        if (!item.referrer.isEmpty()) media.addOption(":http-referrer=" + item.referrer);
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

        if (useHd && !item.audioUrl.isEmpty()) {
            try {
                media.addSlave(new Media.Slave(Media.Slave.Type.Audio, 4, item.audioUrl));
            } catch (Exception ignored) {
            }
        }

        mediaPlayer.setMedia(media);
        media.release();
        mediaPlayer.play();

        handler.removeCallbacks(watchdogRunnable);
        handler.postDelayed(watchdogRunnable, 9000);
        handler.removeCallbacks(restoreTracksRunnable);
        if (pendingRestore) {
            restoreAttempt = 0;
            handler.postDelayed(restoreTracksRunnable, 1500);
        }
        if (item.live) {
            // Keep the controls hidden so UP / DOWN can change channels straight away
            osdOverlay.setVisibility(View.GONE);
            isOsdVisible = false;
            showCenterToast(item.title);
        } else {
            showOsd();
        }
    }

    private void onPlayerEvent(int type, float buffering, int vouts) {
        switch (type) {
            case MediaPlayer.Event.Playing:
                handler.removeCallbacks(liveTimeoutRunnable);
                if (!resumeApplied && resumeStartMs > 3000) {
                    resumeApplied = true;
                    mediaPlayer.setTime(resumeStartMs);
                    if (showResumeToast) showCenterToast("Resumed at " + formatDuration(resumeStartMs));
                }
                applyVideoSettings();
                spinner.setVisibility(View.GONE);
                break;
            case MediaPlayer.Event.Vout:
                voutCount = Math.max(vouts, 0);
                applyVideoSettings();
                break;
            case MediaPlayer.Event.Buffering:
                if (buffering < 100f) {
                    if (spinner.getVisibility() != View.VISIBLE) {
                        spinner.setVisibility(View.VISIBLE);
                        spinner.invalidate();
                    }
                } else {
                    spinner.setVisibility(View.GONE);
                }
                break;
            case MediaPlayer.Event.EndReached:
                if (currentItem != null && currentItem.live) {
                    handler.removeCallbacks(liveTimeoutRunnable);
                    spinner.setVisibility(View.GONE);
                    showCenterToast("Channel stopped - press UP / DOWN for another");
                    break;
                }
                if (currentItem != null) prefs.edit().remove(resumeKey(currentItem.url)).apply();
                stopPlayback();
                break;
            case MediaPlayer.Event.EncounteredError:
                if (currentItem != null && !currentItem.useBasic && !currentItem.hdUrl.isEmpty()
                        && !currentItem.url.isEmpty() && !currentItem.url.equals(currentItem.hdUrl)) {
                    currentItem.useBasic = true;
                    showCenterToast("HD failed - using standard quality");
                    restartCurrent();
                } else if (effectiveDecoder() != 2 && currentItem != null) {
                    softwareFallback = true;
                    showCenterToast("Error - trying software decoder");
                    restartCurrent();
                } else if (currentItem != null && currentItem.live) {
                    handler.removeCallbacks(liveTimeoutRunnable);
                    spinner.setVisibility(View.GONE);
                    showCenterToast("Channel unavailable - press UP / DOWN for another");
                } else {
                    String why = lastVlcError == null ? "" : lastVlcError.replace("\n", " ").trim();
                    if (why.length() > 110) why = why.substring(0, 110) + "...";
                    showCenterToast(why.isEmpty() ? "Cannot play this video" : "Cannot play: " + why);
                }
                break;
        }
    }

    private void applyVideoSettings() {
        try {
            mediaPlayer.setVideoScale(SCALE_VALUES[scaleIdx]);
            mediaPlayer.setRate(SPEED_VALUES[speedIdx]);
        } catch (Exception ignored) {
        }
    }

    private void togglePlayPause() {
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            btnPlayPause.setType(GlyphButton.PLAY);
            iconCenter.setType(GlyphButton.PAUSE);
        } else {
            mediaPlayer.play();
            btnPlayPause.setType(GlyphButton.PAUSE);
            iconCenter.setType(GlyphButton.PLAY);
        }
        flash(iconCenter);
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
        updateTimes(pendingSeekTarget, length);
        flash(deltaMs < 0 ? iconRew : iconFwd);
        if (!isOsdVisible) showMiniSeek(pendingSeekTarget, length);
        handler.removeCallbacks(applySeekRunnable);
        handler.postDelayed(applySeekRunnable, 450);
    }

    private void stopPlayback() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.removeCallbacks(hideToastRunnable);
        handler.removeCallbacks(hideMiniRunnable);
        handler.removeCallbacks(watchdogRunnable);
        handler.removeCallbacks(applySeekRunnable);
        handler.removeCallbacks(restoreTracksRunnable);
        handler.removeCallbacks(liveTimeoutRunnable);
        boolean wasLive = currentItem != null && currentItem.live;
        pendingRestore = false;
        pendingSeekTarget = -1;
        isSeeking = false;
        saveResume();
        hideMenu(false);
        menuOpener = null;
        infoToast.setVisibility(View.GONE);
        miniSeek.setVisibility(View.GONE);
        spinner.setVisibility(View.GONE);
        iconCenter.setVisibility(View.GONE);
        iconRew.setVisibility(View.GONE);
        iconFwd.setVisibility(View.GONE);
        mediaPlayer.stop();
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
        playerLayout.setKeepScreenOn(false);
        playerLayout.setVisibility(View.GONE);
        homeLayout.setVisibility(View.VISIBLE);
        currentItem = null;
        adapter.notifyDataSetChanged();
        listView.requestFocus();
        if (wasLive) openLiveTv();
    }

    // ===================== Resume =====================

    private String resumeKey(String url) {
        return "pos_" + Integer.toHexString(url.hashCode());
    }

    private long getSavedPos(String url) {
        return prefs.getLong(resumeKey(url), 0);
    }

    private void saveResume() {
        if (currentItem == null || currentItem.live || mediaPlayer == null || isSeeking) return;
        long t = mediaPlayer.getTime();
        long len = mediaPlayer.getLength();
        if (len <= 0) return;
        if (t > 10000 && t < len * 0.95) {
            prefs.edit().putLong(resumeKey(currentItem.url), t).apply();
        } else if (t >= len * 0.95) {
            prefs.edit().remove(resumeKey(currentItem.url)).apply();
        }
    }

    // ===================== OSD =====================

    private void showCenterToast(String msg) {
        infoToast.setText(msg);
        infoToast.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideToastRunnable);
        handler.postDelayed(hideToastRunnable, 1800);
    }

    private void showOsd() {
        osdOverlay.setVisibility(View.VISIBLE);
        isOsdVisible = true;
        miniSeek.setVisibility(View.GONE);
        btnPlayPause.requestFocus();
        resetOsdTimer();
    }

    private void hideOsd() {
        if (menuVisible) return; // keep controls while a menu is open
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
    }

    private void toggleOsd() {
        if (isOsdVisible) hideOsd();
        else showOsd();
    }

    private void resetOsdTimer() {
        handler.removeCallbacks(hideOsdRunnable);
        if (!menuVisible) handler.postDelayed(hideOsdRunnable, 5000);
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

        // A popup menu is open: keep focus inside it
        if (menuVisible && playerLayout.getVisibility() == View.VISIBLE) {
            if (down) {
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    moveMenuFocus(-1);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    moveMenuFocus(1);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    return true;
                }
            }
            return super.dispatchKeyEvent(event);
        }

        if (homeLayout.getVisibility() == View.VISIBLE && down) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                liveButton.requestFocus();
                return true;
            }
            if (liveButton.isFocused()) {
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    listView.requestFocus();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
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
                openTrackMenu(true);
                return true;
            }
            if (code == KeyEvent.KEYCODE_PROG_GREEN) {
                showOsd();
                openTrackMenu(false);
                return true;
            }
            if (code == KeyEvent.KEYCODE_PROG_YELLOW) {
                showOsd();
                openAspectMenu();
                return true;
            }
            if (code == KeyEvent.KEYCODE_PROG_BLUE) {
                showOsd();
                openZoomMenu();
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

            boolean live = currentItem != null && currentItem.live;
            if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN
                    || (live && !isOsdVisible
                    && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN))) {
                if (live) {
                    boolean next = code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
                    playChannel(IptvActivity.playingIndex + (next ? 1 : -1));
                    return true;
                }
            }
            if (live && !isOsdVisible
                    && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                showOsd();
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
            if (menuVisible) hideMenu(true);
            else if (isOsdVisible) hideOsd();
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
        releaseVlc();
    }
}