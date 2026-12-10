package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import com.xiaoyan.infra.cache.CacheStore;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;

/** 一次性 SSE 视频票据：绑定邮箱与设备，存 CacheStore。 */
@Service
public class MonitorTicketStore {

    private static final String PREFIX = "monitor:ticket:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CacheStore cache;
    private final MonitorProperties properties;

    public MonitorTicketStore(CacheStore cache, MonitorProperties properties) {
        this.cache = cache;
        this.properties = properties;
    }

    /** 签发票据，返回票据原文。 */
    public String issue(String email, String deviceId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        cache.put(PREFIX + ticket, normalize(email) + "|" + deviceId,
                properties.getTicketTtlSeconds() * 1000L);
        return ticket;
    }

    /** 校验票据是否属于该设备并取出绑定邮箱；校验后作废（一次性）。 */
    public String consumeAndGetEmail(String ticket, String deviceId) {
        if (ticket == null || ticket.trim().isEmpty()) return null;
        String stored = cache.get(PREFIX + ticket);
        if (stored == null) return null;
        cache.remove(PREFIX + ticket);
        int idx = stored.lastIndexOf('|');
        if (idx < 0) return null;
        String email = stored.substring(0, idx);
        String boundDevice = stored.substring(idx + 1);
        return boundDevice.equals(deviceId) ? email : null;
    }

    public int ttlSeconds() {
        return properties.getTicketTtlSeconds();
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}
