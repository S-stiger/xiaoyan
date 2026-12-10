package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import javax.mail.internet.MimeMessage;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 监控留存失败告警：仅在留存链路真正失败（落盘 / 转码 / 清理失败）时发邮件通知管理员。
 *
 * <p>不轮询磁盘空间：磁盘满导致的写失败会在写帧时告警。收件人复用
 * {@code app.admin.emails}（管理员白名单），与「谁能看监控」的
 * {@code xiaoyan.monitor.emails} 是两套，互不影响。</p>
 *
 * <p>为了避免磁盘写故障时每帧都发一封、把邮箱打爆，按「告警类型 + 对象」做冷却去重；
 * 邮件服务未配置或发送失败时只记日志，绝不把异常抛回留存链路。</p>
 */
@Service
public class MonitorArchiveAlerter {

    private static final Logger log = LoggerFactory.getLogger(MonitorArchiveAlerter.class);

    public static final String KIND_MKDIR_FAIL = "MKDIR_FAIL";
    public static final String KIND_WRITE_FAIL = "WRITE_FAIL";
    public static final String KIND_META_FAIL = "META_FAIL";
    public static final String KIND_READY_FAIL = "READY_FAIL";
    public static final String KIND_FFMPEG_MISSING = "FFMPEG_MISSING";
    public static final String KIND_META_CORRUPT = "META_CORRUPT";
    public static final String KIND_ENCODE_FAIL = "ENCODE_FAIL";
    public static final String KIND_SCAN_FAIL = "SCAN_FAIL";
    public static final String KIND_CLEAN_FAIL = "CLEAN_FAIL";

    private final MonitorProperties.Archive cfg;
    private final ObjectProvider<JavaMailSender> mailSender;
    private final String mailFrom;
    private final List<String> recipients;
    /** key = 告警类型|对象，value = 上次实际发出邮件的时间戳。 */
    private final Map<String, Long> lastSent = new ConcurrentHashMap<>();

    public MonitorArchiveAlerter(MonitorProperties properties,
                                 @Value("${app.admin.emails:}") String adminEmails,
                                 @Value("${spring.mail.username:}") String mailFrom,
                                 ObjectProvider<JavaMailSender> mailSender) {
        this.cfg = properties.getArchive();
        this.mailSender = mailSender;
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
        this.recipients = Arrays.stream(adminEmails == null ? new String[0] : adminEmails.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).distinct().collect(Collectors.toList());
    }

    /**
     * 上报一次留存失败。冷却期内同类同对象只发一次；返回 true 表示本次确实发了邮件。
     * 发送失败不抛异常，只记日志，避免影响留存主链路。
     */
    public boolean alert(String kind, String target, String detail) {
        return alert(kind, target, detail, null);
    }

    /** 带异常对象的版本，堆栈摘要附在邮件里。 */
    public boolean alert(String kind, String target, String detail, Throwable error) {
        if (!cfg.isAlertEnabled()) return false;
        String key = kind + "|" + safe(target);
        long now = System.currentTimeMillis();
        long cooldown = Math.max(1, cfg.getAlertCooldownMinutes()) * 60_000L;
        Long previous = lastSent.get(key);
        if (previous != null && now - previous < cooldown) return false;

        String fullDetail = detail == null ? "" : detail;
        if (error != null) {
            String stack = stackOf(error);
            if (!stack.isEmpty()) fullDetail += (fullDetail.isEmpty() ? "" : "\n") + stack;
        }
        String subject = "【小严监控留存】" + label(kind) + (safe(target).isEmpty() ? "" : " · " + clip(target, 40));
        boolean sent = deliver(subject, html(kind, target, fullDetail));
        if (sent) lastSent.put(key, now);
        else log.warn("监控留存告警未发出（已记日志）：{} {} {}", kind, target, fullDetail);
        return sent;
    }

