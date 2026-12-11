package com.xiaoyan.feature.monitor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 自研手机的画面与对讲语音内存中转站。
 * 不落库、不落盘：只保留最新一帧和最近 5 秒的上下行语音块。
 * 心跳检查离线由 MonitorHeartbeat 独立负责，避免本类被定时任务注解污染。
 */
@Service
public class MonitorStreamHub {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int AUDIO_CHUNK_MS = 200;
    private static final int MAX_AUDIO_CHUNKS = 5 * 1000 / AUDIO_CHUNK_MS;

    private final MonitorProperties properties;
    private final ObjectMapper json;
    private final ConcurrentHashMap<String, Channel> channels = new ConcurrentHashMap<>();

    public MonitorStreamHub(MonitorProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    private static final class Channel {
        volatile Frame latest;
        /** 最新婴儿看护状态（activity 事件 data），新观众进入时补发。 */
        volatile Event latestActivity;
        volatile long frameSeq;
        volatile long lastPublishAt;
        /** 设备首次/最近推送画面或语音的时间；仅真正连接过的设备进入设备列表。 */
        volatile long lastDeviceAt;
        volatile boolean online;
        final CopyOnWriteArrayList<SseEmitter> viewers = new CopyOnWriteArrayList<>();

        final Deque<Long> frameTimes = new ArrayDeque<>();
        final Deque<AudioChunk> uplink = new ArrayDeque<>();
        final Deque<AudioChunk> downlink = new ArrayDeque<>();
        volatile long uplinkSeq;
        volatile long downlinkSeq;
    }

    private static final class Frame {
        final long seq;
        final byte[] jpeg;
        final String at;

        Frame(long seq, byte[] jpeg, String at) {
            this.seq = seq;
            this.jpeg = jpeg;
            this.at = at;
        }
    }

    private static final class AudioChunk {
        final long seq;
        final byte[] pcm;

        AudioChunk(long seq, byte[] pcm) {
            this.seq = seq;
            this.pcm = pcm;
        }
    }

    /** 事件名与 JSON 数据配对，避免把 "event:xxx" 塞进 data 里。 */
    public static final class Event {
        public final String name;
        public final String data;

        Event(String name, String data) {
            this.name = name;
            this.data = data;
        }
    }

    // ------------------------------------------------------------------
    // 画面
    // ------------------------------------------------------------------

    /** 收到手机一帧：保存最新帧并广播给所有观看者。 */
    public long publish(String deviceId, byte[] jpeg) {
        Channel c = channel(deviceId);
        long seq;
        Event frame;
        boolean wasOffline;
        synchronized (c) {
            seq = ++c.frameSeq;
            c.latest = new Frame(seq, jpeg, LocalDateTime.now().format(TIME));
            long nowMs = System.currentTimeMillis();
            c.lastPublishAt = nowMs;
            c.lastDeviceAt = nowMs;
            c.frameTimes.addLast(nowMs);
            while (!c.frameTimes.isEmpty() && nowMs - c.frameTimes.peekFirst() > 1000) {
                c.frameTimes.pollFirst();
            }
            frame = frameEvent(c.latest);
            wasOffline = !c.online;
            c.online = true;
        }
        if (wasOffline) broadcast(c, statusEvent("ONLINE", fps(c), 0));
        broadcast(c, frame);
        return seq;
    }

    /** 新观众立即补发的最新帧事件；无帧返回 null。 */
    public Event latestFrameEvent(String deviceId) {
        Channel c = channels.get(deviceId);
        if (c == null) return null;
        synchronized (c) {
            return c.latest == null ? null : frameEvent(c.latest);
        }
    }

    /** 新观众补发的最新婴儿看护状态；无则返回 null。 */
    public Event latestActivityEvent(String deviceId) {
        Channel c = channels.get(deviceId);
        return c == null ? null : c.latestActivity;
    }

    /** 广播婴儿看护状态：记住最新值供新观众补发，并推给当前所有观众。 */
    public void publishActivity(String deviceId, Map<String, Object> data) {
        Channel c = channels.get(deviceId);
        if (c == null || c.viewers.isEmpty()) return; // 无观众不广播，省资源
        Event event = new Event("activity", writeJson(data));
        c.latestActivity = event;
        broadcast(c, event);
    }

    /** 关闭检测时清掉缓存状态，避免新观众补发到过期状态。 */
    public void clearActivity(String deviceId) {
        Channel c = channels.get(deviceId);
        if (c != null) c.latestActivity = null;
    }

    public boolean isOnline(String deviceId) {
        Channel c = channels.get(deviceId);
        return c != null && c.online;
    }

    /**
     * 服务端帧率兜底：超过配置帧率的帧直接丢弃，避免旧手机异常高频打爆后端。
     * 留 30% 余量：手机端按相同 fps 节流但用不同时钟源（nanoTime），边界完全重合会误丢正常帧。
     */
    public boolean canPublish(String deviceId) {
        Channel c = channels.get(deviceId);
        if (c == null || c.lastPublishAt == 0) return true;
        long minInterval = 700L / Math.max(1, properties.getMaxFps());
        return System.currentTimeMillis() - c.lastPublishAt >= minInterval;
    }

    public String lastFrameAt(String deviceId) {
        Channel c = channels.get(deviceId);
        return c == null || c.latest == null ? null : c.latest.at;
    }

    public int fps(String deviceId) {
        Channel c = channels.get(deviceId);
        return c == null ? 0 : fps(c);
    }

    /** 生成一个新的手机设备编号；App 不填设备 ID 时由服务端兜底分配。 */
    public String newDeviceId() {
        String suffix = UUID.randomUUID().toString().replace("-", "")
                .substring(0, 8).toUpperCase(Locale.ROOT);
        return "phone-" + suffix;
    }

    /** 只返回真正推送过画面/语音的手机设备，按最近活动时间倒序。 */
    public List<String> phoneDeviceIds() {
        List<Map.Entry<String, Channel>> entries = new ArrayList<>();
        for (Map.Entry<String, Channel> entry : channels.entrySet()) {
            if (entry.getValue().lastDeviceAt > 0) entries.add(entry);
        }
        entries.sort(Comparator.comparingLong((Map.Entry<String, Channel> e) -> e.getValue().lastDeviceAt).reversed());
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, Channel> entry : entries) ids.add(entry.getKey());
        return ids;
    }

