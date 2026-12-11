package com.xiaoyan.infra.config;

import com.xiaoyan.feature.auth.AuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 本地开发阶段允许 H5 前端跨域访问；除登录与健康检查外均需登录。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    public WebConfig(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/health", "/api/auth/code", "/api/auth/login", "/api/auth/check-email",
                        // 监控：设备侧连接即登记、SSE 用一次性票据、网关回调用共享密钥，各自鉴权
                        "/api/monitor/publish", "/api/monitor/audio/upload", "/api/monitor/audio/poll",
                        "/api/monitor/stream/**", "/api/monitor/media-auth",
                        // APK 版本检查：设备端无登录态，读公开的版本清单
                        "/api/app/version");
    }

    /**
     * 前端产物带构建时间戳/内容 hash，可长缓存；但入口 HTML 必须每次校验，
     * 否则浏览器会一直用旧 HTML 引用已下线的旧文件名，导致发布后仍是旧页面。
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/index.html")
                .addResourceLocations("classpath:/static/", "file:./static/",
                        "file:./src/main/resources/static/",
                        "file:./backend/xiaoyan-server/src/main/resources/static/")
                .setCacheControl(CacheControl.noStore());
    }
}
