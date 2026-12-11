package com.xiaoyan.feature.monitor.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.common.ApiResponse;
import com.xiaoyan.feature.monitor.config.MonitorProperties;
import com.xiaoyan.feature.monitor.service.MonitorAccessService;
import com.xiaoyan.feature.monitor.service.MonitorArchiveService;
import com.xiaoyan.feature.monitor.service.MonitorMediaAuthService;
import com.xiaoyan.feature.monitor.service.MonitorBabyWatcher;
import com.xiaoyan.feature.monitor.service.MonitorSourceRegistry;
import com.xiaoyan.feature.monitor.service.MonitorStreamHub;
import com.xiaoyan.feature.monitor.service.MonitorTicketStore;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 监控画面：画面/对讲/票据/摄像头源；观看端按白名单鉴权，手机端连接即自动登记。 */
@RestController
@RequestMapping("/api/monitor")
public class MonitorController {

    private final MonitorProperties properties;
    private final MonitorAccessService access;
    private final MonitorStreamHub hub;
    private final MonitorTicketStore tickets;
    private final MonitorMediaAuthService mediaAuth;
    private final MonitorSourceRegistry sources;
    private final MonitorArchiveService archive;
    private final MonitorBabyWatcher babyWatcher;
    private final ObjectMapper json;

    public MonitorController(MonitorProperties properties, MonitorAccessService access,
                             MonitorStreamHub hub, MonitorTicketStore tickets,
                             MonitorMediaAuthService mediaAuth, MonitorSourceRegistry sources,
                             MonitorArchiveService archive, MonitorBabyWatcher babyWatcher,
                             ObjectMapper json) {
        this.properties = properties;
        this.access = access;
        this.hub = hub;
        this.tickets = tickets;
        this.mediaAuth = mediaAuth;
        this.sources = sources;
        this.archive = archive;
        this.babyWatcher = babyWatcher;
        this.json = json;
    }

    // ------------------------------------------------------------------
    // 观看侧（登录 + 白名单）
    // ------------------------------------------------------------------

