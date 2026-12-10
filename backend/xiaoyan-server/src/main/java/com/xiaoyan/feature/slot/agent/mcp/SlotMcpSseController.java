package com.xiaoyan.feature.slot.agent.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import com.xiaoyan.feature.slot.agent.mapper.SlotAgentMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 老虎机 MCP over SSE：握手、JSON-RPC 分发、结果同时经 SSE 与 HTTP 回推。 */
@RestController
@RequestMapping("/mcp/slot-machine")
public class SlotMcpSseController {

    private static final Logger log = LoggerFactory.getLogger(SlotMcpSseController.class);
    private static final String PROTOCOL_VERSION = "2024-11-05";
    private static final Map<String, SseEmitter> EMITTERS = new ConcurrentHashMap<>();

    private final ObjectMapper json;
    private final SlotMcpGuard guard;
    private final SlotSessionStore sessions;
    private final SlotMcpTools tools;
    private final SlotAgentMapper keys;

    public SlotMcpSseController(ObjectMapper json, SlotMcpGuard guard, SlotSessionStore sessions,
                                SlotMcpTools tools, SlotAgentMapper keys) {
        this.json = json;
        this.guard = guard;
        this.sessions = sessions;
        this.tools = tools;
        this.keys = keys;
    }

    @GetMapping(path = "/sse", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sse(@RequestHeader(value = "Authorization", required = false) String auth,
                          @RequestParam(value = "token", required = false) String token) {
        SlotAgentKey key = guard.authenticate(credential(auth, token));
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        String sid = sessions.create(key.getUserId(), key.getTokenHash());
        EMITTERS.put(sid, emitter);
        emitter.onCompletion(() -> {
            EMITTERS.remove(sid);
            releaseIfOwner(sid);
            sessions.close(sid);
        });
        emitter.onTimeout(() -> {
            EMITTERS.remove(sid);
            releaseIfOwner(sid);
            sessions.close(sid);
        });
        try {
            String plain = plainToken(auth, token);
            String messagesUrl = "/mcp/slot-machine/messages?sessionId=" + sid
                    + (plain == null ? "" : "&token=" + com.xiaoyan.infra.web.PublicUrl.urlEncode(plain));
            emitter.send(SseEmitter.event().name("endpoint").data(messagesUrl));
        } catch (IOException e) {
            EMITTERS.remove(sid);
            releaseIfOwner(sid);
            sessions.close(sid);
        }
        return emitter;
    }

    /** 只释放仍属于本会话的租约，避免旧 SSE 断开误清新会话刚抢到的租约。 */
    private void releaseIfOwner(String sid) {
        SlotSessionStore.Session session = sessions.get(sid);
        if (session == null) return;
        SlotAgentKey current = keys.byHash(session.tokenHash);
        if (current != null && sid.equals(current.getLeaseOwner())) guard.releaseLease(current);
    }

    @PostMapping(path = "/messages")
    public ResponseEntity<Map<String, Object>> messages(
            @RequestParam("sessionId") String sid,
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(value = "token", required = false) String token,
            @RequestBody JsonNode body) {
        SlotAgentKey key = guard.authenticate(credential(auth, token));
        SlotSessionStore.Session session = sessions.get(sid);
        if (session == null || !session.tokenHash.equals(key.getTokenHash())) {
            return accepted();
        }
        JsonNode id = body.get("id");
        String method = body.path("method").asText("");
        JsonNode params = body.get("params");
        if ("notifications/initialized".equals(method)) return accepted();

        Object result = null;
        Object rpcError = null;
        try {
            sessions.touch(sid);
            guard.rateLimit(key.getTokenHash());
            guard.acquireLease(key, sid);
            guard.touch(session.userId);
            result = dispatch(session.userId, key.getTokenHash(), method, params);
        } catch (SlotMcpErrors.SlotMcpException e) {
            rpcError = error(e.code(), e.getMessage());
        } catch (com.xiaoyan.common.BusinessException e) {
            rpcError = error(e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("[老虎机MCP] 工具调用失败 method={}", method, e);
            rpcError = error(-32603, "内部错误");
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        if (id != null) response.put("id", json.convertValue(id, Object.class));
        if (rpcError != null) response.put("error", rpcError);
        else response.put("result", result == null ? Collections.emptyMap() : result);

        SseEmitter emitter = EMITTERS.get(sid);
        if (emitter != null) {
            try {
                emitter.send(SseEmitter.event().name("message").data(response));
            } catch (IOException ignored) {
                EMITTERS.remove(sid);
            }
        }
        // HTTP 响应体也回一份，兼容只读 body 的客户端与调试场景
        return ResponseEntity.ok(response);
    }

    private Object dispatch(Long userId, String tokenHash, String method, JsonNode params) {
        if ("initialize".equals(method)) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("protocolVersion", PROTOCOL_VERSION);
            result.put("capabilities", Collections.singletonMap("tools",
                    Collections.singletonMap("listChanged", false)));
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("name", "xiaoyan-slot-machine");
            info.put("version", "1.0.0");
            result.put("serverInfo", info);
            return result;
        }
        if ("ping".equals(method)) return Collections.emptyMap();
        if ("tools/list".equals(method)) return Collections.singletonMap("tools", tools.describe());
        if ("tools/call".equals(method)) {
            String name = params == null ? "" : params.path("name").asText("");
            JsonNode argsNode = params == null ? null : params.get("arguments");
            Map<String, Object> args = new LinkedHashMap<>();
            if (argsNode != null && argsNode.isObject()) {
                args = json.convertValue(argsNode, Map.class);
            }
            boolean cacheable = !SlotMcpTools.READ_TOOLS.contains(name);
            String idemKey = cacheable && args.get("idempotencyKey") != null
                    ? String.valueOf(args.get("idempotencyKey")) : null;
            String requestHash = hash(name + "|" + safeJson(argsNode));
            String cached = cacheable ? guard.idempotentResult(tokenHash, name, idemKey, requestHash) : null;
            if (cached != null) return content(cached);

            Object raw;
            try {
                raw = tools.call(userId, tokenHash, name, args);
            } catch (SlotMcpErrors.SlotMcpException e) {
                throw e;
            }
            String text = safeJson(raw);
            if (cacheable) guard.saveIdempotent(tokenHash, name, idemKey, requestHash, text);
            return content(text);
        }
        throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "未知方法：" + method);
    }

    private Map<String, Object> content(String text) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "text");
        part.put("text", text);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", Collections.singletonList(part));
        result.put("isError", false);
        return result;
    }

    private Map<String, Object> error(int code, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("message", message);
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", -32001);
        err.put("message", message);
        err.put("data", data);
        return err;
    }

    private String safeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString();
        }
    }

    /** Header 优先，query token 兜底（EventSource 等客户端握手不带自定义 header）。 */
    private static String credential(String auth, String token) {
        if (auth != null && !auth.trim().isEmpty()) return auth;
        if (token != null && !token.trim().isEmpty()) {
            return token.startsWith("Bearer ") ? token : "Bearer " + token.trim();
        }
        return auth;
    }

    private static String plainToken(String auth, String token) {
        String raw = (auth != null && !auth.trim().isEmpty()) ? auth : token;
        if (raw == null || raw.trim().isEmpty()) return null;
        String value = raw.trim();
        return value.startsWith("Bearer ") ? value.substring(7).trim() : value;
    }

    private static ResponseEntity<Map<String, Object>> accepted() {
        return ResponseEntity.accepted().body(Collections.emptyMap());
    }
}
