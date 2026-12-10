package com.xiaoyan.feature.slot.agent.mcp;

import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import com.xiaoyan.feature.slot.agent.link.SlotAgentLinkService;
import com.xiaoyan.feature.slot.agent.mapper.SlotAgentMapper;
import com.xiaoyan.infra.cache.CacheStore;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 老虎机 MCP 横切：鉴权、租约、限频、幂等。
 * 只保数据正确性与技术防刷，不校验额度、不止损、不熔断。
 */
@Component
public class SlotMcpGuard {

    private static final int RATE_PER_MINUTE = 60;
    private static final int LEASE_MINUTES = 30;
    private static final long IDEM_TTL = 24L * 60 * 60 * 1000;
    private static final String IDEM_PREFIX = "slot:mcp:idem:";

    private final SlotAgentLinkService links;
    private final SlotAgentMapper keys;
    private final CacheStore cache;

    public SlotMcpGuard(SlotAgentLinkService links, SlotAgentMapper keys, CacheStore cache) {
        this.links = links;
        this.keys = keys;
        this.cache = cache;
    }

    /** Bearer token → ACTIVE 凭证；只认 SLOT_ 前缀。 */
    public SlotAgentKey authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw SlotMcpErrors.fail(SlotMcpErrors.INVALID_CREDENTIAL, "凭证无效");
        }
        SlotAgentKey key = links.resolve(authorization.substring(7).trim());
        if (key == null) throw SlotMcpErrors.fail(SlotMcpErrors.INVALID_CREDENTIAL, "凭证无效或已暂停");
        return key;
    }

    /**
     * 续租约（仅作"最近活动"标记）：同一凭证就是同一个智能体，无论重连多少次、
     * 同时开多少 SSE 会话都不互斥。新会话直接接管，绝不因旧会话占用而拒绝。
     * 只有凭证在鉴权后被吊销（updated=0）才算失效。
     */
    public void acquireLease(SlotAgentKey key, String sessionId) {
        LocalDateTime now = LocalDateTime.now();
        int updated = keys.acquireLease(key.getId(), sessionId, now.plusMinutes(LEASE_MINUTES));
        if (updated == 0) {
            throw SlotMcpErrors.fail(SlotMcpErrors.INVALID_CREDENTIAL, "凭证已失效");
        }
    }

    public void releaseLease(SlotAgentKey key) {
        if (key != null) keys.releaseLease(key.getId());
    }

    /** 60 次/分钟，纯技术防刷，不是额度限制。 */
    public void rateLimit(String tokenHash) {
        String minute = DateTimeFormatter.ofPattern("yyyyMMddHHmm").format(LocalDateTime.now());
        String cacheKey = "slot:rate:" + tokenHash + ":" + minute;
        String raw = cache.get(cacheKey);
        int count = raw == null ? 0 : Integer.parseInt(raw);
        if (count >= RATE_PER_MINUTE) {
            throw SlotMcpErrors.fail(SlotMcpErrors.RATE, "调用过于频繁");
        }
        cache.put(cacheKey, String.valueOf(count + 1), 70_000L);
    }

    /** 幂等命中返回首次结果；同一键换成不同请求体时报 40901。 */
    public String idempotentResult(String tokenHash, String tool, String idemKey, String requestHash) {
        if (idemKey == null || idemKey.isEmpty()) return null;
        String raw = cache.get(idemKey(tokHash(tokenHash), tool, idemKey));
        if (raw == null) return null;
        int split = raw.indexOf('\n');
        if (split < 0) return null;
        if (!raw.substring(0, split).equals(requestHash)) {
            throw SlotMcpErrors.fail(SlotMcpErrors.IDEM_CONFLICT, "幂等键已被不同请求使用");
        }
        return raw.substring(split + 1);
    }

    public void saveIdempotent(String tokenHash, String tool, String idemKey,
                               String requestHash, String responseJson) {
        if (idemKey == null || idemKey.isEmpty()) return;
        cache.put(idemKey(tokHash(tokenHash), tool, idemKey), requestHash + "\n" + responseJson, IDEM_TTL);
    }

    public void touch(Long userId) {
        SlotAgentKey key = keys.activeByUser(userId);
        if (key != null) {
            key.setLastUsedAt(LocalDateTime.now());
            keys.updateById(key);
        }
    }

    private static String tokHash(String tokenHash) {
        return tokenHash == null ? "" : tokenHash;
    }

    private static String idemKey(String tokenHash, String tool, String idemKey) {
        return IDEM_PREFIX + tokenHash + ":" + tool + ":" + idemKey;
    }
}
