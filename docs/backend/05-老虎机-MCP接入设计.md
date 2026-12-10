# 老虎机 MCP 接入设计

> 状态：设计稿（已按主人 2026-12-08 确认调整）。
> 目标：在老虎机游戏面板生成一条托管链接，发给豆包等支持工具调用的 AI，由 AI 通过 MCP 操作真实积分账户跑灯、比倍、落袋，并把每局战况用中文讲给主人听。
> 关联：MCP 传输层复用宠物方案，见 `04-宠物大乐斗-MCP接入详细设计.md`；玩法数值见 `../frontend/features/slot-machine/02-玩法与数值设计.md`。
>
> **本轮变更（相对初稿）**：主人确认不做硬性资金风控——授权额度、止损线、单局上限、连败熔断、AI 专属救济金规则**全部取消**。改为「提示词软约束 + 服务端仅兜底数据正确性」。积分是游戏内研究数据，本项目的定位是个人研究学习，不按真实资金风控处理。

---

## 1. 定位与核心差异

### 1.1 目标

- 玩家在老虎机页点「AI 托管」生成一条链接，连同开场白复制给 AI（豆包工作模式 / 千问办公 / Cursor 等）。
- AI 连接 MCP 后读取真实积分，自主押注跑灯、比倍、落袋，并把每一轮战况用中文讲给主人听。
- **中奖概率对 AI 完全隐藏，赔率/倍率照常给**（见第 5.2 节）——每个灯中奖概率、每格权重、特殊奖权重、比倍胜负概率、随机种子一律不给；赔率/倍率可以照常说。因为 AI 要算期望值必须同时有「概率」和「赔率」，只给赔率不给概率，它就只能像普通玩家一样凭感觉押，游戏保住不确定性。
- 所有积分变动走服务端权威结算，写入数据库、计入排行榜——**不做离线陪玩**（沿用宠物方案的既定口径）。

### 1.2 与宠物托管的关键差异（调整后）

| 维度 | 宠物托管 | 老虎机托管 |
|---|---|---|
| 操作性质 | 纯增益（历练/战斗只涨不改坏） | 消耗性：押注会真扣积分 |
| 风控方式 | 无 | **软约束**：提示词告诉 AI「建议最多亏多少就收手」，靠 AI 自觉；服务端不校验额度、不熔断 |
| 硬保障 | 幂等 / 租约 / 限频 | 同左，只保数据正确性、并发安全与防刷，**不做资金熔断** |
| 救济金 | 无 | **与主人完全统一**：同一个 `relief(userId)`、同一份每日一次 |
| 权限边界 | 不能改属性/排名 | 不能改配置、不能碰兑换码、不能操作他人账户 |
| 结算节奏 | 单场 45 秒直播 | 单局同步返回，多轮送灯一口气讲完即可 |

**结论：设计重心是让 AI 连贯、有趣味地玩，并把「最多亏多少」作为提示词建议交给 AI 自觉执行；服务端只兜底数据正确性（幂等）、并发安全（租约）和技术防刷（限频），不做任何额度/止损/熔断拦截。**

---

## 2. 整体架构

与宠物完全平行的一套功能域，复用传输层基础设施，业务层独立：

```
前端老虎机页 ──生成连接（可填亏损提示线）──> slot_agent_key（凭证 + 提示文案）
                                │
AI (MCP Client) ──SSE──> /mcp/slot-machine/sse ──JSON-RPC──> SlotMcpTools
                                                                  │
                                                    SlotMachineService（既有，权威结算 + 幂等）
                                                                  │
                                                         laohuji 账户（与主人同一份）
```

**复用 vs 新建**：

