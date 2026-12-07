package com.xiaoyan.feature.pet.link;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.pet.entity.PetAgentKey;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** 托管链接：生成/加密/解析 + 落地页三态输出。 */
@Service
public class AgentLinkService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String MCP_SERVER = "xiaoyan-pet-battle";

    private final ObjectMapper json;
    private final PetWritableMapper.AgentKeys keys;
    private final byte[] aesKey;

    public AgentLinkService(ObjectMapper json,
                            PetWritableMapper.AgentKeys keys,
                            @Value("${xiaoyan.pet.link-secret:xiaoyan-pet-link-dev-secret-32bytes!}")
                            String secret) {
        this.json = json;
        this.keys = keys;
        this.aesKey = deriveKey(secret);
    }

    /** 生成一条新凭证并落库（调用方负责事务）。返回明文 token 与 key 记录。 */
    public PetAgentKey issue(Long petId) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = "PET_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        PetAgentKey key = new PetAgentKey();
        key.setPetId(petId);
        key.setTokenHash(hash(token));
        key.setTokenEnc(encrypt(token));
        key.setMaskedToken(mask(token));
        key.setStatus("ACTIVE");
        key.setCreatedAt(LocalDateTime.now());
        keys.insert(key);
        return key;
    }

    public String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 从 token 解析出 ACTIVE 凭证；无效返回 null。 */
    public PetAgentKey resolve(String token) {
        if (token == null || !token.startsWith("PET_")) return null;
        PetAgentKey key = keys.byHash(hash(token));
        if (key == null || !"ACTIVE".equals(key.getStatus())) return null;
        return key;
    }

    /** 连接页展示的完整链接。 */
    public String link(String token) {
        return "/p/" + token;
    }

    public String decryptLink(PetAgentKey key) {
        return link(decrypt(key.getTokenEnc()));
    }

    /** 机器可读配置（落地页内嵌与 format=json 共用）。 */
    public String configJson(String token, String scheme, String host) {
        Map<String, Object> server = new LinkedHashMap<>();
        server.put("url", scheme + "://" + host + "/mcp/pet-battle/sse");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + token);
        server.put("headers", headers);
        Map<String, Object> servers = new LinkedHashMap<>();
        servers.put(MCP_SERVER, server);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("mcpServers", servers);
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public String textPage(String petName, String token, String config) {
        return "你是一只宠物的托管教练，宠物名字：" + petName + "\n\n"
                + AgentLinkRules.TEXT + "\n\n"
                + "【机器可读配置】\n" + config + "\n";
    }

    public String htmlPage(String petName, String token, String config) {
        String escaped = escape(petName);
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>宠物托管说明</title></head><body style=\"font-family:system-ui;max-width:720px;margin:32px auto;padding:0 18px;line-height:1.8;color:#2B2B2B\">"
                + "<h2 style=\"font-weight:500\">智能体托管说明</h2>"
                + "<p>这只宠物（" + escaped + "）已开启 AI 托管。请把本页内容交给智能体，它会自行完成接入。</p>"
                + "<pre style=\"white-space:pre-wrap;background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:14px\">"
                + escape(AgentLinkRules.TEXT) + "</pre>"
                + "<h3 style=\"font-weight:500\">机器可读配置</h3>"
                + "<pre id=\"mcp-config\" style=\"white-space:pre-wrap;background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:14px\">"
                + escape(config) + "</pre>"
                + "<script type=\"application/json\" id=\"mcp-config-json\">" + config + "</script>"
                + "<p style=\"color:#6B6B6B;font-size:12px\">本页仅供智能体读取，请勿公开发布此链接。</p>"
                + "</body></html>";
    }

    public String revokedPage() {
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>链接已失效</title></head>"
                + "<body style=\"font-family:system-ui;text-align:center;margin-top:80px;color:#2B2B2B\">"
                + "<h2 style=\"font-weight:500\">链接已失效</h2><p>主人已暂停托管或重置了链接，请联系主人获取新链接。</p>"
                + "</body></html>";
    }

    private static String mask(String token) {
        if (token.length() <= 12) return token;
        return token.substring(0, 8) + "****" + token.substring(token.length() - 4);
    }

    private static byte[] deriveKey(String secret) {
        try {
            byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
            byte[] key = new byte[16];
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(raw), 0, key, 0, 16);
            return key;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(iv)
                    + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(ct);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String decrypt(String payload) {
        try {
            String[] parts = payload.split("\\.");
            byte[] iv = Base64.getUrlDecoder().decode(parts[0]);
            byte[] ct = Base64.getUrlDecoder().decode(parts[1]);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