    /** 设备是否真的连接过（防止 H5 对讲凭空造出一个设备）。 */
    public boolean hasPhoneDevice(String deviceId) {
        Channel c = channels.get(deviceId);
        return c != null && c.lastDeviceAt > 0;
    }

    /** 测试用：清空内存状态，保证用例之间不互相干扰。 */
    public void reset() {
        channels.clear();
    }

    // ------------------------------------------------------------------
    // 语音对讲
    // ------------------------------------------------------------------

    /** 手机麦克风上行：缓存 5 秒并向观看者广播。 */
    public long uploadAudio(String deviceId, byte[] pcm) {
        Channel c = channel(deviceId);
        long seq;
        Event event;
        synchronized (c) {
            seq = ++c.uplinkSeq;
            c.lastDeviceAt = System.currentTimeMillis();
            pushBounded(c.uplink, new AudioChunk(seq, pcm));
            event = audioEvent(seq, pcm);
        }
        broadcast(c, event);
        return seq;
    }

    /** H5 按住说话：缓存到下行队列供手机轮询。 */
    public long speak(String deviceId, byte[] pcm) {
        Channel c = channel(deviceId);
        synchronized (c) {
            long seq = ++c.downlinkSeq;
            pushBounded(c.downlink, new AudioChunk(seq, pcm));
            return seq;
        }
    }

