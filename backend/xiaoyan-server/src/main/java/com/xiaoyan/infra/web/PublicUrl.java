package com.xiaoyan.infra.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;

/**
 * AI 托管链接的公网根地址解析。宠物与老虎机共用，避免两份副本漂移。
 *
 * 优先级：XIAOYAN_PUBLIC_BASE_URL > X-Forwarded-* > 容器 request。
 * 只要看到 X-Forwarded-Proto 就说明在反代后，容器端口（常见 8080）不可信；
 * nginx 只传 scheme 时按 scheme 用默认端口（https→443 / http→80）。
 */
public final class PublicUrl {

    private static final Logger log = LoggerFactory.getLogger(PublicUrl.class);

    private PublicUrl() {
    }

    public static String base(HttpServletRequest request) {
        String explicit = System.getenv("XIAOYAN_PUBLIC_BASE_URL");
        if (explicit != null && !explicit.trim().isEmpty()) {
            String value = trimSlash(explicit.trim());
            log.info("[MCP地址] 用环境变量 XIAOYAN_PUBLIC_BASE_URL={}", value);
            return value;
        }

        String protoHeader = firstValue(request.getHeader("X-Forwarded-Proto"));
        boolean behindProxy = protoHeader != null && !protoHeader.isEmpty();
        String scheme = behindProxy ? protoHeader : request.getScheme();
        if (scheme == null || scheme.isEmpty()) scheme = "https";

        String host = firstValue(request.getHeader("X-Forwarded-Host"));
        if (host == null || host.isEmpty()) host = request.getServerName();

        String value;
        if (behindProxy) {
            String portHeader = firstValue(request.getHeader("X-Forwarded-Port"));
            String port = (portHeader == null || portHeader.isEmpty())
                    ? ("https".equalsIgnoreCase(scheme) ? "443" : "80") : portHeader;
            boolean defaultPort = ("https".equalsIgnoreCase(scheme) && "443".equals(port))
                    || ("http".equalsIgnoreCase(scheme) && "80".equals(port));
            value = scheme + "://" + host + (defaultPort ? "" : ":" + port);
        } else {
            int port = request.getServerPort();
            boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                    || ("https".equalsIgnoreCase(scheme) && port == 443);
            value = scheme + "://" + host + (defaultPort ? "" : ":" + port);
        }
        log.info("[MCP地址] scheme={}(转发头={}), host={}, 容器port={}, => {}",
                scheme, behindProxy, host, request.getServerPort(), value);
        return value;
    }

    /** 多级代理的转发头用逗号分隔，取最外层第一个。 */
    private static String firstValue(String header) {
        if (header == null) return null;
        String value = header.contains(",") ? header.substring(0, header.indexOf(',')) : header;
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    private static String trimSlash(String value) {
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    /** JDK8 兼容的 URL 编码（Charset 重载是 Java 10+）。 */
    public static String urlEncode(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return value;
        }
    }
}
