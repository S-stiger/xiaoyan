package com.xiaoyan.feature.appversion;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.InputStream;

/**
 * 读取 APK 版本清单 static/apk/manifest.json。
 * 与静态资源查找顺序保持一致，覆盖 IDE 源码启动与瘦 jar/zip 部署两种场景。
 * 清单由发布脚本生成，与 APK 同批产出；读不到时不让接口 500，返回 null 由 Controller 处理。
 */
@Service
public class AppVersionService {

    private static final Logger log = LoggerFactory.getLogger(AppVersionService.class);

    private static final String[] LOCATIONS = {
            "classpath:static/apk/manifest.json",
            "file:./static/apk/manifest.json",
            "file:./src/main/resources/static/apk/manifest.json",
            "file:./backend/xiaoyan-server/src/main/resources/static/apk/manifest.json"
    };

    private final ObjectMapper json;

    public AppVersionService(ObjectMapper json) {
        this.json = json;
    }

    /** 读不到或解析失败时返回 null，不抛异常，避免影响其它接口 */
    public AppVersion read() {
        for (String location : LOCATIONS) {
            try {
                Resource resource = resolve(location);
                if (resource == null || !resource.exists()) continue;
                try (InputStream in = resource.getInputStream()) {
                    return json.readValue(in, AppVersion.class);
                }
            } catch (Exception e) {
                log.warn("读取版本清单失败：{} {}", location, e.getMessage());
            }
        }
        return null;
    }

    private Resource resolve(String location) {
        if (location.startsWith("classpath:")) {
            return new ClassPathResource(location.substring("classpath:".length()));
        }
        if (location.startsWith("file:")) {
            return new FileSystemResource(location.substring("file:".length()));
        }
        return null;
    }
}