    /** 真正发邮件；测试可覆盖此方法断言发信内容，不依赖 SMTP。 */
    protected boolean deliver(String subject, String bodyHtml) {
        if (recipients.isEmpty()) {
            log.warn("监控留存告警收件人为空，请配置 app.admin.emails");
            return false;
        }
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            log.warn("邮件服务未配置，监控留存告警仅记录日志：{}", subject);
            return false;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            if (!mailFrom.isEmpty()) helper.setFrom(mailFrom);
            helper.setTo(recipients.toArray(new String[0]));
            helper.setSubject(subject);
            helper.setText(bodyHtml, true);
            sender.send(message);
            log.info("监控留存告警邮件已发送：{} -> {}", subject, recipients);
            return true;
        } catch (Exception e) {
            log.warn("监控留存告警邮件发送失败：{}", subject, e);
            return false;
        }
    }

    /** 测试用：清空冷却。 */
    public void reset() {
        lastSent.clear();
    }

    private String html(String kind, String target, String detail) {
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
        String advice = advice(kind);
        String detailHtml = escape(detail).replace("\n", "<br/>");
        return "<div style=\"margin:0;padding:24px 12px;background:#F7F4ED;font-family:-apple-system,"
                + "BlinkMacSystemFont,'PingFang SC','Microsoft YaHei',sans-serif;color:#2B2B2B;\">"
                + "<div style=\"max-width:560px;margin:0 auto;padding:28px 26px;background:#FFFDF8;"
                + "border:1px solid #E5DFD3;border-radius:18px;box-shadow:0 12px 32px rgba(43,43,43,.08);\">"
                + "<div style=\"width:44px;height:44px;margin:0 auto 14px;border-radius:12px;background:#A83232;"
                + "color:#FFFDF8;text-align:center;line-height:44px;font-family:serif;font-size:24px;\">严</div>"
                + "<h2 style=\"margin:0 0 6px;text-align:center;font-family:serif;font-size:22px;letter-spacing:4px;\">"
                + "监控留存失败告警</h2>"
                + "<p style=\"margin:0 0 22px;text-align:center;font-size:12px;color:#9A9A9A;letter-spacing:2px;\">"
                + "一器一用 · 各从其时</p>"
                + row("失败类型", label(kind))
                + row("对象", safe(target).isEmpty() ? "—" : clip(target, 160))
                + row("发生时间", time)
                + "<div style=\"margin:6px 0 18px;padding:14px 16px;background:#FBF6E9;border:1px dashed #D8C9A8;"
                + "border-radius:12px;font-size:12px;line-height:1.9;color:#6B6B6B;word-break:break-all;\">"
                + "<b style=\"color:#A83232;\">详情</b><br/>" + (detailHtml.isEmpty() ? "—" : detailHtml) + "</div>"
                + "<div style=\"margin:0 0 8px;padding:14px 16px;background:#FFF;border:1px solid #E5DFD3;"
                + "border-radius:12px;font-size:12px;line-height:1.9;color:#6B6B6B;\">"
                + "<b style=\"color:#2B2B2B;\">处理建议</b><br/>" + escape(advice) + "</div>"
                + "<div style=\"margin-top:22px;padding-top:14px;border-top:1px solid #E5DFD3;text-align:center;"
                + "font-size:11px;color:#9A9A9A;letter-spacing:1px;\">同类告警 30 分钟内只提醒一次 · 小严漂亮</div>"
                + "</div></div>";
    }

    private static String row(String name, String value) {
        return "<div style=\"margin:0 0 8px;font-size:13px;line-height:1.8;\">"
                + "<span style=\"color:#9A9A9A;\">" + escape(name) + "：</span>"
                + "<b style=\"color:#2B2B2B;\">" + escape(value) + "</b></div>";
    }

    private static String label(String kind) {
        if (kind == null) return "未知异常";
        switch (kind) {
            case KIND_MKDIR_FAIL: return "创建留存目录失败";
            case KIND_WRITE_FAIL: return "写入画面帧失败";
            case KIND_META_FAIL: return "写入分片元数据失败";
            case KIND_READY_FAIL: return "标记分片完成失败";
            case KIND_FFMPEG_MISSING: return "ffmpeg 不可用";
            case KIND_META_CORRUPT: return "分片元数据损坏";
            case KIND_ENCODE_FAIL: return "转码连续失败";
            case KIND_SCAN_FAIL: return "扫描留存目录失败";
            case KIND_CLEAN_FAIL: return "清理留存文件失败";
            default: return kind;
        }
    }

    private static String advice(String kind) {
        if (KIND_FFMPEG_MISSING.equals(kind)) {
            return "请在服务器安装 ffmpeg 并在 ffmpeg-path 配置正确路径，安装后重启服务即可自动补转历史分片；"
                    + "未安装期间原始 JPEG 帧仍会保留。";
        }
        if (KIND_ENCODE_FAIL.equals(kind) || KIND_META_CORRUPT.equals(kind)) {
            return "原始帧已保留，可在服务器上用 ffmpeg 手工补转；也可查看分片目录下的 ffmpeg.log 定位原因。";
        }
        if (KIND_CLEAN_FAIL.equals(kind) || KIND_SCAN_FAIL.equals(kind)) {
            return "请检查留存目录的读写权限与磁盘健康状态（df -h / dmesg），必要时手工清理。";
        }
        return "请检查留存目录权限、磁盘空间与磁盘健康状态。实时观看不受影响，异常期间该段留存可能缺失。";
    }

    private static String stackOf(Throwable error) {
        StringWriter sw = new StringWriter();
        error.printStackTrace(new PrintWriter(sw));
        String text = sw.toString();
        return text.length() > 1500 ? text.substring(0, 1500) + "\n…（堆栈已截断）" : text;
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String safe(String value) { return value == null ? "" : value.trim(); }

    private static String clip(String value, int max) {
        String s = safe(value);
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
