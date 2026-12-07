# 小严漂亮 · 项目长期记忆

## 用户偏好
- 2026-12-03：用户先说「后续不需要启动和构建」，随后补充「改动完还是跑一下编译」——代码改动后要主动跑编译验证（前端 `npm run build`、后端 `mvn -DskipFrontend=true clean test`），但仍**不启动服务**、不主动打 zip/部署；纯文档改动可跳过。

## 项目定位
- 用户明确：本项目是个人**研究学习**用途，不考虑法律与监管。文档里不写合规/法务/监管/博彩红线内容，此前相关表述已清理；只保留"研究学习用途"定位与用户明确要的产品行为（如算一卦不预测生男生女）。
- 技术栈：前端 Vue 3 + Vite + TS（H5，390px 单屏，宣纸/墨色/朱砂）；后端 Java Spring Boot 2.7 + MyBatis-Plus + MySQL，H2 测试；邮箱验证码登录 7 天，token 存库+缓存；缓存抽象 CacheStore（内存默认，Redis 可拔插）。
- 接口地址：前端一律用同域相对路径 `/api`（`request.ts` 默认），**不写死 localhost**；开发环境靠 `vite.config.ts` 的 `server.proxy` 转发到 8080，生产由后端同域提供静态页+接口；仅前后端不同域部署时才设 `VITE_API_BASE_URL`。
- 目录：frontend/、backend/、docs/。后端是 Maven 多模块：`backend/pom.xml` 为父聚合工程（packaging=pom），现有服务在 `backend/xiaoyan-server/`；DDL 由 Flyway 统一放在 `xiaoyan-server/src/main/resources/db/migration/`，不再有 `backend/sql/`；新增后端模块时并列建目录并在根 pom 的 modules 登记。两端均按功能域组织：前端 `src/app`（启动/状态/菜单）、`src/shared`（跨功能复用）、`src/divination`、`src/slot`；后端 `com.xiaoyan.feature.{auth,divination,slot}` + `common/` + `infra/`。新增功能不得散落在全局 pages/domain/cache 等目录。
- 前端页面生命周期：页面常驻挂载 + v-show，`onMounted` 只在应用启动时跑一次；数据加载/权限判断统一用 `onScreenEnter`（`app/stores/screenEnter.ts`），进入页面且 `auth.checking=false` 时才执行，离开再进会刷新。老虎机引擎只创建/绑定一次，进入时刷新账户与配置。`initAuth()` 幂等，后端暂时不可用保留缓存身份，避免刷新误弹登录。

## 构建与交付（2026-12-03 定稿）
- 前端产物破缓存：`vite.config.ts` 生成 `buildStamp`（yyyyMMdd-HHmmss），entry/chunk/asset 文件名都带 `-${buildStamp}-[hash]`（如 `index-20261203-201010-xxx.js`）；`index.html` 加禁缓存 meta；后端 `WebConfig.addResourceHandlers` 给 `/index.html` 设 `CacheControl.noStore()`（带戳静态资源可长缓存）。每次 build 文件名都变，避免微信 WebView/浏览器缓存旧页面。
- Flyway 锁 7.15.0（社区版 8+ 不支持 MySQL 5.7）；测试侧关闭 Flyway，用 `spring.sql.init` 跑同一份 V1 脚本（H2 2.1.214）。
- 前端 `npm run build:backend` = 构建 + `scripts/copy-dist.mjs` 复制 dist 到后端 `src/main/resources/static/`（gitignore）。后端 `mvn package` 自动调用，`-DskipFrontend=true` 可跳过。
- 后端交付是瘦 jar（PropertiesLauncher，约 250 KB）+ zip：zip 内 `bin/`、`config/`、`db/migration/`、`lib/`（runtime 依赖）、`static/`（前端）分离；启动脚本 `java -Dloader.path=lib -jar xiaoyan-server.jar`；静态入口由 `spring.web.resources.static-locations: classpath:/static/,file:./static/,file:./src/main/resources/static/,file:./backend/xiaoyan-server/src/main/resources/static/` 提供，后两项兼容 IDEA 从模块根/仓库根直启（否则根路径 404）。
- zip 生成方式：assembly 只出展开目录，再用 PowerShell `Compress-Archive` 压缩（本机归档加密策略会破坏 Java 写出的 zip）。

