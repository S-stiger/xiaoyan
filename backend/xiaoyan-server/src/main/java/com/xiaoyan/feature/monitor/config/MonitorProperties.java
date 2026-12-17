package com.xiaoyan.feature.monitor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 监控画面配置：观看白名单、推流限制、摄像头源列表。 */
@Component
@ConfigurationProperties(prefix = "xiaoyan.monitor")
public class MonitorProperties {

    /** 观看白名单逗号分隔，精确匹配忽略大小写；留空则无人可见。 */
    private String emails = "";

    private int maxFrameBytes = 204800;

    private int maxFps = 30;

    private int maxViewers = 5;

    private int ticketTtlSeconds = 60;

    private int mediaTokenTtlSeconds = 1800;

    /** MediaMTX 鉴权回调共享密钥。 */
    private String mediaAuthSecret = "change-me";

    private int offlineSeconds = 10;

    /** 摄像头源（RTSP / RTMP / MJPEG），由 MediaMTX 拉流并输出 HLS。 */
    private List<Source> sources = new ArrayList<>();

    /** 服务端留存（旁路异步，只留存不回放）。 */
    private Archive archive = new Archive();

    /** 婴儿看护：识别 + 动静检测（旁路异步，只在 H5 打开开关且有观众时推理）。 */
    private Baby baby = new Baby();

    public static class Archive {
        /** 默认关闭，显式开启后才落盘。 */
        private boolean enabled = false;
        /** 留存根目录；必须指向数据盘，不放进 jar / zip。 */
        private String root = "./monitor-archive";
        /** 目标帧率，与 App 设置一致。 */
        private int fps = 30;
        /** 分片时长（分钟）。 */
        private int segmentMinutes = 60;
        /** 保留天数。 */
        private int retainDays = 30;
        /** 总配额（字节），0 表示不限。 */
        private long maxBytes = 536870912000L;
        /** 有界队列容量，满则丢帧（只丢留存，不影响实时）。 */
        private int queueCapacity = 600;
        /** 外部 ffmpeg 可执行文件路径；默认用部署包自带的 Linux x86_64 静态版。 */
        private String ffmpegPath = "./bin/ffmpeg";
        /** H.264 质量，越小越清晰越大。 */
        private int ffmpegCrf = 25;
        /** 编码速度/压缩率权衡。 */
        private String ffmpegPreset = "veryfast";
        /** 转码失败重试次数。 */
        private int encodeRetry = 3;
        /** 是否把上行语音一起留存并混入 MP4；关掉则 MP4 只有画面。 */
        private boolean audioEnabled = true;

        /** 留存异常是否发邮件通知管理员。 */
        private boolean alertEnabled = true;
        /** 同类告警冷却时间（分钟），冷却期内只发一次，防邮件轰炸。 */
        private int alertCooldownMinutes = 30;

        public boolean isAlertEnabled() { return alertEnabled; }
        public void setAlertEnabled(boolean alertEnabled) { this.alertEnabled = alertEnabled; }
        public int getAlertCooldownMinutes() { return alertCooldownMinutes; }
        public void setAlertCooldownMinutes(int alertCooldownMinutes) { this.alertCooldownMinutes = alertCooldownMinutes; }

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getRoot() { return root; }
        public void setRoot(String root) { this.root = root; }
        public int getFps() { return fps; }
        public void setFps(int fps) { this.fps = fps; }
        public int getSegmentMinutes() { return segmentMinutes; }
        public void setSegmentMinutes(int segmentMinutes) { this.segmentMinutes = segmentMinutes; }
        public int getRetainDays() { return retainDays; }
        public void setRetainDays(int retainDays) { this.retainDays = retainDays; }
        public long getMaxBytes() { return maxBytes; }
        public void setMaxBytes(long maxBytes) { this.maxBytes = maxBytes; }
        public int getQueueCapacity() { return queueCapacity; }
        public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
        public String getFfmpegPath() { return ffmpegPath; }
        public void setFfmpegPath(String ffmpegPath) { this.ffmpegPath = ffmpegPath; }
        public int getFfmpegCrf() { return ffmpegCrf; }
        public void setFfmpegCrf(int ffmpegCrf) { this.ffmpegCrf = ffmpegCrf; }
        public String getFfmpegPreset() { return ffmpegPreset; }
        public void setFfmpegPreset(String ffmpegPreset) { this.ffmpegPreset = ffmpegPreset; }
        public int getEncodeRetry() { return encodeRetry; }
        public void setEncodeRetry(int encodeRetry) { this.encodeRetry = encodeRetry; }
        public boolean isAudioEnabled() { return audioEnabled; }
        public void setAudioEnabled(boolean audioEnabled) { this.audioEnabled = audioEnabled; }
    }

