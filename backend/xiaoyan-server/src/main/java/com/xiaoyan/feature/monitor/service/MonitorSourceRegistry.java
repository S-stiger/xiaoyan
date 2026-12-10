package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 统一管理两类信号源：自研手机（APP）+ 配置的摄像头（CAMERA）。 */
@Service
public class MonitorSourceRegistry {

    private final MonitorProperties properties;
    private final MonitorStreamHub hub;

    public MonitorSourceRegistry(MonitorProperties properties, MonitorStreamHub hub) {
        this.properties = properties;
        this.hub = hub;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : hub.phoneDeviceIds()) {
            Map<String, Object> phone = new LinkedHashMap<>();
            phone.put("id", id);
            phone.put("name", "监控手机 " + shortName(id));
            phone.put("kind", "APP");
            phone.put("online", hub.isOnline(id));
            phone.put("talkback", true);
            phone.put("lastFrameAt", hub.lastFrameAt(id));
            phone.put("fps", hub.fps(id));
            out.add(phone);
        }

        for (MonitorProperties.Source source : properties.getSources()) {
            if (source == null || source.getId() == null || source.getId().trim().isEmpty()) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", source.getId());
            item.put("name", source.getName() == null ? source.getId() : source.getName());
            item.put("kind", "CAMERA");
            item.put("online", null);
            item.put("talkback", false);
            item.put("lastFrameAt", null);
            item.put("fps", 0);
            item.put("hlsUrl", "/monitor/hls/" + source.getId() + "/index.m3u8");
            out.add(item);
        }
        return out;
    }

    public boolean isCamera(String sourceId) {
        if (sourceId == null) return false;
        for (MonitorProperties.Source source : properties.getSources()) {
            if (sourceId.equals(source.getId())) return true;
        }
        return false;
    }

    private static String shortName(String deviceId) {
        String suffix = deviceId.startsWith("phone-") ? deviceId.substring(6) : deviceId;
        return suffix.length() <= 6 ? suffix : suffix.substring(0, 6);
    }
}
