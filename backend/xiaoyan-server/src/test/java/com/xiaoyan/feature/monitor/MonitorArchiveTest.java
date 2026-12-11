package com.xiaoyan.feature.monitor;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import com.xiaoyan.feature.monitor.service.MonitorArchiveCleaner;
import com.xiaoyan.feature.monitor.service.MonitorArchiveEncoder;
import com.xiaoyan.feature.monitor.service.MonitorArchiveService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

/** 留存纯逻辑测试：不依赖 Spring 容器与外部 ffmpeg。 */
class MonitorArchiveTest {

    private static final byte[] JPEG = new byte[]{1, 2, 3, 4, 5};
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT);

    @TempDir Path temp;

    private MonitorProperties props(Path root, int queueCapacity) {
        MonitorProperties p = new MonitorProperties();
        MonitorProperties.Archive a = new MonitorProperties.Archive();
        a.setEnabled(true);
        a.setRoot(root.toString());
        a.setQueueCapacity(queueCapacity);
        a.setFfmpegPath("ffmpeg");
        p.setArchive(a);
        return p;
    }

    private MonitorArchiveService service(MonitorProperties p) {
        return new MonitorArchiveService(p); // 不调 start()，用 flush() 同步落盘
    }

    private long hourMs(int year, int month, int day, int hour) {
        Calendar c = Calendar.getInstance(TimeZone.getDefault());
        c.clear();
        c.set(year, month - 1, day, hour, 0, 0);
        return c.getTimeInMillis();
    }

    // ------------------------------------------------------------------
    // 队列与落盘
    // ------------------------------------------------------------------

    @Test
    void offerDropsWhenFullAndDisabled() {
        MonitorProperties p = props(temp.resolve("a"), 2);
        MonitorArchiveService svc = service(p);
        svc.offer("phone-1", JPEG, hourMs(2026, 12, 9, 14));
        svc.offer("phone-1", JPEG, hourMs(2026, 12, 9, 14));
        svc.offer("phone-1", JPEG, hourMs(2026, 12, 9, 14)); // 第三条溢出
        assertEquals(1, svc.droppedCount());
        svc.flush();
        assertEquals(2, svc.writtenCount());

        // 关闭后 offer 直接忽略
        p.getArchive().setEnabled(false);
        svc.offer("phone-1", JPEG, hourMs(2026, 12, 9, 14));
        assertEquals(2, svc.writtenCount());
    }

    @Test
    void invalidDeviceIdIsRejected() {
        MonitorArchiveService svc = service(props(temp.resolve("b"), 10));
        svc.offer("../evil", JPEG, hourMs(2026, 12, 9, 14));
        svc.offer("a/b", JPEG, hourMs(2026, 12, 9, 14));
        svc.offer("phone-OK_9", JPEG, hourMs(2026, 12, 9, 14));
        svc.flush();
        assertEquals(2, svc.droppedCount());
        assertEquals(1, svc.writtenCount());
        assertTrue(Files.exists(temp.resolve("b").resolve("phone-OK_9")));
        assertFalse(Files.exists(temp.resolve("b").resolve("evil")));
    }

    @Test
    void writesShardFramesMetaAndReadyMarker() throws Exception {
        MonitorArchiveService svc = service(props(temp.resolve("c"), 100));
        long t1 = hourMs(2026, 12, 9, 14);
        svc.offer("phone-x", JPEG, t1);
        svc.offer("phone-x", JPEG, t1 + 1000);
        svc.flush();
        svc.finalizeCurrentShard();

        String date = MonitorArchiveService.dateOf(t1);
        String hour = MonitorArchiveService.hourOf(t1);
        Path shard = temp.resolve("c").resolve("phone-x").resolve(date).resolve(hour);
        assertTrue(Files.exists(shard.resolve(MonitorArchiveService.FRAMES_DIR).resolve("000001.jpg")));
        assertTrue(Files.exists(shard.resolve(MonitorArchiveService.FRAMES_DIR).resolve("000002.jpg")));

        String meta = new String(Files.readAllBytes(
                shard.resolve(MonitorArchiveService.FRAMES_DIR).resolve(MonitorArchiveService.META_FILE)),
                StandardCharsets.UTF_8);
        assertTrue(meta.contains("frameCount=2"));
        assertTrue(meta.contains("startMs=" + t1));
        assertTrue(meta.contains("endMs=" + (t1 + 1000)));
        assertTrue(Files.exists(shard.resolve(MonitorArchiveService.READY_FILE)));
    }

    @Test
    void hourChangeStartsNewShard() {
        MonitorArchiveService svc = service(props(temp.resolve("d"), 100));
        long t14 = hourMs(2026, 12, 9, 14);
        long t15 = hourMs(2026, 12, 9, 15);
        svc.offer("phone-y", JPEG, t14);
        svc.offer("phone-y", JPEG, t15);
        svc.flush();
        svc.finalizeCurrentShard();

        Path root = temp.resolve("d").resolve("phone-y");
        String date = MonitorArchiveService.dateOf(t14);
        assertTrue(Files.exists(root.resolve(date).resolve("14")
                .resolve(MonitorArchiveService.FRAMES_DIR).resolve("000001.jpg")));
        assertTrue(Files.exists(root.resolve(date).resolve("15")
                .resolve(MonitorArchiveService.FRAMES_DIR).resolve("000001.jpg")));
        assertTrue(Files.exists(root.resolve(date).resolve("14").resolve(MonitorArchiveService.READY_FILE)));
    }

    // ------------------------------------------------------------------
    // 语音留存
    // ------------------------------------------------------------------

    @Test
    void offerAudioWritesPcmIntoHourDir() throws Exception {
        MonitorArchiveService svc = service(props(temp.resolve("j1"), 100));
        long t = hourMs(2026, 12, 9, 16);
        byte[] pcm = new byte[]{1, 2, 3, 4, 5, 6};
        svc.offerAudio("phone-a", pcm, t);
        svc.flushAudio();
        assertEquals(1, svc.audioWrittenCount());

        Path shard = temp.resolve("j1").resolve("phone-a")
                .resolve(MonitorArchiveService.dateOf(t)).resolve(MonitorArchiveService.hourOf(t));
        assertArrayEquals(pcm, Files.readAllBytes(shard.resolve(MonitorArchiveService.AUDIO_FILE)));
    }

    @Test
    void finalizeFreezesAudioOfThatHour() throws Exception {
        MonitorArchiveService svc = service(props(temp.resolve("j2"), 100));
        long t = hourMs(2026, 12, 9, 17);
        byte[] pcm = new byte[]{9, 8};
        svc.offerAudio("phone-a", pcm, t);
        svc.flushAudio();

        // 推一帧画面并收尾该小时，模拟整点切换
        svc.offer("phone-a", JPEG, t);
        svc.flush();
        svc.finalizeCurrentShard();

        Path shard = temp.resolve("j2").resolve("phone-a")
                .resolve(MonitorArchiveService.dateOf(t)).resolve(MonitorArchiveService.hourOf(t));
        assertTrue(Files.exists(shard.resolve(MonitorArchiveService.AUDIO_FROZEN)));
        assertTrue(Files.exists(shard.resolve(MonitorArchiveService.READY_FILE)));

        // 收尾后再来的同小时语音应被丢弃，不会写进已完成的成片
        svc.offerAudio("phone-a", pcm, t);
        svc.flushAudio();
        assertArrayEquals(pcm, Files.readAllBytes(shard.resolve(MonitorArchiveService.AUDIO_FILE)));
        assertEquals(1, svc.audioWrittenCount());
    }

    @Test
    void audioDisabledDoesNotWritePcm() throws Exception {
        MonitorProperties p = props(temp.resolve("j3"), 100);
        p.getArchive().setAudioEnabled(false);
        MonitorArchiveService svc = service(p);
        svc.offerAudio("phone-a", new byte[]{1, 2}, hourMs(2026, 12, 9, 16));
        svc.flushAudio();
        assertEquals(0, svc.audioWrittenCount());
    }

    @Test
    void commandMixesAudioOnlyWhenPcmExists() throws Exception {
        MonitorProperties p = props(temp.resolve("j4"), 10);
        MonitorArchiveEncoder enc = new MonitorArchiveEncoder(p);
        Path shard = temp.resolve("j4").resolve("phone").resolve("2026-12-10").resolve("18");
        Path frames = shard.resolve(MonitorArchiveService.FRAMES_DIR);
        Files.createDirectories(frames);
        Path audio = shard.resolve(MonitorArchiveService.AUDIO_FILE);

        Files.write(audio, new byte[]{1, 2, 3, 4});
        List<String> withSound = enc.command(frames, MonitorArchiveEncoder.mp4Path(shard), 25);
        assertTrue(withSound.contains("s16le"), "裸 PCM 应作为第二路输入");
        assertTrue(withSound.contains("8000"), "采样率应显式指定");
        assertTrue(withSound.contains("aac"), "音轨应编成 AAC");
        assertTrue(withSound.contains("-shortest"), "音画时长不等时取短的");

        Files.delete(audio);
        List<String> videoOnly = enc.command(frames, MonitorArchiveEncoder.mp4Path(shard), 25);
        assertFalse(videoOnly.contains("s16le"), "没有语音时保持纯视频命令");
        assertFalse(videoOnly.contains("-shortest"));
    }

    // ------------------------------------------------------------------
    // 转码辅助
    // ------------------------------------------------------------------

    @Test
    void realFpsUsesMetaAndFallsBackOnBadData() {
        MonitorArchiveService.Meta good = new MonitorArchiveService.Meta(1000, 5000, 100); // 100帧/4秒=25
        assertEquals(25.0, MonitorArchiveEncoder.realFps(good, 30));
        MonitorArchiveService.Meta bad = new MonitorArchiveService.Meta(5000, 1000, 100); // 时长为负
        assertEquals(30, MonitorArchiveEncoder.realFps(bad, 30));
        MonitorArchiveService.Meta one = new MonitorArchiveService.Meta(1000, 2000, 1); // 单帧
        assertEquals(30, MonitorArchiveEncoder.realFps(one, 30));
    }

    @Test
    void commandUsesRealFpsAndCrf() {
        MonitorProperties p = props(temp.resolve("e"), 10);
        p.getArchive().setFfmpegCrf(28);
        p.getArchive().setFfmpegPreset("ultrafast");
        MonitorArchiveEncoder enc = new MonitorArchiveEncoder(p);
        Path frames = temp.resolve("e").resolve("_frames");
        Path mp4 = temp.resolve("e").resolve("14.mp4");
        List<String> cmd = enc.command(frames, mp4, 12.5);
        assertTrue(cmd.contains("ffmpeg"));
        assertTrue(cmd.contains("-framerate"));
        assertTrue(cmd.contains("12.50"));
        assertTrue(cmd.contains("-crf"));
        assertTrue(cmd.contains("28"));
        assertTrue(cmd.contains("ultrafast"));
        assertTrue(cmd.contains(mp4.toString()));
        assertEquals(mp4, MonitorArchiveEncoder.mp4Path(frames.getParent().resolve("14")));
    }

    @Test
    void readyShardsFindsOnlyMarkedShards() throws Exception {
        MonitorArchiveService svc = service(props(temp.resolve("f"), 100));
        long t = hourMs(2026, 12, 9, 14);
        svc.offer("phone-z", JPEG, t);
        svc.flush();
        svc.finalizeCurrentShard(); // 14 点分片 ready

        svc.offer("phone-z", JPEG, hourMs(2026, 12, 9, 15));
        svc.flush(); // 15 点分片尚未 finalize

        MonitorArchiveEncoder enc = new MonitorArchiveEncoder(props(temp.resolve("f"), 10));
        List<Path> ready = enc.readyShards();
        assertEquals(1, ready.size());
        assertTrue(ready.get(0).endsWith("14"));
    }

    // ------------------------------------------------------------------
    // 清理
    // ------------------------------------------------------------------

    @Test
    void cleanerRemovesExpiredDateDirs() throws Exception {
        Path root = temp.resolve("g");
        MonitorProperties p = props(root, 10);
        p.getArchive().setRetainDays(2);
        p.getArchive().setMaxBytes(0); // 关闭配额清理，只测天数

        String old = LocalDate.now().minusDays(10).format(DATE_FMT);
        String recent = LocalDate.now().minusDays(1).format(DATE_FMT);
        Path oldDir = root.resolve("phone-1").resolve(old).resolve("14");
        Files.createDirectories(oldDir);
        Files.write(oldDir.resolve("14.mp4"), JPEG);
        Path recentDir = root.resolve("phone-1").resolve(recent).resolve("15");
        Files.createDirectories(recentDir);
        Files.write(recentDir.resolve("15.mp4"), JPEG);

        new MonitorArchiveCleaner(p).clean();

        assertFalse(Files.exists(root.resolve("phone-1").resolve(old)));
        assertTrue(Files.exists(root.resolve("phone-1").resolve(recent)));
    }

    @Test
    void cleanerEnforcesQuotaFromOldest() throws Exception {
        Path root = temp.resolve("h");
        MonitorProperties p = props(root, 10);
        p.getArchive().setRetainDays(365); // 天数不触发
        p.getArchive().setMaxBytes(6);     // 只有 6 字节配额：两个 5 字节文件需删到只剩一个

        String d1 = LocalDate.now().minusDays(3).format(DATE_FMT);
        String d2 = LocalDate.now().minusDays(2).format(DATE_FMT);
        for (String d : new String[]{d1, d2}) {
            Path dir = root.resolve("phone-1").resolve(d).resolve("14");
            Files.createDirectories(dir);
            Files.write(dir.resolve("14.mp4"), JPEG);
        }

        new MonitorArchiveCleaner(p).clean();

        assertFalse(Files.exists(root.resolve("phone-1").resolve(d1)), "最旧目录应被删");
        assertTrue(Files.exists(root.resolve("phone-1").resolve(d2)), "剩余一个应保留");
    }

    @Test
    void disabledArchiveCleanerDoesNothing() throws Exception {
        Path root = temp.resolve("i");
        MonitorProperties p = props(root, 10);
        p.getArchive().setEnabled(false);
        String old = LocalDate.now().minusDays(100).format(DATE_FMT);
        Path dir = root.resolve("phone-1").resolve(old);
        Files.createDirectories(dir);
        new MonitorArchiveCleaner(p).clean();
        assertTrue(Files.exists(dir));
    }
}