    /** 菜单可见性：任何登录用户可问，不因无权限报错。 */
    @GetMapping("/access")
    public ApiResponse<Map<String, Object>> access() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("allowed", access.currentAllowed());
        return ApiResponse.ok(out);
    }

    @GetMapping("/devices")
    public ApiResponse<List<Map<String, Object>>> devices() {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        return ApiResponse.ok(sources.list());
    }

    @PostMapping("/ticket")
    public ApiResponse<Map<String, Object>> ticket(@RequestBody(required = false) Map<String, Object> body) {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        String deviceId = string(body, "deviceId", null);
        if (deviceId == null || !hub.hasPhoneDevice(deviceId)) return ApiResponse.fail(400, "设备不存在");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ticket", tickets.issue(access.currentEmail(), deviceId));
        out.put("expiresIn", tickets.ttlSeconds());
        return ApiResponse.ok(out);
    }

    @PostMapping("/media-ticket")
    public ApiResponse<Map<String, Object>> mediaTicket(@RequestBody(required = false) Map<String, Object> body) {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        String sourceId = string(body, "sourceId", null);
        if (sourceId == null || !sources.isCamera(sourceId)) return ApiResponse.fail(400, "设备不存在");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", mediaAuth.issue(access.currentEmail(), sourceId));
        out.put("expiresIn", mediaAuth.ttlSeconds());
        out.put("hlsUrl", "/monitor/hls/" + sourceId + "/index.m3u8");
        return ApiResponse.ok(out);
    }

    /** 婴儿看护：功能是否可用（配置总开关 + 模型就绪），以及设备当前是否开启。 */
    @GetMapping("/baby/status")
    public ApiResponse<Map<String, Object>> babyStatus(
            @RequestParam(value = "deviceId", required = false) String deviceId) {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", babyWatcher.modelReady());
        out.put("enabled", deviceId != null && babyWatcher.isEnabled(deviceId));
        return ApiResponse.ok(out);
    }

    /** 婴儿看护：H5 打开/关闭某设备的检测。只对真实连入的手机设备生效。 */
    @PostMapping("/baby/switch")
    public ApiResponse<Map<String, Object>> babySwitch(@RequestBody(required = false) Map<String, Object> body) {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        String deviceId = string(body, "deviceId", null);
        if (deviceId == null || !hub.hasPhoneDevice(deviceId)) return ApiResponse.fail(400, "设备不存在");
        boolean on = body != null && Boolean.TRUE.equals(body.get("enabled"));
        if (!babyWatcher.modelReady() && on) return ApiResponse.fail(503, "检测器尚未就绪，请稍后重试");
        if (on) babyWatcher.enable(deviceId); else babyWatcher.disable(deviceId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", on);
        return ApiResponse.ok(out);
    }

    /** H5 按住说话：下行 PCM 块。 */
    @PostMapping("/audio/speak")
    public ApiResponse<Map<String, Object>> speak(@RequestBody(required = false) Map<String, Object> body) {
        if (!access.currentAllowed()) return ApiResponse.fail(403, "暂无查看权限");
        String deviceId = string(body, "deviceId", null);
        if (deviceId == null || !hub.hasPhoneDevice(deviceId)) return ApiResponse.fail(400, "设备不存在");
        String pcmBase64 = string(body, "pcm", null);
        if (pcmBase64 == null || pcmBase64.isEmpty()) return ApiResponse.fail(400, "语音数据为空");
        byte[] pcm;
        try {
            pcm = Base64.getDecoder().decode(pcmBase64);
        } catch (Exception e) {
            return ApiResponse.fail(400, "语音数据格式错误");
        }
        if (pcm.length == 0 || pcm.length > 4096) return ApiResponse.fail(413, "数据过大");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("seq", hub.speak(deviceId, pcm));
        return ApiResponse.ok(out);
    }

    // ------------------------------------------------------------------
    // 自研端 SSE（票据鉴权；失败必须直接写 JSON，避免内容协商 500）
    // ------------------------------------------------------------------

    @GetMapping(value = "/stream/{deviceId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Object stream(@PathVariable("deviceId") String deviceId,
                         @RequestParam(value = "ticket", required = false) String ticket,
                         HttpServletRequest request, HttpServletResponse response) {
        // 票据路径不走登录拦截器：邮箱从票据本身取出，并校验白名单。
        String email = tickets.consumeAndGetEmail(ticket, deviceId);
        if (email == null || !access.isAllowed(email)) {
            writeError(response, HttpStatus.FORBIDDEN, 40301, "观看凭证已过期，请重新打开页面");
            return null;
        }
        if (hub.viewerCount(deviceId) >= properties.getMaxViewers()) {
            writeError(response, HttpStatus.TOO_MANY_REQUESTS, 429, "观看人数已满");
            return null;
        }
        SseEmitter emitter = new SseEmitter(0L);
        emitter.onCompletion(() -> hub.unsubscribe(deviceId, emitter));
        emitter.onTimeout(() -> hub.unsubscribe(deviceId, emitter));
        emitter.onError(e -> hub.unsubscribe(deviceId, emitter));
        hub.subscribe(deviceId, emitter);
        try {
            emitter.send(SseEmitter.event().name("status")
                    .data("{\"state\":\"" + (hub.isOnline(deviceId) ? "ONLINE" : "OFFLINE")
                            + "\",\"fps\":" + hub.fps(deviceId) + ",\"waitingSeconds\":0}"));
            MonitorStreamHub.Event latest = hub.latestFrameEvent(deviceId);
            if (latest != null) emitter.send(SseEmitter.event().name(latest.name).data(latest.data));
            MonitorStreamHub.Event activity = hub.latestActivityEvent(deviceId);
            if (activity != null) emitter.send(SseEmitter.event().name(activity.name).data(activity.data));
        } catch (IOException e) {
            hub.unsubscribe(deviceId, emitter);
        }
        return emitter;
    }

    // ------------------------------------------------------------------
    // 设备侧（连接即登记；不要求用户填设备 ID 或密钥）
    // ------------------------------------------------------------------

    @PostMapping("/publish")
    public ApiResponse<Map<String, Object>> publish(HttpServletRequest request,
                                                    @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        String resolvedId = resolveDeviceId(deviceId);
        byte[] jpeg;
        try {
            jpeg = readBody(request, properties.getMaxFrameBytes());
        } catch (IOException e) {
            return ApiResponse.fail(413, "数据过大");
        }
        if (jpeg.length == 0) return ApiResponse.fail(400, "画面为空");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deviceId", resolvedId);
        if (!hub.canPublish(resolvedId)) {
            out.put("seq", -1);
            return ApiResponse.ok(out); // 超频帧直接丢弃，不返回错误避免手机重试风暴
        }
        out.put("seq", hub.publish(resolvedId, jpeg));
        // 旁路留存：非阻塞入队，队列满/关闭时自动丢弃，绝不影响实时链路
        archive.offer(resolvedId, jpeg, System.currentTimeMillis());
        // 旁路婴儿检测：非阻塞入队，仅在该设备开启检测且有观众时推理
        babyWatcher.offer(resolvedId, jpeg);
        return ApiResponse.ok(out);
    }

    @PostMapping("/audio/upload")
    public ApiResponse<Map<String, Object>> uploadAudio(HttpServletRequest request,
                                                        @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        String resolvedId = resolveDeviceId(deviceId);
        byte[] pcm;
        try {
            pcm = readBody(request, 4096);
        } catch (IOException e) {
            return ApiResponse.fail(413, "数据过大");
        }
        if (pcm.length == 0) return ApiResponse.fail(400, "语音数据为空");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deviceId", resolvedId);
        out.put("seq", hub.uploadAudio(resolvedId, pcm));
        // 旁路留存：语音与画面分队列落盘，成片时混入 MP4；不影响实时对讲
        archive.offerAudio(resolvedId, pcm, System.currentTimeMillis());
        return ApiResponse.ok(out);
    }

    @GetMapping("/audio/poll")
    public ApiResponse<Map<String, Object>> pollAudio(
            @RequestParam(value = "deviceId", required = false) String deviceId,
            @RequestParam(value = "sinceSeq", defaultValue = "0") long sinceSeq) {
        if (deviceId == null || deviceId.trim().isEmpty()) return ApiResponse.fail(400, "设备编号缺失");
        return ApiResponse.ok(hub.pollAudio(deviceId.trim(), sinceSeq));
    }

    // ------------------------------------------------------------------
    // MediaMTX 鉴权回调（共享密钥）
    // ------------------------------------------------------------------

    @GetMapping("/media-auth")
    @PostMapping("/media-auth")
    public void mediaAuth(@RequestHeader(value = "X-Monitor-Auth-Secret", required = false) String secret,
                          @RequestParam(value = "token", required = false) String token,
                          @RequestParam(value = "sourceId", required = false) String sourceId,
                          @RequestParam(value = "email", required = false) String email,
                          HttpServletResponse response) throws IOException {
        if (!mediaAuth.gatewaySecretOk(secret)
                || !mediaAuth.verify(token, sourceId, email)) {
            writeError(response, HttpStatus.UNAUTHORIZED, 40101, "播放凭证无效");
            return;
        }
        response.setStatus(HttpStatus.OK.value());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 手机端自报编号直接用；没报或格式异常时服务端生成，保证“一连就多一个设备”。 */
    private String resolveDeviceId(String raw) {
        if (raw != null) {
            String value = raw.trim();
            if (!value.isEmpty() && value.length() <= 64 && value.matches("[A-Za-z0-9_-]+")) {
                return value;
            }
        }
        return hub.newDeviceId();
    }

    private static byte[] readBody(HttpServletRequest request, int limit) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = request.getInputStream().read(buf)) != -1) {
            total += n;
            if (total > limit) throw new IOException("body too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String string(Map<String, Object> body, String key, String fallback) {
        if (body == null) return fallback;
        Object value = body.get(key);
        return value instanceof String && !((String) value).trim().isEmpty() ? (String) value : fallback;
    }

    private void writeError(HttpServletResponse response, HttpStatus status, int code, String message) {
        try {
            response.setStatus(status.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(json.writeValueAsString(ApiResponse.fail(code, message)));
        } catch (Exception e) {
            response.setStatus(status.value());
        }
    }
}
