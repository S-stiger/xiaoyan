package com.xiaoyan.monitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.Locale;
import java.util.UUID;

/**
 * 配置读写：服务器地址、内部设备编号、摄像头朝向、帧率。
 * 设备编号自动生成，不需要用户填写；全部存放于应用私有的 SharedPreferences 中。
 */
public final class Prefs {
    private static final String NAME = "monitor_config";

    private static final String KEY_BASE_URL = "base_url";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_FRONT_CAMERA = "front_camera";
    private static final String KEY_FPS = "fps";

    /** 默认服务器地址，用户可在界面修改 */
    public static final String DEFAULT_BASE_URL = "https://xiaoyan.online";
    public static final int DEFAULT_FPS = 12;

    private final SharedPreferences sp;

    public Prefs(Context context) {
        sp = context.getApplicationContext()
                .getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** 读取服务器地址，保证没有结尾斜杠 */
    public String getBaseUrl() {
        return normalizeUrl(sp.getString(KEY_BASE_URL, DEFAULT_BASE_URL));
    }

    public void setBaseUrl(String value) {
        sp.edit().putString(KEY_BASE_URL, normalizeUrl(value)).apply();
    }

    /**
     * 内部设备编号：首次启动自动生成并持久化，网页设备列表里显示的就是这个编号。
     * 不需要用户填写，也不需要密钥。
     */
    public synchronized String getDeviceId() {
        String v = sp.getString(KEY_DEVICE_ID, "");
        if (v != null) v = v.trim();
        if (TextUtils.isEmpty(v)) {
            String suffix = UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 8).toUpperCase(Locale.ROOT);
            v = "phone-" + suffix;
            sp.edit().putString(KEY_DEVICE_ID, v).apply();
        }
        return v;
    }

    public boolean isFrontCamera() {
        return sp.getBoolean(KEY_FRONT_CAMERA, false);
    }

    public void setFrontCamera(boolean front) {
        sp.edit().putBoolean(KEY_FRONT_CAMERA, front).apply();
    }

    /** 目标帧率，限制在 1~30，默认 12 */
    public int getFps() {
        int fps = sp.getInt(KEY_FPS, DEFAULT_FPS);
        if (fps < 1 || fps > 30) fps = DEFAULT_FPS;
        return fps;
    }

    public void setFps(int fps) {
        if (fps < 1) fps = 1;
        if (fps > 30) fps = 30;
        sp.edit().putInt(KEY_FPS, fps).apply();
    }

    /** 去掉首尾空白与末尾所有斜杠；为空时回退到默认值 */
    private static String normalizeUrl(String raw) {
        if (TextUtils.isEmpty(raw)) return DEFAULT_BASE_URL;
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return TextUtils.isEmpty(s) ? DEFAULT_BASE_URL : s;
    }
}
