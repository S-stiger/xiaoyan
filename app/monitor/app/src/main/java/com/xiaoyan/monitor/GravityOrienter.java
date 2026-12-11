package com.xiaoyan.monitor;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * 自动画面方向。
 *
 * <p>App 界面锁竖屏，屏幕方向恒为 0，无法反映手机被"物理安装"成什么姿态
 * （正放/倒放/左横/右横）。所以改用重力传感器感知物理上方，再结合摄像头
 * 自身的传感器方向 CameraInfo.orientation，算出把 NV21 原始帧转成"物理世界
 * 正立竖屏"所需的逆时针角度，交给 Nv21Rotator。</p>
 *
 * <p>链路：原始帧 --顺时针(cameraOrientation)--> 设备自然竖屏正立
 * --顺时针(deviceRotation)--> 物理世界正立。Nv21Rotator 用逆时针，故取负模 360。</p>
 *
 * <p>手机怎么摆都自动转正，用户无需手动设置。</p>
 */
public final class GravityOrienter implements SensorEventListener {

    /** 水平重力分量低于该值视为平放（重力几乎全在 z 轴），保持上次角度避免乱跳 */
    private static final float FLAT_THRESHOLD = 3.0f;
    /** 低通滤波系数：越小越平滑，抑制传感器噪声与轻微晃动 */
    private static final float SMOOTH = 0.25f;

    private final SensorManager sensorManager;
    private volatile float smoothX;
    private volatile float smoothY;
    private volatile boolean hasSample = false;
    /** 设备物理旋转角：顺时针把设备顶部转到物理上方的角度，0/90/180/270 */
    private volatile int deviceRotation = 0;

    public GravityOrienter(Context context) {
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
    }

    public void start() {
        if (sensorManager == null) return;
        Sensor g = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (g != null) {
            sensorManager.registerListener(this, g, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    public void stop() {
        if (sensorManager != null) sensorManager.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null
                || event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float ax = event.values[0];
        float ay = event.values[1];
        if (!hasSample) {
            smoothX = ax;
            smoothY = ay;
            hasSample = true;
        } else {
            smoothX += (ax - smoothX) * SMOOTH;
            smoothY += (ay - smoothY) * SMOOTH;
        }
        int r = deviceRotationFor(smoothX, smoothY, deviceRotation);
        if (r >= 0) deviceRotation = r;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // 无需处理
    }

    public int deviceRotation() {
        return deviceRotation;
    }

    /** 综合摄像头方向，算出给 Nv21Rotator.rotate 用的逆时针角度 */
    public int rotationFor(int cameraOrientation) {
        return frameRotation(cameraOrientation, deviceRotation);
    }

    /**
     * 从平滑后的水平重力 (ax, ay) 求设备物理旋转角（顺时针 0/90/180/270）。
     * 加速度计静止时读数指向物理上方；atan2(ax, ay) 即设备顶部(+y)转到该方向的
     * 顺时针角。水平分量过小（平放）返回 -1，表示保持上次角度。
     */
    public static int deviceRotationFor(float ax, float ay, int current) {
        if (Math.sqrt(ax * ax + ay * ay) < FLAT_THRESHOLD) return -1;
        double deg = Math.toDegrees(Math.atan2(ax, ay)); // (-180, 180]
        if (deg < 0) deg += 360;
        return (int) Math.round(deg / 90.0) * 90 % 360;
    }

    /**
     * 最终帧旋转角（逆时针）：原始帧顺时针转 (cameraOrientation + deviceRotation)
     * 后即物理正立；Nv21Rotator 用逆时针，取负模 360。
     */
    public static int frameRotation(int cameraOrientation, int deviceRotation) {
        int cw = ((cameraOrientation % 360) + (deviceRotation % 360)) % 360;
        return (360 - cw) % 360;
    }
}