## 算一卦（已上线）
- 六爻铜钱起卦：字=2/背=3，6 老阴动/7 少阳/8 少阴/9 老阳动，概率 1/8、3/8、3/8、1/8；六爻自下而上；动爻翻转得变卦。
- 解读用 `questionFocus.ts` 按问题归类切视角（问事视角），不做吉凶断言；敏感问题（生男生女/疾病/号码）给边界说明并转安全视角。
- 起卦动画：点击翻面、长按蓄力（影响时长不影响频率，摇壳 CSS 固定 0.4s）、铜钱入壳、散钱停留、克隆飞行到对应爻、六爻归书过渡；收集时原件即时隐藏防残影。
- 全局：禁框选/长按菜单/拖拽；除解卦页外所有页面单屏不滚动；隐藏滚动条；顶部标题居中、返回仅图标；localStorage 存历史并静默 POST 备份。登录输入软键盘时冻结 `--app-vh`，只把登录弹窗锚定到当前可视区并压缩非关键文案，不压缩/移动整个应用容器。
- 算一卦不消耗积分（2026-12-04 改）：提问页「下一步」直接 `startCasting`，不再调扣分接口；后端 `POST /api/divination/consume` 与 `SlotMachineService.consumeForDivination` 已删除；静默备份接口 `/api/divination/records` 保留；功能菜单算一卦文案改「铜钱六爻 · 文化参考」。
- 登录弹窗首次进入时浮在功能菜单之上；验证码邮件标题固定「小严 登录验证码」，正文为宣纸色系 HTML 模板。功能菜单顶部不展示 logo/太极图，打开直接显示功能卡片。
- 注册时填「名称」（≤32 字，新用户必填、老用户可留空或改名），存 `user.name`（Flyway V2）；名称用于积分排行榜展示，老账号回退脱敏邮箱。前端缓存 `syg_user_name`，`/auth/login` 与 `/me` 均返回 name。登录弹窗印章为「严」；点击「获取验证码」时调免登录接口 `GET /api/auth/check-email?email=` 判断是否新用户，**仅新用户显示名称框**（标签后无小字说明），老用户不显示；查询失败时保守显示但不强制必填。
- 「积分排行榜」所有用户可见：`Screen='leaderboard'`，`GET /api/laohuji/leaderboard` 按积分降序返回前 20 名 + 自己的名次；后端在 `feature/slot/rank/`。**入口在老虎机游戏页右上角「排行」（2026-12-04 从功能菜单移入），积分兑换同理为右上角「兑换」**，两页返回均回 `slot`；功能菜单不再有这两个入口（管理员「生成兑换码」仍在菜单）。`slotGame.js` 的 ctx 新增 `openPoints`/`openLeaderboard` 回调。测试共用内存 H2 导致 V2 重复 ALTER，测试配置用 `spring.sql.init.continue-on-error: true` 忽略。

