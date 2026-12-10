package com.xiaoyan.feature.slot.agent;

import com.xiaoyan.feature.slot.SlotMachineService;
import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import com.xiaoyan.feature.slot.agent.link.SlotAgentLinkService;
import com.xiaoyan.feature.slot.agent.mcp.SlotSessionStore;
import com.xiaoyan.feature.slot.agent.mapper.SlotAgentMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 主人侧的托管连接管理：开启/暂停/重置/战绩。 */
@Service
public class SlotAgentService {

    private static final int DEFAULT_LOSS_HINT = 100;

    private final SlotAgentMapper keys;
    private final SlotAgentLinkService links;
    private final SlotMachineService game;
    private final SlotSessionStore sessions;

    public SlotAgentService(SlotAgentMapper keys, SlotAgentLinkService links,
                            SlotMachineService game, SlotSessionStore sessions) {
        this.keys = keys;
        this.links = links;
        this.game = game;
        this.sessions = sessions;
    }

    public Map<String, Object> connection(Long userId) {
        SlotAgentKey key = keys.activeByUser(userId);
        boolean everIssued = keys.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<SlotAgentKey>()
                        .eq("user_id", userId)) > 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", key != null ? "ACTIVE" : (everIssued ? "PAUSED" : "NONE"));
        out.put("link", key == null ? "" : links.decryptLink(key));
        out.put("createdAt", key == null ? null : key.getCreatedAt());
        out.put("lastUsedAt", key == null ? null : key.getLastUsedAt());
        out.put("aiStatus", key == null ? (everIssued ? "PAUSED" : "NONE")
                : (key.getLeaseUntil() != null && key.getLeaseUntil().isAfter(LocalDateTime.now())
                ? "ONLINE" : "OFFLINE"));
        out.put("lossHint", key == null ? null : key.getLossHint());
        boolean occupied = key != null && key.getLeaseOwner() != null && key.getLeaseUntil() != null
                && key.getLeaseUntil().isAfter(LocalDateTime.now());
        out.put("occupied", occupied);
        out.put("occupiedUntil", occupied ? key.getLeaseUntil() : null);
        return out;
    }

    @Transactional
    public Map<String, Object> enable(Long userId, Integer lossHint) {
        SlotAgentKey key = keys.activeByUser(userId);
        if (key == null) {
            links.issue(userId, lossHint == null ? DEFAULT_LOSS_HINT : lossHint);
        } else if (lossHint != null) {
            key.setLossHint(Math.max(0, lossHint));
            keys.updateById(key);
        }
        return connection(userId);
    }

    @Transactional
    public Map<String, Object> pause(Long userId) {
        SlotAgentKey key = keys.activeByUser(userId);
        if (key != null) {
            sessions.closeByTokenHash(key.getTokenHash());
            keys.revokeAll(userId);
        }
        return connection(userId);
    }

    /** 主人一键断开智能体连接：链接不变，当前会话作废，智能体下次调用自动重连。 */
    @Transactional
    public Map<String, Object> freeLease(Long userId) {
        SlotAgentKey key = keys.activeByUser(userId);
        if (key != null) {
            keys.releaseLease(key.getId());
            // 只关占着租约的旧会话，保留已建好等待接管的新会话。
            if (key.getLeaseOwner() != null) sessions.close(key.getLeaseOwner());
        }
        return connection(userId);
    }

    @Transactional
    public Map<String, Object> reset(Long userId, Integer lossHint) {
        SlotAgentKey old = keys.activeByUser(userId);
        if (old != null) {
            sessions.closeByTokenHash(old.getTokenHash());
            keys.revokeAll(userId);
        }
        links.issue(userId, lossHint == null ? DEFAULT_LOSS_HINT : lossHint);
        return connection(userId);
    }

    /** 本场战绩：会话内统计 + 当前真实余额，不落库、不含任何概率信息。 */
    public Map<String, Object> report(Long userId) {
        SlotAgentKey key = keys.activeByUser(userId);
        String tokenHash = key == null ? "none" : key.getTokenHash();
        Map<String, Object> out = new LinkedHashMap<>(sessions.report(tokenHash));
        out.put("points", game.account(userId).get("points"));
        return out;
    }
}
