package com.xiaoyan.feature.monitor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.auth.TokenService;
import com.xiaoyan.feature.auth.TokenStore;
import com.xiaoyan.feature.monitor.service.MonitorMediaAuthService;
import com.xiaoyan.feature.monitor.service.MonitorStreamHub;
import com.xiaoyan.feature.monitor.service.MonitorTicketStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MonitorTest {

    private static final byte[] JPEG = new byte[]{1, 2, 3, 4, 5};
    private static final byte[] PCM = new byte[]{7, 0, 8, 0, 9, 0};

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper json;
    @Autowired TokenService tokenService;
    @Autowired TokenStore tokenStore;
    @Autowired JdbcTemplate jdbc;
    @Autowired MonitorStreamHub hub;
    @Autowired MonitorTicketStore tickets;
    @Autowired MonitorMediaAuthService mediaAuth;

    private String allowedToken;
    private String deniedToken;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from user where id in (9301,9302)");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9301,'monitor@test.local',1,'USER','M1')");
        jdbc.update("insert into user(id,email,enabled,role,name) values(9302,'outsider@test.local',1,'USER','M2')");
        allowedToken = "Bearer " + tokenService.create(9301L);
        tokenStore.issue(9301L, allowedToken.substring(7));
        deniedToken = "Bearer " + tokenService.create(9302L);
        tokenStore.issue(9302L, deniedToken.substring(7));
        hub.reset();
    }

    // ------------------------------------------------------------------
    // 白名单
    // ------------------------------------------------------------------

    @Test
    void accessIsExactWhitelistNotSubstring() throws Exception {
        JsonNode ok = call("/api/monitor/access", "GET", null, allowedToken);
        assertTrue(ok.path("data").path("allowed").asBoolean());

        JsonNode no = call("/api/monitor/access", "GET", null, deniedToken);
        assertFalse(no.path("data").path("allowed").asBoolean());
    }

    @Test
    void nonWhitelistedCannotReadDevicesOrTicket() throws Exception {
        assertEquals(403, call("/api/monitor/devices", "GET", null, deniedToken).path("code").asInt());
        assertEquals(403, call("/api/monitor/ticket", "POST", "{}", deniedToken).path("code").asInt());
        assertEquals(403, call("/api/monitor/audio/speak", "POST", "{}", deniedToken).path("code").asInt());
        assertEquals(403, call("/api/monitor/media-ticket", "POST", "{}", deniedToken).path("code").asInt());
        assertEquals(403, call("/api/monitor/baby/status", "GET", null, deniedToken).path("code").asInt());
        assertEquals(403, call("/api/monitor/baby/switch", "POST", "{}", deniedToken).path("code").asInt());
    }

    @Test
    void babySwitchRequiresRealDeviceAndHandlesModelNotReady() throws Exception {
        // 不存在的设备：拒绝
        assertEquals(400, call("/api/monitor/baby/switch", "POST",
                "{\"deviceId\":\"phone-nope\",\"enabled\":true}", allowedToken).path("code").asInt());

        // 真实连入的设备：模型未就绪时开启返回 503，关闭永远可用
        multipartUpload("phone-baby-1", JPEG);
        JsonNode on = call("/api/monitor/baby/switch", "POST",
                "{\"deviceId\":\"phone-baby-1\",\"enabled\":true}", allowedToken);
        // 测试环境无 baby.onnx，模型未就绪 → 503；若部署了模型则为 0
        assertTrue(on.path("code").asInt() == 503 || on.path("code").asInt() == 0);
        JsonNode off = call("/api/monitor/baby/switch", "POST",
                "{\"deviceId\":\"phone-baby-1\",\"enabled\":false}", allowedToken);
        assertEquals(0, off.path("code").asInt());

        // status：available 与 enabled 均为布尔
        JsonNode status = call("/api/monitor/baby/status?deviceId=phone-baby-1", "GET", null, allowedToken);
        assertEquals(0, status.path("code").asInt());
        assertTrue(status.path("data").has("available"));
        assertTrue(status.path("data").has("enabled"));
    }

    @Test
    void devicesIncludeConnectedPhoneAndConfiguredCamera() throws Exception {
        JsonNode published = multipartUpload("phone-test-1", JPEG);
        assertEquals("phone-test-1", published.path("data").path("deviceId").asText());

        JsonNode data = call("/api/monitor/devices", "GET", null, allowedToken).path("data");
        assertEquals(2, data.size());
        assertEquals("APP", data.get(0).path("kind").asText());
        assertEquals("phone-test-1", data.get(0).path("id").asText());
        assertTrue(data.get(0).path("talkback").asBoolean());
        assertEquals("CAMERA", data.get(1).path("kind").asText());
        assertFalse(data.get(1).path("talkback").asBoolean());
        assertEquals("/monitor/hls/cam1/index.m3u8", data.get(1).path("hlsUrl").asText());
    }

    // ------------------------------------------------------------------
    // 设备推流
    // ------------------------------------------------------------------

    @Test
    void publishRegistersDeviceAutomaticallyAndLimitsSize() throws Exception {
        JsonNode ok = multipartUpload(null, JPEG);
        assertEquals(0, ok.path("code").asInt());
        String generatedId = ok.path("data").path("deviceId").asText();
        assertTrue(generatedId.startsWith("phone-"), "未报设备编号时服务端应自动分配");
        assertTrue(ok.path("data").path("seq").asLong() > 0);

        byte[] huge = new byte[300000];
        Arrays.fill(huge, (byte) 9);
        assertEquals(413, multipartUpload(generatedId, huge).path("code").asInt());
    }

    @Test
    void frameRateIsCappedOnServer() throws Exception {
        multipartUpload("phone-rate", JPEG);
        JsonNode second = multipartUpload("phone-rate", JPEG);
        assertEquals(-1, second.path("data").path("seq").asLong(), "超频帧应被丢弃而不报错");
    }

    // ------------------------------------------------------------------
    // 票据与 SSE
    // ------------------------------------------------------------------

    @Test
    void ticketsAreOneTimeAndDeviceBound() {
        String ticket = tickets.issue("monitor@test.local", "phone-1");
        assertEquals("monitor@test.local", tickets.consumeAndGetEmail(ticket, "phone-1"));
        assertNull(tickets.consumeAndGetEmail(ticket, "phone-1"), "票据一次性");

        String another = tickets.issue("monitor@test.local", "phone-1");
        assertNull(tickets.consumeAndGetEmail(another, "other-device"), "绑定设备不匹配");
        assertNull(tickets.consumeAndGetEmail("not-exist", "phone-1"));
    }

    @Test
    void sseHandshakeFailureIsJsonNotEmpty500() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/monitor/stream/phone-1").param("ticket", "bad"))
                .andReturn();
        MockHttpServletResponse response = result.getResponse();
        assertEquals(403, response.getStatus());
        JsonNode body = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals(40301, body.path("code").asInt());
    }

    // ------------------------------------------------------------------
    // 对讲
    // ------------------------------------------------------------------

    @Test
    void audioUplinkSpeakAndPollRoundTrip() throws Exception {
        String deviceId = "phone-audio";
        JsonNode uploaded = uploadAudio(deviceId, PCM);
        assertEquals(0, uploaded.path("code").asInt());
        assertEquals(deviceId, uploaded.path("data").path("deviceId").asText());

        String speakBody = "{\"deviceId\":\"" + deviceId + "\",\"pcm\":\""
                + Base64.getEncoder().encodeToString(PCM) + "\"}";
        JsonNode speak = call("/api/monitor/audio/speak", "POST", speakBody, allowedToken);
        assertEquals(0, speak.path("code").asInt());
        long seq = speak.path("data").path("seq").asLong();

        MvcResult poll = mockMvc.perform(get("/api/monitor/audio/poll")
                        .param("deviceId", deviceId)
                        .param("sinceSeq", String.valueOf(seq - 1)))
                .andReturn();
        JsonNode chunks = json.readTree(poll.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("chunks");
        assertTrue(chunks.size() >= 1);
        assertArrayEquals(PCM, Base64.getDecoder().decode(chunks.get(chunks.size() - 1).path("pcm").asText()));

        JsonNode missing = json.readTree(mockMvc.perform(get("/api/monitor/audio/poll"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(400, missing.path("code").asInt());
    }

    @Test
    void hubKeepsLatestFrameAndBoundedAudio() {
        long seq = hub.publish("test-hub", JPEG);
        MonitorStreamHub.Event latest = hub.latestFrameEvent("test-hub");
        assertNotNull(latest);
        assertEquals("frame", latest.name);
        assertTrue(latest.data.contains("\"seq\":" + seq));
        assertTrue(latest.data.contains("jpeg"));

        for (int i = 0; i < 40; i++) hub.speak("test-hub", PCM);
        Map<String, Object> polled = hub.pollAudio("test-hub", 0);
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> chunks = (java.util.List<Map<String, Object>>) polled.get("chunks");
        assertTrue(chunks.size() <= 10, "单次最多返回 10 块");
        assertTrue((Long) polled.get("nextSeq") > 0);
    }

    // ------------------------------------------------------------------
    // 媒体 token
    // ------------------------------------------------------------------

    @Test
    void mediaTokenIsHmacSignedAndGatewayProtected() throws Exception {
        String token = mediaAuth.issue("monitor@test.local", "cam1");
        assertTrue(mediaAuth.verify(token, "cam1", "monitor@test.local"));
        assertFalse(mediaAuth.verify(token, "cam2", "monitor@test.local"));
        assertFalse(mediaAuth.verify(token + "x", "cam1", "monitor@test.local"));
        assertFalse(mediaAuth.verify(token, "cam1", "outsider@test.local"));

        assertEquals(200, mockMvc.perform(get("/api/monitor/media-auth")
                        .header("X-Monitor-Auth-Secret", "test-media-secret")
                        .param("token", token).param("sourceId", "cam1")
                        .param("email", "monitor@test.local"))
                .andReturn().getResponse().getStatus());
        assertEquals(401, mockMvc.perform(get("/api/monitor/media-auth")
                        .header("X-Monitor-Auth-Secret", "wrong")
                        .param("token", token).param("sourceId", "cam1")
                        .param("email", "monitor@test.local"))
                .andReturn().getResponse().getStatus());
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private JsonNode call(String path, String method, String body, String token) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder =
                request(org.springframework.http.HttpMethod.valueOf(method), path)
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body == null ? "" : body);
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode multipartUpload(String deviceId, byte[] bytes) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder =
                post("/api/monitor/publish").contentType(MediaType.APPLICATION_OCTET_STREAM).content(bytes);
        if (deviceId != null) builder.header("X-Device-Id", deviceId);
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode uploadAudio(String deviceId, byte[] bytes) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder =
                post("/api/monitor/audio/upload")
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(bytes);
        if (deviceId != null) builder.header("X-Device-Id", deviceId);
        MockHttpServletResponse response = mockMvc.perform(builder).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }
}
