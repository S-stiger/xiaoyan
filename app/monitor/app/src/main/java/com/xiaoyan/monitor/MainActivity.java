package com.xiaoyan.monitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 配置界面：服务器地址、摄像头朝向、帧率、开始/停止、状态显示与本地预览。
 * 布局用代码构建，避免额外的资源文件与依赖。
 */
public final class MainActivity extends Activity {

    private static final int REQ_PERMISSIONS = 1001;
    private static final int REQ_INSTALL = 1002;

    private Prefs prefs;
    private EditText etBaseUrl, etFps;
    private Switch swFront;
    private Button btnStart, btnStop, btnCheckUpdate;
    private TextView tvStatus, tvVersion;
    private SurfaceView preview;
    private AppUpdater updater;
    private AlertDialog updateDialog;
    private ProgressDialog progressDialog;
    private AppUpdater.UpdateInfo pendingUpdate;
    private boolean versionCheckedOnStart = false;

    private final Handler handler = new Handler();
    private boolean pendingStart = false;
    private boolean lastRunning = false;

    private final Runnable statusRunnable = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable previewRunnable = new Runnable() {
        @Override
        public void run() {
            drawPreview();
            handler.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        updater = new AppUpdater(this);
        buildUi();
        loadConfig();
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(statusRunnable);
        handler.post(statusRunnable);
        updatePreviewLoop();
        // 启动时只自动检查一次，失败静默；避免每次回到界面都请求
        if (!versionCheckedOnStart) {
            versionCheckedOnStart = true;
            checkVersion(false);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(statusRunnable);
        handler.removeCallbacks(previewRunnable);
        super.onPause();
    }

    private void buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F5F5);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("小严摄像头 · 设备端");
        title.setTextSize(20f);
        title.setTextColor(0xFF333333);
        title.setPadding(0, 0, 0, dp(4));
        root.addView(title);

        // 版本行：左侧显示当前版本，右侧「检查更新」按钮
        LinearLayout versionRow = new LinearLayout(this);
        versionRow.setOrientation(LinearLayout.HORIZONTAL);
        versionRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        versionRow.setPadding(0, 0, 0, dp(10));
        tvVersion = new TextView(this);
        tvVersion.setTextSize(13f);
        tvVersion.setTextColor(0xFF888888);
        tvVersion.setText("版本 " + BuildConfig.VERSION_NAME);
        LinearLayout.LayoutParams vv = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvVersion.setLayoutParams(vv);
        btnCheckUpdate = new Button(this);
        btnCheckUpdate.setText("检查更新");
        btnCheckUpdate.setTextSize(13f);
        btnCheckUpdate.setPadding(dp(10), dp(4), dp(10), dp(4));
        versionRow.addView(tvVersion);
        versionRow.addView(btnCheckUpdate);
        root.addView(versionRow);

        // 本地预览显示的是服务采集并在上传的同一帧。
        // 用固定 4:3 比例的控件，宽度撑满、高度按比例，避免写死 220dp 导致画面被压扁。
        preview = new AspectSurfaceView(this);
        LinearLayout.LayoutParams pv = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pv.bottomMargin = dp(12);
        preview.setLayoutParams(pv);
        root.addView(preview);

        root.addView(makeLabel("服务器地址"));
        etBaseUrl = new EditText(this);
        etBaseUrl.setHint("例如 https://xiaoyan.online");
        etBaseUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        etBaseUrl.setSingleLine(true);
        root.addView(etBaseUrl);

        root.addView(makeLabel("画面帧率（1~30，旧机建议 4~8）"));
        etFps = new EditText(this);
        etFps.setHint("默认 12");
        etFps.setInputType(InputType.TYPE_CLASS_NUMBER);
        etFps.setSingleLine(true);
        root.addView(etFps);

        swFront = new Switch(this);
        swFront.setText("使用前置摄像头");
        swFront.setPadding(0, dp(10), 0, dp(10));
        root.addView(swFront);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnStart = new Button(this);
        btnStart.setText("开始监控");
        btnStart.setLayoutParams(bp);
        btnStop = new Button(this);
        btnStop.setText("停止监控");
        btnStop.setLayoutParams(bp);
        btns.addView(btnStart);
        btns.addView(btnStop);
        root.addView(btns);

        tvStatus = new TextView(this);
        tvStatus.setTextSize(14f);
        tvStatus.setTextColor(0xFF444444);
        tvStatus.setPadding(0, dp(12), 0, 0);
        root.addView(tvStatus);

        setContentView(root);

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startMonitor();
            }
        });
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopMonitor();
            }
        });
        btnCheckUpdate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkVersion(true);
            }
        });
        swFront.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                prefs.setFrontCamera(checked);
                if (MonitorService.sRunning) {
                    Intent i = new Intent(MainActivity.this, MonitorService.class);
                    i.setAction(MonitorService.ACTION_SWITCH_CAMERA);
                    startService(i);
                }
            }
        });
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13f);
        tv.setTextColor(0xFF666666);
        tv.setPadding(0, dp(8), 0, dp(2));
        return tv;
    }

    private void loadConfig() {
        etBaseUrl.setText(prefs.getBaseUrl());
        etFps.setText(String.valueOf(prefs.getFps()));
        swFront.setChecked(prefs.isFrontCamera());
    }

    private void saveConfig() {
        prefs.setBaseUrl(etBaseUrl.getText().toString());
        String fps = etFps.getText().toString().trim();
        if (!TextUtils.isEmpty(fps)) {
            try {
                prefs.setFps(Integer.parseInt(fps));
            } catch (NumberFormatException ignored) {
                // 输入非法时保留原值
            }
        }
    }

    private void startMonitor() {
        saveConfig();
        // 设备编号自动生成并持久化，无需填写；网页设备列表里会显示这个编号。
        prefs.getDeviceId();
        if (!ensurePermissions()) {
            pendingStart = true;
            return;
        }
        Intent i = new Intent(this, MonitorService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(i);
        } else {
            startService(i);
        }
        updatePreviewLoop();
    }

    private void stopMonitor() {
        pendingStart = false;
        stopService(new Intent(this, MonitorService.class));
        updatePreviewLoop();
    }

    /** Android 6+ 动态申请摄像头、麦克风；Android 13+ 额外申请通知权限 */
    private boolean ensurePermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        List<String> need = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.CAMERA);
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[need.size()]), REQ_PERMISSIONS);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        boolean granted = grantResults.length > 0;
        for (int r : grantResults) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                granted = false;
                break;
            }
        }
        if (granted) {
            if (pendingStart) {
                pendingStart = false;
                startMonitor();
            }
        } else {
            Toast.makeText(this, "需要摄像头与麦克风权限才能采集", Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------
    // 内部版本更新
    // ------------------------------------------------------------------

    private void checkVersion(final boolean manual) {
        btnCheckUpdate.setEnabled(false);
        updater.check(new AppUpdater.CheckCallback() {
            @Override
            public void onChecked(AppUpdater.UpdateInfo info, boolean forced, String error) {
                btnCheckUpdate.setEnabled(true);
                if (info == null) {
                    if (manual) {
                        Toast.makeText(MainActivity.this,
                                error == null ? "已是最新版本" : "检查失败：" + error,
                                Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                showUpdateDialog(info, forced);
            }
        });
    }

    private void showUpdateDialog(final AppUpdater.UpdateInfo info, final boolean forced) {
        pendingUpdate = info;
        String msg = "发现新版本 " + info.versionName + "（当前 " + BuildConfig.VERSION_NAME + "）";
        if (info.changelog != null && info.changelog.length() > 0) {
            msg += "\n\n更新说明：\n" + info.changelog;
        }
        if (forced) {
            msg += "\n\n此版本必须更新。";
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("版本更新");
        builder.setMessage(msg);
        builder.setCancelable(!forced);
        builder.setPositiveButton("立即更新", new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int which) {
                startUpdate(info);
            }
        });
        if (!forced) {
            builder.setNegativeButton("稍后", null);
        }
        updateDialog = builder.show();
    }

    private void startUpdate(final AppUpdater.UpdateInfo info) {
        if (!updater.canInstall()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要安装权限")
                    .setMessage("请允许本应用安装未知来源的应用，然后返回继续更新。")
                    .setPositiveButton("去设置", new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface d, int which) {
                            updater.openInstallSettings(REQ_INSTALL);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        progressDialog = new ProgressDialog(this);
        progressDialog.setTitle("正在下载更新");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setMax(100);
        progressDialog.setCancelable(false);
        progressDialog.show();
        updater.download(info, new AppUpdater.DownloadCallback() {
            @Override
            public void onProgress(int percent) {
                if (progressDialog != null && progressDialog.isShowing()) {
                    progressDialog.setProgress(percent);
                }
            }

            @Override
            public void onDone(File apk, String error) {
                if (progressDialog != null && progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
                progressDialog = null;
                if (apk == null) {
                    Toast.makeText(MainActivity.this,
                            "下载失败：" + error, Toast.LENGTH_LONG).show();
                    return;
                }
                updater.install(apk);
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 从「允许安装未知应用」设置页返回后，若用户此前点了更新则继续
        if (requestCode == REQ_INSTALL && pendingUpdate != null) {
            if (updater.canInstall()) {
                startUpdate(pendingUpdate);
            }
        }
    }

    private void refreshStatus() {
        boolean running = MonitorService.sRunning;
        if (running != lastRunning) {
            lastRunning = running;
            updatePreviewLoop();
        }
        btnStart.setEnabled(!running);
        btnStop.setEnabled(running);
        tvStatus.setText("状态：" + (running ? "运行中" : "已停止")
                + "\n设备编号：" + prefs.getDeviceId()
                + "\n最近画面：" + fmt(MonitorService.sLastFrameTimeMs)
                + "\n最近语音：" + fmt(MonitorService.sLastAudioTimeMs)
                + "\n最近错误：" + MonitorService.sLastError);
    }

    private static String fmt(long ms) {
        if (ms <= 0) return "—";
        return DateFormat.format("HH:mm:ss", ms).toString();
    }

    private void updatePreviewLoop() {
        handler.removeCallbacks(previewRunnable);
        if (MonitorService.sRunning) handler.post(previewRunnable);
    }

    /** 把服务上传的同一帧 JPEG 画到 SurfaceView 上，作为本地预览 */
    private void drawPreview() {
        byte[] jpeg = MonitorService.sLatestJpeg;
        SurfaceView sv = preview;
        if (jpeg == null || sv == null) return;
        SurfaceHolder holder = sv.getHolder();
        Canvas c = null;
        try {
            c = holder.lockCanvas();
            if (c == null) return;
            Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (bmp != null) {
                Paint paint = new Paint();
                paint.setFilterBitmap(true);
                c.drawColor(0xFF000000);
                // 与 H5 的 object-fit:contain 一致：按比例缩放并居中，不拉伸变形，
                // 多出来的空间留黑边。两端看到同一帧的构图完全相同。
                float scale = Math.min(
                        (float) c.getWidth() / bmp.getWidth(),
                        (float) c.getHeight() / bmp.getHeight());
                int dw = Math.max(1, Math.round(bmp.getWidth() * scale));
                int dh = Math.max(1, Math.round(bmp.getHeight() * scale));
                int left = (c.getWidth() - dw) / 2;
                int top = (c.getHeight() - dh) / 2;
                Rect dst = new Rect(left, top, left + dw, top + dh);
                c.drawBitmap(bmp, null, dst, paint);
                bmp.recycle();
            }
        } catch (Throwable ignored) {
            // 预览失败不影响采集与上传
        } finally {
            if (c != null) {
                try { holder.unlockCanvasAndPost(c); } catch (Throwable ignored) { }
            }
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    /**
     * 固定 4:3 的 SurfaceView：宽度由父容器决定，高度自动算成 宽*3/4。
     * 这样本地预览和 H5 的 4:3 窗口比例一致，画面不会被压扁。
     */
    private static final class AspectSurfaceView extends SurfaceView {
        AspectSurfaceView(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int height = Math.round(width * 3f / 4f);
            setMeasuredDimension(width, height);
        }
    }
}
