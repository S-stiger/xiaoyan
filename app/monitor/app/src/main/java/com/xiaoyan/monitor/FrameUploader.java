package com.xiaoyan.monitor;

import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 画面上传：单线程、绝不排队。
 * 若上一帧尚未发送完成，新帧直接丢弃，保证实时性、避免延迟累积。
 */
public final class FrameUploader {

    public interface StatusCallback {
        void onResult(boolean success, String detail);
    }

    private static final String TAG = "FrameUploader";

    private final Prefs prefs;
    private final StatusCallback callback;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean inFlight = new AtomicBoolean(false);

    public FrameUploader(Prefs prefs, StatusCallback callback) {
        this.prefs = prefs;
        this.callback = callback;
    }

    /** 提交一帧；正忙时立即丢弃，不排队 */
    public void offer(final byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        if (!inFlight.compareAndSet(false, true)) {
            return; // 上一帧未完成，丢弃当前帧
        }
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        String url = prefs.getBaseUrl() + "/api/monitor/publish";
                        int code = postBytes(url, prefs.getDeviceId(), "image/jpeg", jpeg);
                        if (code == 200) {
                            callback.onResult(true, "画面已上传");
                        } else {
                            callback.onResult(false, "画面上传失败 HTTP " + code);
                        }
                    } catch (Throwable t) {
                        callback.onResult(false, "画面上传异常：" + t.getMessage());
                    } finally {
                        inFlight.set(false);
                    }
                }
            });
        } catch (Throwable t) {
            // 服务正在关闭，executor 拒绝任务
            inFlight.set(false);
        }
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    /**
     * 通用二进制 POST，供本类与 AudioCapture 复用。
     * 返回 HTTP 状态码；网络异常返回 -1。
     */
    public static int postBytes(String urlString, String deviceId,
                                String contentType, byte[] body) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            conn.setDoInput(true);
            conn.setDoOutput(true);
            conn.setUseCaches(false);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("X-Device-Id", deviceId);
            conn.setRequestProperty("Content-Type", contentType);
            conn.setFixedLengthStreamingMode(body.length);
            conn.connect();

            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            // 读取并关闭响应体，让底层连接可被复用（不读会占用连接池）
            InputStream is = null;
            try {
                is = conn.getInputStream();
            } catch (IOException ignored) {
                is = conn.getErrorStream();
            }
            if (is != null) {
                try {
                    byte[] buf = new byte[1024];
                    while (is.read(buf) != -1) { /* 丢弃响应内容 */ }
                } catch (IOException ignored) {
                    // 忽略
                } finally {
                    try { is.close(); } catch (IOException ignored) { }
                }
            }
            return code;
        } catch (Throwable t) {
            Log.w(TAG, "POST 失败 " + urlString + " : " + t.getMessage());
            return -1;
        }
        // 刻意不 disconnect：响应体已读尽，底层会复用 keep-alive 连接。
        // 语音每 200ms 一块，若每次重新握手，弱网下延迟会明显累积。
    }
}
