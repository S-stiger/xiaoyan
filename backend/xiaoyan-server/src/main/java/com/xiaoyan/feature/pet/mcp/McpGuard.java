package com.xiaoyan.feature.pet.mcp;

import com.xiaoyan.feature.pet.entity.PetAgentIdempotency;
import com.xiaoyan.feature.pet.entity.PetAgentKey;
import com.xiaoyan.feature.pet.link.AgentLinkService;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import com.xiaoyan.feature.pet.service.PetService;
import com.xiaoyan.infra.cache.CacheStore;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 鉴权、租约、限频、每日次数、幂等、审计的横切实现。 */
@Component
public class McpGuard {

    private static final int RATE_PER_MINUTE = 60;
    private static final int LEASE_MINUTES = 30;

    private final AgentLinkService links;
    private final PetWritableMapper.AgentKeys keys;
    private final PetWritableMapper.DailyCounters counters;
    private final PetWritableMapper.Idempotency idemMapper;
    private final PetService pets;
    private final CacheStore cache;

    public McpGuard(AgentLinkService links, PetWritableMapper.AgentKeys keys,
                    PetWritableMapper.DailyCounters counters,
                    PetWritableMapper.Idempotency idemMapper,
                    PetService pets, CacheStore cache) {
        this.links = links;
        this.keys = keys;
        this.counters = counters;
        this.idemMapper = idemMapper;
        this.pets = pets;
        this.cache = cache;
    }

    /** Bearer token → ACTIVE 凭证，失败 40001。 */
    public PetAgentKey authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw McpErrors.fail(McpErrors.INVALID_CREDENTIAL, "凭证无效");
        }
        PetAgentKey key = links.resolve(authorization.substring(7).trim());
        if (key == null) throw McpErrors.fail(McpErrors.INVALID_CREDENTIAL, "凭证无效或已暂停");
        return key;
    }

    /** 首次调用抢占租约，后续每次续期；冲突 40902。 */
    public void acquireLease(PetAgentKey key, String sessionId) {
        LocalDateTime now = LocalDateTime.now();
        boolean free = key.getLeaseUntil() == null || key.getLeaseUntil().isBefore(now)
                || sessionId.equals(key.getLeaseOwner());
        if (!free) throw McpErrors.fail(McpErrors.LEASE, "已有活跃智能体，请稍后重试");
        key.setLeaseOwner(sessionId);
        key.setLeaseUntil(now.plusMinutes(LEASE_MINUTES));
        keys.updateById(key);
    }

    public void releaseLease(PetAgentKey key) {
        if (key == null) return;
        key.setLeaseOwner(null);
        key.setLeaseUntil(null);
        keys.updateById(key);
    }

    /** 60 次/分钟限频；超过 42901。 */
    public void rateLimit(String tokenHash) {
        String minute = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm").format(LocalDateTime.now());
        String cacheKey = "pet:rate:" + tokenHash + ":" + minute;
        String raw = cache.get(cacheKey);
        int count = raw == null ? 0 : Integer.parseInt(raw);
        if (count >= RATE_PER_MINUTE) throw McpErrors.fail(McpErrors.RATE, "调用过于频繁");
        cache.put(cacheKey, String.valueOf(count + 1), 70_000L);
    }

    /** 每日次数；超过 40004。仅用于休息等不该超次的操作。 */
    public void dailyLimit(Long petId, String action, int limit) {
        if (!withinDailyLimit(petId, action, limit)) {
            throw McpErrors.fail(McpErrors.LIMIT, "今日次数已用完");
        }
    }

    /**
     * 是否还有当日次数。历练/挑战次数用尽后不拒绝执行，
     * 只把结果里的经验置 0，装备掉落照常。
     */
    public boolean withinDailyLimit(Long petId, String action, int limit) {
        Integer used = counters.used(petId, action, LocalDate.now().toString());
        return used == null || used < limit;
    }

    public void countDaily(Long petId, String action) {
        counters.increment(petId, action, LocalDate.now().toString());
    }

    /** 今日剩余次数，供 get_state 展示。 */
    public int leftToday(Long petId, String action, int limit) {
        Integer used = counters.used(petId, action, LocalDate.now().toString());
        return Math.max(0, limit - (used == null ? 0 : used));
    }

    /** 幂等查询：命中返回首次结果 JSON；请求体不同抛 40901。 */
    public String idempotentResult(String tokenHash, String tool, String idemKey, String requestHash) {
        if (idemKey == null || idemKey.isEmpty()) return null;
        PetAgentIdempotency row = idemMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetAgentIdempotency>()
                        .eq("token_hash", tokenHash).eq("tool_name", tool).eq("idem_key", idemKey));
        if (row == null || row.getExpiresAt().isBefore(LocalDateTime.now())) return null;
        if (!row.getRequestHash().equals(requestHash)) {
            throw McpErrors.fail(McpErrors.IDEM_CONFLICT, "幂等键已被不同请求使用");
        }
        return row.getResponseJson();
    }

    public void saveIdempotent(String tokenHash, String tool, String idemKey,
                               String requestHash, String responseJson, Long petId) {
        if (idemKey == null || idemKey.isEmpty()) return;
        PetAgentIdempotency row = new PetAgentIdempotency();
        row.setPetId(petId);
        row.setTokenHash(tokenHash);
        row.setToolName(tool);
        row.setIdemKey(idemKey);
        row.setRequestHash(requestHash);
        row.setResponseJson(responseJson);
        row.setExpiresAt(LocalDateTime.now().plusHours(24));
        idemMapper.insert(row);
    }

    public void audit(Long petId, String action, Object payload, String code) {
        pets.event(petId, action, payload == null ? null : payload.toString(), code);
    }

    public void touch(Long petId) {
        PetAgentKey key = keys.activeByPet(petId);
        if (key != null) {
            key.setLastUsedAt(LocalDateTime.now());
            keys.updateById(key);
        }
    }
}
