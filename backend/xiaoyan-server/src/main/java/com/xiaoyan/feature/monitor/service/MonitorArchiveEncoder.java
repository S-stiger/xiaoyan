package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 监控留存转码：扫描已就绪的分片，调外部 ffmpeg 把 JPEG 序列合成 MP4。
 * ffmpeg 是服务器外部进程（不进 jar、不新增 Maven 依赖）；不可用时只落帧并告警。
 */
@Service
public class MonitorArchiveEncoder {

    private static final Logger log = LoggerFactory.getLogger(MonitorArchiveEncoder.class);

    private final MonitorProperties.Archive cfg;
    private final MonitorArchiveAlerter alerter;
    /** 分片路径 → 连续失败次数；超过 encode-retry 后停止重试，等人工处理。 */
    private final Map<Path, Integer> failures = new ConcurrentHashMap<>();
    private volatile Boolean ffmpegAvailable;

    /** 测试用：不接告警。 */
    public MonitorArchiveEncoder(MonitorProperties properties) {
        this(properties, null);
    }

    @Autowired
    public MonitorArchiveEncoder(MonitorProperties properties, MonitorArchiveAlerter alerter) {
        this.cfg = properties.getArchive();
        this.alerter = alerter;
    }

    private void alarm(String kind, String target, String detail, Throwable error) {
        if (alerter != null) alerter.alert(kind, target, detail, error);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void encodeReadyShards() {
        if (!cfg.isEnabled()) return;
        if (!ffmpegReady()) return;
        for (Path shard : readyShards()) {
            encodeOne(shard);
        }
    }

    /** 探测 ffmpeg 是否可用，结果缓存；不可用只告警一次。 */
    public boolean ffmpegReady() {
        Boolean cached = ffmpegAvailable;
        if (cached != null) return cached;
        Boolean ok = probe(cfg.getFfmpegPath());
        ffmpegAvailable = ok;
        if (!ok) {
            log.warn("ffmpeg 不可用（{}），监控留存只落原始帧、不转 MP4", cfg.getFfmpegPath());
            alarm(MonitorArchiveAlerter.KIND_FFMPEG_MISSING, cfg.getFfmpegPath(),
                    "ffmpeg 探测失败，监控留存只落原始 JPEG 帧、不转 MP4", null);
        }
        return ok;
    }

    private boolean probe(String ffmpegPath) {
        ensureExecutable(ffmpegPath);
        File probeLog = new File(System.getProperty("java.io.tmpdir"), "xiaoyan-ffmpeg-probe.log");
        try {
            ProcessBuilder pb = new ProcessBuilder(ffmpegPath, "-version");
            pb.redirectError(probeLog);
            pb.redirectOutput(probeLog);
            Process p = pb.start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 部署包自带的 ffmpeg 在 Windows 上打 zip 时会丢失 Linux 可执行位；
     * 这里在探测前补一次 chmod，避免解压后因无执行权限而误判「ffmpeg 不可用」。
     * 只对本地存在的文件生效，系统 PATH 里的命令（如 "ffmpeg"）不受影响。
     */
    private static void ensureExecutable(String path) {
        if (path == null || path.isEmpty()) return;
        try {
            File file = new File(path);
            if (file.isFile() && !file.canExecute()) {
                boolean ok = file.setExecutable(true, false);
                log.info("已为自带 ffmpeg 补执行权限：{} {}", file.getAbsolutePath(), ok);
            }
        } catch (Exception e) {
            log.warn("为 ffmpeg 补执行权限失败：{}", path, e);
        }
    }

    /** 扫描所有「已 ready、尚未成片」的分片目录（{root}/{device}/{date}/{HH}）。 */
    public List<Path> readyShards() {
        Path root = Paths.get(cfg.getRoot());
        if (!Files.isDirectory(root)) return java.util.Collections.emptyList();
        List<Path> out = new ArrayList<>();
        try (Stream<Path> devices = Files.list(root)) {
            for (Path device : (Iterable<Path>) devices::iterator) {
                if (!Files.isDirectory(device)) continue;
                try (Stream<Path> dates = Files.list(device)) {
                    for (Path date : (Iterable<Path>) dates::iterator) {
                        if (!Files.isDirectory(date)) continue;
                        try (Stream<Path> hours = Files.list(date)) {
                            for (Path hour : (Iterable<Path>) hours::iterator) {
                                if (Files.isRegularFile(hour.resolve(MonitorArchiveService.READY_FILE))
                                        && Files.isDirectory(hour.resolve(MonitorArchiveService.FRAMES_DIR))
                                        && !Files.exists(mp4Path(hour))) {
                                    out.add(hour);
                                }
                            }
                        }
                    }
                }
            }
        } catch (IOException e) {
            log.warn("扫描留存分片失败 {}", root, e);
            alarm(MonitorArchiveAlerter.KIND_SCAN_FAIL, root.toString(), "扫描待转码留存分片失败", e);
        }
        out.sort(Comparator.comparing(Path::toString));
        return out;
    }

    /** 转码单个分片：成功删 _frames 与 ready 标记，失败按次数重试。 */
    void encodeOne(Path shard) {
        int failed = failures.getOrDefault(shard, 0);
        if (failed >= cfg.getEncodeRetry()) return; // 已放弃，等人工处理

        Path frames = shard.resolve(MonitorArchiveService.FRAMES_DIR);
        MonitorArchiveService.Meta meta = MonitorArchiveService.Meta.read(frames.resolve(MonitorArchiveService.META_FILE));
        if (meta == null) {
            log.warn("留存分片 meta 缺失或损坏，跳过：{}", shard);
            alarm(MonitorArchiveAlerter.KIND_META_CORRUPT, shard.toString(), "分片元数据缺失或损坏，无法计算成片帧率", null);
            failures.put(shard, cfg.getEncodeRetry());
            return;
        }
        double realFps = realFps(meta, cfg.getFps());
        Path mp4 = mp4Path(shard);
        List<String> command = command(frames, mp4, realFps);

        int code = run(command, shard);
        if (code == 0 && mp4Produced(mp4)) {
            deleteQuietly(frames);
            deleteQuietly(shard.resolve(MonitorArchiveService.READY_FILE));
            deleteQuietly(shard.resolve(MonitorArchiveService.AUDIO_FILE));
            deleteQuietly(shard.resolve(MonitorArchiveService.AUDIO_FROZEN));
            failures.remove(shard);
            log.info("留存转码完成：{} 帧数={} fps={}", mp4, meta.frameCount, String.format(Locale.ROOT, "%.2f", realFps));
        } else {
            int now = failures.merge(shard, 1, Integer::sum);
            if (now >= cfg.getEncodeRetry()) {
                log.error("留存转码连续失败 {} 次，已停止重试：{}（原始帧保留）", now, shard);
                alarm(MonitorArchiveAlerter.KIND_ENCODE_FAIL, shard.toString(),
                        "转码连续失败 " + now + " 次，已停止自动重试，原始帧保留待人工处理", null);
            } else {
                log.warn("留存转码失败（第 {} 次），稍后重试：{}", now, shard);
            }
        }
    }

    /** 真实帧率 = 帧数 / 时长；数据异常时回退到配置帧率。 */
    public static double realFps(MonitorArchiveService.Meta meta, int fallback) {
        long span = meta.endMs - meta.startMs;
        if (meta.frameCount < 2 || span <= 0) return fallback;
        double fps = meta.frameCount * 1000.0 / span;
        if (fps <= 0 || fps > 240) return fallback;
        return Math.round(fps * 100.0) / 100.0;
    }

    public List<String> command(Path frames, Path mp4, double realFps) {
        List<String> cmd = new ArrayList<>();
        cmd.add(cfg.getFfmpegPath());
        cmd.add("-y");
        cmd.add("-loglevel");
        cmd.add("error");
        cmd.add("-framerate");
        cmd.add(String.format(Locale.ROOT, "%.2f", realFps));
        cmd.add("-i");
        cmd.add(frames.resolve("%06d.jpg").toString());

        // 同一小时若有语音裸流，作为第二路输入混流。
        // APK 上行就是 8kHz/16bit 小端/单声道，直接按 s16le 读，无需先转 WAV。
        Path audio = frames.getParent().resolve(MonitorArchiveService.AUDIO_FILE);
        boolean hasAudio = cfg.isAudioEnabled() && Files.isRegularFile(audio) && sizeOf(audio) > 0;
        if (hasAudio) {
            cmd.add("-f");
            cmd.add("s16le");
            cmd.add("-ar");
            cmd.add("8000");
            cmd.add("-ac");
            cmd.add("1");
            cmd.add("-i");
            cmd.add(audio.toString());
        }

        cmd.add("-c:v");
        cmd.add("libx264");
        cmd.add("-preset");
        cmd.add(cfg.getFfmpegPreset());
        cmd.add("-crf");
        cmd.add(String.valueOf(cfg.getFfmpegCrf()));
        cmd.add("-pix_fmt");
        cmd.add("yuv420p");
        if (hasAudio) {
            cmd.add("-c:a");
            cmd.add("aac");
            cmd.add("-b:a");
            cmd.add("32k");
            // 帧可能因队列满被丢弃，视频与语音时长不会完全一致；取短的避免长时间音画错位
            cmd.add("-shortest");
        }
        cmd.add("-movflags");
        cmd.add("+faststart");
        cmd.add(mp4.toString());
        return cmd;
    }

    private static long sizeOf(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0;
        }
    }

    /** 执行 ffmpeg；stderr/stdout 重定向到日志文件而非读进 Java 内存（Java 8 无 Redirect.DISCARD）。 */
    int run(List<String> command, Path shard) {
        File logFile = shard.resolve("ffmpeg.log").toFile();
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectError(logFile);
            pb.redirectOutput(logFile);
            Process p = pb.start();
            return p.waitFor();
        } catch (Exception e) {
            log.warn("执行 ffmpeg 失败：{}", shard, e);
            return -1;
        }
    }

    private boolean mp4Produced(Path mp4) {
        try {
            return Files.exists(mp4) && Files.size(mp4) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    public static Path mp4Path(Path shard) {
        String hour = shard.getFileName().toString();
        return shard.getParent().resolve(hour + ".mp4");
    }

    private static void deleteQuietly(Path path) {
        if (!Files.exists(path)) return;
        try {
            if (Files.isDirectory(path)) {
                try (Stream<Path> walk = Files.walk(path)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) { }
                    });
                }
            } else {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            log.warn("删除残留失败 {}", path, e);
        }
    }

    /** 测试用：清空失败计数与 ffmpeg 探测缓存。 */
    void reset() {
        failures.clear();
        ffmpegAvailable = null;
    }
}