| 组件 | 宠物 | 老虎机 | 说明 |
|---|---|---|---|
| SSE 握手 / JSON-RPC 分发 | `McpSseController` | `SlotMcpSseController` | 复制骨架，路径/前缀/工具表换掉；无 token 401、query token 兜底、反代地址解析等已踩过的坑全部继承 |
| 会话存储 | `McpSessionStore` | `SlotSessionStore` | 前缀改 `slot:mcp:session:` |
| 鉴权/租约/限频/幂等 | `McpGuard` | `SlotMcpGuard` | 只做租约 + 限频 + 权限隔离，**不做预算/熔断校验** |
| 凭证表 | `pet_agent_key` | `slot_agent_key`（V7） | 绑定 userId，非 petId；多一个 `loss_hint` 提示文案字段 |
| 落地页 | `AgentLinkService/Controller` `/p/{token}` | `SlotAgentLinkService/Controller` `/s/{token}` | 规则/配置/终端引导换内容 |
| 提示词 | `AgentLinkRules` | `SlotAgentRules` | 新增「按提示的亏损线量力而行、每局落袋」的软约束 |
| 业务工具 | `McpTools` | `SlotMcpTools` | 见第 5 节 |

> `publicBase(request)`（反代地址解析，含 `:8080` 修复）建议抽到 `com.xiaoyan.infra.web.PublicUrl` 公共类，宠物与老虎机共用，避免两份副本再次漂移。

---

## 3. 凭证、隔离与落地页

### 3.1 凭证

- token 前缀 `SLOT_`（与 `PET_` 区分，便于日志排查和 `resolve()` 校验）。
- 绑定 `user_id`（一个账号一条，可重置），不绑定宠物。
- 字段沿用 `pet_agent_key`：token_hash / token_enc（AES-GCM）/ masked_token / status / lease / last_used_at / created_at / revoked_at。
- 额外字段 `loss_hint`（亏损提示线）：**仅用于生成 AI 提示词文案**，不参与任何服务端校验，不做拦截。
- 权限隔离：`SlotMcpGuard.resolve()` 只认 `SLOT_` 前缀，`PetMcp` 只认 `PET_`，两边 token 不可互用。

### 3.2 落地页 `/s/{token}?format=html|txt|json`

- 三态输出，结构对齐宠物落地页（主人必读横幅 + 终端对照表 + 一键复制 + 规则 + 机器可读配置）。
- MCP server 名 `xiaoyan-slot-machine`，SSE 地址 `https://域名/mcp/slot-machine/sse?token=SLOT_...`，headers 同时带 Authorization。
- JSON 配置由 `configJson(token, baseUrl)` 生成，**沿用 query token + header 双兜底**和 `publicBase()` 反代解析。
- 落地页明确写出：「AI 会按提示词里建议的亏损线自觉收手，服务端不强制限制额度；你可随时暂停/重置链接。救济金与你在页面上领取的是同一份，每天一次。」

---

## 4. 约束与保障

### 4.1 软约束（提示词，非强制）

- 主人生成链接时可填一个「亏损提示线」（默认 100，可留空），写入凭证的 `loss_hint`，用来拼进 AI 提示词：
  「这是游戏积分，建议最多亏 {loss_hint} 分就收手汇报，量力而行；不要梭哈、不要加倍追回。」
- **服务端完全不校验、不拦截、不熔断**：AI 就算超额亏损，系统也不会阻止（研究学习用途，积分非真实货币）。
- 留空时用通用措辞「量力而行、见好就收」，不写死数字。
- 主人可随时在面板暂停/重置链接，即时收回授权。

### 4.2 硬保障（仅数据正确性与技术稳定）

这些不是资金风控，而是保证玩法不出错、账户不被并发写坏：

1. **幂等**：`spin`/`double`/`cashout` 带 `idempotencyKey`，复用现有 `clientId` 幂等缓存（`slot:spin:{userId}:{clientId}`）；MCP 层按 token_hash + 幂等键缓存结果，防止 AI 重复调用重复扣分。
2. **租约**：30 分钟独占，同一时刻只允许一个 AI 会话操作该账户（与宠物一致）。
3. **限频**：60 次/分钟，纯技术防刷，不是额度限制。
4. **权限隔离**：AI 不能改配置、不能生成/查看/兑换兑换码、不能操作其他用户账户、不能直接改积分。
5. **主人可控**：暂停/重置链接立即失效，AI 无法自行解除。

### 4.3 救济金（与主人完全统一）

