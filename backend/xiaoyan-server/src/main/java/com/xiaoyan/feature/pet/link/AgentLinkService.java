package com.xiaoyan.feature.pet.link;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.pet.entity.PetAgentKey;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import com.xiaoyan.infra.web.PublicUrl;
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

    /**
     * AI 客户端连接的公网根地址。反代/nginx 场景下 request.getScheme()/getServerPort() 是内网
     * 值（http/8080），直接拿去拼会生成 http://域名:8080 这种公网连不上的地址。按优先级解析：
     * 显式环境变量 > 反向代理转发头 > 容器 request。
     *
     * 关键：只要拿到 X-Forwarded-Proto（说明在反代后），容器端口就不可信，绝不能拼上去——
     * nginx 常常只传 scheme 不传 host/port，此时按 scheme 用默认端口（https→443）。
     */
    public String publicBase(javax.servlet.http.HttpServletRequest request) {
        return PublicUrl.base(request);
    }

    /** 机器可读配置（落地页内嵌与 format=json 共用）。baseUrl 为公网根地址，不含尾斜杠。 */
    public String configJson(String token, String baseUrl) {
        Map<String, Object> server = new LinkedHashMap<>();
        // token 同时放进 URL query：很多 MCP 客户端握手 GET /sse 时不会带自定义 header，
        // 只靠 headers.Authorization 会鉴权失败。query 参数是等价兜底，header 仍保留。
        String safeToken = PublicUrl.urlEncode(token);
        server.put("url", baseUrl + "/mcp/pet-battle/sse?token=" + safeToken);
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

    /** 给主人复制到工作模式里的开场白，避免发出去后 AI 不知从哪开始。 */
    public static final String HANDOFF_TEXT =
            "请打开这条链接，按页面里的说明连接服务器接管我的宠物：";

    /** 顶部横幅 + 终端对照：必须用能调用工具 / MCP 的 AI，纯聊天窗口连不上服务器。 */
    private static final String MODE_NOTICE =
            "【主人必读】这条链接必须在「能调用工具 / MCP」的 AI 里打开，否则连不上服务器，宠物不会有任何变化。\n"
            + "能连的入口：① 编程/Agent 工具 Claude Code、Cursor、CodeBuddy、TRAE、QoderWork、Qwen Code、Kimi Code；"
            + "② 大厂工作模式 豆包「工作」(doubao.com/work)、千问办公、Kimi Work；"
            + "③ 手机 Agent App Operit AI、DeepSeek Harness，或 Kimi App 配对 Kimi Work 后在手机指挥。\n"
            + "连不上的：豆包普通对话、元宝、DeepSeek 官方 App、文心一言、讯飞星火、Kimi App 纯聊天——请换成上面的入口。"
            + "下面的开场白已经帮你写好，复制后连同本页链接一起发给 AI 即可。";

    public String textPage(String petName, String token, String config) {
        return "你是一只宠物的托管教练，宠物名字：" + petName + "\n\n"
                + MODE_NOTICE + "\n\n"
                + HANDOFF_TEXT + "（把本页链接附在后面）\n\n"
                + AgentLinkRules.TEXT + "\n\n"
                + "【机器可读配置】\n" + config + "\n";
    }

    public String htmlPage(String petName, String token, String config) {
        String escaped = escape(petName);
        String handoffJs;
        try {
            handoffJs = json.writeValueAsString(HANDOFF_TEXT);
        } catch (Exception e) {
            handoffJs = "'" + escape(HANDOFF_TEXT) + "'";
        }
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>宠物托管说明</title></head><body style=\"font-family:system-ui;max-width:720px;margin:32px auto;padding:0 18px;line-height:1.8;color:#2B2B2B\">"
                + "<h2 style=\"font-weight:500\">智能体托管说明</h2>"
                + "<div style=\"background:#FBEFEF;border-left:4px solid #A83232;border-radius:6px;padding:12px 14px;margin:14px 0;color:#6E2020\">"
                + "<b>主人必读：请用能调用工具 / MCP 的 AI 打开</b><br>"
                + "纯聊天窗口连不上服务器，宠物不会有任何变化。下面对照表列出能用和不能用的入口。"
                + "</div>"
                + "<div style=\"background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:12px 14px;margin:14px 0;font-size:13px\">"
                + "<b>哪些 AI 能用这条链接</b>"
                + "<p style=\"margin:8px 0 4px;color:#2E7D32\"><b>能连服务器（推荐）</b></p>"
                + "<p style=\"margin:2px 0\">编程 / Agent：Claude Code、Cursor、CodeBuddy、TRAE、QoderWork、Qwen Code、Kimi Code</p>"
                + "<p style=\"margin:2px 0\">工作模式：豆包「工作」(doubao.com/work)、千问办公、Kimi Work</p>"
                + "<p style=\"margin:2px 0\">手机 Agent：Operit AI、DeepSeek Harness；或 Kimi App 配对 Kimi Work 后在手机指挥</p>"
                + "<p style=\"margin:10px 0 4px;color:#8E2A2A\"><b>连不上（纯聊天窗口，请换上面入口）</b></p>"
                + "<p style=\"margin:2px 0\">豆包普通对话、元宝、DeepSeek 官方 App、文心一言、讯飞星火、Kimi App 纯聊天</p>"
                + "</div>"
                + "<p>这只宠物（" + escaped + "）已开启 AI 托管。复制下面的话连同本页链接一起发给 AI，它会自行完成接入。</p>"
                + "<div style=\"background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:12px 14px\">"
                + "<div id=\"handoff\" style=\"white-space:pre-wrap;font-size:13px\">" + escape(HANDOFF_TEXT) + "\n（本页链接会自动附在后面）</div>"
                + "<button id=\"copyBtn\" type=\"button\" style=\"margin-top:10px;background:#A83232;color:#fff;border:0;border-radius:6px;padding:8px 16px;font-size:13px;cursor:pointer\">复制开场白和链接</button>"
                + "</div>"
                + "<h3 style=\"font-weight:500;margin-top:24px\">给智能体的说明（会自动读取）</h3>"
                + "<pre style=\"white-space:pre-wrap;background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:14px\">"
                + escape(AgentLinkRules.TEXT) + "</pre>"
                + "<h3 style=\"font-weight:500\">机器可读配置</h3>"
                + "<pre id=\"mcp-config\" style=\"white-space:pre-wrap;background:#F7F4ED;border:1px solid #E5DFD3;border-radius:8px;padding:14px\">"
                + escape(config) + "</pre>"
                + "<script type=\"application/json\" id=\"mcp-config-json\">" + config + "</script>"
                + "<script>document.getElementById('copyBtn').onclick=function(){"
                + "var t=" + handoffJs + "+'\\n'+location.href;"
                + "var done=function(){this.textContent='已复制';}.bind(this);"
                + "if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(t).then(done,function(){fallback(t,done);});}"
                + "else{fallback(t,done);}};"
                + "function fallback(t,done){var a=document.createElement('textarea');a.value=t;document.body.appendChild(a);a.select();"
                + "try{document.execCommand('copy');done();}catch(e){}document.body.removeChild(a);}"
                + "</script>"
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
