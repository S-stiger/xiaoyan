# 小严漂亮 · 项目长期记忆

## 用户偏好与定位
- 代码改动后必须跑编译验证：前端 `npm test` + `npm run build`，后端 `mvn -DskipFrontend=true test`；但**不启动服务、不打 zip、不部署**。纯文档改动可跳过。
- 个人研究学习项目；文档不写合规/法务/监管/博彩红线内容。用户可见文案一律中文，不暴露内部字段名/工具名。
- 用户口径：说「概览参数」= 游戏全部可调数值。

## 架构约定
- Vue 3 + Vite + TS H5（390px 单屏，宣纸/墨色/朱砂）；Spring Boot 2.7 + MyBatis-Plus + MySQL 5.7，H2 测试；邮箱验证码登录 7 天；CacheStore（内存默认/Redis 可拔插）。
- 前端同域相对路径 `/api`，dev 靠 vite proxy，生产后端同域静态页；仅跨域设 `VITE_API_BASE_URL`。
- 目录：frontend/、backend/{pom,xiaoyan-server}/、docs/、app/。Flyway 统一在 `xiaoyan-server/src/main/resources/db/migration/`，**V1 旧「秘钥」注释不可改**（校验和）。后端按 `feature/{auth,divination,slot,pet,...}` + `common/` + `infra/` 分域；前端按 `src/app`、`src/shared`、`src/divination`、`src/slot`、`src/pet` 分域。新增功能不得散落全局目录。
- 页面常驻挂载 + v-show，`onMounted` 只跑一次；加载/权限用 `onScreenEnter`（`app/stores/screenEnter.ts`）；`initAuth()` 幂等，后端暂不可用保留缓存身份。
- 新增 `.slot-page` + `.phone` 页面必须带 `slot-screen` 或自行覆盖 `.screen` 左右 padding，否则右侧被裁。

## 构建交付
- Flyway 7.15（8+ 不支持 MySQL 5.7）；测试关 Flyway 用 `spring.sql.init` 跑同一份脚本（H2 2.1.214，V2 重复 ALTER 用 `continue-on-error: true`）。
- vite 生成 `buildStamp` 加进 entry/chunk/asset 文件名 + `index.html` 禁缓存 meta；后端 `/index.html` noStore。`build:backend` 复制到后端 static，`mvn package` 自动调，`-DskipFrontend=true` 跳过。
- 瘦 jar（PropertiesLauncher）+ zip：bin/config/db/migration/lib/static 分离；静态路径含多个 `file:` 兜底。zip 用 PowerShell `Compress-Archive`（Java 写出会被本机归档加密策略破坏）。
- 本地 Maven：JDK8u66 + `-o -s /d/SDK/apache-maven-3.3.9/conf/settings.xml -Dmaven.repo.local=C:/Users/Administrator/.m2/repository`。

## 功能状态
- 算一卦：六爻铜钱起卦（字 2/背 3），按 `questionFocus` 切视角不做吉凶断言，不消耗积分；历史 localStorage 静默备份 `/api/divination/records`。注册填名称用于排行榜；积分排行榜入口在老虎机页右上角（前 20 + 自己名次）；管理员白名单 `XIAOYAN_ADMIN_EMAILS`。
- 老虎机 v2.0：24 格跑灯 + 8 门押注（每门 0~9、无总上限）+ 特殊奖 + 比倍；服务端权威随机 + clientId 幂等 + 原子扣分；`cleanBets` 兜底已从 99 收紧到 9。参数持久化 `slot_config`，管理员在右上角「调参」。48 段音效全内嵌 mp3，必须在手势同步栈 `unlockAudio()`。灯盘 `hitWeight` 与特殊奖权重可调，概率仅 ADMIN 可见。
- 宠物大乐斗：程序纯展示，玩法由 MCP 智能体托管；`/p/PET_...` 三态链接，规则源 `AgentLinkRules.TEXT`；训练/挑战每日各 10 次经验配额独立；装备稀有带等级；单场战斗 45 秒逐回合中文战况，AI 必须直播；3D 卡通宠物异步 chunk。
- 两个 MCP 托管（宠物 9 工具、老虎机 7 工具）：同域 SSE `/mcp/{pet-battle,slot-machine}/sse|messages`，凭证前缀 PET_/SLOT_ 隔离，公共地址解析 `infra/web/PublicUrl`；赔率/倍率可给 AI，中奖概率/权重/种子绝不可见（单测扫 forbidden key）。租约已降级为「最近活动标记」，同凭证新会话直接接管；`updateById` 跳过 null，清租约必须显式 SQL。详见 `docs/backend/04`、`05`。