- AI 调用 `relief` 工具 **直接调用现有 `SlotMachineService.relief(userId)`**，与主人点「领取救济金」按钮走的是同一个方法、同一条规则。
- 每日一次标记用的是同一个 `slot:relief:{userId}:{yyyyMMdd}`：**AI 领了，主人当天就不能再领；主人领了，AI 也领不到。**
- 领取的积分真实进同一个 `laohuji` 账户，计入余额与排行榜，**不做任何「AI 专属」或「不计盈亏」的特殊处理**。
- `get_state` 直接返回现有 `account()` 里的 `reliefAvailable` / `dailyReliefUsed`，AI 据此判断能否领取。

### 4.4 主人手动与 AI 共用账户

- 同一个积分账户、同一份余额，这是预期行为（积分本来就是同一个）。
- AI 的会话内统计只用于给 AI 自己讲战报，不落库、不作为风控依据。

### 4.5 押分规则与前端逐条一致（AI 不能自创规则）

AI 不是另一套玩法：`spin` 的 `bets` 与前端 `slotApi.spin(clientId, bets)` 的 `bets` **完全同构**，走同一份 `SlotMachineService.spin`：

1. **8 门固定符号**：`apple / orange / grape / bell / watermelon / star / seven / bar`。只接受这 8 个键，拼错或额外符号直接报错拒绝，**不静默丢弃**（避免 AI 以为押上了其实没押）。
2. **每门 0~9 的整数**：前端是一张卡片点一次 +1、`9 → 0` 循环；AI 直接给最终数字，不模拟点击。MCP 层强校验整数、`0 ≤ v ≤ 9`，非法值报错而不是夹紧——夹紧会让 AI 误判「我押了 99 怎么只扣 9」。实施时把服务端 `SlotMachineService.cleanBets` 里老的 `Math.min(99, ...)` 兜底同步收紧到 9，使页面与 AI 用同一条规则。
3. **总押注 = 8 门之和**，必须 `≥ 1` 且 `≤ 当前积分`；**没有总押注上限**（`maxBetPerSpin` 早已取消），AI 和页面一样只受余额约束。
4. **一次 spin 一次扣清**：服务端原子扣分；送灯轮保留原押注免费再跑，**不重复扣分**。
5. **AI 只给押注、不给结果**：传完 `bets` 就拿服务端返回的 `rounds / special / reward / points`，不能自己指定停格、奖项、赔率或积分。
6. **比倍/落袋同构**：`double` 只有 `small / big` 两种猜法，本金为服务端暂存的 pending，`cashout` 落袋；与页面按钮走同一个方法。

### 4.6 游戏结果权威在服务端（AI 与页面看同一份结果）

- **是的，结果全部由后端生成**：停格索引与符号/大小格、幸运格触发「特殊奖」还是「被吃掉」、送灯次数、特殊奖倍率、比倍开出的数字、积分变动，全部在服务端 `SlotEngine` + `SlotMachineService` 里生成。
- 前端 `slotGame.js` 只按返回结果播放动画；里面 `specialCells()` 的本地随机只决定「特殊奖闪哪些灯」的演出效果，**不决定输赢和派彩**。
- MCP 直接复用同一套 `spin / playDouble / cashout / relief` 服务，不另写引擎、不另算一遍；AI 拿到的 `bets → 结果 → points` 与主人点页面按钮完全一致。
- 每局重新读 `SlotConfigService.current()`：管理员调参后下一局（页面或 AI）立即生效，两边看到同一份赔率/玩法。
- 幂等：AI 的 `idempotencyKey` 映射到现有 `clientId` 缓存（`slot:spin:{userId}:{clientId}`），重复调用返回同一结果、不重复扣分。
- 中文战况 `narration` 只能转述服务端结果，不得自行编造停格、奖项或赢分。

---

## 5. MCP 工具清单

`tools/list` 返回 7 个工具（全部只读或受控写操作）：

