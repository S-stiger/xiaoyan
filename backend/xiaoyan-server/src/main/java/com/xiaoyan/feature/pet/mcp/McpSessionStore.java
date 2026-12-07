package com.xiaoyan.feature.pet.mcp;

import com.xiaoyan.infra.cache.CacheStore;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.Map;
import java.util.Queue;

/** SSE 会话：sessionId → petId/tokenHash，以及待推送的 JSON-RPC 响应队列。 */
@Component
public class McpSessionStore {

    private static final long TTL_MS = 30 * 60 * 1000L;
    private static final String PREFIX = "pet:mcp:session:";

    private final CacheStore cache;
    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private final Map<String, Queue<String>> queues = new ConcurrentHashMap<>();

    public McpSessionStore(CacheStore cache) {
        this.cache = cache;
    }

    public String create(Long petId, String tokenHash) {
        String sid = UUID.randomUUID().toString().replace("-", "");
        sessions.put(sid, petId + "|" + tokenHash);
        cache.put(PREFIX + sid, petId + "|" + tokenHash, TTL_MS);
        queues.put(sid, new ConcurrentLinkedQueue<>());
        return sid;
    }

    public Session get(String sid) {
        String raw = cache.get(PREFIX + sid);
        if (raw == null) raw = sessions.get(sid);
        if (raw == null) return null;
        String[] parts = raw.split("\\|");
        if (parts.length < 2) return null;
        return new Session(sid, Long.parseLong(parts[0]), parts[1]);
    }

    public void touch(String sid) {
        Session s = get(sid);
        if (s != null) cache.put(PREFIX + sid, s.petId + "|" + s.tokenHash, TTL_MS);
    }

    public void push(String sid, String message) {
        Queue<String> q = queues.get(sid);
        if (q != null) q.add(message);
    }

    public String poll(String sid) {
        Queue<String> q = queues.get(sid);
        return q == null ? null : q.poll();
    }

    public void close(String sid) {
        sessions.remove(sid);
        queues.remove(sid);
        cache.remove(PREFIX + sid);
    }

    public void closeByTokenHash(String tokenHash) {
        for (Map.Entry<String, String> e : new java.util.HashMap<>(sessions).entrySet()) {
            if (e.getValue().endsWith("|" + tokenHash)) close(e.getKey());
        }
    }

    public static final class Session {
        public final String id;
        public final Long petId;
        public final String tokenHash;

        Session(String id, Long petId, String tokenHash) {
            this.id = id;
            this.petId = petId;
            this.tokenHash = tokenHash;
        }
    }
}
