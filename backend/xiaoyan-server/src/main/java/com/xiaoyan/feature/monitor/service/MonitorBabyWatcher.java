package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * 婴儿看护调度器：旁路接收每帧 JPEG，按设备节流后串行推理，维护「有无宝宝 / 动静态」状态机，
 * 状态变化时经 {@link MonitorStreamHub} 推 SSE activity 事件给 H5。
 *
 * <p>三层门控保证零浪费：配置总开关 → H5 对该设备打开检测 → 该设备有观众。任一层关闭都不推理。
 * 队列满直接丢帧绝不阻塞实时观看与留存；推理异常只记日志。</p>
 */
@Service
public class MonitorBabyWatcher {

    private static final Logger log = LoggerFactory.getLogger(MonitorBabyWatcher.class);
    /** 灰度图分辨率：动静判定用，越小越省算力。 */
    private static final int GRAY_W = 48;
    private static final int GRAY_H = 36;
    /** ROI 指纹网格：两帧各自按自己的检测框提取，比较区域内部结构而不是画面绝对位置。 */
    private static final int FP_W = 20;
    private static final int FP_H = 20;
    private static final int QUEUE_CAPACITY = 300;

    private final MonitorProperties props;
    private final MonitorStreamHub hub;
    private final BabyDetector detector;

    /** H5 按设备打开检测开关。 */
    private final Set<String> enabledDevices = ConcurrentHashMap.newKeySet();
    /** 每台设备上次推理时间（毫秒），用于节流。 */
    private final Map<String, Long> lastInferAt = new ConcurrentHashMap<>();
    /** 每台设备运行状态机。 */
    private final Map<String, State> states = new ConcurrentHashMap<>();

