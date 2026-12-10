package com.xiaoyan.feature.monitor.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 监控心跳：每 15 秒检查设备离线并给 SSE 观众发保活包。 */
@Component
public class MonitorHeartbeat {

    private final MonitorStreamHub hub;

    public MonitorHeartbeat(MonitorStreamHub hub) {
        this.hub = hub;
    }

    @Scheduled(fixedDelay = 15000)
    public void tick() {
        hub.checkOffline();
        hub.ping();
    }
}