## 老虎机（设计定稿 v2.0，已完成）
- **玩法形态（用户三次澄清后定稿）**：经典街机跑灯式水果机，不是三轴转轴。24 格灯盘 + 8 门押注 + 跑灯停格 + 倍率灯 + 特殊奖 + 比倍猜大小。v1.x 三轴版作废。
- 积分：押注式（可输可赢），注册时即建账户并赠送默认 **20**（旧库未改过的 1000 启动时一次性迁移），救济金每日一次 500；积分主数据在 laohuji 表。管理员可生成带积分的**兑换码**（`points_code` 表），用户兑换一次性到账；用户侧页面叫「积分兑换」，管理员菜单叫「生成兑换码」。
- 符号/赔率、灯盘序列、特殊奖概率、送灯、比倍的完整数值见 `docs/frontend/features/slot-machine/02-玩法与数值设计.md`（研究用可配合集中的服务端常量调参）。
- 结果权威在服务端：停格/赔率/特殊奖/比倍数字都由服务端定，前端只播放动画；POST spin 带 clientId 幂等键防重复扣分。
- 比倍本金 = 付费轮 + 所有送灯轮的派彩之和（触发送灯时两次收益都带入猜大小），落袋前都不进积分、前端显示「待落袋」；`SlotEngine.spin` 算 `doubleBase`，`SlotMachineService` 不再把送灯轮直接入账。
- 待开发组件：SlotMachinePage / ReelBoard / BetPanel / DoublePanel / SymbolIcon / domain/slotMachine.ts；后端接口 GET account + POST spin/double/cashout/relief。
- 状态：2026-12-02 **前后端已完成并验证通过**。交互原型在 `docs/prototypes/slot-machine-prototype.html`（正方形灯盘/大小水果/幸运格6特殊奖/比倍/9段真实音效，保留未动）。
- 后端：`com.xiaoyan.feature.slot` 功能域（config/engine/dto/account/points），`slot_config` 单行 JSON 参数表；服务端权威 + clientId 幂等 + 原子扣分；比倍 number 与判定同源。管理员白名单 `XIAOYAN_ADMIN_EMAILS` → role=ADMIN，PUT config/reset 仅管理员可写。
- 前端：`src/slot/`（engine/slotGame.js 工厂引擎 + slotAudio/slotIcons、api/slotApi.ts、styles/slot.css）+ `pages/SlotMachinePage.vue` + `AdminConfigPage.vue`。每局 spin 前先 GET config（管理员改动即时生效）。
- 用户口径：说"概览参数"=游戏全部可调数值。管理员改参数要持久化 DB、改完立刻生效。
- 积分兑换码：`points_code` 表 + `com.xiaoyan.feature.slot.points` 包；生成 `SYG-XXXX-XXXX-XXXX`，生成/列表仅 ADMIN，兑换任意登录用户；条件更新 `used_by IS NULL` + 原子加分保证一次兑换。前端 `src/slot/pages/PointsPage.vue` 兑换、`AdminCodesPage.vue`（管理员菜单「生成兑换码」）生成/复制、`src/shared/utils/clipboard.ts` 复制回退；文档 `04-积分兑换.md`。Flyway V1 里的旧「秘钥」注释不能改（校验和）。
- 音效开关已移除（2026-12-04）：老虎机右上角不再有「♪ 音效/× 静音」按钮，音效始终开启、不可手动关闭；`slotAudio.js` 删除 `setSoundOn/isSoundOn` 导出，`slotGame.js` 删除 soundBtn 绑定与局部 `audio()` 检查（两处改调 `unlockAudio()`）。
- 参数配置不在功能菜单：管理员在老虎机右上角「调参」（仅 ADMIN 可见）进入 `AdminConfigPage.vue`（Screen `admin`）；`slotGame.js` 通过 `ctx.openAdmin` 跳转。顶栏为三栏 grid，避免按钮遮挡标题；`slotAudio.js` 的 `playReal` 用 `state.on`（曾误写 `soundOn` 导致押分/音效/规则按钮全部抛 ReferenceError）。音效引擎：`slotAudio.js` 导出 `unlockAudio()`，必须在用户手势**同步栈**内调（bind 的 pointerdown/touchstart 捕获阶段 + doSpin 首行），否则移动端 iOS Safari/微信 WebView 的 AudioContext 在 `await` 后 resume 会静音；内部含 iOS `interrupted` 恢复 + 静音 buffer 解锁。
- 音效跨平台一致性（2026-12-03 定稿）：**全部 48 段音效一律内嵌 mp3（base64），需要时直接播放，零实时波形合成、零系统 TTS**（根因是 `speechSynthesis` 手机/电脑语音包不同 + Web Audio `tone/noise` 各设备音色差异）。构成：9 段实体街机录音 + 24 段离线合成 mp3（原 `tone/noise` 音效：fxTick/fxClick/fxStop/fxWin1-3/fxChime/fxGrand/fxNine/fxTrainGlyph/fxTrainCar/fxFree/fxRoll/fxReveal/fxDoubleWin/fxDoubleLose/fxRelief/fxWarn/fxFruitBeat/fxBeep/fxEaten/fxAnnounce/fxTrainHorn/fxSlam）+ 15 段中文语音（edge-tts `zh-CN-XiaoxiaoNeural`：5 句歌词 lyric1-5、vGood/vSorry/vClose/vEaten、6 个奖项名）。离线合成用 Python numpy 生成波形 + imageio-ffmpeg 的 ffmpeg 编码 mp3（96k），脚本为临时文件用后删除；如需重做按此配方。`slotAudio.js` 已删除 `tone/noise/clickSynth/say/sayPromise/FRUIT_LYRICS/fruitSong`，sfx 全走 `playReal`（返回播放时长 ms，变调用 `playbackRate`，片段用 `at/dur`，`win` 为录音→兜底 mp3 二选一）；`fruitWin()` 返回 `setTimeout(ms)` 的 Promise，`slotGame.js` 记 `songWait` 送灯前 await。奖项播报靠 `SPECIAL_VOICE` 映射。音频预热：模块加载时 `ensureAC()` 立即预解码全部 mp3（`decodeAudioData` 在 suspended 上下文可执行）；`unlockAudio()` 手势同步栈 resume + 静音 buffer 解锁。产物 JS 约 1.13MB（gzip 690KB，仅 chunk 体积警告）。
- 水果押中音效：从 **5 句凤凰传奇经典歌词短句随机播放一句**（「苍茫的天涯是我的爱」「绵绵的青山脚下花正开」「我在遥望，月亮之上」「乌蒙山连着山外山」「我从草原来，温暖你心怀」），内嵌统一中文语音，非原曲音频规避版权。幸运格「被吃掉」音为柔和语音「哎呀，被吃掉了」+ 木琴下行三音（去掉刺耳方波和「嘟嘟」）。大满贯：24 格渐高音阶不循环，实体录音本身就是完整 jackpot 旋律，不再叠加长琶音。比倍落袋积分一律用服务端返回的 `points`，前端不再本地叠加本金；三种结算（猜错/上限/收手）都要清 `slot:double:{userId}` 缓存，否则重进会误恢复未落袋会话；每次进入页面清空残留 `.show`/飘字动画，避免「收手落袋」动画重播。背景音乐/其他音效维持原状。
- 灯盘每格命中概率可调：`board[i].hitWeight`（默认 100），服务端 `SlotEngine.pickCellIndex` 按权重归一抽格，全 0 拒绝保存；调参页 24 格按游戏正方形坐标渲染，拖动/先点选再点目标换位，⇄ 切大小，下方权重输入实时显示概率；规则弹窗第六节展示当前 24 格概率，**仅 ADMIN 可见**（通过 `ctx.isAdmin` 实时判断）；默认全 100 = 旧版等概率 1/24。已移除总押注上限 `maxBetPerSpin`：每门最多压 9 分，总押注只受当前积分配额约束，调参页/老虎机页/规则文案/后端 spin 校验均无额外上限；老库配置 JSON 里残留该字段靠 `SlotConfig` **及全部嵌套类**的 `@JsonIgnoreProperties(ignoreUnknown = true)` 兼容（仅外层加会让 `Economy.maxBetPerSpin` 触发 500）。
- 幸运格结果**没有独立触发概率**：`luckyTriggerP` 已彻底移除，`specials` 里新增 `id=eaten`（名称「被吃掉」、mult=0、cells 为空、默认 weight=80），6 特殊奖 + eaten 共 7 项同池按 `rollSpecial` 权重互斥抽取；抽到 eaten 时 `special=null`，前端照旧播「被吃掉」演出。默认权重合计 177 → 中奖约 54.8% / 吃掉约 45.2%（与旧 55/45 基本一致）。老库启动时 `SlotConfigService.migrateLegacyConfig` 自动把 `luckyTriggerP` 换算成 eaten 权重（`中奖权重×(1-p)/p`）并删除该字段，保留管理员改过的灯盘/赔率/权重。「被吃掉」权重允许调 0 关闭，倍率必须 0。调参页删除「幸运格触发概率」输入，特殊奖区块含 eaten 行并实时显示各项占比；规则弹窗占比表仅 ADMIN 可见。
- 验证：后端 mvn test 21 项全绿；前端 npm test 45/45 + npm run build 通过。本地 Maven 命令见当日工作日志（JDK8u66+指定 repo）。

