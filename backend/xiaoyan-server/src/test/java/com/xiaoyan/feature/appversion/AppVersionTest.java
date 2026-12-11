package com.xiaoyan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.appversion.AppVersion;
import com.xiaoyan.feature.appversion.AppVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** APK 版本清单读取 + 免登录接口 */
@SpringBootTest
@AutoConfigureMockMvc
class AppVersionTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private AppVersionService service;

    @Test
    void readManifestFromResources() {
        AppVersion v = service.read();
        assertNotNull(v, "应能从 src/main/resources/static/apk/manifest.json 读到清单");
        // 版本号由 application.yml 控制、每次发版都会变，这里只校验结构合法，不写死具体值。
        // （test 阶段在 prepare-package 之前，此时清单还是上一次构建的产物，断言固定版本必然脆弱。）
        assertTrue(v.getVersionCode() > 0, "versionCode 应为正整数");
        assertNotNull(v.getVersionName(), "versionName 不应为空");
        assertTrue(v.getVersionName().length() > 0, "versionName 不应为空");
        assertTrue(v.getApkUrl().startsWith("/apk/"), "apkUrl 应指向 /apk/ 下的安装包");
    }

    @Test
    void versionEndpointIsPublic() throws Exception {
        // 不带 Authorization 也能拿到版本信息（设备端无登录态）
        MvcResult result = mockMvc.perform(get("/api/app/version")).andReturn();
        assertEquals(200, result.getResponse().getStatus());
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        assertEquals(0, body.path("code").asInt());
        JsonNode data = body.path("data");
        assertTrue(data.path("versionCode").asInt() > 0, "接口应返回有效的 versionCode");
        assertTrue(data.path("versionName").asText().length() > 0, "接口应返回 versionName");
        // 接口返回应与 service 读到的是同一份清单，但不绑定具体版本号
        AppVersion v = service.read();
        assertEquals(v.getVersionCode(), data.path("versionCode").asInt());
        assertEquals(v.getVersionName(), data.path("versionName").asText());
    }
}