    private final LinkedBlockingQueue<Frame> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "baby-watcher");
        t.setDaemon(true);
        return t;
    });

    private static final class Frame {
        final String deviceId;
        final byte[] jpeg;
        Frame(String deviceId, byte[] jpeg) {
            this.deviceId = deviceId;
            this.jpeg = jpeg;
        }
    }

    /** 每台设备的检测状态。 */
    private static final class State {
        String status = "NO_BABY";   // NO_BABY / QUIET / MOVING
        boolean hasBaby;
        BabyActivity.Box box;
        int activeCount;             // 衰减计数：达标 +1、不达标 -1（替代原来清零式连续计数）
        long lastActiveAt;           // 最近一次判为有动作的时间
        long sinceMs;                // 当前状态起始时间
        int[] lastGray;              // 上一帧灰度图（已高斯模糊）
        BabyActivity.Box lastBox;    // 上一帧检测框：取上一帧 ROI 指纹时用它，抵消框抖动
    }

    public MonitorBabyWatcher(MonitorProperties props, MonitorStreamHub hub) {
        this.props = props;
        this.hub = hub;
        this.detector = new BabyDetector(props.getBaby());
        worker.submit(this::loop);
    }

    /** publish 旁路调用：非阻塞入队，队列满丢弃。 */
    public void offer(String deviceId, byte[] jpeg) {
        if (!props.getBaby().isEnabled()) return;
        if (!enabledDevices.contains(deviceId)) return;
        if (hub.viewerCount(deviceId) <= 0) return; // 无观众不推理
        long now = System.currentTimeMillis();
        Long last = lastInferAt.get(deviceId);
        if (last != null && now - last < props.getBaby().getInferIntervalMs()) return;
        lastInferAt.put(deviceId, now);
        queue.offer(new Frame(deviceId, jpeg));
    }

    /** H5 打开该设备检测。 */
    public void enable(String deviceId) {
        enabledDevices.add(deviceId);
        states.remove(deviceId);
        log.info("婴儿检测已开启：{}", deviceId);
    }

    /** H5 关闭该设备检测：清状态并广播「检测关闭」，让 H5 撤掉角标与框。 */
    public void disable(String deviceId) {
        enabledDevices.remove(deviceId);
        states.remove(deviceId);
        lastInferAt.remove(deviceId);
        hub.clearActivity(deviceId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("state", "OFF");
        data.put("hasBaby", false);
        data.put("sinceMs", System.currentTimeMillis());
        hub.publishActivity(deviceId, data);
        log.info("婴儿检测已关闭：{}", deviceId);
    }

    public boolean isEnabled(String deviceId) {
        return enabledDevices.contains(deviceId);
    }

    /** 模型是否就绪，供 H5 提示「检测器未就绪」。 */
    public boolean modelReady() {
        return props.getBaby().isEnabled() && detector.isAvailable();
    }

    private void loop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Frame frame = queue.take();
                handle(frame);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                log.warn("婴儿看护处理异常：{}", t.getMessage());
            }
        }
    }

    private void handle(Frame frame) {
        // 处理时再确认开关与观众，避免关闭后队列里残留帧继续推理
        if (!enabledDevices.contains(frame.deviceId) || hub.viewerCount(frame.deviceId) <= 0) return;
        MonitorProperties.Baby cfg = props.getBaby();
        State st = states.computeIfAbsent(frame.deviceId, k -> new State());

        BabyActivity.Box box = detector.detect(frame.jpeg);
        boolean hasBaby = box != null;
        double ratio = 0;
        int[] gray = null;
        int[] curFp = null;
        if (hasBaby) {
            try {
                javax.imageio.ImageIO.setUseCache(false);
                java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(
                        new java.io.ByteArrayInputStream(frame.jpeg));
                if (img != null) {
                    gray = MotionAnalyzer.gray(img, GRAY_W, GRAY_H); // 已含高斯模糊
                    curFp = MotionAnalyzer.roiFingerprint(gray, GRAY_W, GRAY_H, box,
                            FP_W, FP_H, cfg.getRoiExpandWidth(), cfg.getRoiExpandDown());
                    // 关键：上一帧用它自己的检测框取指纹，当前帧用它自己的框取指纹。
                    // 两帧的 ROI 都锚定在"各自的宝宝区域"上，框的整体平移被抵消，
                    // 比较的是区域内部结构变化，避免框抖动被算成宝宝在动。
                    int[] prevFp = (st.lastGray != null && st.lastBox != null)
                            ? MotionAnalyzer.roiFingerprint(st.lastGray, GRAY_W, GRAY_H, st.lastBox,
                                    FP_W, FP_H, cfg.getRoiExpandWidth(), cfg.getRoiExpandDown())
                            : null;
                    ratio = MotionAnalyzer.changedRatio(prevFp, curFp, cfg.getMotionThreshold());
                }
            } catch (Throwable t) {
                log.warn("动静分析失败：{}", t.getMessage());
            }
        }
        st.lastGray = gray;
        st.lastBox = box;
        // 达标 +1、不达标 -1 的衰减计数：短促动作也能累积，偶发噪点被消化
        st.activeCount = MotionAnalyzer.nextActiveCount(
                st.activeCount, ratio, cfg.getMotionRatio(), cfg.getActiveFrames());
        if (ratio >= cfg.getMotionRatio()) {
            st.lastActiveAt = System.currentTimeMillis();
        }

        String next = hasBaby
                ? MotionAnalyzer.nextState(st.status, ratio, cfg.getMotionRatio(),
                        st.activeCount, cfg.getActiveFrames(), cfg.getQuietSeconds() * 1000L,
                        st.lastActiveAt, System.currentTimeMillis())
                : "NO_BABY";
        boolean changed = !next.equals(st.status) || hasBaby != st.hasBaby || boxChanged(st.box, box);
        if (changed) {
            long now = System.currentTimeMillis();
            st.status = next;
            st.hasBaby = hasBaby;
            st.box = box;
            st.sinceMs = now;
            publish(frame.deviceId, new BabyActivity(next, hasBaby, box, now));
        }
    }

    /** 框中心位移超过 3% 视为变化，避免每帧刷屏但能跟随宝宝移动。 */
    private static boolean boxChanged(BabyActivity.Box a, BabyActivity.Box b) {
        if (a == null || b == null) return a != b;
        return Math.abs((a.x + a.w / 2) - (b.x + b.w / 2)) > 0.03
                || Math.abs((a.y + a.h / 2) - (b.y + b.h / 2)) > 0.03;
    }

    private void publish(String deviceId, BabyActivity activity) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("state", activity.state);
        data.put("hasBaby", activity.hasBaby);
        data.put("sinceMs", activity.sinceMs);
        if (activity.box != null) {
            Map<String, Object> box = new LinkedHashMap<>();
            box.put("x", activity.box.x);
            box.put("y", activity.box.y);
            box.put("w", activity.box.w);
            box.put("h", activity.box.h);
            data.put("box", box);
        }
        hub.publishActivity(deviceId, data);
    }

    /** 测试用：判断某设备是否处于推理节流窗口内。 */
    public boolean isThrottled(String deviceId, long now) {
        Long last = lastInferAt.get(deviceId);
        return last != null && now - last < props.getBaby().getInferIntervalMs();
    }

    @PreDestroy
    public void shutdown() {
        worker.shutdownNow();
    }
}