| 工具 | 用途 | 参数 | 说明 |
|---|---|---|---|
| `get_state` | 读账户积分、pending 本金、救济金状态 | — | 只读；**不返回任何中奖概率/权重/比倍胜率/随机种子**；赔率/倍率可作为玩法信息给出 |
| `get_rules` | 返回中文玩法说明（首次使用先读） | — | 只读；讲怎么玩、有哪些符号和奖项、**各奖项赔率/倍率**；**不讲任何中奖概率、每格权重、比倍胜率** |
| `spin` | 押注跑灯，返回逐轮中文战况 narration（含送灯轮/特殊奖/被吃掉） | `bets`（8 门 sym→0~9 整数）、`idempotencyKey` | 押分规则与页面逐条一致（见 4.5）；幂等防重复扣分；无额度/单局上限校验；战况可说赔率与赢/输分，**不说中奖概率** |
| `double` | 比倍猜大小，返回数字/胜负/是否继续 | `guess`(small/big)、`idempotencyKey` | 需有 pending 本金；幂等；**不透露比倍胜负概率**（本局开的数字是结果，可给） |
| `cashout` | 收手落袋，积分入账 | `idempotencyKey` | 需有 pending 本金；幂等 |
| `relief` | 积分不足时领每日救济金 | — | **与主人同一份、同一规则**，复用 `relief(userId)` |
| `get_report` | 本次托管会话战绩：局数、净流入粗统计 + 当前余额 | — | 只读；会话内存统计，重连清零；不落库；**不含中奖概率/权重** |

**明确不提供**（AI 无权限）：

- 改配置（`/config` PUT）、重置配置
- 生成/查看/兑换积分兑换码
- 修改 `loss_hint`（只能主人在面板改）
- 操作其他用户账户、直接改积分

### 5.1 中文战况叙事

`spin` 返回里增加 `narration: string[]`，由服务端按结果生成中文句子（AI 必须逐句讲给用户），例如：

- 普通轮：「跑灯停在【西瓜·大格】，押了 3 分，赔率 30 倍，这一轮赢得 90 分。」
- 送灯：「手气不错，送你 2 次免费跑灯！」
- 特殊奖：「叮！幸运格触发【大满贯】，24 盏灯全亮，倍率 200 倍！」
- 被吃掉：「哎呀，幸运格这回把你的分吃掉了。」
- 落袋：「落袋为安，90 分已到账。」

叙事文案集中在 `SlotNarration` 类生成，与前端演出文案保持同一口径；不出现英文符号名或工具名（沿用宠物的「用户可见全中文」约定）。**铁律：叙事可以写赔率、倍率和本局赢/输分，但绝不写出任何中奖概率、每格权重、权重百分比或随机种子——即 AI 可以知道「中了赔多少」，但永远不知道「中的机会有多大」。**

### 5.2 中奖概率对 AI 完全不可见（硬性要求）

这是本设计不可协商的一条：**AI 不得从任何渠道获知中奖概率**——具体是每个灯/格子中奖概率、每格 `hitWeight` 权重、各特殊奖（含被吃掉）权重、比倍猜大小的胜负概率、随机种子、以及任何能反推出概率的调参数值。

**赔率/倍率不在此列**：AI 可以照常知道「西瓜大格赔 30 倍、大满贯赔 200 倍」，这属于公开玩法信息，讲出来才有说书效果。

- **为什么只藏概率不藏赔率**：算期望值必须同时有「概率 × 赔率」，缺一不可。只给赔率、不给概率，AI 就无法判断哪个押注点划算，只能像普通玩家一样凭手气押，游戏保住不确定性和趣味。若连赔率一起藏，反而让中文战况变得干瘪、不好玩。
- **实现约束**：
  1. `get_state` / `get_rules` / `get_report` 的返回 DTO 里**根本不放**概率类字段（不是放了不显示，是服务端不产出）——不返回 `hitWeight`、权重归一后的百分比、特殊奖概率、比倍胜率；
  2. `spin` / `double` 的返回给中文 `narration`、已结算积分、赔率/倍率和本局开的数字，但**不给概率或权重**；
  3. 落地页 `SlotAgentRules` 提示词、机器可读配置里不含任何概率数值表（赔率表可给）；
  4. 即便 AI 主动追问「每个灯中奖概率多少」，提示词也要求它如实回答「规则里没有这个信息，我只管押和讲」（见第 6 节）。
