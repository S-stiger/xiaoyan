package com.xiaoyan.feature.appversion;

import com.xiaoyan.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * APK 内部版本更新：设备端启动时不带登录态，此接口免登录（见 WebConfig）。
 * 版本信息来自 static/apk/manifest.json，由发布脚本与 APK 同批生成。
 */
@RestController
@RequestMapping("/api/app")
public class AppVersionController {

    private final AppVersionService service;

    public AppVersionController(AppVersionService service) {
        this.service = service;
    }

    @GetMapping("/version")
    public ApiResponse<AppVersion> version() {
        AppVersion info = service.read();
        if (info == null) {
            return ApiResponse.fail(404, "暂无版本信息");
        }
        return ApiResponse.ok(info);
    }
}
