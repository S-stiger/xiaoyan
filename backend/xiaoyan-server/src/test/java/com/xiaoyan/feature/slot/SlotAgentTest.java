package com.xiaoyan.feature.slot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.auth.TokenService;
import com.xiaoyan.feature.auth.TokenStore;
import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import com.xiaoyan.feature.slot.agent.mapper.SlotAgentMapper;
import com.xiaoyan.infra.cache.CacheStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class SlotAgentTest {

    private static final Set<String> FORBIDDEN_KEYS = new HashSet<>(Arrays.asList(
            "probability", "hitweight", "weight", "prob", "chance", "winp", "freep", "seed"));

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper json;
    @Autowired TokenService tokenService;
    @Autowired TokenStore tokenStore;
    @Autowired JdbcTemplate jdbc;
    @Autowired CacheStore cache;
    @Autowired SlotAgentMapper agentKeys;

    private String userToken;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from slot_agent_key where user_id in (9201,9202)");
        jdbc.update("delete from laohuji where user_id in (9201,9202)");
        jdbc.update("delete from user where id in (9201,9202)");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9201,'slot-agent-user@test.local',1,'USER','Slot')");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9202,'slot-agent-admin@test.local',1,'ADMIN','Admin')");
        userToken = "Bearer " + tokenService.create(9201L);
        tokenStore.issue(9201L, userToken.substring(7));
        String day = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        cache.remove("slot:relief:9201:" + day);
        cache.remove("slot:double:9201");
    }

    private JsonNode call(String path, String method, String body) throws Exception {
        MvcResult result = mockMvc.perform(request(HttpMethod.valueOf(method), path)
                        .header("Authorization", userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body == null ? "{}" : body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(0, root.path("code").asInt(), root.toString());
        return root.path("data");
    }

    private String enable(int lossHint) throws Exception {
        JsonNode connection = call("/api/laohuji/agent/connection/enable", "POST",
                "{\"lossHint\":" + lossHint + "}");
        String link = connection.path("link").asText();
        assertTrue(link.startsWith("/s/SLOT_"), link);
        return link.substring(3);
    }

    private String session(String token) throws Exception {
        MvcResult sse = mockMvc.perform(get("/mcp/slot-machine/sse").param("token", token)).andReturn();
        String body = sse.getResponse().getContentAsString(StandardCharsets.UTF_8);
        int idx = body.indexOf("sessionId=");
        assertTrue(idx >= 0, "应有 sessionId：" + body);
        assertTrue(body.contains("/mcp/slot-machine/messages"), body);
        return body.substring(idx + "sessionId=".length()).split("&")[0].split("\\s")[0].trim();
    }

    private JsonNode rpc(String sid, String token, String method, String params) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method
                + "\",\"params\":" + params + "}";
        MvcResult result = mockMvc.perform(post("/mcp/slot-machine/messages")
                        .param("sessionId", sid)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode callData(String sid, String token, String name, String arguments) throws Exception {
        JsonNode out = rpc(sid, token, "tools/call", "{\"name\":\"" + name
                + "\",\"arguments\":" + arguments + "}");
        assertEquals(0, out.path("error").size(), out.toString());
        String text = out.path("result").path("content").get(0).path("text").asText();
        return json.readTree(text);
    }

    private void setPoints(int points) throws Exception {
        call("/api/laohuji/account", "GET", null);
        jdbc.update("update laohuji set points=? where user_id=9201", points);
    }

    private static void assertNoProbability(JsonNode node) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String key = entry.getKey().toLowerCase();
                assertFalse(FORBIDDEN_KEYS.contains(key), "AI 可见字段泄露概率/权重：" + key);
                assertNoProbability(entry.getValue());
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) assertNoProbability(child);
        }
    }

    @Test
    void connectionLinkAndLandingPageHonorLossHint() throws Exception {
        String token = enable(77);
        JsonNode connection = call("/api/laohuji/agent/connection", "GET", null);
        assertEquals("ACTIVE", connection.path("status").asText());
        assertEquals(77, connection.path("lossHint").asInt());

        MvcResult config = mockMvc.perform(get("/s/" + token).param("format", "json")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "slot.example.com"))
                .andExpect(status().isOk()).andReturn();
        String configText = config.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(configText.contains("https://slot.example.com/mcp/slot-machine/sse?token=SLOT_"), configText);
        assertFalse(configText.contains(":8080"), configText);
        assertTrue(configText.contains("xiaoyan-slot-machine"), configText);

        String txt = mockMvc.perform(get("/s/" + token).param("format", "txt"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(txt.contains("最多亏 77 分"), txt);
        assertTrue(txt.contains("机器可读配置"), txt);

        String html = mockMvc.perform(get("/s/" + token))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(html.contains("id=\"mcp-config-json\""), html);
        assertTrue(html.contains("copyBtn"), html);
        assertTrue(html.contains("主人必读"), html);

        call("/api/laohuji/agent/connection/pause", "POST", "{}");
        assertEquals("PAUSED", call("/api/laohuji/agent/connection", "GET", null).path("status").asText());
        String revoked = mockMvc.perform(get("/s/" + token))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(revoked.contains("链接已失效"), revoked);
        mockMvc.perform(get("/mcp/slot-machine/sse").param("token", token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void toolsListAndAllVisibleResultsHideProbability() throws Exception {
        String token = enable(100);
        String sid = session(token);
        JsonNode list = rpc(sid, token, "tools/list", "{}");
        JsonNode tools = list.path("result").path("tools");
        assertEquals(7, tools.size(), list.toString());
        Set<String> names = new HashSet<>();
        for (JsonNode tool : tools) names.add(tool.path("name").asText());
        assertTrue(names.containsAll(Arrays.asList(
                "get_state", "get_rules", "spin", "double", "cashout", "relief", "get_report")));

        setPoints(1000);
        assertNoProbability(callData(sid, token, "get_state", "{}"));
        JsonNode rules = callData(sid, token, "get_rules", "{}");
        assertNoProbability(rules);
        assertTrue(rules.path("symbols").has("watermelon"), rules.toString());
        assertTrue(rules.path("symbols").path("watermelon").has("bigOdds"), rules.toString());
        assertTrue(rules.path("awards").size() > 0, rules.toString());
        assertNoProbability(callData(sid, token, "get_report", "{}"));

        // 反复押注直到产生待落袋本金，再验证 double/cashout 的返回也不含任何概率字段。
        JsonNode spin = null;
        for (int i = 0; i < 40; i++) {
            spin = callData(sid, token, "spin", "{\"idempotencyKey\":\"" + UUID.randomUUID()
                    + "\",\"bets\":{\"apple\":1,\"seven\":1}}");
            assertNoProbability(spin);
            if (spin.path("canDouble").asBoolean()) break;
        }
        assertNotNull(spin);
        assertTrue(spin.path("narration").size() > 1, spin.toString());
        if (spin.path("canDouble").asBoolean()) {
            JsonNode doubled = callData(sid, token, "double", "{\"idempotencyKey\":\""
                    + UUID.randomUUID() + "\",\"guess\":\"small\"}");
            assertNoProbability(doubled);
            if (!doubled.path("canDouble").asBoolean()) {
                assertNoProbability(callData(sid, token, "get_report", "{}"));
            } else {
                assertNoProbability(callData(sid, token, "cashout", "{\"idempotencyKey\":\""
                        + UUID.randomUUID() + "\"}"));
            }
        }
    }

    @Test
    void betsFollowFrontendRulesAndAreIdempotent() throws Exception {
        String token = enable(100);
        String sid = session(token);
        setPoints(100);

        JsonNode invalid = rpc(sid, token, "tools/call", "{\"name\":\"spin\",\"arguments\":{\"idempotencyKey\":\""
                + UUID.randomUUID() + "\",\"bets\":{\"apple\":10}}}");
        assertEquals(40006, invalid.path("error").path("data").path("code").asInt(), invalid.toString());
        JsonNode unknown = rpc(sid, token, "tools/call", "{\"name\":\"spin\",\"arguments\":{\"idempotencyKey\":\""
                + UUID.randomUUID() + "\",\"bets\":{\"lucky\":1}}}");
        assertEquals(40006, unknown.path("error").path("data").path("code").asInt(), unknown.toString());
        JsonNode empty = rpc(sid, token, "tools/call", "{\"name\":\"spin\",\"arguments\":{\"idempotencyKey\":\""
                + UUID.randomUUID() + "\",\"bets\":{}}}");
        assertEquals(40006, empty.path("error").path("data").path("code").asInt(), empty.toString());

        String idem = UUID.randomUUID().toString();
        String args = "{\"idempotencyKey\":\"" + idem + "\",\"bets\":{\"apple\":9}}";
        JsonNode first = callData(sid, token, "spin", args);
        assertEquals(9, first.path("totalBet").asInt(), first.toString());
        int afterFirst = first.path("points").asInt();
        JsonNode second = callData(sid, token, "spin", args);
        assertEquals(first.toString(), second.toString());
        assertEquals(afterFirst, second.path("points").asInt());

        // HTTP 老接口按同一口径把单门押分收紧到 9
        JsonNode http = call("/api/laohuji/spin", "POST", "{\"clientId\":\"" + UUID.randomUUID()
                + "\",\"bets\":{\"apple\":20}}");
        assertEquals(9, http.path("totalBet").asInt(), http.toString());
    }

    @Test
    void reliefIsSharedWithOwnerAndReconnectTakesOver() throws Exception {
        String token = enable(100);
        String sid = session(token);
        rpc(sid, token, "initialize", "{}");
        setPoints(0);

        JsonNode granted = callData(sid, token, "relief", "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}");
        assertEquals(500, granted.path("granted").asInt(), granted.toString());
        assertTrue(granted.path("narration").asText().contains("同一份"), granted.toString());

        jdbc.update("update laohuji set points=0 where user_id=9201");
        MvcResult denied = mockMvc.perform(post("/api/laohuji/relief")
                        .header("Authorization", userToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode root = json.readTree(denied.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(400, root.path("code").asInt(), root.toString());

        // 同一智能体重连（新会话）不应被自己的旧会话挡住，直接接管。
        String secondSid = session(token);
        JsonNode takeover = rpc(secondSid, token, "tools/list", "{}");
        assertEquals(0, takeover.path("error").size(), "同凭证新会话应直接接管：" + takeover);
    }

    @Test
    void ownerCanDisconnectAgentWithoutChangingLink() throws Exception {
        String token = enable(100);
        jdbc.update("update slot_agent_key set lease_owner=?, lease_until=? where user_id=9201 and status='ACTIVE'",
                "stale-session", java.sql.Timestamp.valueOf(LocalDateTime.now().plusMinutes(5)));
        String sid = session(token);
        // 旧会话租约不再挡住新会话：同凭证直接接管。
        JsonNode takeover = rpc(sid, token, "tools/list", "{}");
        assertEquals(0, takeover.path("error").size(), "同凭证新会话应直接接管：" + takeover);

        JsonNode before = call("/api/laohuji/agent/connection", "GET", null);
        assertTrue(before.path("occupied").asBoolean(), "主人应能看到智能体活跃标记");
        JsonNode after = call("/api/laohuji/agent/connection/free", "POST", "{}");
        assertFalse(after.path("occupied").asBoolean());
        assertEquals(before.path("link").asText(), after.path("link").asText(), "断开连接不换链接");

        // 断开会关闭旧会话，智能体应建新 SSE 连接自动重连。
        String newSid = session(token);
        JsonNode ok = rpc(newSid, token, "tools/list", "{}");
        assertEquals(0, ok.path("error").size(), "断开后新连接可立即重连：" + ok);
    }

    @Test
    void sseAuthIsSemanticAndTokensAreIsolated() throws Exception {
        String token = enable(100);
        assertTrue(session(token).length() > 0);

        MvcResult noToken = mockMvc.perform(get("/mcp/slot-machine/sse")
                        .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE))
                .andExpect(status().isUnauthorized()).andReturn();
        assertTrue(noToken.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("凭证"));

        mockMvc.perform(get("/mcp/slot-machine/sse").param("token", "PET_fake_token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/mcp/pet-battle/sse").param("token", token))
                .andExpect(status().isUnauthorized());

        SlotAgentKey key = agentKeys.byHash(new com.xiaoyan.feature.slot.agent.link.SlotAgentLinkService(
                json, agentKeys, "test-slot-link-secret-32bytes-longer!").hash(token));
        assertNotNull(key);
        assertEquals(100, key.getLossHint().intValue());
    }
}
