package com.xiaoyan.feature.monitor;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import com.xiaoyan.feature.monitor.service.MonitorArchiveAlerter;
import com.xiaoyan.feature.monitor.service.MonitorArchiveEncoder;
import com.xiaoyan.feature.monitor.service.MonitorArchiveService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 留存告警纯逻辑测试：覆盖方法直接记录发信内容，不依赖 SMTP 与 Spring 容器。 */
class MonitorArchiveAlertTest {

    @TempDir Path temp;

    private MonitorProperties props(Path root) {
        MonitorProperties p = new MonitorProperties();
        MonitorProperties.Archive a = new MonitorProperties.Archive();
        a.setEnabled(true);
        a.setRoot(root.toString());
        a.setAlertEnabled(true);
        a.setAlertCooldownMinutes(30);
        p.setArchive(a);
        return p;
    }

    static final class RecordingAlerter extends MonitorArchiveAlerter {
        final List<String> subjects = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        final List<String[]> alerts = new ArrayList<>();

        RecordingAlerter(MonitorProperties props, String adminEmails) {
            super(props, adminEmails, "from@test.local", null);
        }

        @Override
        protected boolean deliver(String subject, String bodyHtml) {
            subjects.add(subject);
            bodies.add(bodyHtml);
            return true;
        }

        @Override
        public boolean alert(String kind, String target, String detail, Throwable error) {
            alerts.add(new String[]{kind, target, detail});
            return super.alert(kind, target, detail, error);
        }
    }

    @Test
    void cooldownDedupsSameKindAndTarget() {
        RecordingAlerter alerter = new RecordingAlerter(props(temp.resolve("a")), "admin@test.local");
        assertTrue(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/root/1.jpg", "磁盘满"));
        assertFalse(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/root/1.jpg", "磁盘满"));
        assertTrue(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/root/2.jpg", "磁盘满"));
        assertTrue(alerter.alert(MonitorArchiveAlerter.KIND_MKDIR_FAIL, "/root/1.jpg", "无权限"));
        assertEquals(3, alerter.subjects.size());

        alerter.reset();
        assertTrue(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/root/1.jpg", "磁盘满"));
        assertEquals(4, alerter.subjects.size());
    }

    @Test
    void disabledAlertSendsNothing() {
        MonitorProperties p = props(temp.resolve("b"));
        p.getArchive().setAlertEnabled(false);
        RecordingAlerter alerter = new RecordingAlerter(p, "admin@test.local");
        assertFalse(alerter.alert(MonitorArchiveAlerter.KIND_CLEAN_FAIL, "/root", "删除失败"));
        assertTrue(alerter.subjects.isEmpty());
    }

    @Test
    void mailContainsLabelTargetAndEscapedDetail() {
        RecordingAlerter alerter = new RecordingAlerter(props(temp.resolve("c")), "admin@test.local");
        assertTrue(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/data/phone-1/a.jpg",
                "路径 <x> & \"y\" 写入失败"));
        assertTrue(alerter.subjects.get(0).contains("写入画面帧失败"));
        assertTrue(alerter.subjects.get(0).contains("phone-1"));
        String html = alerter.bodies.get(0);
        assertTrue(html.contains("&lt;x&gt;"), "详情必须做 HTML 转义");
        assertTrue(html.contains("&amp;"));
        assertFalse(html.contains("<x>"));
        assertTrue(html.contains("处理建议"));
    }

    @Test
    void archiveServicesReportFailuresToAlerter() throws Exception {
        Path blocked = temp.resolve("blocked-root");
        Files.write(blocked, "not a directory".getBytes(StandardCharsets.UTF_8));
        MonitorProperties p = props(blocked);
        RecordingAlerter alerter = new RecordingAlerter(p, "admin@test.local");

        MonitorArchiveService svc = new MonitorArchiveService(p, alerter);
        svc.offer("phone-1", new byte[]{1, 2, 3}, System.currentTimeMillis());
        svc.flush();
        assertTrue(alerter.alerts.stream().anyMatch(a -> MonitorArchiveAlerter.KIND_MKDIR_FAIL.equals(a[0])),
                "建目录失败应上报告警");

        p.getArchive().setFfmpegPath("ffmpeg-not-installed-xiaoyan-test");
        MonitorArchiveEncoder encoder = new MonitorArchiveEncoder(p, alerter);
        assertFalse(encoder.ffmpegReady());
        assertTrue(alerter.alerts.stream().anyMatch(a -> MonitorArchiveAlerter.KIND_FFMPEG_MISSING.equals(a[0])),
                "ffmpeg 不可用应上报告警");
    }

    @Test
    void missingRecipientsAreHandledWithoutThrowing() {
        // 用真实 alerter（不覆盖 deliver）：收件人为空、邮件服务为 null 时安全降级
        MonitorArchiveAlerter alerter = new MonitorArchiveAlerter(
                props(temp.resolve("e")), " , , ", "from@test.local", null);
        assertFalse(alerter.alert(MonitorArchiveAlerter.KIND_WRITE_FAIL, "/x", "detail"));
    }
}