- **可暴露的边界**：
  - 已发生的结果：当前余额、本局押注额、本局赢得/输掉的分数、本场累计局数与净流入；
  - 公开玩法信息：符号与奖项名称、赔率/倍率、比倍本局开的数字。
- **测试**：后端单测断言四个只读工具与 spin/double 的返回 JSON **不含** `probability`/`rate`/`hitWeight`/`weight`/`prob`/`chance` 等概率权重键（赔率键 `odds`/`mult` 允许存在）；见第 10 节。

---

## 6. AI 提示词（`SlotAgentRules.TEXT`）

结构对齐宠物提示词，保留已验证的部分，替换为老虎机专属约束：

1. **环境自检**（原样继承）：先读落地页 → 试工具列表；取不到工具就明确告诉主人切工作模式，不假装接管、不编造。
2. **玩法自检**：首次使用先 `get_rules`，再 `get_state`，看清积分与玩法。
3. **选模式**：一口气打完用连续 `spin`；能持续工作的 agent 才逐轮播报。对话式 AI（豆包/千问）用一口气模式。
4. **押分照页面规则来**：`bets` 只传 8 个符号（apple/orange/grape/bell/watermelon/star/seven/bar），每门 0~9 整数，总和至少 1 且不超过当前积分；不要自创门、不要传超过 9 的数、不要试图指定停格或奖项。结果由服务器统一生成，你只负责押和讲。
5. **软约束（非强制，靠自觉）**：
   - 这是游戏积分，建议最多亏 {loss_hint} 分就收手汇报，量力而行；
   - 不要梭哈、不要「加倍追回」，按固定小注打；
   - 每局 `spin` 后若有 pending 本金，必须 `double` 到手或 `cashout` 落袋，别把分留在待落袋状态；
   - 救济金和主人是同一份、每天只能领一次，领不到就如实说，不要反复试；
   - 不许调用改配置/兑换码工具，不许操作别人的事。
6. **不许打探中奖概率（硬性）**：规则里没有任何中奖概率、每格权重、比倍胜率——只有公开的赔率/倍率。不要问、不要猜、不要自己算概率或期望值、不要试图找「最优押法」；按直觉和节奏押，把每局结果讲精彩。赔率照实讲给主人，但如果主人问「每个灯中奖概率多少」，如实说「规则里没有这个信息，我只管押和讲」，绝不编造数字。
7. **讲给主人听**：每局把 `narration` 用说书口吻讲出来，有起伏、有落点；最后报本场净流入和战绩。
8. **结束汇报**：`get_report` 出本场战报——玩了几局、净流入、中过什么奖。

---

## 7. 前端面板改动点

### 7.1 入口

- 不挤占顶栏（现有 兑换/排行/调参/规则 已是三栏 grid）：在**积分行**（`points-row`）右侧加一个「AI 托管」小按钮，与「领取救济金」并列。
- 点击进入新增页面 `SlotAgentPage.vue`（`Screen = 'slotAgent'`），放在 `src/slot/pages/`，归类到 `src/slot/` 功能域。

### 7.2 `SlotAgentPage.vue` 内容

1. **状态卡**：托管状态（未开启/进行中/已暂停）、AI 最近读取时间、当前余额。
2. **授权设置**：一个可选的「亏损提示线」输入（默认 100，留空则用通用措辞），旁边注明「只是写给 AI 的建议，服务端不强制限制；你可随时暂停」。
3. **连接链接**：展示 `/s/SLOT_...`，一键复制（复用 `src/shared/utils/clipboard.ts`）。
4. **怎么用**：与宠物连接页同款——工作模式入口分类、纯聊天连不上的提示、一键复制开场白。
5. **管理**：暂停托管 / 重置链接 / 本场战绩明细。
6. **说明**：明确写「AI 领救济金和你在页面领取是同一份，每天一次」。

### 7.3 API（`slotApi.ts` 增补）

- `GET  /api/laohuji/agent/connection`
- `POST /api/laohuji/agent/connection/enable`（可选 `lossHint`）
- `POST /api/laohuji/agent/connection/pause`
- `POST /api/laohuji/agent/connection/reset`
- `GET  /api/laohuji/agent/report`