## 宠物大乐斗（2026-12-05 首版实现完成）
- 定位：程序**纯展示**，玩法全交给 MCP 智能体；用户侧只给一条托管链接（`/p/PET_...`，三态 HTML/txt/json），不暴露 MCP/凭证概念。规则文本以 `AgentLinkRules.TEXT` 为唯一源。
- 用户可见文案一律中文：武器/技能类型效果、最近动作、任务状态、战况、规则弹层都不显示内部字段或工具名（`typeText`/`actionText` 等中文映射只用于展示，内部字段供 API/AI 使用）；「智能体版」规则只给中文摘要。保留用户明确指定的「发给 AI」文案。
- 后端 `com.xiaoyan.feature.pet` + Flyway V3（12 表）/V4（日常任务+last_action_at）/V5（装备 `item_level`）/V6（单场战斗节奏）。前端 `src/pet/`，Screen `petBattle`，入口在功能菜单；宠物页有 Three.js 程序化 3D 卡通形象（异步 chunk），不是头像+描述。
- 关键规则（2026-12-05 定稿）：
  - `train` 与 `challenge` 每日各 10 次经验配额，**两张独立计数**，不共享。配额用尽后行动照常执行，只把 `expGain=0`/`expCapped=true`；体力、积分、战报、装备掉落照常，且不推进日常任务进度（避免任务经验绕过）。只有 `rest` 3 次是硬上限。
  - 装备极稀有：仅升级与副本掉落，基础掉率升级 2%/副本 1%，等级段 1~5 系数 1/0.7/0.5/0.35/0.25（越高越难）。装备等级由宠物等级段决定；重复掉落升星（≤5）并取更高等级；武器槽 3/技能槽 4 满转 50 积分。潜心修炼只加两维属性，**不再保底给装备**；新宠物仅送 1 件 Lv.1 板砖。
  - 节奏控制（2026-12-05 用户纠偏后定稿）：**战间无冷却**，`train`/`challenge`/`rest` 互不等待；控制的是同一场战斗的过程。`challenge` 只开战并返回 `battleId/readyAt/progress`，不返回 result/rounds/奖励；`get_battle(battleId, afterRound?)` 按 `nextPollAt` 查询，等待期间按时间逐回合解锁中文战况 `newNarration`，**AI 必须把战况实时讲给用户**（战斗直播），传 `afterRound=lastRound` 去重；到 `readyAt` 补发最后一回合并结算（默认 45 秒，轮询 10 秒，配置 `XIAOYAN_PET_BATTLE_DURATION_SECONDS` / `XIAOYAN_PET_BATTLE_POLL_SECONDS`）。最后一回合到点才解锁，避免提前看出胜负。同一宠物同时只允许一场未结算战斗；并发结算用 `RUNNING→SETTLING→FINISHED` 抢占，奖励只发一次。旧的冷却配置和 `pet.last_action_at` 不再使用。
  - MCP 共 8 个工具（含新增只读 `get_battle`）；读工具不做幂等缓存。`challenge` 的 PvE 副本与 `train` 的刷副本是两个不同工具，但都计入各自的每日配额。
- 验证：后端 `mvn -DskipFrontend=true clean test` 35/35；前端 `npm test` 45/45 + `npm run build` 通过；原型 `docs/prototypes/pet-battle-prototype.html` JS `node --check` 通过。按用户偏好未启动服务、未打 zip。
