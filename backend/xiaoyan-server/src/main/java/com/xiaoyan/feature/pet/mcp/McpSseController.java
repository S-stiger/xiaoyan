package com.xiaoyan.feature.pet.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.pet.entity.PetAgentKey;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** MCP over SSE：握手、JSON-RPC 分发、业务结果经 SSE 通道回推。 */
@RestController
@RequestMapping("/mcp/pet-battle")
public class McpSseController {

    private static final String PROTOCOL_VERSION = "2024-11-05";
    private static final Map<String, SseEmitter> EMITTERS = new ConcurrentHashMap<>();
    /** 查询类工具不做幂等缓存，否则 get_battle 会把"战斗中"永久缓存住。 */
    private static final Set<String> READ_TOOLS = new HashSet<>(Arrays.asList(
            "get_state", "get_battle", "get_report"));

    private final ObjectMapper json;
    private final McpGuard guard;
    private final McpSessionStore sessions;
    private final McpTools tools;
    private final PetWritableMapper.AgentKeys keys;

    public McpSseController(ObjectMapper json, McpGuard guard, McpSessionStore sessions,
                            McpTools tools, PetWritableMapper.AgentKeys keys) {
        this.json = json;
        this.guard = guard;
        this.sessions = sessions;
        this.tools = tools;
        this.keys = keys;
    }

    @GetMapping(path = "/sse", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sse(@RequestHeader(value = "Authorization", required = false) String auth) {
        PetAgentKey key = guard.authenticate(auth);
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        String sid = sessions.create(key.getPetId(), key.getTokenHash());
        EMITTERS.put(sid, emitter);
        emitter.onCompletion(() -> {
            EMITTERS.remove(sid);
            McpSessionStore.Session s = sessions.get(sid);
            if (s != null) {
                PetAgentKey k = keys.byHash(s.tokenHash);
                guard.releaseLease(k);
            }
            sessions.close(sid);
        });
        emitter.onTimeout(() -> {
            EMITTERS.remove(sid);
            sessions.close(sid);
        });
        try {
            emitter.send(SseEmitter.event().name("endpoint")
                    .data("/mcp/pet-battle/messages?sessionId=" + sid));
        } catch (IOException e) {
            EMITTERS.remove(sid);
            sessions.close(sid);
        }
        return emitter;
    }

    @PostMapping(path = "/messages")
    public ResponseEntity<Map<String, Object>> messages(
            @RequestParam("sessionId") String sid,
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode body) {
        PetAgentKey key = guard.authenticate(auth);
        McpSessionStore.Session session = sessions.get(sid);
        if (session == null || !session.tokenHash.equals(key.getTokenHash())) {
            return accepted();
        }
        JsonNode id = body.get("id");
        String method = body.path("method").asText("");
        JsonNode params = body.get("params");
        if ("notifications/initialized".equals(method)) return accepted();

        Object result;
        Object rpcError = null;
        try {
            sessions.touch(sid);
            guard.rateLimit(key.getTokenHash());
            guard.acquireLease(key, sid);
            guard.touch(session.petId);
            result = dispatch(session.petId, key.getTokenHash(), method, params);
        } catch (McpErrors.McpException e) {
            result = null;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("code", e.code());
            data.put("message", e.getMessage());
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("code", -32001);
            err.put("message", e.getMessage());
            err.put("data", data);
            rpcError = err;
        } catch (com.xiaoyan.common.BusinessException e) {
            result = null;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("code", e.getCode());
            data.put("message", e.getMessage());
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("code", -32001);
            err.put("message", e.getMessage());
            err.put("data", data);
            rpcError = err;
        } catch (Exception e) {
            result = null;
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("code", -32603);
            err.put("message", "内部错误");
            rpcError = err;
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
        // 同时在 HTTP 响应体回一份，兼容只读 body 的 MCP 客户端与调试场景
        return ResponseEntity.ok(response);
    }

    private Object dispatch(Long petId, String tokenHash, String method, JsonNode params) {
        if ("initialize".equals(method)) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("protocolVersion", PROTOCOL_VERSION);
            result.put("capabilities", Collections.singletonMap("tools",
                    Collections.singletonMap("listChanged", false)));
            result.put("serverInfo", serverInfo());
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
            boolean cacheable = !READ_TOOLS.contains(name);
            String idemKey = cacheable && args.get("idempotencyKey") != null
                    ? String.valueOf(args.get("idempotencyKey")) : null;
            String requestHash = hash(name + "|" + safeJson(argsNode));
            String cached = cacheable ? guard.idempotentResult(tokenHash, name, idemKey, requestHash) : null;
            if (cached != null) return content(cached, false);

            Object raw;
            try {
                raw = tools.call(petId, name, args);
            } catch (McpErrors.McpException e) {
                guard.audit(petId, name, args, String.valueOf(e.code()));
                throw e;
            }
            String text = safeJson(raw);
            if (cacheable) guard.saveIdempotent(tokenHash, name, idemKey, requestHash, text, petId);
            guard.audit(petId, name, args, null);
            return content(text, false);
        }
        throw McpErrors.fail(McpErrors.ILLEGAL, "未知方法：" + method);
    }

    private Map<String, Object> content(String text, boolean isError) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "text");
        part.put("text", text);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", Collections.singletonList(part));
        result.put("isError", isError);
        return result;
    }

    private Map<String, Object> serverInfo() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "xiaoyan-pet-battle");
        m.put("version", "1.0.0");
        return m;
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
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString();
        }
    }

    private static ResponseEntity<Map<String, Object>> accepted() {
        return ResponseEntity.accepted().body(Collections.emptyMap());
    }
}
