package com.xiaoyan.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 常驻前台服务：唯一持有摄像头（离屏预览），负责画面采集上传、语音上行与对讲下行。
 * START_STICKY 保证被系统回收后自动重启。
 */
public final class MonitorService extends Service {

    public static final String ACTION_SWITCH_CAMERA = "com.xiaoyan.monitor.SWITCH_CAMERA";

    /** 供 MainActivity 定时轮询显示的状态 */
    public static volatile boolean sRunning = false;
    public static volatile long sLastFrameTimeMs = 0L;
    public static volatile long sLastAudioTimeMs = 0L;
    public static volatile String sLastError = "无";
    /** 最新一帧 JPEG，供 MainActivity 做本地预览 */
    public static volatile byte[] sLatestJpeg = null;

    private static final String CHANNEL_ID = "xiaoyan_monitor";
    private static final int NOTIFICATION_ID = 1001;

    private Prefs prefs;
    private FrameUploader uploader;
    private AudioCapture audioCapture;
    private TalkbackReceiver talkback;
    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private final FrameEncoder encoder = new FrameEncoder();

    private Camera camera;
    private SurfaceTexture dummyTexture;
    private byte[] callbackBuffer;
    private byte[] copyBuffer;
    private int previewWidth;
    private int previewHeight;
    private volatile boolean cameraRunning = false;
    private volatile long lastFrameNanos = 0L;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    private final FrameUploader.StatusCallback statusCallback = new FrameUploader.StatusCallback() {
        @Override
        public void onResult(boolean success, String detail) {
            if (success) {
                if (detail.startsWith("画面")) sLastFrameTimeMs = System.currentTimeMillis();
                else if (detail.startsWith("语音")) sLastAudioTimeMs = System.currentTimeMillis();
            } else {
                sLastError = detail;
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_SWITCH_CAMERA.equals(intent.getAction())) {
            if (sRunning) switchCameraAsync();
            return START_STICKY;
        }
        if (sRunning) return START_STICKY;
        sRunning = true;
        sLastError = "无";

        try {
            showNotification();
        } catch (Throwable t) {
            sLastError = "通知启动失败：" + t.getMessage();
        }
        acquireWakeLock();

        uploader = new FrameUploader(prefs, statusCallback);
        audioCapture = new AudioCapture(prefs, statusCallback);
        talkback = new TalkbackReceiver(prefs, statusCallback);

        if (hasPermission(android.Manifest.permission.RECORD_AUDIO)) {
            audioCapture.start();
        } else {
            sLastError = "未授予录音权限，语音不可用";
        }
        talkback.start();
        if (hasPermission(android.Manifest.permission.CAMERA)) {
            openCameraAsync();
        } else {
            sLastError = "未授予摄像头权限，仅语音可用";
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        closeCamera();
        cameraExecutor.shutdownNow();
        if (uploader != null) uploader.shutdown();
        if (audioCapture != null) audioCapture.stop();
        if (talkback != null) talkback.stop();
        releaseWakeLock();
        sLatestJpeg = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------- 摄像头采集 ----------------

    private void openCameraAsync() {
        cameraExecutor.execute(new Runnable() {
            @Override
            public void run() {
                openCamera();
            }
        });
    }

    private void switchCameraAsync() {
        // 朝向由界面写入 Prefs，这里只负责在摄像头线程里关闭并重新打开
        cameraExecutor.execute(new Runnable() {
            @Override
            public void run() {
                closeCamera();
                openCamera();
            }
        });
    }

    private void openCamera() {
        if (cameraRunning) return;
        int facing = prefs.isFrontCamera()
                ? Camera.CameraInfo.CAMERA_FACING_FRONT
                : Camera.CameraInfo.CAMERA_FACING_BACK;
        Camera cam = null;
        try {
            cam = Camera.open(facing);
        } catch (Throwable t) {
            // 指定朝向打开失败时，尝试系统默认摄像头
            try { cam = Camera.open(); } catch (Throwable ignored) { }
        }
        if (cam == null) {
            sLastError = "摄像头打开失败，仅语音可用";
            return;
        }

        try {
            Camera.Parameters params = cam.getParameters();
            Camera.Size size = choosePreviewSize(params);
            previewWidth = size.width;
            previewHeight = size.height;
            params.setPreviewSize(previewWidth, previewHeight);
            params.setPreviewFormat(ImageFormat.NV21);
            cam.setParameters(params);

            // 离屏预览目标：没有它，多数机型不会产生预览帧回调
            if (dummyTexture == null) dummyTexture = new SurfaceTexture(0);
            dummyTexture.setDefaultBufferSize(previewWidth, previewHeight);
            cam.setPreviewTexture(dummyTexture);

            callbackBuffer = new byte[previewWidth * previewHeight * 3 / 2];
            cam.addCallbackBuffer(callbackBuffer);
            cam.setPreviewCallbackWithBuffer(new Camera.PreviewCallback() {
                @Override
                public void onPreviewFrame(byte[] data, Camera camera) {
                    onFrame(data);
                }
            });
            cam.startPreview();
            camera = cam;
            cameraRunning = true;
            sLastError = "无";
        } catch (Throwable t) {
            sLastError = "摄像头配置失败：" + t.getMessage();
            try { cam.release(); } catch (Throwable ignored) { }
        }
    }

    private void closeCamera() {
        cameraRunning = false;
        if (camera != null) {
            try { camera.setPreviewCallbackWithBuffer(null); } catch (Throwable ignored) { }
            try { camera.stopPreview(); } catch (Throwable ignored) { }
            try { camera.release(); } catch (Throwable ignored) { }
            camera = null;
        }
        if (dummyTexture != null) {
            try { dummyTexture.release(); } catch (Throwable ignored) { }
            dummyTexture = null;
        }
        callbackBuffer = null;
        copyBuffer = null;
    }

    /** 选面积最接近 640x480、且接近 4:3 的预览尺寸 */
    private Camera.Size choosePreviewSize(Camera.Parameters params) {
        List<Camera.Size> sizes = params.getSupportedPreviewSizes();
        if (sizes == null || sizes.isEmpty()) return params.getPreviewSize();
        Camera.Size best = null;
        long bestScore = Long.MAX_VALUE;
        for (Camera.Size s : sizes) {
            long score = Math.abs((long) s.width * s.height - 640L * 480L);
            double ratio = (double) s.width / s.height;
            if (ratio < 1.2 || ratio > 1.8) score += 1000000L;
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best != null ? best : params.getPreviewSize();
    }

    private void onFrame(byte[] data) {
        final Camera cam = camera;
        if (!cameraRunning || cam == null) {
            try { cam.addCallbackBuffer(data); } catch (Throwable ignored) { }
            return;
        }

        // 帧率节流：间隔 1000/fps 毫秒；超出的帧直接丢弃，绝不排队
        long interval = 1000000000L / prefs.getFps();
        long now = System.nanoTime();
        if (lastFrameNanos != 0L && now - lastFrameNanos < interval) {
            try { cam.addCallbackBuffer(data); } catch (Throwable ignored) { }
            return;
        }
        lastFrameNanos = now;

        // 先复制再归还缓冲，避免摄像头覆盖正在编码的数据
        if (copyBuffer == null || copyBuffer.length != data.length) {
            copyBuffer = new byte[data.length];
        }
        System.arraycopy(data, 0, copyBuffer, 0, data.length);
        try { cam.addCallbackBuffer(data); } catch (Throwable ignored) { }

        byte[] jpeg = encoder.encodeToJpeg(copyBuffer, previewWidth, previewHeight, 65);
        if (jpeg != null) {
            sLatestJpeg = jpeg;
            uploader.offer(jpeg);
        }
    }

    // ---------------- 通知与唤醒锁 ----------------

    private void showNotification() {
        Intent ni = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, ni, flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "小严摄像头", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("摄像头与语音采集常驻通知");
            if (nm != null) nm.createNotificationChannel(channel);
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        Notification n = builder
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("小严摄像头推送中")
                .setContentText("正在采集画面与语音，点按查看")
                .setContentIntent(pi)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
        startForeground(NOTIFICATION_ID, n);
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            try {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xiaoyan:monitor");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            } catch (Throwable t) {
                wakeLock = null;
            }
        }
        // 息屏后 CPU 与 Wi-Fi 都不休眠，避免画面上传被系统断网中断。
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) {
            try {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "xiaoyan:monitor:wifi");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            } catch (Throwable t) {
                wifiLock = null;
            }
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null) {
            try { wakeLock.release(); } catch (Throwable ignored) { }
            wakeLock = null;
        }
        if (wifiLock != null) {
            try { wifiLock.release(); } catch (Throwable ignored) { }
            wifiLock = null;
        }
    }

    private boolean hasPermission(String permission) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(permission)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
}