- 监控画面（2026-12-09 实现）：`app/monitor/` 安卓采集端 APK 名「小严摄像头」（朱砂印章「严」字 launcher 图标，Java/无三方库，Camera1+HttpURLConnection，默认 12fps 可到 30fps + 8kHz PCM 对讲，前台服务+CPU唤醒锁+Wi-Fi锁支持息屏上传）；后端 `feature/monitor` 内存 Hub（不落库不落盘）用 SSE 推帧/语音，按最近 1 秒真实到达帧数显示 fps，摄像头由独立 MediaMTX 转 HLS；白名单 `XIAOYAN_MONITOR_EMAILS`（不复用 ADMIN），60 秒一次性 SSE ticket，30 分钟 HMAC 媒体 token。手机端零配置：App 本地自动生成 `phone-XXXXXXXX` 内部编号，后端收到画面/语音即自动登记，H5 `/devices` 直接列出并可点选；无设备密钥、无 `XIAOYAN_MONITOR_DEVICE_SECRET`。APK 语音实时上传（采集/上传分线程，3 块有界队列丢旧块，keep-alive 复用）；App 端**无对讲按键**（麦克风常开上传，自动播放 H5 喊话），防啸叫由 H5 说话时停止回放上行承担；H5 默认静音，控制区「关闭声音/打开声音」+「按住说话」，静音只屏蔽听不干扰说话。前端 `src/monitor/` + `auth.monitorAllowed` 控制菜单；`hls.js` 播摄像头。nginx 增量 location 不动 `/mcp/`。留存见 `docs/backend/07`（**已编码**：`MonitorArchiveService/Encoder/Cleaner` 三件套，`archive.enabled=false` 默认关；旁路落 JPEG + 外部 ffmpeg 按小时转 MP4，只留存不回放，按天数/配额清理；30fps 全天 H.264 约 8.6GB/天，原始帧约 106GB/天；zip 压 MP4 几乎不省空间；异常邮件告警 `MonitorArchiveAlerter`，收件人取 ADMIN 邮箱，按类型+对象冷却 30 分钟去重，仅在留存失败（写帧/转码/清理）时告警、**无磁盘轮询与恢复通知**，邮件失败只记日志不影响观看；ffmpeg 改为部署包自带：`src/main/assembly/bin/ffmpeg`（静态 7.0.2 amd64，约 80MB，GPLv3），默认 `./bin/ffmpeg`，无需服务器安装；Windows 打 zip 丢执行位由 start.sh chmod + Java `ensureExecutable()` 双兜底；非 x86_64 Linux 用 `XIAOYAN_MONITOR_FFMPEG` 指向系统 ffmpeg）。详见 `docs/project/04`、`docs/backend/06/07`。安卓端本机无 SDK 未编译。
- 婴儿看护（2026-12-10 已编码，设计见 `docs/backend/08`）：模型管「有无婴儿」、算法管「动/静」职责分离。后端 `feature/monitor/service/` 新增 `BabyDetector`（ONNX 推理，add `com.microsoft.onnxruntime:onnxruntime:1.16.3`，**坐标是 com.microsoft 不是 ai**，jar 80MB 自带 native 进 lib/）、`MotionAnalyzer`（ROI 向下扩展覆盖被子+灰度帧差+状态机）、`BabyActivity`、`MonitorBabyWatcher`（三层门控：配置 enabled + H5 设备开关 + 有观众才推理，状态变化才推 SSE）。Hub 加 activity 事件 + 新观众补发；Controller 加 `GET /baby/status`、`POST /baby/switch`。H5：`MonitorPage` 检测开关按钮 + 画面叠加宝宝框 + 安静/有动作角标，`utils/babyBox.ts` 把归一化框映射到 object-fit:contain 显示区（防留白偏移）。配置 `xiaoyan.monitor.baby.*` 默认关。**待用户在 `transform/transform/local/` 训练出 baby.onnx 放 bin/、开 enabled 才能真实检测**；模型缺失时开关置灰、零开销、不影响观看。