    /** 手机轮询对讲语音：返回 sinceSeq 之后的块（最多 10 块）。 */
    public Map<String, Object> pollAudio(String deviceId, long sinceSeq) {
        Channel c = channel(deviceId);
        List<Map<String, Object>> chunks = new ArrayList<>();
        long nextSeq = sinceSeq;
        synchronized (c) {
            for (AudioChunk chunk : c.downlink) {
                if (chunk.seq <= sinceSeq) continue;
                if (chunks.size() >= 10) break;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("seq", chunk.seq);
                item.put("pcm", Base64.getEncoder().encodeToString(chunk.pcm));
                chunks.add(item);
                nextSeq = chunk.seq;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nextSeq", nextSeq);
        out.put("chunks", chunks);
        return out;
    }

    // ------------------------------------------------------------------
    // SSE 订阅
    // ------------------------------------------------------------------

    /** 加入观看；超过上限返回 false。 */
    public boolean subscribe(String deviceId, SseEmitter emitter) {
        Channel c = channel(deviceId);
        if (c.viewers.size() >= properties.getMaxViewers()) return false;
        c.viewers.add(emitter);
        return true;
    }

    public void unsubscribe(String deviceId, SseEmitter emitter) {
        Channel c = channels.get(deviceId);
        if (c != null) c.viewers.remove(emitter);
    }

    public int viewerCount(String deviceId) {
        Channel c = channels.get(deviceId);
        return c == null ? 0 : c.viewers.size();
    }

    /** 供心跳任务调用：设备超时后置离线并发状态事件。 */
    public void checkOffline() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Channel> entry : channels.entrySet()) {
            Channel c = entry.getValue();
            boolean shouldBeOffline = c.latest == null
                    || now - c.lastPublishAt > properties.getOfflineSeconds() * 1000L;
            if (shouldBeOffline && c.online) {
                synchronized (c) { c.online = false; }
                broadcast(c, statusEvent("OFFLINE", 0, (now - c.lastPublishAt) / 1000));
            }
        }
    }

    /** 保活心跳；发送失败自动移除观众。 */
    public void ping() {
        for (Channel c : channels.values()) {
            if (!c.viewers.isEmpty()) broadcast(c, pingEvent());
        }
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private Channel channel(String deviceId) {
        return channels.computeIfAbsent(deviceId, k -> new Channel());
    }

    private static void pushBounded(Deque<AudioChunk> deque, AudioChunk chunk) {
        deque.addLast(chunk);
        while (deque.size() > MAX_AUDIO_CHUNKS) deque.pollFirst();
    }

    /** 真实帧率：统计最近 1 秒到达的帧，而不是拿服务端上限冒充实际值。 */
    private int fps(Channel c) {
        if (!c.online) return 0;
        synchronized (c) {
            long now = System.currentTimeMillis();
            while (!c.frameTimes.isEmpty() && now - c.frameTimes.peekFirst() > 1000) {
                c.frameTimes.pollFirst();
            }
            return c.frameTimes.size();
        }
    }

    private void broadcast(Channel c, Event event) {
        for (SseEmitter emitter : c.viewers) {
            try {
                emitter.send(SseEmitter.event().name(event.name).data(event.data));
            } catch (Exception e) {
                c.viewers.remove(emitter);
            }
        }
    }

    private Event frameEvent(Frame frame) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("seq", frame.seq);
        data.put("at", frame.at);
        data.put("jpeg", Base64.getEncoder().encodeToString(frame.jpeg));
        return new Event("frame", writeJson(data));
    }

    private Event audioEvent(long seq, byte[] pcm) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("seq", seq);
        data.put("pcm", Base64.getEncoder().encodeToString(pcm));
        data.put("sampleRate", 8000);
        return new Event("audio", writeJson(data));
    }

    private Event statusEvent(String state, int fps, long waitingSeconds) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("state", state);
        data.put("fps", fps);
        data.put("waitingSeconds", waitingSeconds);
        return new Event("status", writeJson(data));
    }

    private Event pingEvent() {
        return new Event("ping", writeJson(new LinkedHashMap<String, Object>()));
    }

    private String writeJson(Map<String, Object> data) {
        try {
            return json.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("SSE 事件序列化失败", e);
        }
    }
}
