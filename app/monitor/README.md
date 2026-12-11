# 小严摄像头 · Android 设备端

一台 Android 手机作为采集端：把摄像头画面和麦克风语音推送到服务器，并播放服务器下发的对讲语音。

- 纯 Java，API 21（Android 5.0）+ 兼容
- 网络用 `HttpURLConnection`，JSON 用 `org.json`，音视频用 `Camera1` / `AudioRecord` / `AudioTrack`
- 仅引入 AndroidX Core 供 FileProvider 使用（内部更新安装 APK 需要），无其它第三方库
- 全部网络操作在子线程，主线程只负责界面与预览
- 支持内部版本更新：启动时自动检查、强制更新、下载校验安装，详见 `docs/project/05-APK内部版本更新.md`

---

## 一、用 Android Studio 打开

1. 打开 Android Studio，选择 **Open**，定位到本目录 `app/monitor/`（即包含 `settings.gradle` 的目录）。
2. 等待 Gradle 同步完成；首次同步会下载 AGP 与 Gradle 发行版。
3. **JDK 建议**：JDK 11。
   - `File > Project Structure > SDK Location > Gradle JDK` 选择 JDK 11。
   - AGP 7.4.2 + Gradle 7.5 的组合使用 JDK 11 最稳妥；JDK 17 也可运行。
4. 本机需安装 **Android SDK Platform 33** 与 **Build Tools 33.x**（Android Studio 的 SDK Manager 中安装）。
5. `minSdk 21 / targetSdk 33 / compileSdk 33`，`applicationId` 为 `com.xiaoyan.monitor`。

---

## 二、编译与安装

**常规发版不需要手动打包 APK**——打后端包时会自动编译、签名并把安装包放进后端 zip（见下方"版本号与发版"）。本节仅用于本机调试安装：

1. 用数据线连接手机，打开 USB 调试，Android Studio 选择设备后点 **Run**（安装 debug 包）。
2. 命令行安装：`adb install -r <apk路径>`。
3. 覆盖安装需要在同一签名下进行；更换 keystore 时需先卸载旧版本。

> **签名很重要**：内部版本更新靠"同签名覆盖安装"。请一直用同一个 keystore，别新建或替换，否则设备端检查到新版本也装不上，只能手动卸载重装（设备编号会变）。

### 版本号与发版（打后端包即发版）

版本号唯一来源是后端 `application.yml` 的 `xiaoyan.apk` 节点，`version.properties` 由打包脚本自动生成，不要再手改。每次发版：

1. 编辑 `backend/xiaoyan-server/src/main/resources/application.yml`：
   - `version-code` **+1**（必做，否则手机不认为是新版本）
   - `version-name`、`changelog` 按需改；需要强制更新时改 `force-update` / `min-supported-code`
2. 打后端包：`cd backend && mvn package`
   - 打包会自动编 H5 → 编译 + 签名 APK → 生成 `static/apk/manifest.json` + 复制 APK → 一起打进 zip。
   - 本机无 Android SDK/Gradle 时用 `mvn package -DskipApk=true` 跳过 APK。
3. 部署后端 zip，设备端启动即检查到新版本。

**首次 / 换机器配置签名凭据**（复制模板填密码，二选一）：

- 本地文件：`app/monitor/signing.local.ps1`（gitignore，不进版本库），模板见 `signing.local.example.ps1`；
- 或环境变量 `XIAOYAN_KEYSTORE_PASSWORD` / `XIAOYAN_KEY_ALIAS` / `XIAOYAN_KEY_PASSWORD`。

Gradle/JDK 可用 `XIAOYAN_GRADLE` / `XIAOYAN_JAVA_HOME` 覆盖，脚本也会在常见位置自动搜索。

完整设计与参数说明见 `docs/project/05-APK内部版本更新.md`。

---

## 三、权限说明

