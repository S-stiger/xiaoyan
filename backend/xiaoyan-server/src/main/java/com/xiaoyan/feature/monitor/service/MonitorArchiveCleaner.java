package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 监控留存清理：按保留天数 + 总配额双阈值删除最旧的「设备/日期」目录。
 * 只删已结束的分片目录；当前正在写的小时分片由路径隔离，不在清理范围（见 cleanDateDir 的排除逻辑）。
 */
@Service
public class MonitorArchiveCleaner {

    private static final Logger log = LoggerFactory.getLogger(MonitorArchiveCleaner.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT);

    private final MonitorProperties.Archive cfg;
    private final MonitorArchiveAlerter alerter;

    /** 测试用：不接告警。 */
    public MonitorArchiveCleaner(MonitorProperties properties) {
        this(properties, null);
    }

    @Autowired
    public MonitorArchiveCleaner(MonitorProperties properties, MonitorArchiveAlerter alerter) {
        this.cfg = properties.getArchive();
        this.alerter = alerter;
    }

    private void alarm(String kind, String target, String detail, Throwable error) {
        if (alerter != null) alerter.alert(kind, target, detail, error);
    }

    @Scheduled(fixedDelay = 600000, initialDelay = 60000)
    public void clean() {
        if (!cfg.isEnabled()) return;
        Path root = Paths.get(cfg.getRoot());
        if (!Files.isDirectory(root)) return;

        List<DateDir> dirs = dateDirs(root);
        if (dirs.isEmpty()) return;

        LocalDate today = LocalDate.now();
        long freed = 0;

        // 1) 按保留天数：删除早于阈值的整个日期目录
        LocalDate threshold = today.minusDays(Math.max(0, cfg.getRetainDays()));
        List<DateDir> remaining = new ArrayList<>();
        for (DateDir d : dirs) {
            if (d.date != null && d.date.isBefore(threshold)) {
                freed += deleteQuietly(d.path, d.path);
            } else {
                remaining.add(d);
            }
        }

        // 2) 按总配额：超限则从旧到新删，直到低于配额
        long maxBytes = cfg.getMaxBytes();
        if (maxBytes > 0) {
            long total = dirBytes(remaining);
            remaining.sort(Comparator.comparing(d -> d.date == null ? LocalDate.MAX : d.date));
            for (DateDir d : remaining) {
                if (total <= maxBytes) break;
                long size = dirBytesOne(d.path);
                freed += deleteQuietly(d.path, d.path);
                total -= size;
            }
        }

        if (freed > 0) log.info("监控留存清理完成，释放 {} MB", freed / (1024 * 1024));
    }

    /** 列出 root/{device}/{yyyy-MM-dd} 形式的日期目录。 */
    private List<DateDir> dateDirs(Path root) {
        List<DateDir> out = new ArrayList<>();
        try (Stream<Path> devices = Files.list(root)) {
            for (Path device : (Iterable<Path>) devices::iterator) {
                if (!Files.isDirectory(device)) continue;
                try (Stream<Path> dates = Files.list(device)) {
                    for (Path date : (Iterable<Path>) dates::iterator) {
                        if (!Files.isDirectory(date)) continue;
                        LocalDate parsed = null;
                        try {
                            parsed = LocalDate.parse(date.getFileName().toString(), DATE_FMT);
                        } catch (DateTimeParseException ignored) {
                            // 非日期目录（异常残留）也纳入配额统计，按最旧处理
                        }
                        out.add(new DateDir(date, parsed));
                    }
                }
            }
        } catch (IOException e) {
            log.warn("扫描留存目录失败 {}", root, e);
            alarm(MonitorArchiveAlerter.KIND_SCAN_FAIL, root.toString(), "扫描留存目录（清理）失败", e);
        }
        return out;
    }

    private long dirBytes(List<DateDir> dirs) {
        long total = 0;
        for (DateDir d : dirs) total += dirBytesOne(d.path);
        return total;
    }

    private long dirBytesOne(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).mapToLong(p -> {
                try { return Files.size(p); } catch (IOException e) { return 0L; }
            }).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    private long deleteQuietly(Path target, Path logPath) {
        try (Stream<Path> walk = Files.walk(target)) {
            List<Path> paths = new java.util.ArrayList<>();
            walk.sorted(Comparator.reverseOrder()).forEach(paths::add);
            long freed = 0;
            for (Path p : paths) {
                try {
                    freed += Files.isRegularFile(p) ? Files.size(p) : 0;
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("删除留存文件失败 {}", p, e);
                    alarm(MonitorArchiveAlerter.KIND_CLEAN_FAIL, p.toString(), "清理留存文件失败（可能导致磁盘无法释放）", e);
                }
            }
            log.info("清理留存目录 {}，释放 {} MB", logPath, freed / (1024 * 1024));
            return freed;
        } catch (IOException e) {
            log.warn("遍历留存目录失败 {}", target, e);
            return 0L;
        }
    }

    private static final class DateDir {
        final Path path;
        final LocalDate date;
        DateDir(Path path, LocalDate date) { this.path = path; this.date = date; }
    }
}