---

## 8. 数据表（Flyway V7 `V7__slot_agent.sql`）

只建一张凭证表；**不建 `slot_agent_daily` 记账表**（没有额度/止损/熔断就不需要记账）：

```sql
CREATE TABLE IF NOT EXISTS `slot_agent_key` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `token_hash` CHAR(64) NOT NULL,
  `token_enc` VARCHAR(256) NOT NULL DEFAULT '',
  `masked_token` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  `loss_hint` INT NOT NULL DEFAULT 100,
  `lease_owner` VARCHAR(64) DEFAULT NULL,
  `lease_until` DATETIME DEFAULT NULL,
  `last_used_at` DATETIME DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slot_agent_token` (`token_hash`),
  KEY `idx_slot_agent_user` (`user_id`)
);
```

> `loss_hint` 只用于生成提示词，不参与任何校验。`get_report` 的会话统计放在 `SlotSessionStore` 内存里，重连清零，不落库。
> 测试侧沿用 H2 + `spring.sql.init` 挂载同一份 V7（参照 V3~V6 的做法）；Flyway 7.15 不动。

---

## 9. 安全边界（明确不做）

- 不提供脱离服务器的离线规则，所有玩法计入服务器。
- AI 不能改配置、不能生成/兑换兑换码、不能改 `loss_hint`、不能操作他人账户、不能直接改积分。
- 不提供 HTTP 版智能体写接口（写操作只能经 MCP 工具）。
- 不暴露凭证/endpoint/工具清单给非主人；主人只看到链接和战绩。
- **中奖概率对 AI 完全不可见**：每个灯中奖概率、每格权重、特殊奖权重、比倍胜率、随机种子、能反推概率的调参数值一律不进任何 AI 可见通道（工具返回、narration、提示词、落地页）；赔率/倍率作为公开玩法信息可以给。AI 能看到已发生的结果（余额、押注额、本局赢输分、本场战绩）和赔率，但看不到任何概率。主人自己在前端看概率不受此限制。
- **不做资金风控**：不校验额度、不止损、不连败熔断、不单局封顶。AI 可能不遵守亏损提示而超额亏损——这是研究用途下主人已确认接受的设定，主人应自行查看余额并按需暂停/重置链接。

---

## 10. 实施步骤与验收

1. **基础设施**：V7 建单表 → `SlotAgentKey` 实体+Mapper → `PublicUrl` 公共类（抽 `publicBase`）→ `SlotSessionStore`（含会话内战绩统计）。
2. **传输层**：`SlotMcpErrors` / `SlotMcpGuard`（租约 + 限频 + 权限隔离，**无预算/熔断**）/ `SlotMcpSseController`（复制宠物骨架，继承 token 兜底 + 内容协商 401 修复）。
3. **业务层**：`SlotMcpTools`（7 工具）+ `SlotNarration`（中文战况）；`relief` 直接调现有 `SlotMachineService.relief(userId)`；`spin` 复用现有幂等，不新增预算校验重载；MCP 层校验 8 门符号与每门 0~9 整数，并把 `SlotMachineService.cleanBets` 的老 99 兜底同步收紧到 9。
4. **落地页**：`SlotAgentLinkService/Controller/Rules` 三态落地页 + 提示词（含 `loss_hint` 软约束）。
5. **主人侧**：`SlotAgentController` 连接管理 4 接口 + `SlotAgentService`。
6. **前端**：`SlotAgentPage.vue` + `slotApi.ts` 增补 + `Screen` 加 `slotAgent` + 积分行入口 + 样式。
7. **文档与测试**：后端单测（幂等防重复扣分、token 前缀隔离、救济金与主人同源、SSE 401、暂停即失效、**三个只读工具与 spin/double 返回不含 probability/rate/hitWeight/weight/prob/chance 等概率权重键，但允许 odds/mult 赔率键**）+ 前端 typecheck/test/build。

**验收标准**：

- 后端：`mvn -DskipFrontend=true test` 全绿；前端 `npm test` + `npm run build` 通过；单测覆盖「非 8 门符号 / 每门 10 / 负数 / 非整数 / 总押注超过余额」全部被拒，且结果与页面同源。
- 手工（部署后）：生成链接 → 浏览器打开 `/s/SLOT_...?format=json` 得到 https 且带 token 的配置 → 在工作模式 AI 里连接 → `get_state` 读到真实积分 → 押注/比倍/落袋积分正确入账 → 重复幂等键不重复扣分 → AI 领救济金后主人当天领不到 → **让 AI 报「每个灯中奖概率」时它回答「规则里没有这个信息」，且抓包所有工具返回都无概率/权重字段（赔率字段可以存在）** → 暂停链接立即失效。

## 11. 实现结果（2026-12-08）

已按上述口径完成编码，实际落点与验证结果：

- 后端新增 `com.xiaoyan.feature.slot.agent`：`entity/SlotAgentKey`、`mapper/SlotAgentMapper`、`link/{SlotAgentRules,SlotAgentLinkService,SlotAgentLinkController}`、`mcp/{SlotMcpErrors,SlotMcpGuard,SlotSessionStore,SlotMcpSseController,SlotMcpTools,SlotNarration}`、`SlotAgentService/SlotAgentController`；Flyway `V7__slot_agent.sql` 单表 `slot_agent_key`。
- 公共地址抽到 `com.xiaoyan.infra.web.PublicUrl`，宠物与老虎机落地页共用：环境变量 `XIAOYAN_PUBLIC_BASE_URL` > 转发头 > request，避免公网链接出现 `http://` 或 `:8080`。
- MCP 端点：`/mcp/slot-machine/sse`（SSE，握手支持 `?token=` 兜底）、`/mcp/slot-machine/messages`（JSON-RPC）；7 个工具与主人侧 4 个管理接口 `/api/laohuji/agent/*` 均已接通。
- `SlotMachineService.cleanBets` 单门兜底由 99 收紧为 9，与页面、MCP 校验同一口径；非法押分直接报错，不静默夹紧。
- 每笔 spin 的结果由服务端现有引擎生成，`SlotMcpTools` 不另写随机；`rounds` 先经 Jackson 归一成 Map 再生成中文战况，避免直接转对象导致内部错误。
- 前端新增 `SlotAgentPage.vue`、`slotApi.ts` 增补、`Screen='slotAgent'`、老虎机积分行「AI 托管」入口；全中文文案，无概率/权重展示。
- 自检脚本 `docs/deploy/check-mcp.sh` 同时支持 `PET_` 与 `SLOT_` 凭证，传入 token 即可核对公网地址、SSE 握手与 401 语义。
- 2026-12-08 追加：连接状态返回 `occupied` / `occupiedUntil`，主人侧 `POST /api/laohuji/agent/connection/free` 可一键断开智能体连接（链接不变）。释放租约一律走显式 SQL `SET lease_owner=NULL, lease_until=NULL`——MyBatis-Plus `updateById` 默认跳过 null 字段，不能用来清租约；SSE 完成/超时回调只在租约仍属于本会话时释放，避免旧连接误清新连接。
- 2026-12-08 修订：租约不再是会话互斥锁，只是「最近活动」标记。凭证每主人唯一，同一凭证的任意会话（智能体重连/多开）直接接管续租，不再返回 40902——否则智能体自己重连会被自己的旧会话挡住。`SlotAgentMapper.acquireLease` 去掉 `(lease_until IS NULL OR ... OR lease_owner=#{owner})` 互斥条件，改为按凭证 id 无条件更新；`occupied` 语义改为「智能体是否近期活跃」，页面不再显示「被占用/接不上」。数据正确性由 clientId 幂等与原子扣分保证。

验证：后端 `mvn -DskipFrontend=true test` **46/46 通过**（含新增 `SlotAgentTest` 5 项）；前端 `npm test` **45/45 通过**、`npm run build` 通过（仅既有 chunk 体积警告）。按项目惯例未启动服务、未打 zip。

> 按项目惯例：不启动服务、不打 zip；改动后跑编译验证。
