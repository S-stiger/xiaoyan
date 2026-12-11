package com.xiaoyan.feature.appversion;

/**
 * APK 版本清单，对应 static/apk/manifest.json。
 * versionCode 是系统判断新旧的唯一依据，versionName/changelog 仅展示。
 */
public class AppVersion {

    private int versionCode;
    private String versionName;
    private String changelog;
    private String apkUrl;
    private String sha256;
    private boolean forceUpdate;
    private int minSupportedCode;

    public int getVersionCode() {
        return versionCode;
    }

    public void setVersionCode(int versionCode) {
        this.versionCode = versionCode;
    }

    public String getVersionName() {
        return versionName;
    }

    public void setVersionName(String versionName) {
        this.versionName = versionName;
    }

    public String getChangelog() {
        return changelog;
    }

    public void setChangelog(String changelog) {
        this.changelog = changelog;
    }

    public String getApkUrl() {
        return apkUrl;
    }

    public void setApkUrl(String apkUrl) {
        this.apkUrl = apkUrl;
    }

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    public boolean isForceUpdate() {
        return forceUpdate;
    }

    public void setForceUpdate(boolean forceUpdate) {
        this.forceUpdate = forceUpdate;
    }

    public int getMinSupportedCode() {
        return minSupportedCode;
    }

    public void setMinSupportedCode(int minSupportedCode) {
        this.minSupportedCode = minSupportedCode;
    }
}
