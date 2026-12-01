package com.mibsam.tvplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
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
    private LinearLayout osdOverlay;
    private VLCVideoLayout videoLayout;
    private ListView listView;
    private TextView emptyHint;

    private TextView nowPlayingTitle;
    private TextView timeText;
    private SeekBar seekBar;
    private Button btnPlayPause;
    private Button btnAudio;

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private final List<VideoItem> videoItems = new ArrayList<>();
    private VideoAdapter adapter;

    private boolean isOsdVisible = false;
    private boolean isSeeking = false;

    static class VideoItem {
        String title, url, srt;
        long timestamp;
    }

    private final Runnable hideOsdRunnable = () -> hideOsd();

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (playerLayout.getVisibility() == View.VISIBLE && mediaPlayer != null) {
                long time = mediaPlayer.getTime();
                long length = mediaPlayer.getLength();
                if (length > 0 && !isSeeking) {
                    int progress = (int) ((time * 1000L) / length);
                    seekBar.setProgress(progress);
                    timeText.setText(formatDuration(time) + " / " + formatDuration(length));
                }
                btnPlayPause.setText(mediaPlayer.isPlaying() ? "Pause" : "Play");
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pairingCode = String.valueOf(1000 + new Random().nextInt(9000));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B0F19"));

        // ================= HOME SCREEN (Matches tv.html) =================
        homeLayout = new LinearLayout(this);
        homeLayout.setOrientation(LinearLayout.HORIZONTAL);

        // Left Sidebar (34%)
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER);
        sidebar.setBackgroundColor(Color.parseColor("#111827"));
        sidebar.setPadding(36, 36, 36, 36);

        TextView appTitle = new TextView(this);
        appTitle.setText("TV CAST");
        appTitle.setTextColor(Color.parseColor("#38BDF8"));
        appTitle.setTextSize(26);
        appTitle.setTypeface(null, Typeface.BOLD);
        appTitle.setGravity(Gravity.CENTER);

        TextView hint = new TextView(this);
        hint.setText("Open on your phone:\nunfav-mibssm.github.io/tv");
        hint.setTextColor(Color.parseColor("#94A3B8"));
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-2, -2);
        hintParams.setMargins(0, 16, 0, 24);
        hint.setLayoutParams(hintParams);

        TextView codeView = new TextView(this);
        codeView.setText(pairingCode);
        codeView.setTextColor(Color.parseColor("#38BDF8"));
        codeView.setTextSize(54);
        codeView.setTypeface(null, Typeface.BOLD);
        codeView.setBackground(makeBoxDrawable("#1E293B", "#334155", 20));
        codeView.setPadding(44, 20, 44, 20);

        TextView subHint = new TextView(this);
        subHint.setText("Enter this 4-digit code on your phone to send videos & subtitles.");
        subHint.setTextColor(Color.parseColor("#64748B"));
        subHint.setTextSize(14);
        subHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
        subParams.setMargins(0, 24, 0, 0);
        subHint.setLayoutParams(subParams);

        sidebar.addView(appTitle);
        sidebar.addView(hint);
        sidebar.addView(codeView);
        sidebar.addView(subHint);

        // Right Inbox (66%)
        LinearLayout inbox = new LinearLayout(this);
        inbox.setOrientation(LinearLayout.VERTICAL);
        inbox.setPadding(40, 36, 40, 36);

        TextView header = new TextView(this);
        header.setText("Recent Videos");
        header.setTextColor(Color.parseColor("#F8FAFC"));
        header.setTextSize(26);
        header.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(-2, -2);
        headerParams.setMargins(0, 0, 0, 20);
        header.setLayoutParams(headerParams);
        inbox.addView(header);

        emptyHint = new TextView(this);
        emptyHint.setText("Waiting for videos from your phone...");
        emptyHint.setTextColor(Color.parseColor("#64748B"));
        emptyHint.setTextSize(18);
        inbox.addView(emptyHint);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(14);
        listView.setSelector(android.R.color.transparent);
        adapter = new VideoAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> playVideo(videoItems.get(pos)));
        inbox.addView(listView, new LinearLayout.LayoutParams(-1, -1));

        homeLayout.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 0.34f));
        homeLayout.addView(inbox, new LinearLayout.LayoutParams(0, -1, 0.66f));

        // ================= VLC-STYLE FULLSCREEN PLAYER =================
        playerLayout = new FrameLayout(this);
        playerLayout.setBackgroundColor(Color.BLACK);
        playerLayout.setVisibility(View.GONE);

        videoLayout = new VLCVideoLayout(this);
        videoLayout.setOnClickListener(v -> toggleOsd());
        playerLayout.addView(videoLayout, new FrameLayout.LayoutParams(-1, -1));

        // VLC Auto-Hiding OSD Overlay (Top + Bottom Bars)
        osdOverlay = new LinearLayout(this);
        osdOverlay.setOrientation(LinearLayout.VERTICAL);
        osdOverlay.setVisibility(View.GONE);

        // Top Bar: Video Title + Audio / Subtitles / Back
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#CC0F172A"));
        topBar.setPadding(28, 18, 28, 18);

        nowPlayingTitle = new TextView(this);
        nowPlayingTitle.setText("Video Title");
        nowPlayingTitle.setTextColor(Color.WHITE);
        nowPlayingTitle.setTextSize(20);
        nowPlayingTitle.setTypeface(null, Typeface.BOLD);
        nowPlayingTitle.setSingleLine(true);
        topBar.addView(nowPlayingTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        btnAudio = makeVlcButton("Audio (Red)");
        btnAudio.setOnClickListener(v -> { resetOsdTimer(); showTrackDialog(true); });

        Button btnSub = makeVlcButton("Subtitles (Green)");
        btnSub.setOnClickListener(v -> { resetOsdTimer(); showTrackDialog(false); });

        Button btnBack = makeVlcButton("Exit");
        btnBack.setOnClickListener(v -> stopPlayback());

        topBar.addView(btnAudio);
        topBar.addView(btnSub);
        topBar.addView(btnBack);

        // Middle Spacer (transparent video area)
        View middleSpacer = new View(this);
        middleSpacer.setOnClickListener(v -> hideOsd());

        // Bottom VLC Bar: SeekBar + Time + Rewind / Play-Pause / Forward
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(Color.parseColor("#CC0F172A"));
        bottomBar.setPadding(28, 14, 28, 20);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(false);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mediaPlayer.getLength() > 0) {
                    long target = (mediaPlayer.getLength() * progress) / 1000L;
                    timeText.setText(formatDuration(target) + " / " + formatDuration(mediaPlayer.getLength()));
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
        bottomBar.addView(seekBar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout transportRow = new LinearLayout(this);
        transportRow.setOrientation(LinearLayout.HORIZONTAL);
        transportRow.setGravity(Gravity.CENTER_VERTICAL);
        transportRow.setPadding(0, 10, 0, 0);

        Button btnRew = makeVlcButton("<< -10s");
        btnRew.setOnClickListener(v -> { skipSeconds(-10); resetOsdTimer(); });

        btnPlayPause = makeVlcButton("Pause");
        btnPlayPause.setOnClickListener(v -> { togglePlayPause(); resetOsdTimer(); });

        Button btnFwd = makeVlcButton("+10s >>");
        btnFwd.setOnClickListener(v -> { skipSeconds(10); resetOsdTimer(); });

        timeText = new TextView(this);
        timeText.setText("00:00 / 00:00");
        timeText.setTextColor(Color.parseColor("#E2E8F0"));
        timeText.setTextSize(16);
        timeText.setGravity(Gravity.END);

        transportRow.addView(btnRew);
        transportRow.addView(btnPlayPause);
        transportRow.addView(btnFwd);
        transportRow.addView(timeText, new LinearLayout.LayoutParams(0, -2, 1f));

        bottomBar.addView(transportRow);

        osdOverlay.addView(topBar, new LinearLayout.LayoutParams(-1, -2));
        osdOverlay.addView(middleSpacer, new LinearLayout.LayoutParams(-1, 0, 1f));
        osdOverlay.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));

        playerLayout.addView(osdOverlay, new FrameLayout.LayoutParams(-1, -1));

        root.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));
        root.addView(playerLayout, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // Init LibVLC with Software HEVC/x265 support
        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=2500");
        options.add("--avcodec-hw=none");
        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);

        startPolling();
        handler.post(progressRunnable);
    }

    private Button makeVlcButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(14);
        btn.setAllCaps(false);
        btn.setPadding(22, 10, 22, 10);
        btn.setFocusable(true);
        btn.setBackground(makeFocusableButtonDrawable());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(8, 0, 8, 0);
        btn.setLayoutParams(lp);
        return btn;
    }

    private GradientDrawable makeBoxDrawable(String fillHex, String strokeHex, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setStroke(3, Color.parseColor(strokeHex));
        gd.setCornerRadius(radius);
        return gd;
    }

    private StateListDrawable makeFocusableButtonDrawable() {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, makeBoxDrawable("#0284C7", "#38BDF8", 12));
        sld.addState(new int[]{android.R.attr.state_pressed}, makeBoxDrawable("#0369A1", "#38BDF8", 12));
        sld.addState(new int[]{}, makeBoxDrawable("#1E293B", "#475569", 12));
        return sld;
    }

    class VideoAdapter extends BaseAdapter {
        @Override public int getCount() { return videoItems.size(); }
        @Override public Object getItem(int pos) { return videoItems.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            VideoItem item = videoItems.get(pos);
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(24, 20, 24, 20);
            card.setBackground(makeFocusableButtonDrawable());

            LinearLayout textCol = new LinearLayout(MainActivity.this);
            textCol.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(MainActivity.this);
            title.setText(item.title);
            title.setTextColor(Color.WHITE);
            title.setTextSize(20);
            title.setTypeface(null, Typeface.BOLD);

            String timeStr = new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(item.timestamp));
            TextView meta = new TextView(MainActivity.this);
            meta.setText("Sent at " + timeStr + "  •  " + item.url);
            meta.setTextColor(Color.parseColor("#94A3B8"));
            meta.setTextSize(13);
            meta.setSingleLine(true);

            textCol.addView(title);
            textCol.addView(meta);
            card.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

            if (item.srt != null && !item.srt.isEmpty()) {
                TextView badge = new TextView(MainActivity.this);
                badge.setText("+ SRT");
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(12);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setPadding(14, 6, 14, 6);
                badge.setBackground(makeBoxDrawable("#0284C7", "#38BDF8", 8));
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
                    videoItems.clear();
                    videoItems.addAll(fetched);
                    emptyHint.setVisibility(videoItems.isEmpty() ? View.VISIBLE : View.GONE);
                    adapter.notifyDataSetChanged();
                });
            } catch (Exception ignored) {}
        }).start();
    }

    private void playVideo(VideoItem item) {
        homeLayout.setVisibility(View.GONE);
        playerLayout.setVisibility(View.VISIBLE);
        nowPlayingTitle.setText(item.title);
        seekBar.setProgress(0);
        timeText.setText("00:00 / 00:00");

        Media media = new Media(libVLC, Uri.parse(item.url));
        // Force software decoding so x265 / HEVC renders video instead of black screen on KitKat
        media.setHWDecoderEnabled(false, false);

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
        handler.postDelayed(hideOsdRunnable, 4000);
    }

    private void togglePlayPause() {
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            btnPlayPause.setText("Play");
        } else {
            mediaPlayer.play();
            btnPlayPause.setText("Pause");
        }
    }

    private void skipSeconds(int deltaSec) {
        long length = mediaPlayer.getLength();
        if (length <= 0) return;
        long next = mediaPlayer.getTime() + (deltaSec * 1000L);
        if (next < 0) next = 0;
        if (next > length) next = length;
        mediaPlayer.setTime(next);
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
        mediaPlayer.stop();
        osdOverlay.setVisibility(View.GONE);
        isOsdVisible = false;
        playerLayout.setVisibility(View.GONE);
        homeLayout.setVisibility(View.VISIBLE);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (playerLayout.getVisibility() == View.VISIBLE && event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();

            // Color shortcut keys on your remote: Red = Audio, Green = Subtitles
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

            // Dedicated media keys on your remote (PLAY/PAUSE, FR, FF, STOP)
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                showOsd();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                skipSeconds(-10);
                showOsd();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                skipSeconds(10);
                showOsd();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
                stopPlayback();
                return true;
            }

            // When VLC controls are hidden:
            // ENTER = Play/Pause, LEFT = -10s, RIGHT = +10s, UP/DOWN = Show Controls
            if (!isOsdVisible) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    showOsd();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    skipSeconds(-10);
                    showOsd();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    skipSeconds(10);
                    showOsd();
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
