# APK 内部版本更新 · 设计与发布说明

## 一、目标

设备端 APK（`app/monitor/`，小严摄像头）不经过应用商店，启动时自动检查服务器上是否有新版本，有则提示下载安装，支持强制更新。安装包通过后端静态资源分发，与后端同域、同批部署。

**打后端包（`mvn package`）时会自动编译 + 签名 APK，并把安装包和更新清单一起打进后端 zip。** 版本号由后端配置控制，无需手动维护多处。

## 二、版本号管控（核心）

版本号的**唯一真相源**是后端 `application.yml` 的 `xiaoyan.apk` 节点：

```yaml
xiaoyan:
  apk:
    version-code: 2
    version-name: "1.1.0"
    changelog: "修复画面自动转正；新增内部版本更新"
    force-update: false
    min-supported-code: 0
```

| 字段 | 含义 | 规则 |
| --- | --- | --- |
| `version-code` | 系统判断新旧的唯一依据 | 整数，**只增不减、不可重复**，否则 Android 拒绝覆盖安装；每次发版 +1 |
| `version-name` | 给人看的版本字符串 | 建议 `主版本.次版本.补丁` |
| `changelog` | 更新说明 | 展示在 APK 更新弹窗 |
| `force-update` | 是否强制更新 | true 时用户不可跳过 |
| `min-supported-code` | 低于此版本强制更新 | 0 表示不启用 |

打包链路保证三个版本的永远一致：

1. `mvn package` → `prepare-package` 阶段调用 `build-apk.ps1`。
2. 脚本读 `application.yml` → 写回 `app/monitor/version.properties` → Gradle 编译 APK 时读它填 `versionCode/versionName`。
3. 脚本再据同一份配置生成 `static/apk/manifest.json` 并复制 APK。assembly 把 `static/` 一起打进 zip。

> `app/monitor/version.properties` 现在是**自动生成的中转文件**，不要再手改；改版本只动 `application.yml`。

> 签名密钥必须固定：更新包与已安装版同签名才能覆盖安装。换 keystore 只能先卸载旧版，设备编号也会重新生成。

## 三、涉及文件

### APK 端（`app/monitor/`）

| 文件 | 作用 |
| --- | --- |
| `build-apk.ps1` | **打包入口**：读版本→写 version.properties→编译签名→生成 manifest 并复制 APK |
| `signing.local.ps1` | 本地签名密码（gitignore，不进版本库）；模板见 `signing.local.example.ps1` |
| `version.properties` | 由 build-apk.ps1 自动生成，Gradle 编译时的版本输入 |
| `app/build.gradle` | 读版本号；仅在脚本传 `-Papk*` 参数时启用自动签名；引入 `androidx.core:core:1.9.0` |
| `gradle.properties` | 打开 `android.useAndroidX=true` |
| `app/src/main/AndroidManifest.xml` | `REQUEST_INSTALL_PACKAGES` 权限 + FileProvider 声明 |
| `app/src/main/res/xml/file_paths.xml` | FileProvider 共享下载目录 |
| `java/.../AppUpdater.java` | 检查版本、下载、SHA-256 校验、拉起安装 |
| `java/.../MainActivity.java` | 版本显示、检查按钮、启动时检查、更新弹窗、下载进度、权限引导 |
| `release.ps1` | 旧版手动发布脚本，保留作应急（发布已签名好的现成 APK），不再作为常规入口 |

### 后端（`backend/xiaoyan-server/`）

| 文件 | 作用 |
| --- | --- |
| `pom.xml` | `prepare-package` 阶段调 `build-apk.ps1`；`-DskipApk=true` 可跳过 |
| `src/main/resources/application.yml` | **版本唯一源** `xiaoyan.apk.*` |
| `feature/appversion/AppVersion.java` | 版本清单数据结构 |
| `feature/appversion/AppVersionService.java` | 读 `static/apk/manifest.json`，覆盖 IDE 与 zip 两种部署路径 |
| `feature/appversion/AppVersionController.java` | `GET /api/app/version`，免登录（已在 `WebConfig` 放行） |
| `static/apk/manifest.json` | 版本清单，随后端 zip 分发 |
| `static/apk/*.apk` | 安装包本体 |

