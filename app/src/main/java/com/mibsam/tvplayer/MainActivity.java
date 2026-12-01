package com.mibsam.tvplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public class MainActivity extends Activity {
    private static final String DB_BASE = "https://tvappmibsam-default-rtdb.asia-southeast1.firebasedatabase.app";
    private String pairingCode;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout homeLayout;
    private FrameLayout playerLayout;
    private VLCVideoLayout videoLayout;
    private ListView listView;

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private final List<VideoItem> videoItems = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private final List<String> displayTitles = new ArrayList<>();

    static class VideoItem {
        String title, url, srt;
        long timestamp;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pairingCode = String.valueOf(1000 + new Random().nextInt(9000));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B0F19"));

        homeLayout = new LinearLayout(this);
        homeLayout.setOrientation(LinearLayout.HORIZONTAL);

        // Left Sidebar (34%)
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER);
        sidebar.setBackgroundColor(Color.parseColor("#111827"));
        sidebar.setPadding(32, 32, 32, 32);

        TextView hint = new TextView(this);
        hint.setText("Open on your phone:\nunfav-mibssm.github.io/tv");
        hint.setTextColor(Color.parseColor("#38BDF8"));
        hint.setTextSize(18);
        hint.setGravity(Gravity.CENTER);

        TextView codeView = new TextView(this);
        codeView.setText(pairingCode);
        codeView.setTextColor(Color.parseColor("#38BDF8"));
        codeView.setTextSize(48);
        codeView.setTypeface(null, Typeface.BOLD);
        codeView.setBackgroundColor(Color.parseColor("#1E293B"));
        codeView.setPadding(40, 20, 40, 20);
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(-2, -2);
        codeParams.setMargins(0, 24, 0, 24);
        codeView.setLayoutParams(codeParams);

        sidebar.addView(hint);
        sidebar.addView(codeView);

        // Right Inbox (66%)
        LinearLayout inbox = new LinearLayout(this);
        inbox.setOrientation(LinearLayout.VERTICAL);
        inbox.setPadding(36, 36, 36, 36);

        TextView header = new TextView(this);
        header.setText("Recent Videos (Select to Play)");
        header.setTextColor(Color.WHITE);
        header.setTextSize(22);
        header.setTypeface(null, Typeface.BOLD);
        inbox.addView(header);

        listView = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, displayTitles);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> playVideo(videoItems.get(pos)));
        inbox.addView(listView);

        homeLayout.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 0.34f));
        homeLayout.addView(inbox, new LinearLayout.LayoutParams(0, -1, 0.66f));

        // Fullscreen VLC Player Layout
        playerLayout = new FrameLayout(this);
        playerLayout.setBackgroundColor(Color.BLACK);
        playerLayout.setVisibility(View.GONE);

        videoLayout = new VLCVideoLayout(this);
        playerLayout.addView(videoLayout, new FrameLayout.LayoutParams(-1, -1));

        // On-Screen Audio & Subtitle Switcher Bar
        LinearLayout controlsBar = new LinearLayout(this);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setGravity(Gravity.END);
        controlsBar.setPadding(20, 20, 20, 20);

        Button btnAudio = new Button(this);
        btnAudio.setText("Audio Track");
        btnAudio.setOnClickListener(v -> showTrackDialog(true));

        Button btnSub = new Button(this);
        btnSub.setText("Subtitles");
        btnSub.setOnClickListener(v -> showTrackDialog(false));

        Button btnClose = new Button(this);
        btnClose.setText("Back");
        btnClose.setOnClickListener(v -> stopPlayback());

        controlsBar.addView(btnAudio);
        controlsBar.addView(btnSub);
        controlsBar.addView(btnClose);
        playerLayout.addView(controlsBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        root.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));
        root.addView(playerLayout, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        ArrayList<String> options = new ArrayList<>();
        options.add("--network-caching=2000");
        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);

        startPolling();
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
                    displayTitles.clear();
                    for (VideoItem v : videoItems) {
                        displayTitles.add((v.srt != null && !v.srt.isEmpty() ? "[SRT] " : "") + v.title);
                    }
                    adapter.notifyDataSetChanged();
                });
            } catch (Exception ignored) {}
        }).start();
    }

    private void playVideo(VideoItem item) {
        homeLayout.setVisibility(View.GONE);
        playerLayout.setVisibility(View.VISIBLE);

        Media media = new Media(libVLC, Uri.parse(item.url));
        media.setHWDecoderEnabled(true, false);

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
            }).show();
    }

    private void stopPlayback() {
        mediaPlayer.stop();
        playerLayout.setVisibility(View.GONE);
        homeLayout.setVisibility(View.VISIBLE);
    }

    @Override
    public void onBackPressed() {
        if (playerLayout.getVisibility() == View.VISIBLE) stopPlayback();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mediaPlayer.release();
        libVLC.release();
    }
}
