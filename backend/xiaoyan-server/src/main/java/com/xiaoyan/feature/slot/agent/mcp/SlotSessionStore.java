package com.xiaoyan.feature.slot.agent.mcp;

import com.xiaoyan.infra.cache.CacheStore;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSE 会话 + 本场会话内战绩统计。统计按 tokenHash 存放，重连（新 SSE 握手）清零，
 * 不落库、不作为额度或风控依据。
 */
@Component
public class SlotSessionStore {

    private static final long TTL_MS = 30 * 60 * 1000L;
    private static final String PREFIX = "slot:mcp:session:";

    private final CacheStore cache;
    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private final Map<String, SlotStats> stats = new ConcurrentHashMap<>();

    public SlotSessionStore(CacheStore cache) {
        this.cache = cache;
    }

    public String create(Long userId, String tokenHash) {
        String sid = UUID.randomUUID().toString().replace("-", "");
        String value = userId + "|" + tokenHash;
        sessions.put(sid, value);
        cache.put(PREFIX + sid, value, TTL_MS);
        stats.put(tokenHash, new SlotStats());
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
        Session session = get(sid);
        if (session != null) {
            cache.put(PREFIX + sid, session.userId + "|" + session.tokenHash, TTL_MS);
        }
    }

    public void close(String sid) {
        sessions.remove(sid);
        cache.remove(PREFIX + sid);
    }

    public void closeByTokenHash(String tokenHash) {
        for (Map.Entry<String, String> entry : new java.util.HashMap<>(sessions).entrySet()) {
            if (entry.getValue().endsWith("|" + tokenHash)) close(entry.getKey());
        }
    }

    public SlotStats stats(String tokenHash) {
        SlotStats value = stats.get(tokenHash);
        if (value == null) {
            value = new SlotStats();
            stats.put(tokenHash, value);
        }
        return value;
    }

    /** 本场统计的简要快照，绝不含任何概率或权重字段。 */
    public Map<String, Object> report(String tokenHash) {
        return stats(tokenHash).snapshot();
    }

    public static final class Session {
        public final String id;
        public final Long userId;
        public final String tokenHash;

        Session(String id, Long userId, String tokenHash) {
            this.id = id;
            this.userId = userId;
            this.tokenHash = tokenHash;
        }
    }

    /** 会话内累计：净流入 = 已落袋 + 救济金 - 总押注；待落袋未计。 */
    public static final class SlotStats {
        private final LocalDateTime startedAt = LocalDateTime.now();
        private int spins;
        private int doubles;
        private int cashouts;
        private int reliefs;
        private int betTotal;
        private int winTotal;
        private int settledTotal;
        private int reliefTotal;

        public synchronized void recordSpin(int bet, int win) {
            spins++;
            betTotal += bet;
            winTotal += win;
        }

        public synchronized void recordDouble() {
            doubles++;
        }

        public synchronized void recordCashout(int settled) {
            cashouts++;
            settledTotal += settled;
        }

        public synchronized void recordRelief(int granted) {
            reliefs++;
            reliefTotal += granted;
        }

        public synchronized Map<String, Object> snapshot() {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("startedAt", startedAt);
            out.put("spins", spins);
            out.put("doubles", doubles);
            out.put("cashouts", cashouts);
            out.put("reliefs", reliefs);
            out.put("betTotal", betTotal);
            out.put("winTotal", winTotal);
            out.put("net", settledTotal + reliefTotal - betTotal);
            return out;
        }
    }
}