### 前端构建脚本

`frontend/scripts/copy-dist.mjs` 清空 static 目录时**保留 apk/**，避免 `npm run build:backend` 把安装包和清单删掉。

## 四、接口契约

`GET /api/app/version`（免登录，设备端无登录态）：

```json
{
  "code": 0,
  "data": {
    "versionCode": 2,
    "versionName": "1.1.0",
    "changelog": "新增内部版本更新功能",
    "apkUrl": "/apk/xiaoyan-monitor-1.1.0.apk",
    "sha256": "<64 位十六进制>",
    "forceUpdate": false,
    "minSupportedCode": 0
  }
}
```

| 字段 | 说明 |
| --- | --- |
| `versionCode` | 远端版本码；仅当 `远端 > 本地` 才提示 |
| `apkUrl` | 相对路径（拼 baseUrl）或完整 URL 均可 |
| `sha256` | 下载后校验，不一致判失败；为空则跳过校验（仅占位/联调用） |
| `forceUpdate` | true 时弹窗不可取消，用户必须更新 |
| `minSupportedCode` | 本地版本低于它时强制更新，即使 `forceUpdate=false` |

## 五、APK 端行为

- **启动时**：静默检查一次（失败不打扰用户，手动点按钮才提示失败）。
- **手动**：右上角「检查更新」按钮。
- 有新版：弹窗展示版本号与更新说明；强制更新时无「稍后」按钮且不可点外部取消。
- 下载：写入应用私有目录 `getExternalFilesDir/update/`，先写 `.tmp` 再原子改名，避免半包被安装；实时进度条。
- 校验：SHA-256 与清单一致才安装，不一致提示重试。
- 安装：Android 7+ 用 FileProvider 生成 `content://` Uri；Android 8+ 先检查"允许安装未知来源"权限，未授权跳系统设置页，返回后自动续接。
- 降级保护：仅 `远端 code > 本地 code` 才更新，不会装回旧版。

## 六、发布流程（每次发版）

1. **改版本**：编辑 `backend/xiaoyan-server/src/main/resources/application.yml` 的 `xiaoyan.apk`：
   - `version-code` **+1**（必做，否则手机不会认为是新版本）
   - `version-name` 按需要改
   - `changelog` 写本次更新说明
   - 需要强制更新则置 `force-update: true` 或设 `min-supported-code`
2. **打后端包**：
   ```bash
   cd backend
   mvn package
   ```
   打包会自动：编 H5 → 编 + 签名 APK → 生成 `manifest.json` + 复制 APK → 全部打进后端 zip。
   - 正常打包无需任何手动签名或额外脚本。
   - 若本机没装 Android SDK/Gradle，用 `-DskipApk=true` 跳过 APK（此时 zip 内没有新安装包）。
3. **部署**：把生成的 zip 部署上去，设备端启动即检查到新版本。

### 签名凭据配置（首次 / 换机器）

脚本按优先级读取签名密码，均不写进仓库：

1. 环境变量 `XIAOYAN_KEYSTORE_PASSWORD`、`XIAOYAN_KEY_ALIAS`、`XIAOYAN_KEY_PASSWORD`；
2. `app/monitor/signing.local.ps1`（gitignore）。复制模板 `signing.local.example.ps1` 并填入实际密码即可。

Gradle / JDK 也支持环境变量覆盖：`XIAOYAN_GRADLE`（gradle.bat 全路径）、`XIAOYAN_JAVA_HOME`（JDK 17 目录）。脚本会自动在常见安装位置搜索。

## 七、验证要点

- `npm test` + `npm run build` 通过（前端构建脚本改动，确认 apk/ 目录未被清空）。
- 后端 `mvn -DskipFrontend=true test` 通过。
- `mvn package` 实际编出签名 APK 并生成 `manifest.json`（本机 SDK/Gradle/keystore 齐全时）。
- 实机验证需：已安装旧版、同签名、服务器已部署新清单与 APK、系统已允许未知来源安装。