- 监控 APK 内部版本更新（2026-12-10 已编码，详见 `docs/project/05`）：APK 引入 `androidx.core:core:1.9.0`（唯一依赖，`android.useAndroidX=true`）用于 FileProvider；`AppUpdater.java` 做检查/下载(.tmp 原子改名)/SHA-256/强制更新/8+ 未知来源授权返回续接/7+ content:// 安装，`MainActivity` 加版本行+检查按钮+启动检查一次。后端 `feature/appversion/` 提供 `GET /api/app/version`（免登录，WebConfig 放行），读 `static/apk/manifest.json`（versionCode/versionName/changelog/apkUrl/sha256/forceUpdate/minSupportedCode）。**坑**：`frontend/scripts/copy-dist.mjs` 已改为保留 static/apk/ 不清空。
  - **版本唯一源 = 后端 `application.yml` 的 `xiaoyan.apk`**（version-code/name/changelog/force-update/min-supported-code，当前 1/1.0.0）；`app/monitor/version.properties` 是打包脚本自动生成的中转文件，勿手改。
  - **`static/apk/manifest.json` 占位清单必须进版本库**（`.gitignore` 已用 `!` 放行）：`test` 阶段早于 prepare-package，若源码无清单，`AppVersionService.read()` 返回 null，AppVersionTest 2 个用例失败。打包时脚本再用 application.yml 真实值覆盖。就位的占位文件 versionCode=1/versionName=1.0.0。
  - **打后端包即发版**：`mvn package` 的 prepare-package 阶段（build-frontend 之后）调 `app/monitor/build-apk.ps1`，`-DskipApk=true` 跳过。脚本读 application.yml→写 version.properties→定位 Gradle/JDK→`assembleRelease` 带 `-Papk*` 全自动签名→算 SHA-256→复制 APK+生成 manifest，assembly 一起打进 zip。`app/build.gradle` 的 signingConfigs.release 仅 `hasProperty('apkStorePass')` 时启用，不影响 Studio 手动打包。`release.ps1` 降级为应急工具。
  - 签名凭据不进仓库：env `XIAOYAN_KEYSTORE_PASSWORD/KEY_ALIAS/KEY_PASSWORD` 或 `app/monitor/signing.local.ps1`（gitignore，模板 `.example.ps1`）。本机 keystore `app/xiaoyan-monitor.jks`/alias `xiaoyan`/密码 `123456`（证书 CN=赵成虎，必须固定否则更新装不上、设备号变）。Gradle/JDK 用 `XIAOYAN_GRADLE`/`XIAOYAN_JAVA_HOME` 覆盖或自动搜索。
  - **本机编译环境**：SDK `D:\software\Android\SDK`；Gradle 7.5 `D:\software\Android\gradle\.gradle\wrapper\dists\gradle-7.5-bin\...\gradle-7.5\bin\gradle.bat`；JDK17 `D:\software\Android\gradle\.gradle\.jdks`（默认 java 是 1.8 不能用，AGP 需 11+，脚本临时设 JAVA_HOME）；项目无 gradlew/wrapper.jar 直接调 gradle.bat。**含中文 .ps1 必须 UTF-8 带 BOM**（PS5.1 否则按 GBK 解码语法崩）。AGP 的 `compileOptions` 不能写 `options.compilerArgs`（unknown property）。

## 验证基线
- 最近：后端 91/91、前端 62/62 + build:backend 通过（apk/ 保留已验证）；**真实编出签名 APK**（1.1MB，证书与原 keystore 一致可覆盖安装）、manifest 内容正确；`mvn -DskipFrontend=true prepare-package` 走通自动编 APK 链路。未启动服务、未打 zip。本地 mvn 需完整路径 `/d/SDK/apache-maven-3.3.9/bin/mvn`。
