package com.xiaoyan.monitor;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 下行对讲：每 300ms 轮询 audio/poll，解析 chunks，Base64 解码为 PCM 后用 AudioTrack 播放。
 */
public final class TalkbackReceiver {

    private static final long POLL_INTERVAL_MS = 300;
    private static final int SAMPLE_RATE = 8000;
    private static final int CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO;
    private static final int PCM_FORMAT = AudioFormat.ENCODING_PCM_16BIT;

    private final Prefs prefs;
    private final FrameUploader.StatusCallback callback;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean running = false;
    private AudioTrack track;
    private long sinceSeq = 0;

    public TalkbackReceiver(Prefs prefs, FrameUploader.StatusCallback callback) {
        this.prefs = prefs;
        this.callback = callback;
    }

    public void start() {
        if (running) return;
        running = true;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                pollLoop();
            }
        });
    }

    public void stop() {
        running = false;
        executor.shutdownNow();
    }

    private void pollLoop() {
        createTrack();
        while (running) {
            try {
                pollOnce();
            } catch (Throwable t) {
                callback.onResult(false, "对讲轮询异常：" + t.getMessage());
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                if (!running) break;
            }
        }
        releaseTrack();
    }

    private void pollOnce() throws Exception {
        String url = prefs.getBaseUrl() + "/api/monitor/audio/poll?deviceId="
                + URLEncoder.encode(prefs.getDeviceId(), "UTF-8")
                + "&sinceSeq=" + sinceSeq;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("GET");
            conn.setDoInput(true);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            if (code != 200) return;

            byte[] body = readAll(conn.getInputStream());
            JSONObject root = new JSONObject(new String(body, StandardCharsets.UTF_8));
            if (root.optInt("code", -1) != 0) return;
            JSONObject data = root.optJSONObject("data");
            if (data == null) return;

            long next = data.optLong("nextSeq", sinceSeq);
            if (next >= sinceSeq) sinceSeq = next;

            JSONArray chunks = data.optJSONArray("chunks");
            if (chunks == null || chunks.length() == 0) return;
            for (int i = 0; i < chunks.length() && running; i++) {
                JSONObject c = chunks.optJSONObject(i);
                if (c == null) continue;
                String pcm = c.optString("pcm", "");
                if (TextUtils.isEmpty(pcm)) continue;

                byte[] bytes;
                try {
                    bytes = Base64.decode(pcm, Base64.DEFAULT);
                } catch (Throwable ignored) {
                    continue;
                }
                if (bytes.length > 0) play(bytes);
            }
        } finally {
            conn.disconnect();
        }
    }

    private void createTrack() {
        int min = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_OUT, PCM_FORMAT);
        if (min <= 0) return;
        int buf = Math.max(min, 3200 * 2);
        try {
            track = new AudioTrack(AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE,
                    CHANNEL_OUT, PCM_FORMAT, buf, AudioTrack.MODE_STREAM);
            track.play();
        } catch (Throwable t) {
            track = null;
        }
    }

    private void play(byte[] pcm) {
        if (track == null) createTrack();
        if (track == null) return;
        int off = 0;
        try {
            while (off < pcm.length && running) {
                int n = track.write(pcm, off, pcm.length - off);
                if (n <= 0) break;
                off += n;
            }
        } catch (Throwable ignored) {
            // 下一轮会重建 AudioTrack
        }
    }

    private static byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        try {
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        } finally {
            try { is.close(); } catch (Exception ignored) { }
        }
        return bos.toByteArray();
    }

    private void releaseTrack() {
        if (track != null) {
            try { track.stop(); } catch (Throwable ignored) { }
            try { track.release(); } catch (Throwable ignored) { }
            track = null;
        }
    }
}
