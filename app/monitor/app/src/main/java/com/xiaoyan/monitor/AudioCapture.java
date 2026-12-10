package com.xiaoyan.monitor;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 上行语音：AudioRecord 8kHz / 单声道 / 16bit PCM，每 200ms 一块 3200 字节。
 * 采集与上传分线程：采集线程只读麦克风并入队，上传线程单线程顺序 POST。
 * 队列有界且满时丢最旧块，网络变慢也不会把延迟越攒越多，保证实时。
 */
public final class AudioCapture {

    private static final int SAMPLE_RATE = 8000;
    private static final int CHANNEL_IN = AudioFormat.CHANNEL_IN_MONO;
    private static final int PCM_FORMAT = AudioFormat.ENCODING_PCM_16BIT;
    /** 8000Hz * 2 字节 * 0.2 秒 = 3200 字节 */
    private static final int BLOCK_BYTES = 3200;
    /** 最多缓存 3 块（600ms）；超过就丢最旧的，宁可少一段也不延迟 */
    private static final int QUEUE_CAPACITY = 3;

    private final Prefs prefs;
    private final FrameUploader.StatusCallback callback;
    private final BlockingQueue<byte[]> queue = new ArrayBlockingQueue<byte[]>(QUEUE_CAPACITY);
    private final ExecutorService captureExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService uploadExecutor = Executors.newSingleThreadExecutor();
    private volatile boolean running = false;
    private AudioRecord record;

    public AudioCapture(Prefs prefs, FrameUploader.StatusCallback callback) {
        this.prefs = prefs;
        this.callback = callback;
    }

    public void start() {
        if (running) return;
        running = true;
        captureExecutor.execute(new Runnable() {
            @Override
            public void run() {
                captureLoop();
            }
        });
        uploadExecutor.execute(new Runnable() {
            @Override
            public void run() {
                uploadLoop();
            }
        });
    }

    public void stop() {
        running = false;
        captureExecutor.shutdownNow();
        uploadExecutor.shutdownNow();
        queue.clear();
    }

    /** 只做采集与入队，绝不在这里发网络请求。 */
    private void captureLoop() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_IN, PCM_FORMAT);
        if (minBuf <= 0) {
            callback.onResult(false, "麦克风不可用或采样率不支持");
            return;
        }
        int bufSize = Math.max(minBuf, BLOCK_BYTES * 2);
        try {
            record = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    CHANNEL_IN, PCM_FORMAT, bufSize);
        } catch (Throwable t) {
            callback.onResult(false, "打开麦克风失败：" + t.getMessage());
            return;
        }
        if (record == null || record.getState() != AudioRecord.STATE_INITIALIZED) {
            callback.onResult(false, "麦克风初始化失败");
            releaseRecord();
            return;
        }
        try {
            record.startRecording();
        } catch (Throwable t) {
            callback.onResult(false, "启动录音失败：" + t.getMessage());
            releaseRecord();
            return;
        }

        byte[] block = new byte[BLOCK_BYTES];
        while (running) {
            int n = readFully(block, BLOCK_BYTES);
            if (!running) break;
            if (n < BLOCK_BYTES) {
                // 读不满一整块就用静音补齐，保证每块恰好 3200 字节
                for (int i = Math.max(n, 0); i < BLOCK_BYTES; i++) block[i] = 0;
            }
            // 每块独立拷贝：复用的 block 会被下一轮读取覆盖
            byte[] chunk = new byte[BLOCK_BYTES];
            System.arraycopy(block, 0, chunk, 0, BLOCK_BYTES);
            if (!queue.offer(chunk)) {
                queue.poll();  // 丢最旧的一块，始终发送最新语音
                queue.offer(chunk);
            }
        }
        try { record.stop(); } catch (Throwable ignored) { }
        releaseRecord();
    }

    /** 单独线程顺序上传；失败丢块不重试，避免延迟累积。 */
    private void uploadLoop() {
        String url = prefs.getBaseUrl() + "/api/monitor/audio/upload";
        while (running) {
            byte[] chunk;
            try {
                chunk = queue.poll(300, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                if (!running) break;
                continue;
            }
            if (chunk == null) continue;
            int code = FrameUploader.postBytes(url, prefs.getDeviceId(),
                    "application/octet-stream", chunk);
            if (code == 200) {
                callback.onResult(true, "语音已上传");
            } else {
                callback.onResult(false, "语音上传失败 HTTP " + code);
            }
        }
    }

    /** 尽量读满一整块，避免发送时长不定的半截 PCM */
    private int readFully(byte[] buf, int len) {
        int off = 0;
        while (off < len && running) {
            int n = record.read(buf, off, len - off);
            if (n < 0) return n;
            if (n == 0) {
                try { Thread.sleep(1); } catch (InterruptedException e) { break; }
                continue;
            }
            off += n;
        }
        return off;
    }

    private void releaseRecord() {
        if (record != null) {
            try { record.release(); } catch (Throwable ignored) { }
            record = null;
        }
    }
}
