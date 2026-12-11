package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 监控画面服务端留存：旁路异步落盘，按「设备 / 日期 / 小时」分片写 JPEG 原始帧。
 *
 * <p>实时链路（Hub + SSE）完全不依赖本类：收帧侧只做一次 {@link #offer} 非阻塞入队，
 * 队列满就丢帧——只丢留存，不影响观看。分片写满后标记 ready，由 MonitorArchiveEncoder 转成 MP4。</p>
 */
@Service
public class MonitorArchiveService {

    private static final Logger log = LoggerFactory.getLogger(MonitorArchiveService.class);

    public static final String FRAMES_DIR = "_frames";
    public static final String META_FILE = "meta.txt";
    public static final String READY_FILE = ".ready";
    /** 同一小时的裸 PCM（8kHz/16bit 小端/单声道），与 _frames 并列，成片时混入 MP4。 */
    public static final String AUDIO_FILE = "audio.pcm";
    /** 分片收尾时写这个标记，音频写线程见到它就不再追加，避免成片后语音继续写进来。 */
    public static final String AUDIO_FROZEN = ".audio.frozen";
    private static final String DEVICE_PATTERN = "[A-Za-z0-9_-]{1,64}";

    private static final ThreadLocal<SimpleDateFormat> DATE_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT));
    private static final ThreadLocal<SimpleDateFormat> HOUR_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("HH", Locale.ROOT));

    private final MonitorProperties.Archive cfg;
    private final MonitorArchiveAlerter alerter;
    private final BlockingQueue<PendingFrame> queue;
    private final BlockingQueue<PendingAudio> audioQueue;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong audioWritten = new AtomicLong();
    private final Object writeLock = new Object();
    private final Object audioLock = new Object();

    private volatile boolean running = false;
    private Thread writer;
    private Thread audioWriter;

    // 当前分片上下文，仅持 writeLock 时访问
    private String currentKey;
    private Path currentFramesDir;
    private int currentCount;
    private long currentStartMs;
    private long currentEndMs;

    /** 测试用：不接告警。 */
    public MonitorArchiveService(MonitorProperties properties) {
        this(properties, null);
    }

    @Autowired
    public MonitorArchiveService(MonitorProperties properties, MonitorArchiveAlerter alerter) {
        this.cfg = properties.getArchive();
        this.alerter = alerter;
        this.queue = new ArrayBlockingQueue<>(Math.max(1, cfg.getQueueCapacity()));
        // 语音每 200ms 一块（5 块/秒），队列不必和视频帧一样大
        this.audioQueue = new ArrayBlockingQueue<>(Math.max(64, cfg.getQueueCapacity() / 4));
    }

    private void alarm(String kind, String target, String detail, Throwable error) {
        if (alerter != null) alerter.alert(kind, target, detail, error);
    }

    @PostConstruct
    public void start() {
        if (!cfg.isEnabled()) return;
        running = true;
        writer = new Thread(this::loop, "monitor-archive-writer");
        writer.setDaemon(true);
        writer.start();
        if (cfg.isAudioEnabled()) {
            audioWriter = new Thread(this::audioLoop, "monitor-archive-audio");
            audioWriter.setDaemon(true);
            audioWriter.start();
        }
        log.info("监控留存已启动：root={} crf={} retainDays={} audio={}",
                cfg.getRoot(), cfg.getFfmpegCrf(), cfg.getRetainDays(), cfg.isAudioEnabled());
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (writer != null) writer.interrupt();
        if (audioWriter != null) audioWriter.interrupt();
        flush();
        flushAudio();
        finalizeCurrentShard();
    }

    /** 收帧侧调用：非阻塞入队，满则丢弃，绝不等待磁盘 IO。 */
    public void offer(String deviceId, byte[] jpeg, long timeMs) {
        if (!cfg.isEnabled() || jpeg == null || jpeg.length == 0) return;
        if (!validDevice(deviceId)) {
            dropped.incrementAndGet();
            return;
        }
        if (!queue.offer(new PendingFrame(deviceId, jpeg, timeMs))) dropped.incrementAndGet();
    }

    /** 收语音侧调用：8kHz/16bit 小端/单声道裸 PCM，非阻塞入队，满则丢弃。 */
    public void offerAudio(String deviceId, byte[] pcm, long timeMs) {
        if (!cfg.isEnabled() || !cfg.isAudioEnabled() || pcm == null || pcm.length == 0) return;
        if (!validDevice(deviceId)) {
            dropped.incrementAndGet();
            return;
        }
        if (!audioQueue.offer(new PendingAudio(deviceId, pcm, timeMs))) dropped.incrementAndGet();
    }

    private void audioLoop() {
        while (running) {
            try {
                PendingAudio a = audioQueue.poll(500, TimeUnit.MILLISECONDS);
                if (a != null) writeAudio(a);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                log.warn("监控留存语音落盘异常", t);
            }
        }
    }

    /** 追加写一个语音块到当前小时；该小时已冻结（分片收尾）则直接丢弃。 */
    private void writeAudio(PendingAudio a) {
        synchronized (audioLock) {
            Path shard = shardDir(a.deviceId, a.timeMs);
            Path frozen = shard.resolve(AUDIO_FROZEN);
            if (Files.exists(frozen)) return;
            try {
                Files.createDirectories(shard);
                Files.write(shard.resolve(AUDIO_FILE), a.pcm,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                audioWritten.incrementAndGet();
            } catch (IOException e) {
                log.warn("写留存语音失败 {}", shard, e);
                alarm(MonitorArchiveAlerter.KIND_WRITE_FAIL, shard.resolve(AUDIO_FILE).toString(),
                        "写入留存语音块失败（常见原因：磁盘满 / 权限不足）", e);
                dropped.incrementAndGet();
            }
        }
    }

    private void loop() {
        while (running) {
            try {
                PendingFrame frame = queue.poll(500, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    drain(frame);
                } else {
                    rotateIfIdle();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                log.warn("监控留存落盘异常", t);
            }
        }
    }

    /** 处理一帧（供写线程与测试同步调用）。 */
    void drain(PendingFrame frame) {
        synchronized (writeLock) {
            String key = shardKey(frame.deviceId, frame.timeMs);
            if (!key.equals(currentKey)) {
                finalizeCurrentShard();
                Path frames = shardFramesDir(frame.deviceId, frame.timeMs);
                try {
                    Files.createDirectories(frames);
                    currentKey = key;
                    currentFramesDir = frames;
                    currentCount = 0;
                    currentStartMs = frame.timeMs;
                    currentEndMs = frame.timeMs;
                } catch (IOException e) {
                    log.warn("创建留存目录失败 {}", frames, e);
                    alarm(MonitorArchiveAlerter.KIND_MKDIR_FAIL, frames.toString(), "创建留存分片目录失败", e);
                    currentKey = null;
                    currentFramesDir = null;
                    dropped.incrementAndGet();
                    return;
                }
            }
            writeFrame(frame);
        }
    }

    private void writeFrame(PendingFrame frame) {
        String name = String.format(Locale.ROOT, "%06d.jpg", currentCount + 1);
        Path file = currentFramesDir.resolve(name);
        try {
            Files.write(file, frame.jpeg);
            currentCount++;
            currentEndMs = frame.timeMs;
            written.incrementAndGet();
            // 每 50 帧落一次 meta，崩溃时可恢复；finalize 时必定重写一次
            if (currentCount % 50 == 0) writeMetaQuietly();
        } catch (IOException e) {
            log.warn("写留存帧失败 {}", file, e);
            alarm(MonitorArchiveAlerter.KIND_WRITE_FAIL, file.toString(), "写入留存画面帧失败（常见原因：磁盘满 / 权限不足）", e);
            dropped.incrementAndGet();
        }
    }

    private void writeMetaQuietly() {
        try {
            writeMeta();
        } catch (IOException e) {
            log.warn("写留存 meta 失败 {}", currentFramesDir, e);
            alarm(MonitorArchiveAlerter.KIND_META_FAIL,
                    currentFramesDir == null ? "" : currentFramesDir.toString(), "写入分片元数据失败", e);
        }
    }

    private void writeMeta() throws IOException {
        String text = "startMs=" + currentStartMs + "\n"
                + "endMs=" + currentEndMs + "\n"
                + "frameCount=" + currentCount + "\n";
        Files.write(currentFramesDir.resolve(META_FILE), text.getBytes(StandardCharsets.UTF_8));
    }

    /** 结束当前分片：重写 meta 并标记 ready，编码器据此转码。 */
    public void finalizeCurrentShard() {
        synchronized (writeLock) {
            if (currentKey == null || currentFramesDir == null) return;
            Path shardDir = currentFramesDir.getParent();
            try {
                writeMeta();
                Files.write(shardDir.resolve(READY_FILE), new byte[0]);
                // 冻结该小时语音：分片一旦收尾就不再追加，否则成片后语音会写到已完成的 mp4 之外
                synchronized (audioLock) {
                    Files.write(shardDir.resolve(AUDIO_FROZEN), new byte[0]);
                }
                log.info("留存分片就绪：{} 帧数={}", shardDir, currentCount);
            } catch (IOException e) {
                log.warn("标记留存分片 ready 失败 {}", shardDir, e);
                alarm(MonitorArchiveAlerter.KIND_READY_FAIL, shardDir.toString(), "标记分片转码就绪失败", e);
            }
            currentKey = null;
            currentFramesDir = null;
            currentCount = 0;
        }
    }

    /** 空闲超过一个分片时长时主动收尾，保证最后一个分片也能转码。 */
    private void rotateIfIdle() {
        synchronized (writeLock) {
            if (currentKey != null && currentEndMs > 0
                    && System.currentTimeMillis() - currentEndMs > cfg.getSegmentMinutes() * 60_000L) {
                finalizeCurrentShard();
            }
        }
    }

    /** 同步排空队列，供测试与关闭钩子使用。 */
    public void flush() {
        if (!cfg.isEnabled()) return;
        PendingFrame frame;
        while ((frame = queue.poll()) != null) drain(frame);
    }

    /** 同步排空语音队列，供测试与关闭钩子使用。 */
    public void flushAudio() {
        if (!cfg.isEnabled() || !cfg.isAudioEnabled()) return;
        PendingAudio a;
        while ((a = audioQueue.poll()) != null) writeAudio(a);
    }

    public long droppedCount() { return dropped.get(); }
    public long writtenCount() { return written.get(); }
    public long audioWrittenCount() { return audioWritten.get(); }

    static boolean validDevice(String deviceId) {
        return deviceId != null && deviceId.matches(DEVICE_PATTERN);
    }

    public static String dateOf(long timeMs) { return DATE_FMT.get().format(new Date(timeMs)); }
    public static String hourOf(long timeMs) { return HOUR_FMT.get().format(new Date(timeMs)); }

    private String shardKey(String deviceId, long timeMs) {
        return deviceId + "|" + dateOf(timeMs) + "|" + hourOf(timeMs);
    }

    private Path shardDir(String deviceId, long timeMs) {
        return Paths.get(cfg.getRoot(), deviceId, dateOf(timeMs), hourOf(timeMs));
    }

    private Path shardFramesDir(String deviceId, long timeMs) {
        return shardDir(deviceId, timeMs).resolve(FRAMES_DIR);
    }

    /** 分片元数据；encoder 读取它计算真实帧率。 */
    public static final class Meta {
        public final long startMs;
        public final long endMs;
        public final int frameCount;

        public Meta(long startMs, long endMs, int frameCount) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.frameCount = frameCount;
        }

        public static Meta read(Path file) {
            long start = 0, end = 0;
            int count = 0;
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if ("startMs".equals(k)) start = Long.parseLong(v);
                    else if ("endMs".equals(k)) end = Long.parseLong(v);
                    else if ("frameCount".equals(k)) count = Integer.parseInt(v);
                }
            } catch (Exception e) {
                return null;
            }
            return count > 0 ? new Meta(start, end, count) : null;
        }
    }

    static final class PendingFrame {
        final String deviceId;
        final byte[] jpeg;
        final long timeMs;

        PendingFrame(String deviceId, byte[] jpeg, long timeMs) {
            this.deviceId = deviceId;
            this.jpeg = jpeg;
            this.timeMs = timeMs;
        }
    }

    static final class PendingAudio {
        final String deviceId;
        final byte[] pcm;
        final long timeMs;

        PendingAudio(String deviceId, byte[] pcm, long timeMs) {
            this.deviceId = deviceId;
            this.pcm = pcm;
            this.timeMs = timeMs;
        }
    }
}