    /** 婴儿看护配置：单类别 baby 的 YOLO11n ONNX 模型 + 区域内帧差动静判定。 */
    public static class Baby {
        /** 总开关；H5 的设备级开关还需要在运行期显式打开才会推理。 */
        private boolean enabled = false;
        /** 模型文件路径；训练导出的 best.onnx 改名 baby.onnx 放部署包 bin/。 */
        private String modelPath = "./bin/baby.onnx";
        /** 检测置信度阈值：越低越灵敏、误报越多。 */
        private float confidence = 0.5f;
        /** 抽帧间隔毫秒：越大越省 CPU、越迟钝。 */
        private int inferIntervalMs = 500;
        /** 推理输入尺寸，须与训练导出时一致。 */
        private int imgsz = 640;
        /** NMS IoU 阈值，过滤重叠框。 */
        private float nmsIoU = 0.45f;
        /** 动静判定 ROI：以检测框为锚点向下扩展的倍数，覆盖被子区域（伸腿翻身看被子起伏）。 */
        private double roiExpandDown = 2.0;
        /** 动静判定 ROI：水平方向扩展倍数。 */
        private double roiExpandWidth = 1.2;
        /** 帧差灰度阈值 0~255：超过才算变化像素。 */
        private int motionThreshold = 25;
        /** ROI 内变化像素比例阈值：超过且连续 activeFrames 次判为有动作。 */
        private double motionRatio = 0.08;
        /** 衰减计数达到几次判为有动作（达标 +1、不达标 -1）。默认 2：约 1 秒的翻身/伸腿即可检出。 */
        private int activeFrames = 2;
        /** 持续多少秒低于阈值判定为安静。 */
        private int quietSeconds = 5;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getModelPath() { return modelPath; }
        public void setModelPath(String modelPath) { this.modelPath = modelPath; }
        public float getConfidence() { return confidence; }
        public void setConfidence(float confidence) { this.confidence = confidence; }
        public int getInferIntervalMs() { return inferIntervalMs; }
        public void setInferIntervalMs(int inferIntervalMs) { this.inferIntervalMs = inferIntervalMs; }
        public int getImgSize() { return imgsz; }
        public void setImgSize(int imgsz) { this.imgsz = imgsz; }
        public float getNmsIoU() { return nmsIoU; }
        public void setNmsIoU(float nmsIoU) { this.nmsIoU = nmsIoU; }
        public double getRoiExpandDown() { return roiExpandDown; }
        public void setRoiExpandDown(double roiExpandDown) { this.roiExpandDown = roiExpandDown; }
        public double getRoiExpandWidth() { return roiExpandWidth; }
        public void setRoiExpandWidth(double roiExpandWidth) { this.roiExpandWidth = roiExpandWidth; }
        public int getMotionThreshold() { return motionThreshold; }
        public void setMotionThreshold(int motionThreshold) { this.motionThreshold = motionThreshold; }
        public double getMotionRatio() { return motionRatio; }
        public void setMotionRatio(double motionRatio) { this.motionRatio = motionRatio; }
        public int getActiveFrames() { return activeFrames; }
        public void setActiveFrames(int activeFrames) { this.activeFrames = activeFrames; }
        public int getQuietSeconds() { return quietSeconds; }
        public void setQuietSeconds(int quietSeconds) { this.quietSeconds = quietSeconds; }
    }

    public static class Source {
        private String id;
        private String name;
        private String type;
        private String url;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
    }

    public String getEmails() { return emails; }
    public void setEmails(String emails) { this.emails = emails; }
    public int getMaxFrameBytes() { return maxFrameBytes; }
    public void setMaxFrameBytes(int maxFrameBytes) { this.maxFrameBytes = maxFrameBytes; }
    public int getMaxFps() { return maxFps; }
    public void setMaxFps(int maxFps) { this.maxFps = maxFps; }
    public int getMaxViewers() { return maxViewers; }
    public void setMaxViewers(int maxViewers) { this.maxViewers = maxViewers; }
    public int getTicketTtlSeconds() { return ticketTtlSeconds; }
    public void setTicketTtlSeconds(int ticketTtlSeconds) { this.ticketTtlSeconds = ticketTtlSeconds; }
    public int getMediaTokenTtlSeconds() { return mediaTokenTtlSeconds; }
    public void setMediaTokenTtlSeconds(int mediaTokenTtlSeconds) { this.mediaTokenTtlSeconds = mediaTokenTtlSeconds; }
    public String getMediaAuthSecret() { return mediaAuthSecret; }
    public void setMediaAuthSecret(String mediaAuthSecret) { this.mediaAuthSecret = mediaAuthSecret; }
    public int getOfflineSeconds() { return offlineSeconds; }
    public void setOfflineSeconds(int offlineSeconds) { this.offlineSeconds = offlineSeconds; }
    public List<Source> getSources() { return sources; }
    public void setSources(List<Source> sources) { this.sources = sources; }
    public Archive getArchive() { return archive; }
    public void setArchive(Archive archive) { this.archive = archive; }
    public Baby getBaby() { return baby; }
    public void setBaby(Baby baby) { this.baby = baby; }
}
