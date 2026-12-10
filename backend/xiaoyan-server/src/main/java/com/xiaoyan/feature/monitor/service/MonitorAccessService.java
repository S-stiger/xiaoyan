package com.xiaoyan.feature.monitor.service;

import com.xiaoyan.feature.auth.AuthContext;
import com.xiaoyan.feature.auth.user.entity.SysUser;
import com.xiaoyan.feature.auth.user.mapper.UserMapper;
import com.xiaoyan.feature.monitor.config.MonitorProperties;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.Set;

/** 观看白名单：邮箱精确匹配、忽略大小写；不使用 contains 子串判断。 */
@Service
public class MonitorAccessService {

    private final MonitorProperties properties;
    private final UserMapper users;

    public MonitorAccessService(MonitorProperties properties, UserMapper users) {
        this.properties = properties;
        this.users = users;
    }

    /** 当前登录用户是否在白名单。 */
    public boolean currentAllowed() {
        Long userId = AuthContext.currentUserId();
        if (userId == null) return false;
        SysUser user = users.selectById(userId);
        return user != null && isAllowed(user.getEmail());
    }

    /** 邮箱白名单判断，忽略大小写与首尾空白。 */
    public boolean isAllowed(String email) {
        if (email == null || email.trim().isEmpty()) return false;
        String normalized = email.trim().toLowerCase();
        String raw = properties.getEmails();
        if (raw == null || raw.trim().isEmpty()) return false;
        for (String part : raw.split(",")) {
            String candidate = part.trim().toLowerCase();
            if (!candidate.isEmpty() && candidate.equals(normalized)) return true;
        }
        return false;
    }

    /** 当前登录用户邮箱（未登录返回 null），票据绑定用。 */
    public String currentEmail() {
        Long userId = AuthContext.currentUserId();
        if (userId == null) return null;
        SysUser user = users.selectById(userId);
        return user == null ? null : user.getEmail();
    }

    /** 供测试/config 自检用：返回白名单集合（小写）。 */
    public Set<String> whitelist() {
        Set<String> set = new LinkedHashSet<>();
        String raw = properties.getEmails();
        if (raw == null) return set;
        for (String part : raw.split(",")) {
            String v = part.trim().toLowerCase();
            if (!v.isEmpty()) set.add(v);
        }
        return set;
    }
}