| 权限 | 用途 |
| --- | --- |
| `CAMERA` | 采集摄像头画面 |
| `RECORD_AUDIO` | 采集麦克风语音 |
| `INTERNET` | 向服务器上传画面/语音、拉取对讲语音 |
| `ACCESS_WIFI_STATE` | 允许创建 Wi-Fi 锁，息屏后保持网络连接 |
| `FOREGROUND_SERVICE` | 常驻前台服务，保证后台持续采集 |
| `WAKE_LOCK` | 采集期间持有 CPU 唤醒锁和 Wi-Fi 锁，息屏后仍持续上传画面/语音 |
| `MODIFY_AUDIO_SETTINGS` | 对讲播放时的音频通路调整 |
| `POST_NOTIFICATIONS` | Android 13+ 显示常驻通知 |
| `FOREGROUND_SERVICE_CAMERA` / `FOREGROUND_SERVICE_MICROPHONE` | Android 14+ 摄像头/麦克风类型前台服务，旧系统自动忽略 |
| `REQUEST_INSTALL_PACKAGES` | 内部版本更新：Android 8+ 安装 APK 需要，用户还需在系统设置里允许本应用安装未知来源 |

Android 6.0（API 23）+ 在点击「开始监控」时动态申请摄像头、麦克风；Android 13+ 同时申请通知权限。
拒绝权限后对应功能不可用：无摄像头权限时仅语音可用，无录音权限时仅画面可用。

---

## 四、填写配置

打开 App 后填写以下输入框，配置会自动保存到应用私有 `SharedPreferences`：

- **服务器地址**：默认 `https://xiaoyan.online`，末尾的 `/` 会自动去掉。可填写自建服务地址，例如 `http://192.168.1.10:8080`。
- **画面帧率**：默认 12，范围 1~30；旧机建议 4~8。后端上限已放开到 30，实际帧率受手机性能和网络影响。

设备 ID 和设备密钥都不需要填写。App 首次启动会自动生成一个 `phone-XXXXXXXX` 编号并保存在本机，下次启动保持不变；状态区会显示这个编号，网页登录后可在「监控画面」的设备列表中找到它并开始观看。后端不需要预先配置设备，收到画面/语音就自动登记。

填写完成后点「开始监控」。状态区会显示运行状态、设备编号，以及最近一次画面/语音上传成功的时间、最近一次错误。

### 息屏继续上传

App 使用前台服务 + CPU 部分唤醒锁 + Wi-Fi 高性能锁，息屏后仍继续采集并上传画面/语音，不需要常亮屏幕。个别国产 ROM 仍可能限制后台摄像头或网络，需要在系统设置里对本应用允许「后台运行 / 自启动」并关闭电池优化。

---

## 五、对讲使用方法

- 服务器下发的对讲语音由 App 每 300ms 轮询一次 `audio/poll` 拉取，解码后用 `AudioTrack`（`STREAM_VOICE_CALL`）自动播放。
- 手机麦克风语音持续实时采集并上传，H5 端默认静音，点「打开声音」即可实时收听；点「关闭声音」只影响听，不干扰按住说话。
- App 端没有对讲按键：麦克风常开持续上传，H5 按住说话时手机端自动播放喊话。防啸叫由 H5 侧完成——H5 说话期间停止回放手机上行音频，避免声音经 H5 麦克风再次传回。

---

## 六、旧机卡顿的优化

按优先级调整：

1. **降帧率**：把界面上的「画面帧率」改为 4（甚至 2）。间隔由 `1000 / fps` 自动计算。
2. **降分辨率**：编辑 `MonitorService.java` 的 `choosePreviewSize()`，把目标面积 `640L * 480L` 改为 `320L * 240L`；编码器会自动使用新的预览尺寸。
3. **降 JPEG 质量**：编辑 `MonitorService.java` 的 `onFrame()`，把 `encodeToJpeg(..., 65)` 的 `65` 改为 `50`。
4. **关闭本地预览**：退出 App 界面即可，服务采集不依赖界面；本地预览只是把上传的同一帧画到 `SurfaceView` 上。

上传采用「上一帧没发完就丢掉新帧」的策略，网络慢时只会降低实时帧率，不会堆积延迟或内存。

---

## 七、架构与关键设计取舍

