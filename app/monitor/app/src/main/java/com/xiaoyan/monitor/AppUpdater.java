package com.xiaoyan.monitor;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 内部版本更新：检查版本、下载 APK、校验 SHA-256、拉起系统安装。
 *
 * 版本号权威在服务端 static/apk/manifest.json，本地版本来自 BuildConfig。
 * 比对规则：远端 versionCode > 本地才提示；forceUpdate 或本地低于 minSupportedCode 时不可跳过。
 * 所有网络操作在子线程，回调切回 UI 线程；下载先写 .tmp 再原子改名，避免半包被安装。
 */
public final class AppUpdater {

    /** 版本检查结果 */
    public static final class UpdateInfo {
        public int versionCode;
        public String versionName = "";
        public String changelog = "";
        public String apkUrl = "";
        public String sha256 = "";
        public boolean forceUpdate;
        public int minSupportedCode;
    }

    public interface CheckCallback {
        /** info 为 null 表示已是最新；error 非空表示检查失败 */
        void onChecked(UpdateInfo info, boolean forced, String error);
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDone(File apk, String error);
    }

    private final Activity activity;
    private final Prefs prefs;
    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    public AppUpdater(Activity activity) {
        this.activity = activity;
        this.prefs = new Prefs(activity);
    }

    /** 启动时检查：异步，失败静默（不打扰用户），仅发现新版本才回调 */
    public void check(final CheckCallback cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                final UpdateInfo[] out = new UpdateInfo[1];
                final boolean[] forced = new boolean[1];
                final String[] err = new String[1];
                HttpURLConnection conn = null;
                try {
                    String url = prefs.getBaseUrl() + "/api/app/version";
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(3000);
                    conn.setReadTimeout(5000);
                    conn.setRequestMethod("GET");
                    if (conn.getResponseCode() != 200) {
                        throw new IllegalStateException("HTTP " + conn.getResponseCode());
                    }
                    String body = readAll(conn.getInputStream());
                    JSONObject root = new JSONObject(body);
                    if (root.optInt("code", -1) != 0) {
                        throw new IllegalStateException(root.optString("message", "版本检查失败"));
                    }
                    JSONObject data = root.getJSONObject("data");
                    int remote = data.optInt("versionCode", 0);
                    int local = BuildConfig.VERSION_CODE;
                    if (remote <= local) {
                        out[0] = null;
                    } else {
                        UpdateInfo info = new UpdateInfo();
                        info.versionCode = remote;
                        info.versionName = data.optString("versionName", "");
                        info.changelog = data.optString("changelog", "");
                        info.apkUrl = data.optString("apkUrl", "");
                        info.sha256 = data.optString("sha256", "");
                        info.forceUpdate = data.optBoolean("forceUpdate", false);
                        info.minSupportedCode = data.optInt("minSupportedCode", 0);
                        out[0] = info;
                        forced[0] = info.forceUpdate || local < info.minSupportedCode;
                    }
                } catch (Throwable t) {
                    out[0] = null;
                    err[0] = String.valueOf(t.getMessage());
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final UpdateInfo info = out[0];
                final boolean isForced = forced[0];
                final String error = err[0];
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onChecked(info, isForced, error);
                    }
                });
            }
        });
    }

    /** 下载更新包到应用私有目录，边下边报进度；完成后校验 sha256 */
    public void download(final UpdateInfo info, final DownloadCallback cb) {
        pool.execute(new Runnable() {
            @Override
            public void run() {
                File apk = null;
                String error = null;
                HttpURLConnection conn = null;
                try {
                    String url = resolveUrl(info.apkUrl);
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(15000);
                    conn.setRequestMethod("GET");
                    if (conn.getResponseCode() != 200) {
                        throw new IllegalStateException("HTTP " + conn.getResponseCode());
                    }
                    File dir = new File(activity.getExternalFilesDir(null), "update");
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IllegalStateException("无法创建下载目录");
                    }
                    File tmp = new File(dir, "app-update.apk.tmp");
                    final long total = conn.getContentLengthLong();
                    InputStream in = conn.getInputStream();
                    FileOutputStream out = new FileOutputStream(tmp);
                    byte[] buf = new byte[8192];
                    long done = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            final int percent = (int) (done * 100 / total);
                            activity.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (cb != null) cb.onProgress(percent);
                                }
                            });
                        }
                    }
                    out.flush();
                    out.close();
                    in.close();

                    if (info.sha256 != null && info.sha256.length() >= 64) {
                        String actual = sha256(tmp);
                        if (!info.sha256.equalsIgnoreCase(actual)) {
                            throw new IllegalStateException("更新包校验失败，请重试");
                        }
                    }
                    apk = new File(dir, "app-update.apk");
                    if (apk.exists() && !apk.delete()) {
                        throw new IllegalStateException("无法覆盖旧更新包");
                    }
                    if (!tmp.renameTo(apk)) {
                        throw new IllegalStateException("更新包保存失败");
                    }
                } catch (Throwable t) {
                    error = String.valueOf(t.getMessage());
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final File result = apk;
                final String err = error;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onDone(result, err);
                    }
                });
            }
        });
    }

    /** Android 8+ 需用户授予「安装未知应用」权限，否则拉起设置页 */
    public boolean canInstall() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true;
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    /** 跳转到「允许安装未知应用」设置页，返回后可继续更新 */
    public void openInstallSettings(int requestCode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            Uri uri = Uri.parse("package:" + activity.getPackageName());
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri);
            activity.startActivityForResult(intent, requestCode);
        } catch (Throwable ignored) {
            activity.startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activity.getPackageName())), requestCode);
        }
    }

    /** 拉起系统安装器；Android 7+ 必须用 FileProvider 的 content:// Uri */
    public void install(File apk) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Uri uri;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apk);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            uri = Uri.fromFile(apk);
        }
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        activity.startActivity(intent);
    }

    /** apkUrl 兼容 /apk/xxx.apk 相对路径与完整 http(s) 地址 */
    private String resolveUrl(String apkUrl) {
        if (apkUrl == null || apkUrl.length() == 0) {
            throw new IllegalStateException("更新包地址为空");
        }
        if (apkUrl.startsWith("http://") || apkUrl.startsWith("https://")) {
            return apkUrl;
        }
        return prefs.getBaseUrl() + (apkUrl.startsWith("/") ? "" : "/") + apkUrl;
    }

    private static String readAll(InputStream in) throws Exception {
        // 先收齐字节再一次性按 UTF-8 解码，避免分块边界切断中文字符
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new java.io.FileInputStream(file);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            md.update(buf, 0, n);
        }
        in.close();
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }
}
