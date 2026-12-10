package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** HMAC 媒体播放 token：无状态，供 MediaMTX 鉴权回调校验。 */
@Service
public class MonitorMediaAuthService {

    private static final String ALGORITHM = "HmacSHA256";

    private final MonitorProperties properties;
    private final MonitorAccessService access;

    public MonitorMediaAuthService(MonitorProperties properties, MonitorAccessService access) {
        this.properties = properties;
        this.access = access;
    }

    /** 签发 token：email|sourceId|expireAt|hmac。 */
    public String issue(String email, String sourceId) {
        long expireAt = System.currentTimeMillis() + properties.getMediaTokenTtlSeconds() * 1000L;
        String payload = normalize(email) + "|" + sourceId + "|" + expireAt;
        String hmac = hmac(payload);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (payload + "|" + hmac).getBytes(StandardCharsets.UTF_8));
    }

    /** 校验 token、源与邮箱白名单；同时用于鉴权回调。 */
    public boolean verify(String token, String sourceId, String email) {
        if (token == null || token.isEmpty()) return false;
        String decoded;
        try {
            decoded = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return false;
        }
        String[] parts = decoded.split("\\|", -1);
        if (parts.length != 4) return false;
        String tokenEmail = parts[0];
        String tokenSource = parts[1];
        long expireAt;
        try {
            expireAt = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (System.currentTimeMillis() > expireAt) return false;
        if (!sourceId.equals(tokenSource)) return false;
        if (email != null && !normalize(email).equals(tokenEmail)) return false;
        if (!constantEquals(hmac(tokenEmail + "|" + tokenSource + "|" + expireAt), parts[3])) return false;
        // 白名单实时生效：即使 token 没过期，邮箱被移出白名单也立即拒绝。
        return access.isAllowed(tokenEmail);
    }

    /** 校验网关回调的共享密钥。 */
    public boolean gatewaySecretOk(String secret) {
        return secret != null && constantEquals(properties.getMediaAuthSecret(), secret);
    }

    public int ttlSeconds() {
        return properties.getMediaTokenTtlSeconds();
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(properties.getMediaAuthSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : raw) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 计算失败", e);
        }
    }

    private static boolean constantEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}