1. **摄像头只由服务持有**：服务用 `Camera1` + 离屏 `SurfaceTexture(0)` 提供预览目标，配合 `setPreviewCallbackWithBuffer()` + `addCallbackBuffer()` 循环复用缓冲。
   - 取舍：没有让 `MainActivity` 再开一个 `Camera` 实例（多数机型不允许两个实例同时打开，且 Activity 退出后采集会中断）。界面上的 `SurfaceView` 显示的是服务正在上传的同一帧 JPEG，通过静态字段传递，不引入 IPC/Binder。
   - 若某台设备连离屏 `SurfaceTexture` 都无法驱动帧回调，服务会降级为「仅语音可用」，状态区会显示错误；语音上传与对讲不受影响。
2. **帧率节流 + 绝不排队**：`MonitorService.onFrame()` 按 `1000/fps` 节流；`FrameUploader` 用 `AtomicBoolean` 标记在途请求，忙时直接丢弃新帧。
3. **语音上行实时链路**：`AudioRecord` 8kHz / 单声道 / 16bit，读满 3200 字节（200ms）一块；采集线程只负责读麦克风并入有界队列（3 块 / 600ms），上传线程单独顺序 POST。队列满时丢最旧块，网络变慢也不会累积延迟；HTTP 连接复用 keep-alive，避免每 200ms 重新握手。失败丢块、不重试。
4. **对讲游标**：`sinceSeq` 每次更新为响应中的 `nextSeq`，按 `chunks` 数组顺序播放；Base64 用 `android.util.Base64.DEFAULT` 解码。防啸叫在 H5 侧处理（说话期间停止回放上行音频），App 端无需按键或额外标志。
5. **网络**：所有 `HttpURLConnection` 均设置 `connectTimeout=3000`、`readTimeout=5000`、`setFixedLengthStreamingMode()`；读取并关闭响应体后再 `disconnect()`，便于连接复用。账户与地址变化后下一次请求即生效。
6. **SSL**：使用系统默认证书，不做自定义信任管理。
7. **常驻**：`START_STICKY` + 常驻通知 + Android 8+ 通知渠道 + `PARTIAL_WAKE_LOCK`。

---

## 八、接口契约（与后端一致）

| 用途 | 请求 |
| --- | --- |
| 画面 | `POST {base}/api/monitor/publish`，`X-Device-Id: <自动生成的设备编号>`、`Content-Type: image/jpeg`，body 为 JPEG 裸字节 |
| 语音上行 | `POST {base}/api/monitor/audio/upload`，`X-Device-Id: <自动生成的设备编号>`、`Content-Type: application/octet-stream`，body 为 3200 字节 PCM（16bit / 8000Hz / 单声道 / 小端） |
| 对讲下行 | `GET {base}/api/monitor/audio/poll?deviceId=<自动生成的设备编号>&sinceSeq=<long>`，解析 `{"code":0,"data":{"nextSeq":15,"chunks":[{"seq":12,"pcm":"<base64>"}]}}` |

设备编号由 App 本地生成、后端收到首个请求后自动加入设备列表；不再需要设备密钥或 `Authorization` 头。

---

## 九、文件清单

```text
app/monitor/
├─ settings.gradle
├─ build.gradle
├─ gradle.properties
├─ gradle/wrapper/gradle-wrapper.properties
├─ version.properties         由打包脚本自动生成，勿手改
├─ build-apk.ps1              打包入口：读版本→编译签名→生成清单（后端 pom 调用）
├─ signing.local.example.ps1  签名凭据模板（复制为 signing.local.ps1 填写）
├─ signing.local.ps1          本地签名密码（gitignore）
├─ release.ps1                旧版手动发布脚本，保留作应急
├─ .gitignore
├─ app/build.gradle
├─ app/proguard-rules.pro
├─ app/src/main/AndroidManifest.xml
└─ app/src/main/java/com/xiaoyan/monitor/
   ├─ MainActivity.java       配置界面、本地预览、动态权限、版本更新入口
   ├─ AppUpdater.java         版本检查、下载、SHA-256 校验、拉起安装
   ├─ MonitorService.java     前台服务、摄像头采集、帧率节流
   ├─ FrameEncoder.java       NV21 → JPEG
   ├─ FrameUploader.java      画面 POST + 通用二进制 POST 工具
   ├─ AudioCapture.java       麦克风采集与上传
   ├─ TalkbackReceiver.java   对讲轮询与播放
   └─ Prefs.java              配置读写
```
