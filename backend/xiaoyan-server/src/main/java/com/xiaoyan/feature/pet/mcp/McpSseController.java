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
    public SseEmitter sse(@RequestHeader(value = "Authorization", required = false) String auth,
                          @RequestParam(value = "token", required = false) String token) {
        PetAgentKey key = guard.authenticate(credential(auth, token));
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        String sid = sessions.create(key.getPetId(), key.getTokenHash());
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
            // messages 地址同样带 token：用 query 握手的客户端调用时多半也不带 header，
            // 这条兜底链必须贯通到 JSON-RPC 请求，否则后续 tools/list 会鉴权失败。
            String plain = plainToken(auth, token);
            String messagesUrl = "/mcp/pet-battle/messages?sessionId=" + sid
                    + (plain == null ? "" : "&token=" + urlEncode(plain));
            emitter.send(SseEmitter.event().name("endpoint").data(messagesUrl));
        } catch (IOException e) {
            EMITTERS.remove(sid);
            releaseIfOwner(sid);
            sessions.close(sid);
        }
        return emitter;
    }

    /** 只释放仍属于本会话的租约：旧 SSE 断开时不能误清新会话刚抢到的租约。 */
    private void releaseIfOwner(String sid) {
        McpSessionStore.Session s = sessions.get(sid);
        if (s == null) return;
        PetAgentKey k = keys.byHash(s.tokenHash);
        if (k != null && sid.equals(k.getLeaseOwner())) guard.releaseLease(k);
    }

    @PostMapping(path = "/messages")
    public ResponseEntity<Map<String, Object>> messages(
            @RequestParam("sessionId") String sid,
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(value = "token", required = false) String token,
            @RequestBody JsonNode body) {
        PetAgentKey key = guard.authenticate(credential(auth, token));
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

    /**
     * 凭证归一化：优先 Authorization 头；没有时用握手 URL 上的 ?token= 明文参数补齐。
     * 许多 MCP 客户端（EventSource、部分 Agent 工具）在 GET /sse 握手时不会带自定义
     * header，只靠 header 会鉴权失败并误报成服务端 500。query token 是等价兜底。
     */
    private static String credential(String auth, String token) {
        if (auth != null && !auth.trim().isEmpty()) return auth;
        if (token != null && !token.trim().isEmpty()) {
            return token.startsWith("Bearer ") ? token : "Bearer " + token.trim();
        }
        return auth; // 交给 guard 统一抛 INVALID_CREDENTIAL
    }

    /** 提取明文 token（去掉 Bearer 前缀），用于拼进 endpoint 的 messages URL。 */
    private static String plainToken(String auth, String token) {
        String raw = (auth != null && !auth.trim().isEmpty()) ? auth : token;
        if (raw == null || raw.trim().isEmpty()) return null;
        String t = raw.trim();
        return t.startsWith("Bearer ") ? t.substring(7).trim() : t;
    }

    /** JDK8 兼容的 URL 编码。 */
    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return s;
        }
    }

    private static ResponseEntity<Map<String, Object>> accepted() {
        return ResponseEntity.accepted().body(Collections.emptyMap());
    }
}
