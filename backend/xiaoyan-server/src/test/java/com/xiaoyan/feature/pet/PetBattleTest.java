package com.xiaoyan.feature.pet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.auth.TokenService;
import com.xiaoyan.feature.auth.TokenStore;
import com.xiaoyan.feature.pet.domain.PetCatalog;
import com.xiaoyan.feature.pet.domain.PetLoot;
import com.xiaoyan.feature.pet.link.AgentLinkService;
import com.xiaoyan.feature.pet.mcp.McpSessionStore;
import com.xiaoyan.feature.pet.service.PetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PetBattleTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper json;
    @Autowired TokenService tokenService;
    @Autowired TokenStore tokenStore;
    @Autowired JdbcTemplate jdbc;
    @Autowired PetService pets;
    @Autowired AgentLinkService links;
    @Autowired McpSessionStore sessions;

    private String userToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from pet_event_log where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_battle_log where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_training_log where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_task_log where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_agent_idempotency where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_agent_daily_counter where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_daily_quest where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_agent_key where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_weapon where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_skill where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_attributes where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet_ranking_snapshot where pet_id in (select id from pet where owner_id in (9101,9102))");
        jdbc.update("delete from pet where owner_id in (9101,9102)");
        jdbc.update("delete from user where id in (9101,9102)");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9101,'pet-user@test.local',1,'USER','Zhang')");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9102,'pet-admin@test.local',1,'ADMIN','Wang')");
        userToken = "Bearer " + tokenService.create(9101L);
        tokenStore.issue(9101L, userToken.substring(7));
        adminToken = "Bearer " + tokenService.create(9102L);
        tokenStore.issue(9102L, adminToken.substring(7));
    }

    private JsonNode call(String path, String method, String body, String token) throws Exception {
        MvcResult r = mockMvc.perform(request(org.springframework.http.HttpMethod.valueOf(method), path)
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body == null ? "{}" : body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = json.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(0, root.path("code").asInt(), root.toString());
        return root.path("data");
    }

    private String createPet() throws Exception {
        return call("/api/pet", "POST", "{\"name\":\"小墨\",\"species\":\"ink\"}", userToken).toString();
    }

    private String linkToken() throws Exception {
        JsonNode conn = call("/api/pet/agent/connection", "GET", null, userToken);
        String link = conn.path("link").asText();
        assertTrue(link.startsWith("/p/PET_"), link);
        return link.substring(3);
    }

    @Test
    void createPetAndConnectionLink() throws Exception {
        JsonNode created = call("/api/pet", "POST", "{\"name\":\"小墨\",\"species\":\"ink\"}", userToken);
        assertEquals("小墨", created.path("name").asText());
        assertEquals(1, created.path("level").asInt());
        JsonNode conn = call("/api/pet/agent/connection", "GET", null, userToken);
        assertEquals("ACTIVE", conn.path("status").asText());
        assertTrue(conn.path("link").asText().contains("/p/PET_"));

        JsonNode events = call("/api/pet/me/events?limit=5", "GET", null, userToken);
        assertTrue(events.path("list").size() > 0);
        assertEquals("宠物创建", events.path("list").get(0).path("actionText").asText());

        // 重复创建被拒
        mockMvc.perform(post("/api/pet").header("Authorization", userToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"再次\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(40006));
    }

    @Test
    void linkLandingPageHasRulesAndConfig() throws Exception {
        createPet();
        String token = linkToken();

        String html = mockMvc.perform(get("/p/" + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("托管教练"));
        assertTrue(html.contains("id=\"mcp-config-json\""));
        assertTrue(html.contains("主人必读"), "落地页必须提示入口要求");
        assertTrue(html.contains("doubao.com/work"));
        assertTrue(html.contains("哪些 AI 能用这条链接"), "落地页必须有全终端对照表");
        assertTrue(html.contains("Operit AI"), "落地页要覆盖手机 Agent");
        assertTrue(html.contains("Kimi Work"));
        assertTrue(html.contains("copyBtn"), "落地页必须有一键复制开场白");

        String txt = mockMvc.perform(get("/p/" + token).param("format", "txt"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(txt.contains("不允许修改属性"));
        assertTrue(txt.contains("能调用工具 / MCP"), "纯文本页要说明必须用能调用工具的 AI");
        assertTrue(txt.contains("纯聊天窗口"), "纯文本页要提示纯聊天连不上");
        assertTrue(txt.contains("Operit AI"), "纯文本页要覆盖手机 Agent");

        String cfg = mockMvc.perform(get("/p/" + token).param("format", "json"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        JsonNode root = json.readTree(cfg);
        assertTrue(root.path("mcpServers").has("xiaoyan-pet-battle"));
        assertTrue(root.path("mcpServers").path("xiaoyan-pet-battle").path("headers")
                .path("Authorization").asText().contains(token));
        String mcpUrl = root.path("mcpServers").path("xiaoyan-pet-battle").path("url").asText();
        assertTrue(mcpUrl.startsWith("http://localhost") || mcpUrl.startsWith("https://localhost"),
                "无代理头时用容器 scheme/host：" + mcpUrl);
        assertTrue(mcpUrl.contains("/mcp/pet-battle/sse?token=" + token),
                "握手 URL 必须带 token 参数，兼容不传 header 的 MCP 客户端：" + mcpUrl);

        // 反向代理场景：转发头必须覆盖容器的内网 http，否则给公网 AI 的是连不上的 http 地址
        String proxied = mockMvc.perform(get("/p/" + token).param("format", "json")
                        .header("X-Forwarded-Proto", "https, http")
                        .header("X-Forwarded-Host", "pet.example.com"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String proxiedUrl = json.readTree(proxied).path("mcpServers").path("xiaoyan-pet-battle").path("url").asText();
        assertEquals("https://pet.example.com/mcp/pet-battle/sse?token=" + token, proxiedUrl,
                "反代下必须用转发头的 https 公网地址，且带 token 兜底");

        // 复现真实 nginx：只传 X-Forwarded-Proto=https + Host=域名，不传 X-Forwarded-Host/Port，
        // 容器监听 8080。此时绝不能拼出 https://域名:8080（公网不通），必须按 scheme 用默认 443。
        String nginxStyle = mockMvc.perform(get("/p/" + token).param("format", "json")
                        .header("X-Forwarded-Proto", "https")
                        .header("Host", "xiaoyan.online"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String nginxUrl = json.readTree(nginxStyle).path("mcpServers").path("xiaoyan-pet-battle").path("url").asText();
        assertTrue(nginxUrl.startsWith("https://xiaoyan.online/mcp/pet-battle/sse"),
                "nginx 只传 scheme 时不能拼容器 8080 端口：" + nginxUrl);
        assertFalse(nginxUrl.contains(":8080"), "公网地址绝不能带内网 8080 端口：" + nginxUrl);

        // 显式 X-Forwarded-Port 优先（非标准端口场景）
        String customPort = mockMvc.perform(get("/p/" + token).param("format", "json")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "xiaoyan.online")
                        .header("X-Forwarded-Port", "8443"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String customPortUrl = json.readTree(customPort).path("mcpServers").path("xiaoyan-pet-battle").path("url").asText();
        assertEquals("https://xiaoyan.online:8443/mcp/pet-battle/sse?token=" + token, customPortUrl,
                "显式 X-Forwarded-Port 必须用上");

        // 暂停后链接立即失效
        call("/api/pet/agent/connection/pause", "POST", null, userToken);
        String revoked = mockMvc.perform(get("/p/" + token))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(revoked.contains("链接已失效"));
    }

    @Test
    void resetLinkInvalidatesOldAndKeepsPet() throws Exception {
        createPet();
        String old = linkToken();
        JsonNode conn = call("/api/pet/agent/connection/reset", "POST", null, userToken);
        assertNotEquals(old, conn.path("link").asText().substring(3));
        assertTrue(mockMvc.perform(get("/p/" + old)).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("链接已失效"));
        assertEquals("ACTIVE", conn.path("status").asText());
    }

    @Test
    void trainConsumesStaminaAndGrantsExp() throws Exception {
        createPet();
        Long petId = pets.petIdOf(9101L);
        int before = pets.summary(petId).get("stamina") == null ? 100
                : ((Number) pets.summary(petId).get("stamina")).intValue();
        Map<String, Object> out = pets.train(petId, "dummy", null);
        assertEquals(30, ((Number) out.get("expGain")).intValue());
        int after = ((Number) pets.summary(petId).get("stamina")).intValue();
        assertEquals(before - 10, after);
    }

    @Test
    void dailyQuestsIssuedAndProgressed() throws Exception {
        createPet();
        JsonNode list = call("/api/pet/me/daily-quests", "GET", null, userToken);
        assertEquals(5, list.path("list").size());

        Long petId = pets.petIdOf(9101L);
        pets.train(petId, "dummy", null);
        pets.train(petId, "dummy", null);
        pets.train(petId, "dummy", null);

        JsonNode after = call("/api/pet/me/daily-quests", "GET", null, userToken);
        JsonNode train3 = null;
        for (JsonNode q : after.path("list")) {
            if ("train3".equals(q.path("code").asText())) train3 = q;
        }
        assertNotNull(train3);
        assertEquals(3, train3.path("progress").asInt(), "三次历练应推进任务进度");
        assertEquals("DONE", train3.path("status").asText(), "任务完成应自动置 DONE");
        assertEquals(20, train3.path("rewardPoints").asInt());

        JsonNode summary = call("/api/pet/me", "GET", null, userToken);
        assertEquals(5, summary.path("dailyQuests").size(), "summary 也应带今日任务");
    }

    @Test
    void directActionsHaveNoCooldown() throws Exception {
        createPet();
        Long petId = pets.petIdOf(9101L);
        pets.train(petId, "dummy", null);
        Map<String, Object> second = pets.train(petId, "dummy", null);
        assertEquals(30, ((Number) second.get("expGain")).intValue(), "行动之间不再设置冷却");
    }

    @Test
    void mcpToolsListAndStateCall() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid = sessions.create(petId, links.hash(token));

        JsonNode init = rpc(sid, token, "initialize", "{}");
        assertEquals("2024-11-05", init.path("result").path("protocolVersion").asText());

        JsonNode list = rpc(sid, token, "tools/list", "{}");
        assertEquals(9, list.path("result").path("tools").size(), "含 play_battle 一口气模式");

        JsonNode state = rpc(sid, token, "tools/call",
                "{\"name\":\"get_state\",\"arguments\":{},\"idempotencyKey\":\"\"}");
        assertEquals(0, state.path("error").size(), state.toString());
        String text = state.path("result").path("content").get(0).path("text").asText();
        JsonNode data = json.readTree(text);
        assertEquals("小墨", data.path("pet").path("name").asText());
        assertTrue(data.has("attributes"));
        assertTrue(data.has("availableProjects"));
    }

    @Test
    void mcpTrainIsIdempotentAndCountsDaily() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid = sessions.create(petId, links.hash(token));

        String body = "{\"name\":\"train\",\"arguments\":{\"project\":\"dummy\",\"idempotencyKey\":\"idem-1\"}}";
        JsonNode first = rpc(sid, token, "tools/call", body);
        JsonNode second = rpc(sid, token, "tools/call", body);
        String t1 = first.path("result").path("content").get(0).path("text").asText();
        String t2 = second.path("result").path("content").get(0).path("text").asText();
        assertEquals(json.readTree(t1), json.readTree(t2), "幂等重放应返回同一结果");

        JsonNode pet = call("/api/pet/me", "GET", null, userToken);
        assertEquals(90, pet.path("stamina").asInt(), "只应扣一次体力");
    }

    @Test
    void mcpAllowSecondSessionOfSameAgent() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid1 = sessions.create(petId, links.hash(token));
        String sid2 = sessions.create(petId, links.hash(token));

        rpc(sid1, token, "tools/call", "{\"name\":\"get_state\",\"arguments\":{}}");
        // 同一智能体重连（第二个会话）不应被自己旧会话的租约挡住。
        JsonNode takeover = rpc(sid2, token, "tools/call", "{\"name\":\"get_state\",\"arguments\":{}}");
        assertEquals(0, takeover.path("error").size(), "同凭证新会话应直接接管：" + takeover);
    }

    @Test
    void challengeProducesBattleReport() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid = sessions.create(petId, links.hash(token));
        org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 60);
        try {
            JsonNode started = callData(sid, token, "challenge",
                    "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"battle-1\"}");
            assertTrue(started.has("battleId"));
            assertEquals("RUNNING", started.path("status").asText());
            assertEquals(0, started.path("rounds").size(), "challenge 不能立即返回回放");
            assertTrue(started.path("rounds").isMissingNode());
            assertTrue(started.has("readyAt"));

            long battleId = started.path("battleId").asLong();
            // 模拟开战已过去 40 秒：应逐步放出过程战况，但仍未结算
            jdbc.update("update pet_battle_log set started_at=? where id=?",
                    Timestamp.valueOf(LocalDateTime.now().minusSeconds(40)), battleId);
            JsonNode pending = callData(sid, token, "get_battle",
                    "{\"battleId\":" + battleId + "}");
            assertEquals("RUNNING", pending.path("status").asText());
            assertTrue(pending.path("rounds").isMissingNode(), "等待期间不能拿到结构化回放");
            assertTrue(pending.path("newNarration").size() > 0, "等待期间应逐回合给出战况播报");
            assertTrue(pending.path("lastRound").asInt() > 0);
            assertTrue(pending.path("lastRound").asInt() < pending.path("roundCount").asInt(),
                    "最后一回合必须等到结算才解锁");
            assertTrue(pending.path("newNarration").get(0).asText().contains("回合"));
            assertTrue(pending.path("narration").isMissingNode() == false);
            assertTrue(pending.path("result").isMissingNode(), "未结算不能给胜负");
            assertTrue(pending.path("expGain").isMissingNode(), "未结算不能给经验");

            int last = pending.path("lastRound").asInt();
            JsonNode repeat = callData(sid, token, "get_battle",
                    "{\"battleId\":" + battleId + ",\"afterRound\":" + last + "}");
            assertEquals(0, repeat.path("newNarration").size(), "afterRound 之后不再重复播报");
            assertEquals(last, repeat.path("lastRound").asInt());

            jdbc.update("update pet_battle_log set ready_at=? where id=?",
                    Timestamp.valueOf(LocalDateTime.now().minusSeconds(1)), battleId);
            JsonNode data = callData(sid, token, "get_battle", "{\"battleId\":" + battleId + "}");
            assertEquals("FINISHED", data.path("status").asText());
            assertTrue(data.path("rounds").size() > 0);
            assertTrue(data.path("narration").size() > 0, "结算后仍提供完整中文战况");
            assertTrue(data.path("newNarration").size() > 0, "结算时补发最后一回合战况");
            assertTrue("WIN".equals(data.path("result").asText()) || "LOSE".equals(data.path("result").asText()));

            JsonNode battles = call("/api/pet/me/battles", "GET", null, userToken);
            assertEquals(1, battles.path("list").size());
            assertEquals("FINISHED", battles.path("list").get(0).path("status").asText());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 0);
        }
    }

    @Test
    void playBattleFinishesInOneCall() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid = sessions.create(petId, links.hash(token));
        // 即便配置了 60 秒战斗，一口气模式也必须当场打完——它不依赖时间轮询
        org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 60);
        try {
            JsonNode first = callData(sid, token, "play_battle",
                    "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"one-shot-1\"}");
            assertEquals("FINISHED", first.path("status").asText(), "一口气模式必须当场结算");
            assertTrue(first.path("playedNow").asBoolean());
            assertTrue(first.path("startedNow").asBoolean());
            assertTrue(first.path("rounds").size() > 0, "必须返回完整回放");
            assertTrue(first.path("narration").size() > 0, "必须返回中文战况供 AI 讲述");
            assertTrue(first.path("narration").get(0).asText().contains("回合"));
            assertTrue("WIN".equals(first.path("result").asText()) || "LOSE".equals(first.path("result").asText()));
            assertTrue(first.has("expGain"));
            assertTrue(first.has("pointsGain"));

            Integer used = jdbc.queryForObject("select used from pet_agent_daily_counter where pet_id=? "
                    + "and action='challenge' and stat_date=?", Integer.class, petId, LocalDate.now().toString());
            assertEquals(Integer.valueOf(1), used, "一口气战斗计一次挑战次数");

            // 同一幂等键重放：不重复开战、不重复发奖
            JsonNode repeat = callData(sid, token, "play_battle",
                    "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"one-shot-1\"}");
            assertEquals(first.path("battleId").asLong(), repeat.path("battleId").asLong());
            JsonNode battles = call("/api/pet/me/battles", "GET", null, userToken);
            assertEquals(1, battles.path("list").size());

            // 新键可连续打下一场，不会卡在“上一场未结算”
            JsonNode next = callData(sid, token, "play_battle",
                    "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"one-shot-2\"}");
            assertEquals("FINISHED", next.path("status").asText());
            assertTrue(next.path("battleId").asLong() != first.path("battleId").asLong());
            battles = call("/api/pet/me/battles", "GET", null, userToken);
            assertEquals(2, battles.path("list").size());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 0);
        }
    }

    @Test
    void rulesAgentVersionMatchesLinkText() throws Exception {
        JsonNode rule = call("/api/pet/rule?type=agent", "GET", null, userToken);
        assertTrue(rule.path("text").asText().contains("不允许操作其他宠物"));
        assertTrue(rule.path("text").asText().contains("确认你在能连接服务器的环境"), "规则含环境自检");
        assertTrue(rule.path("text").asText().contains("工作模式"));
        assertTrue(rule.path("text").asText().contains("Operit AI"), "规则要覆盖手机 Agent");
        assertTrue(rule.path("text").asText().contains("纯聊天窗口"), "规则要区分纯聊天环境");
        JsonNode owner = call("/api/pet/rule", "GET", null, userToken);
        assertTrue(owner.path("text").asText().contains("四维"));
        assertFalse(owner.path("text").asText().contains("challenge"), "主人规则不能出现工具名");
        assertFalse(owner.path("text").asText().contains("readyAt"), "主人规则不能出现内部字段名");
    }

    @Test
    void trainAndChallengeCountersAreSeparateAndOverQuotaKeepsFighting() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        String sid = sessions.create(petId, links.hash(token));

        rpc(sid, token, "tools/call", "{\"name\":\"train\",\"arguments\":{\"project\":\"dummy\","
                + "\"idempotencyKey\":\"sep-t\"}}");
        JsonNode firstBattle = callData(sid, token, "challenge",
                "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"sep-c\"}");
        jdbc.update("update pet_battle_log set ready_at=? where id=?",
                Timestamp.valueOf(LocalDateTime.now().minusSeconds(1)), firstBattle.path("battleId").asLong());
        callData(sid, token, "get_battle",
                "{\"battleId\":" + firstBattle.path("battleId").asLong() + "}");

        Integer trainUsed = jdbc.queryForObject("select used from pet_agent_daily_counter where pet_id=? "
                + "and action='train' and stat_date=?", Integer.class, petId, LocalDate.now().toString());
        Integer challengeUsed = jdbc.queryForObject("select used from pet_agent_daily_counter where pet_id=? "
                + "and action='challenge' and stat_date=?", Integer.class, petId, LocalDate.now().toString());
        assertEquals(Integer.valueOf(1), trainUsed, "历练次数独立计数");
        assertEquals(Integer.valueOf(1), challengeUsed, "挑战次数独立计数");

        jdbc.update("update pet_agent_daily_counter set used=10 where pet_id=? and stat_date=?",
                petId, LocalDate.now().toString());
        int expBefore = ((Number) pets.summary(petId).get("exp")).intValue();
        int levelBefore = ((Number) pets.summary(petId).get("level")).intValue();

        JsonNode cappedTrain = rpc(sid, token, "tools/call", "{\"name\":\"train\","
                + "\"arguments\":{\"project\":\"dungeon\",\"dungeonCode\":\"dungeon_1\","
                + "\"idempotencyKey\":\"cap-t\"}}");
        JsonNode trainData = json.readTree(cappedTrain.path("result").path("content").get(0).path("text").asText());
        assertEquals(0, trainData.path("expGain").asInt(), "次数用尽后刷副本不给经验");
        assertTrue(trainData.path("expCapped").asBoolean());
        assertTrue(trainData.has("gearGained"), "次数用尽仍返回掉落字段");

        JsonNode cappedStart = callData(sid, token, "challenge",
                "{\"mode\":\"pve\",\"dungeonCode\":\"dungeon_1\",\"idempotencyKey\":\"cap-c\"}");
        jdbc.update("update pet_battle_log set ready_at=? where id=?",
                Timestamp.valueOf(LocalDateTime.now().minusSeconds(1)), cappedStart.path("battleId").asLong());
        JsonNode battleData = callData(sid, token, "get_battle",
                "{\"battleId\":" + cappedStart.path("battleId").asLong() + "}");
        assertEquals(0, battleData.path("expGain").asInt(), "次数用尽后挑战不给经验");
        assertTrue(battleData.path("expCapped").asBoolean());
        assertTrue(battleData.has("battleId"), "次数用尽仍要正常战斗并出战报");

        assertEquals(levelBefore, ((Number) pets.summary(petId).get("level")).intValue());
        assertEquals(expBefore, ((Number) pets.summary(petId).get("exp")).intValue());
    }

    @Test
    void gearHasLevelAndHigherTierIsRarer() throws Exception {
        createPet();
        JsonNode owned = call("/api/pet/me/skills", "GET", null, userToken);
        assertTrue(owned.path("weapons").size() >= 1);
        assertEquals(1, owned.path("weapons").get(0).path("level").asInt(), "初始武器为 1 级");
        assertFalse(owned.path("weapons").get(0).path("typeText").asText().isEmpty(), "类型必须有中文描述");
        assertFalse(owned.path("weapons").get(0).path("effect").asText().contains("floor"), "效果不能出现函数名");

        assertFalse(PetCatalog.SKILLS.get(0).effect.contains("floor"), "技能效果文案不能出现函数名");
        assertFalse(PetCatalog.SKILLS.get(0).toMap(1).get("typeText").toString().isEmpty(), "技能类型必须有中文描述");

        assertEquals(1, PetLoot.tier(1));
        assertEquals(2, PetLoot.tier(10));
        assertEquals(3, PetLoot.tier(20));
        assertEquals(4, PetLoot.tier(30));
        assertEquals(5, PetLoot.tier(49));
        assertTrue(PetLoot.chance("levelup", 1) > PetLoot.chance("levelup", 49));
        assertTrue(PetLoot.chance("dungeon", 20) > PetLoot.chance("dungeon", 40));
        assertTrue(PetLoot.chance("levelup", 1) <= 0.02, "升级掉率极低");
        assertTrue(PetLoot.chance("dungeon", 1) <= 0.01, "副本掉率极低");
    }

    @Test
    void battlePaceIsInsideOneBattleNotBetweenBattles() throws Exception {
        createPet();
        Long petId = pets.petIdOf(9101L);
        org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 60);
        try {
            Map<String, Object> started = pets.challenge(petId, "pve", "dungeon_1", null);
            assertEquals("RUNNING", started.get("status"));
            assertFalse(started.containsKey("result"), "开战不能立即给结果");
            assertFalse(started.containsKey("rounds"), "开战不能立即给回放");
            long battleId = ((Number) started.get("battleId")).longValue();

            Map<String, Object> pending = pets.getBattle(petId, battleId);
            assertEquals("RUNNING", pending.get("status"));
            assertFalse(pending.containsKey("result"), "等待期间不能拿到结果");
            assertTrue(pending.containsKey("nextPollAt"));

            Map<String, Object> secondStart = pets.challenge(petId, "pve", "dungeon_1", null);
            assertEquals(battleId, ((Number) secondStart.get("battleId")).longValue(),
                    "同一时间只允许一场未结算战斗");
            assertEquals(Boolean.FALSE, secondStart.get("startedNow"));

            jdbc.update("update pet_battle_log set ready_at=? where id=?",
                    Timestamp.valueOf(LocalDateTime.now().minusSeconds(1)), battleId);
            Map<String, Object> finished = pets.getBattle(petId, battleId);
            assertEquals("FINISHED", finished.get("status"));
            assertTrue(finished.containsKey("rounds"));

            Map<String, Object> next = pets.challenge(petId, "pve", "dungeon_1", null);
            assertEquals("RUNNING", next.get("status"), "上一场结算后应能立刻开下一场，没有战间冷却");
            assertEquals(Boolean.TRUE, next.get("startedNow"));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(pets, "battleDurationSeconds", 0);
        }
    }

    @Test
    void sseEndpointServesEndpointEvent() throws Exception {
        createPet();
        String token = linkToken();
        MvcResult r = mockMvc.perform(get("/mcp/pet-battle/sse")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(r.getRequest().isAsyncStarted(), "SSE 应启动异步");
        String body = r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(body.contains("endpoint"), "应下发 endpoint 事件：" + body);
        assertTrue(body.contains("/mcp/pet-battle/messages"), "endpoint 应指向 messages：" + body);
    }

    @Test
    void sseWithQueryTokenServesEndpointEvent() throws Exception {
        createPet();
        String token = linkToken();
        // 很多 MCP 客户端握手 GET /sse 时不带 Authorization 头，只带 ?token=
        MvcResult r = mockMvc.perform(get("/mcp/pet-battle/sse").param("token", token))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(r.getRequest().isAsyncStarted(), "SSE 应启动异步");
        String body = r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(body.contains("endpoint"), "应下发 endpoint 事件：" + body);
        assertTrue(body.contains("/mcp/pet-battle/messages"), "endpoint 应指向 messages：" + body);
        assertTrue(body.contains("token=" + token), "endpoint 的 messages 地址要带 token 兜底：" + body);
    }

    @Test
    void sseWithoutTokenIsAuthErrorNot500() throws Exception {
        MvcResult r = mockMvc.perform(get("/mcp/pet-battle/sse")).andReturn();
        int status = r.getResponse().getStatus();
        assertNotEquals(404, status, "缺凭证是鉴权问题，不是路由 404");
        assertEquals(401, status, "鉴权失败必须是 401，不能伪装成 500 服务异常：" + status);
        assertTrue(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .contains("凭证"), "要明确告诉客户端是凭证问题");
    }

    @Test
    void sseAuthErrorWithEventStreamAcceptIsNot500() throws Exception {
        // 精确复现线上 node 客户端：Accept 只收 text/event-stream（SSE 握手真实头）。
        // 若异常处理器返回 JSON 对象让 Spring 走内容协商，会因 Accept 不匹配 converter
        // 而升级成 500 空响应；必须直接写 JSON，客户端才能拿到 401 + 中文原因。
        MvcResult r = mockMvc.perform(get("/mcp/pet-battle/sse")
                        .header("Accept", "text/event-stream"))
                .andReturn();
        int status = r.getResponse().getStatus();
        assertEquals(401, status, "SSE 客户端的鉴权失败也必须是 401，不能是 500 空响应：" + status);
        String body = r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(body.contains("凭证"), "响应体必须带中文原因，不能为空：" + body);
        assertTrue(body.contains("40001"), "响应体必须带业务码 40001：" + body);
    }

    @Test
    void messagesWithQueryTokenWorks() throws Exception {
        createPet();
        String token = linkToken();
        // 先建立会话拿 sid
        MvcResult sse = mockMvc.perform(get("/mcp/pet-battle/sse").param("token", token)).andReturn();
        String body = sse.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int idx = body.indexOf("sessionId=");
        assertTrue(idx >= 0, "应有 sessionId：" + body);
        String sid = body.substring(idx + "sessionId=".length()).split("&")[0].split("\\s")[0].trim();

        // POST messages 只带 ?token=，不带 Authorization 头，也要能正常初始化
        String rpcBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
        MvcResult r = mockMvc.perform(post("/mcp/pet-battle/messages")
                        .param("sessionId", sid)
                        .param("token", token)
                        .contentType(MediaType.APPLICATION_JSON).content(rpcBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode out = json.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(0, out.path("error").size(), out.toString());
        assertTrue(out.path("result").has("protocolVersion"));
    }

    @Test
    void ownerCanDisconnectAgentWithoutChangingLink() throws Exception {
        createPet();
        String token = linkToken();
        Long petId = pets.petIdOf(9101L);
        // 模拟旧 AI 连接未断开：租约被旧会话占着
        jdbc.update("update pet_agent_key set lease_owner=?, lease_until=? where pet_id=?",
                "stale-session", java.sql.Timestamp.valueOf(LocalDateTime.now().plusMinutes(5)), petId);

        MvcResult sse = mockMvc.perform(get("/mcp/pet-battle/sse").param("token", token)).andReturn();
        String body = sse.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int idx = body.indexOf("sessionId=");
        assertTrue(idx >= 0, body);
        String sid = body.substring(idx + "sessionId=".length()).split("&")[0].split("\\s")[0].trim();
        // 旧会话租约不再挡住新会话：同凭证直接接管。
        JsonNode takeover = rpc(sid, token, "tools/list", "{}");
        assertEquals(0, takeover.path("error").size(), "同凭证新会话应直接接管：" + takeover);

        JsonNode before = call("/api/pet/agent/connection", "GET", null, userToken);
        assertTrue(before.path("occupied").asBoolean(), "主人应能看到智能体活跃标记");
        String linkBefore = before.path("link").asText();

        JsonNode after = call("/api/pet/agent/connection/free", "POST", "{}", userToken);
        assertFalse(after.path("occupied").asBoolean(), "断开后不应再显示活跃标记");
        assertEquals(linkBefore, after.path("link").asText(), "断开连接不换链接");

        // 断开会关闭旧会话，智能体应建新 SSE 连接自动重连。
        MvcResult sse2 = mockMvc.perform(get("/mcp/pet-battle/sse").param("token", token)).andReturn();
        String body2 = sse2.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int idx2 = body2.indexOf("sessionId=");
        assertTrue(idx2 >= 0, body2);
        String newSid = body2.substring(idx2 + "sessionId=".length()).split("&")[0].split("\\s")[0].trim();
        JsonNode ok = rpc(newSid, token, "tools/list", "{}");
        assertEquals(0, ok.path("error").size(), "断开后新连接可立即重连：" + ok);
    }

    private JsonNode callData(String sid, String token, String name, String arguments) throws Exception {
        JsonNode out = rpc(sid, token, "tools/call", "{\"name\":\"" + name
                + "\",\"arguments\":" + arguments + "}");
        assertEquals(0, out.path("error").size(), out.toString());
        String text = out.path("result").path("content").get(0).path("text").asText();
        return json.readTree(text);
    }

    private JsonNode rpc(String sid, String token, String method, String params) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method
                + "\",\"params\":" + params + "}";
        MvcResult r = mockMvc.perform(post("/mcp/pet-battle/messages")
                        .param("sessionId", sid)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
