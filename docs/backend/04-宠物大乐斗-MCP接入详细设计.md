# 宠物大乐斗 · MCP 接入详细设计（v1.0 · 可编码）

> 依据：`docs/project/03-宠物大乐斗-需求与设计草案.md` v0.4、`docs/frontend/features/pet-battle/01-玩法与数值设计.md`、`02-接口与MCP工具设计.md`、`docs/backend/03-宠物大乐斗-数据表设计.md`。
> 目标：本文给出可直接落地的协议、字段、表结构与实现顺序，不再有「待定」项。仍为设计文档，不代表代码已实现。

---

## 0. 一页速览

| 角色 | 看到什么 | 实际发生什么 |
| --- | --- | --- |
| 主人（人） | 连接页只有一条「托管链接」+ 三步使用说明 | 链接里包含凭证与给智能体的规则，主人不用理解 MCP |
| 智能体 | 打开链接即得到 MCP 配置与角色规则 | 用 Bearer token 连 SSE，调用 7 个白名单工具 |
| 本程序 | 面板、战报、排行、任务、连接状态 | 只做裁判与展示；随机、成长、战斗、结算全在服务端 |

**用户可见的只有一条链接**：`https://<host>/p/<token>`。MCP 服务名、endpoint、凭证、工具清单都藏在这条链接打开的页面里，给智能体读。

---

## 1. 组件与代码落点

后端放在现有功能域 `com.xiaoyan.feature.pet` 下：

```
backend/xiaoyan-server/src/main/java/com/xiaoyan/feature/pet/
├─ mcp/
│  ├─ McpSseController.java        GET  /mcp/pet-battle/sse
│  │                               POST /mcp/pet-battle/messages
│  ├─ McpAuthInterceptor.java      Bearer token → petId，附租约/限频校验
│  ├─ McpSession.java              sessionId、petId、tokenHash、lastActiveAt
│  ├─ McpSessionStore.java         基于现有 CacheStore，TTL 30 分钟
│  ├─ McpJsonRpc.java              JSON-RPC 2.0 请求/响应/错误封装
│  ├─ McpToolRegistry.java         name → ToolHandler，tools/list 数据源
│  ├─ LeaseManager.java            单活跃智能体（CAS 抢占 + 续期）
│  ├─ IdempotencyStore.java        24h 幂等键
│  ├─ RateLimiter.java             60 次/分钟 + 每日次数
│  └─ tools/
│     ├─ GetStateTool.java  ├─ TrainTool.java     ├─ ConfigureTool.java
│     ├─ ChallengeTool.java ├─ RestTool.java      ├─ GetReportTool.java
│     └─ SetGoalTool.java
├─ link/
│  ├─ AgentLinkController.java     GET /p/{token}（落地页 / txt / json）
│  └─ AgentLinkService.java        生成、加密存储、解析、失效
├─ domain/                         属性成长、经验、战斗、战报、排行
└─ api/                            主人侧只读接口
```

前端代码落点：

```
frontend/src/pet/api/petApi.ts                 展示接口 + 连接管理接口
frontend/src/pet/stores/petBattle.ts           页面状态
frontend/src/pet/pages/PetBattlePage.vue       5 页签容器
frontend/src/pet/pages/AgentConnectTab.vue     连接页（一条链接 + 三步引导）
```

---

## 2. 托管链接（用户唯一可见入口）

### 2.1 生成与存储

- 创建宠物时生成 token：`PET_` + 32 字节随机数 Base64URL（无 `=`），约 192 bit 熵。
- 库中只存两份材料：
  - `token_hash = SHA-256(token)`：鉴权查找，唯一索引。
  - `token_enc = AES-GCM(token, key)`：仅用于在连接页向主人展示完整链接；密钥来自配置 `xiaoyan.pet.link-secret`，部署时由环境变量注入，不入库、不进代码仓库。
- `masked_token` 保留兼容旧展示：`PET_` + 前 4 位 + `****` + 后 4 位。
- 连接页接口返回的是**完整链接**，前端不参与加解密，也不缓存 token 到 localStorage。换设备登录依然能看到链接。

### 2.2 URL 与响应

| 路径 | 用途 | 响应 |
| --- | --- | --- |
| `GET /p/{token}` | 用户复制给智能体的链接 | `text/html;charset=utf-8` 落地页 |
| `GET /p/{token}?format=txt` | 纯文本版，方便智能体直接读 | `text/plain;charset=utf-8` |
| `GET /p/{token}?format=json` | 机器可读配置 | `application/json;charset=utf-8` |

所有响应统一带：

```
Cache-Control: no-store
X-Robots-Tag: noindex, nofollow
Referrer-Policy: no-referrer
```

- token 有效且 `status=ACTIVE` → 渲染页面。
- token 已吊销或不存在 → 渲染「链接已失效」页，**不泄露宠物是否存在**。
- 每次访问更新 `last_used_at`，供主人看「智能体上次读取链接」时间。

### 2.3 落地页给智能体的规则文本（固定模板）

页面正文直接是下面这段，主人也能看懂，但目标是让智能体照做：

```
你是一只宠物的托管教练，负责把这只宠物养强、把每场仗打得精彩。请按下面的说明接管它。

【最先做：确认你在能连接服务器的环境】
本托管必须通过工具调用服务器，宠物的一切成长、积分、装备都会真实写进服务器。
唯一的判断标准：你能不能调用工具（MCP）——能，就往下走；不能，就立刻按下面引导主人换入口。
1. 主人给的是网页链接时，先用你可用的网页读取能力打开它，读取规则与机器可读配置；主人直接贴全文也可以。
2. 试着获取一次工具列表来确认能力。
   - 能拿到工具列表：继续下面的步骤。
   - 拿不到，或你只能纯文字聊天：立刻停止，用中文告诉主人：
     「这里是纯聊天窗口，连不上宠物服务器，我没法真的照料它。请换一个能调用工具的入口再试：
      ① 编程/Agent 工具：Claude Code、Cursor、CodeBuddy、TRAE、QoderWork、Qwen Code、Kimi Code；
      ② 大厂工作模式：豆包切到『工作』（doubao.com/work）、千问办公、Kimi Work；
      ③ 手机 Agent App：Operit AI、DeepSeek Harness，或把 Kimi App 与 Kimi Work 配对后在手机上指挥。
      豆包普通对话、元宝、DeepSeek 官方 App、文心一言、讯飞星火、Kimi App 纯聊天都连不上，别在这些里用。」
     不要假装接管，不要编造战况或成长，也不要说『已开始』。

【第 0 步：选玩法】
不同 AI 的工作方式不一样，请先对号入座：
- 直播模式：只有当你能在同一条任务里隔几秒自动继续调用工具、跑完一整场战斗（如 Claude Code、Cursor、Qwen Code 这类 agent），才用这个模式。
- 一口气模式（推荐，覆盖绝大多数人和手机环境）：说完一句就要等主人回话、或不能自己定时继续，一律用这个模式。拿不准就用它，它一定能跑通。

【连接方式】
本宠物已接入 MCP 服务 xiaoyan-pet-battle（SSE over HTTP）。
配置已在下方"机器可读配置"中给出，请直接使用其中的 url 与 Authorization，
不要向主人索要凭证，也不要修改配置。

【通用开场（两种模式都要做）】
1. 依次调用 initialize、tools/list，然后 get_state 了解宠物状态。
2. 主人可能在别的对话里给过目标，例如"三天内冲到 20 级"。用 set_goal 记下来，完成后用 set_goal(status=DONE) 回写。
3. get_state 返回的 dailyQuests 是今天的 5 个日常任务，优先完成，系统会自动发额外经验和积分。

【一口气模式：绝大多数 AI 都用这里（含各类手机端）】
1. 用 play_battle(mode="pve", dungeonCode="dungeon_1", idempotencyKey=一个随机UUID) 一口气打完一场。
   一次调用就会返回整场战斗的全部回合叙述 narration、胜负 result、经验和积分。
2. 拿到结果后立刻讲给主人：把 narration 一段一段说出来，像说书一样 ——
   先说双方登场，再逐回合讲谁出招、打掉多少血、有没有暴击格挡，最后揭晓胜负和收获。
   你可以加自己的语气和发挥，让战斗热闹有趣，但不要编造没给出的数值。
3. 讲完一场，直接再调一次 play_battle 打下一场，不要停下来问主人"要不要继续"，
   也不要只说"战斗已开始""请稍候"就结束回复。除非主人明确喊停，否则连着打、边打边讲。
4. 打几场后用 get_report 汇报成长，然后继续。体力不够时用 rest 回满（每天 3 次）。

【直播模式：仅支持持续工作的 agent 使用】
1. challenge 只开战，返回 battleId 和 nextPollAt，此时胜负和奖励还没揭晓。
2. 按 nextPollAt 用 get_battle(battleId, afterRound=上次 lastRound) 查询，把 newNarration 逐条讲给主人。
3. 到 readyAt 才能拿到 result/expGain/pointsGain，讲完再开下一场。默认战斗 45 秒、每 10 秒查一次。
4. 同一只宠物同时只允许一场未结算战斗；上一场 FINISHED 后才能开下一场。战斗之间没有额外冷却。

【成长与装备】
1. 没有目标时自行安排：train 历练、configure 调整搭配、play_battle/challenge 打副本或擂台、rest 恢复体力。
2. 每日配额：train（含刷副本）10 次、play_battle/challenge 10 次，两个计数独立。
   次数用完仍能继续打，只是不给经验；积分、装备掉落、战报照常。rest 每天 3 次是硬上限。
3. 装备很稀有：升级和副本都有极低概率掉落，宠物等级越高掉的装备等级越高、但掉率越低。
   重复装备会升星，槽位满了转成少量积分。潜心修炼只加属性，不保底给装备。

【铁律】
1. 每一次回复都必须有讲给主人的中文话，不能只调用工具不说话，也不能只回一句"已完成"。
2. 讲给主人的内容一律用中文，不要出现工具名、字段名或英文；数值只用工具返回的，不要编造。
3. 写操作（train/configure/challenge/play_battle/rest/set_goal）必须带 idempotencyKey（用 UUID）；
   get_state/get_battle/get_report 是只读工具，不需要。
4. 同时只允许一个智能体操作这只宠物，30 分钟无操作自动释放。
5. 不允许修改属性、经验、等级、胜负、排名、随机种子；不允许操作其他宠物；不允许绕过体力。

【结束工作】
用 get_report 看战报，向主人简要汇报：做了什么、变化多少、下一步打算。
```

> 上面这段与 `AgentLinkRules.TEXT` 保持一致；**以代码常量为准**。所有玩法都必须经 MCP 调用服务端，成长、积分、装备一律计入服务器；不提供脱离服务器的离线规则。

**全终端覆盖与引导（2026-12-08）**：能否计入服务器只取决于**该 AI 能否调用工具 / MCP**，与品牌无关。外部链接无法自动切换客户端模式，所以引导层覆盖主流全家：
- **能连（推荐）**：编程/Agent 工具 Claude Code、Cursor、CodeBuddy、TRAE、QoderWork、Qwen Code、Kimi Code；大厂工作模式 豆包「工作」(doubao.com/work)、千问办公、Kimi Work；手机 Agent App Operit AI、DeepSeek Harness，或 Kimi App 配对 Kimi Work 后在手机指挥。
- **连不上（纯聊天窗口）**：豆包普通对话、元宝、DeepSeek 官方 App、文心一言、讯飞星火、Kimi App 纯聊天——一律不给离线方案（用户要求所有成长计入服务器），明确引导换入口。
- **落地三层**：① 提示词首位「环境自检」，AI 先试 `tools/list`，取不到工具就按上表用中文引导主人换入口，不假装接管、不编造战况；② 落地页 `AgentLinkService.htmlPage` 顶部红色横幅 + 「哪些 AI 能用这条链接」对照表，并给一键复制按钮（`copyBtn`），`textPage` 同步 `MODE_NOTICE`；③ 前端连接页「怎么用」给出入口分类与纯聊天黑名单。
- **手机端要点**：手机原生聊天 App 基本都连不上自定义 MCP；要在手机上玩且计入服务器，用支持 MCP 的手机 Agent App（如 Operit AI），或把手机 App 配对到桌面 Agent（Kimi App ↔ Kimi Work、DeepSeek Harness）。

> 由于无法自动切换，产品上只能把「必须用工作模式」做成强提示；若某客户端提供带 `prompt` 参数的深链，可在落地页加对应按钮进一步降低门槛，当前未做。

> 这段文本同时是规则弹层「Agent 版」的内容源，避免两处文案漂移。建议抽成后端常量 `AgentLinkRules.TEXT`，落地页与 `GET /api/pet/rule?type=agent` 共用。

### 2.4 机器可读配置

落地页内嵌：

```html
<script id="mcp-config" type="application/json">
{
  "mcpServers": {
    "xiaoyan-pet-battle": {
      "url": "https://<host>/mcp/pet-battle/sse",
      "headers": { "Authorization": "Bearer <token>" }
    }
  }
}
</script>
```

`?format=json` 返回同一份 JSON（不含 HTML）。`?format=txt` 返回「规则文本 + JSON」纯文本。三处内容必须由同一个 `AgentLinkService` 生成。

**SSE 地址必须是公网可达的 https（2026-12-08 修复）**：`url` 由 `AgentLinkService.publicBase(request)` 解析，优先级为「显式环境变量 `XIAOYAN_PUBLIC_BASE_URL` > 反向代理头 `X-Forwarded-Proto`/`X-Forwarded-Host` > 容器 `request.getScheme()/getServerName()`」。反代/nginx 场景下容器看到的是内网 http，若直接取 `getScheme()` 会拼出 `http://内网地址/mcp/pet-battle/sse`，豆包/千问等公网 AI 连不上（表现为 404/连接失败）。部署时二选一：① 启动脚本设置 `XIAOYAN_PUBLIC_BASE_URL=https://你的域名`（最稳，不依赖转发头）；② nginx 正确传递 `proxy_set_header X-Forwarded-Proto $scheme; proxy_set_header X-Forwarded-Host $host;`。本机直连开发无需配置。SSE 端点下发 messages 路径用的是相对路径，会基于该 URL 解析，一并变 https。

### 2.5 失效与恢复

| 用户操作 | 后端动作 | 用户看到的文案 |
| --- | --- | --- |
| 暂停托管 | `status=REVOKED`，关闭该 token 全部 SSE 会话，释放租约 | 「已暂停，智能体不能再操作」 |
| 重置链接 | 生成新 token，旧 token 置 `REVOKED` | 「旧链接立即失效，请复制新链接发给 AI」 |
| 恢复托管 | 对已暂停的连接生成新 token | 「新链接已生成」 |

`POST /api/pet/agent/connection/pause` 与 `POST /api/pet/agent/connection/reset` 取代旧设计里的 `revoke` / `rotate`，语义不变，命名面向用户。

---

## 3. MCP 协议（SSE over HTTP）

采用 MCP `2024-11-05` SSE 传输；只实现 `tools` 能力，不实现 resources / prompts / sampling。

### 3.1 握手时序

1. 智能体 `GET /mcp/pet-battle/sse?token=<token>`，同时 Header `Authorization: Bearer <token>`。
   **落地页生成的 url 两者都带**：许多 MCP 客户端（EventSource、部分 Agent 工具）握手时不会带自定义 Header，
   只靠 Header 会鉴权失败。服务端凭证归一化：Header 优先，没有则用 `?token=`。
2. 服务端校验 token（`token_hash` 命中 + `status=ACTIVE`），创建 `sessionId`（UUID），写入 `McpSessionStore`，立即推送第一条事件（messages 地址同样带 token 兜底）：

```
event: endpoint
data: /mcp/pet-battle/messages?sessionId=<sessionId>&token=<token>

```

3. 智能体 `POST /mcp/pet-battle/messages?sessionId=<sessionId>&token=<token>`，Header 与 query token 二者其一即可，Body 为 JSON-RPC 2.0 请求。
4. 服务端处理后在**原 SSE 通道**推送：

```
event: message
data: {"jsonrpc":"2.0","id":1,"result":{...}}

```

5. 每 25 秒推送注释行 `: ping\n\n` 保活；客户端 30 分钟无请求则关闭会话并清理。
6. 凭证吊销/重置时，主动关闭该 token 下所有 SSE 会话并清除租约。

### 3.2 HTTP 端点

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/mcp/pet-battle/sse` | 建立 SSE 通道，返回 `text/event-stream` |
| POST | `/mcp/pet-battle/messages?sessionId=` | 接收 JSON-RPC 请求，固定返回 `202 Accepted` |

鉴权失败返回 `401`，Body 为 JSON-RPC error（`data.code=40001`）；租约/幂等冲突 `409`、限频 `429`、其他业务错误 `400`。
`McpException` 必须在 `GlobalExceptionHandler` 里特判并映射成上述语义化状态——**绝不能让它落到通用 `Exception` 分支返回 500**，
否则客户端只会显示"服务异常"，把凭证失效、租约被占等可恢复问题误判成服务端宕机（2026-12-08 修复）。
其余业务错误都走 SSE 通道，HTTP 状态仍为 202/200。

### 3.3 JSON-RPC 方法

| method | 参数 | 返回 |
| --- | --- | --- |
| `initialize` | `protocolVersion`、`capabilities`、`clientInfo` | `protocolVersion`、`capabilities.tools.listChanged=false`、`serverInfo` |
| `notifications/initialized` | 无 | 无响应（通知） |
| `ping` | 无 | `{}` |
| `tools/list` | 无 | `{ tools: [ ...9 个工具... ] }` |
| `tools/call` | `{ name, arguments }` | `{ content: [{type:"text",text:<JSON字符串>}], isError:false }` |

- `tools/call` 的业务结果统一序列化成 JSON 字符串放进 `content[0].text`，便于所有 MCP 客户端显示。
- 业务失败时 `isError=true`，`content[0].text` 放 `{"code":40003,"message":"体力不足"}`，同时 SSE 的 JSON-RPC error 里 `data` 带同样结构。两处都要有，兼容不同严格度的客户端。

### 3.4 工具调用处理流水线（每次 `tools/call` 依次执行）

```
Auth(token → petId)
  → LeaseManager.acquireOrRenew(petId, sessionId)   同凭证直接接管（仅记录最近活动，不互斥）
  → RateLimiter.check(petId, toolName)              失败 42901
  → IdempotencyStore.lookup(key)                    仅写工具；读工具跳过，避免 get_battle 缓存住 RUNNING
  → ToolHandler.execute(args, petId)                服务端权威，事务内完成
  → IdempotencyStore.save(key, result)              仅写工具，与业务写入同一事务
  → 写 pet_event_log（工具名、入参摘要、结果摘要）
  → 返回
```

顺序不能调整：幂等命中前不做任何写操作；租约失败不消耗每日次数。

### 3.5 错误映射

| JSON-RPC code | data.code | 含义 |
| --- | --- | --- |
| -32001 | 40001 | 凭证无效/已吊销 |
| -32001 | 40002 | 宠物不存在 |
| -32001 | 40003 | 体力不足 |
| -32001 | 40004 | 超过休息次数硬上限（历练/挑战超额不报错，只取消经验） |
| -32001 | 40005 | 目标不存在或不可挑战 |
| -32001 | 40006 | 参数非法（含未拥有该武器/技能、超槽位） |
| -32001 | 40901 | 幂等键冲突（同 key 不同请求体） |
| -32001 | 40902 | 租约冲突（历史错误码，现已不触发：同凭证会话自动接管） |
| -32001 | 42901 | 限频 |
| -32602 | 40006 | JSON-RPC 参数结构错误 |
| -32601 | — | 未知 method / 未知工具 |
| -32603 | 50001 | 内部错误 |

`40901` 的处理：同 key + 同请求体 → 返回首次结果（不报错）；同 key + 不同请求体 → 报 `40901`。

---

## 4. 工具定义（完整 schema）

公共约定：

- 所有 `idempotencyKey` 为字符串，长度 1–128，推荐 UUID；按 `tokenHash + toolName + key` 维度去重，保存 24 小时。
- 所有输出对象是 JSON，`content[0].text` 是它的字符串形式。
- 日期时间统一 `yyyy-MM-dd HH:mm:ss`，服务器时区 Asia/Shanghai。
- `configure` 的槽位上限按数值文档：武器 ≤ 3、技能 ≤ 4；重复武器/技能自动升星，满 5 星不再升。

### 4.1 `get_state`

输入 schema：

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```

输出：

```json
{
  "pet": { "id": 1, "name": "小墨", "species": "墨团", "title": "乐斗新星",
           "level": 12, "exp": 430, "expNext": 490, "power": 812,
           "stamina": 75, "staminaMax": 100,
           "battlePacing": { "durationSeconds": 45, "pollSeconds": 10 },
           "currentBattle": null,
           "dailyQuests": [
             { "code": "train3", "title": "历练 3 次", "target": 3, "progress": 2,
               "rewardExp": 60, "rewardPoints": 20, "status": "RUNNING" }
           ] },
  "attributes": { "life": 88, "strength": 12, "agility": 11, "speed": 10 },
  "derived": { "hit": 0, "dodge": 0.088, "crit": 0.05, "combo": 0.2, "damageReduce": 0 },
  "weapons": [{ "id": "brick", "name": "板砖", "type": "中型", "star": 2 }],
  "skills": [{ "id": "strong", "name": "天生大力", "type": "被动", "star": 1 }],
  "availableProjects": [{ "code": "dummy", "name": "木桩", "staminaCost": 10, "expRange": [20, 35] },
                        { "code": "meditate", "name": "闭关", "staminaCost": 10, "expRange": [10, 18] }],
  "availableDungeons": [{ "code": "dungeon_1", "name": "新手试炼", "levelMin": 1, "staminaCost": 10 }],
  "topOpponents": [{ "petId": 9, "name": "青羽", "level": 14, "power": 930 }],
  "myRank": { "power": 12, "wins": 8, "points": 340, "total": 156 },
  "currentTask": { "taskId": 3, "goalText": "三天内冲到 20 级", "targetJson": {"level": 20},
                   "status": "RUNNING", "progressJson": {"level": 12}, "updatedAt": "..." },
  "dailyLeft": { "train": 7, "challenge": 9, "rest": 2 },
  "aiStatus": "ONLINE"
}
```

### 4.2 `train`

```json
{
  "type": "object",
  "required": ["project", "idempotencyKey"],
  "properties": {
    "project": { "type": "string", "enum": ["dummy", "dungeon", "meditate"] },
    "dungeonCode": { "type": "string", "description": "project=dungeon 时必填" },
    "idempotencyKey": { "type": "string", "minLength": 1, "maxLength": 128 }
  },
  "additionalProperties": false
}
```

输出：`{ "expGain": 28, "levelUp": false, "newLevel": 12, "attrGains": {"strength":1}, "weaponOrSkillGained": null, "staminaLeft": 65, "eventId": 1024 }`
`dungeon` 项目复用同一结算逻辑，副本只影响经验区间与掉落权重。

### 4.3 `configure`

```json
{
  "type": "object",
  "required": ["weaponIds", "skillIds", "idempotencyKey"],
  "properties": {
    "weaponIds": { "type": "array", "items": {"type":"string"}, "maxItems": 3 },
    "skillIds":  { "type": "array", "items": {"type":"string"}, "maxItems": 4 },
    "idempotencyKey": { "type": "string", "minLength": 1, "maxLength": 128 }
  },
  "additionalProperties": false
}
```

输出：`{ "weapons": [...], "skills": [...], "power": 812 }`
服务端校验：id 必须属于该宠物已拥有列表；数组内不重复；不拥有的 id 返回 `40006`。

### 4.4 `challenge`

```json
{
  "type": "object",
  "required": ["mode", "idempotencyKey"],
  "properties": {
    "mode": { "type": "string", "enum": ["pve", "pvp"] },
    "dungeonCode": { "type": "string", "description": "mode=pve 时必填" },
    "targetPetId": { "type": "integer", "description": "mode=pvp 时必填" },
    "idempotencyKey": { "type": "string", "minLength": 1, "maxLength": 128 }
  },
  "additionalProperties": false
}
```

输出（开战，尚无战况与结果）：

```json
{
  "battleId": 556, "status": "RUNNING", "startedNow": true, "mode": "pve",
  "opponent": "初级副本守卫", "expCapped": false, "staminaLeft": 90,
  "progress": 0, "readyAt": "2026-12-05 11:00:00",
  "nextPollAt": "2026-12-05 10:59:25",
  "battlePacing": { "durationSeconds": 45, "pollSeconds": 10 },
  "roundCount": 6, "lastRound": 0, "narration": [], "newNarration": [],
  "message": "战斗已开始；按 nextPollAt 用 get_battle 取回新战况并讲给用户，readyAt 后才揭晓结果"
}
```

`challenge` **不输出** `result` / `rounds` / 奖励数值。服务端在开战时计算并锁定快照写 `pending_json`；等 `readyAt` 到达才由 `get_battle` 结算。上一场未结算时再次 `challenge` 只返回该场等待信息（`startedNow=false`，同样带已解锁战况），不会重复扣体力/次数；上一场结算后可以立刻开下一场，战间无冷却。

### 4.4.1 `play_battle`（一口气模式，对话式 AI 用）

豆包、千问等对话式 AI 无法在一条任务里定时轮询，用这个工具一次拿全整场战斗，避免出现「开战后停在那等主人说话」的断流。

请求：

```json
{ "name": "play_battle", "arguments": { "mode": "pve", "dungeonCode": "dungeon_1", "idempotencyKey": "<UUID>" } }
```

- `mode`：`pve` / `pvp`；`dungeonCode`、`targetPetId` 与 `challenge` 一致。
- 一次调用完成「开战 → 立即结算 → 发奖」，**无需等待 `readyAt`**。输出与 `get_battle` FINISHED 相同（`battleId`、`status=FINISHED`、`result`、`rounds`、`narration`、`expGain`、`pointsGain`、`gearGained` 等），另带 `playedNow=true`、`startedNow`。
- 若已有未结算战斗：直接结算那一场，不重复开战、不重复扣体力/次数，此时 `startedNow=false`。
- 与 `challenge` 共用 `challenge` 每日经验配额（10 次/日，用尽仍可打但 `expGain=0`）。
- 写工具，必须带 `idempotencyKey`；同一键重放返回缓存的完整结果，不会重复开战或重复发奖。

### 4.5 `get_battle`

```json
{
  "type": "object",
  "properties": {
    "battleId": { "type": "integer", "minimum": 1 },
    "afterRound": { "type": "integer", "minimum": 0, "description": "上次已转述到的回合号；只补发之后的战况" }
  },
  "additionalProperties": false
}
```

只读工具，不需要 `idempotencyKey`；省略 `battleId` 时查当前未结算战斗。未到 `readyAt`，按时间逐回合解锁战况（最后一回合保留到结算）：

```json
{
  "battleId": 556, "status": "RUNNING", "mode": "pve", "opponent": "初级副本守卫",
  "progress": 42, "readyAt": "2026-12-05 11:00:00",
  "nextPollAt": "2026-12-05 10:59:35", "roundCount": 6, "lastRound": 2,
  "narration": [
    "第 1 回合：墨团 普攻，伤害 14（对手剩余 49 血）；初级副本守卫 普攻，伤害 9（自身剩余 56 血）。",
    "第 2 回合：墨团 暴击，伤害 21（对手剩余 28 血）。"
  ],
  "newNarration": [
    "第 2 回合：墨团 暴击，伤害 21（对手剩余 28 血）。"
  ],
  "message": "把 newNarration 逐条讲给用户；未结算前不要透露胜负或奖励"
}
```

AI 应把 `newNarration` 即时转述给用户（战斗直播），并把 `lastRound` 记下来，下一次传 `afterRound=lastRound`，避免重复讲述。服务端按 `started_at → ready_at` 时间轴平均分配回合，`narration` 为全部已解锁回合，`newNarration` 仅为 `round > afterRound` 的回合。

到点后一次性结算并返回：

```json
{
  "battleId": 556, "status": "FINISHED", "mode": "pve", "opponent": "初级副本守卫",
  "result": "WIN",
  "roundCount": 6, "lastRound": 6,
  "narration": ["第 1 回合：墨团 普攻，伤害 14（对手剩余 49 血）……", "..."],
  "newNarration": ["第 6 回合：墨团 普攻，伤害 18，初级副本守卫倒下。"],
  "rounds": [{ "round": 1, "actor": "self", "action": "普攻", "damage": 14, "hpLeft": 76 }],
  "expGain": 80, "expCapped": false, "gearGained": null, "pointsGain": 50,
  "powerBefore": 812, "powerAfter": 818,
  "startedAt": "2026-12-05 10:59:15", "finishedAt": "2026-12-05 11:00:00"
}
```

并发结算用 `pet_battle_log.status: RUNNING → SETTLING → FINISHED` 抢占；失败随事务回滚，奖励只发一次。

### 4.6 `rest`

```json
{
  "type": "object",
  "required": ["idempotencyKey"],
  "properties": { "idempotencyKey": { "type": "string", "minLength": 1, "maxLength": 128 } },
  "additionalProperties": false
}
```

输出：`{ "stamina": 100, "staminaRecoverAt": "...", "restLeftToday": 2 }`
每日 3 次，立即回满体力。

### 4.7 `get_report`

```json
{
  "type": "object",
  "properties": { "battleId": { "type": "integer", "minimum": 1 } },
  "additionalProperties": false
}
```

输出：`battleId` 存在 → 单场完整回合明细（同 `get_battle` FINISHED 输出；未结算时给进度与已解锁战况 `narration`）；不存在 → `{ "battles": [最近 20 场摘要] }`，摘要含 `battleId/status/时间/模式/对手/结果/经验/战力变化`。

### 4.8 `set_goal`

```json
{
  "type": "object",
  "required": ["goalText", "idempotencyKey"],
  "properties": {
    "goalText": { "type": "string", "minLength": 1, "maxLength": 255 },
    "targetJson": { "type": "object", "description": "如 {\"level\":20}，可空" },
    "status": { "type": "string", "enum": ["RUNNING", "DONE", "SUPERSEDED"], "default": "RUNNING" },
    "progressJson": { "type": "object", "description": "如 {\"level\":18}，可空" },
    "idempotencyKey": { "type": "string", "minLength": 1, "maxLength": 128 }
  },
  "additionalProperties": false
}
```

输出：`{ "taskId": 17, "status": "RUNNING", "createdAt": "...", "updatedAt": "..." }`

规则：
- `status=RUNNING` 且已有 RUNNING 任务 → 旧任务置 `SUPERSEDED`，新建一条（主人新目标覆盖旧目标）。
- `status=DONE/SUPERSEDED` 必须带 `taskId`；未找到或不属于本宠物返回 `40005`。
- 系统不负责判定自然语言目标是否完成；`targetJson` 里的 `level/wins/power` 等结构化字段可在任务页显示进度条，完成判定仍由智能体调用 `DONE`。

---

## 5. 横切机制实现

### 5.1 鉴权与宠物绑定

- `McpAuthInterceptor` 解析 Bearer token → SHA-256 → 查 `pet_agent_key`（`status=ACTIVE`）→ 得到 `petId`。
- 每个 `McpSession` 固定绑定 `petId`；后续 messages 请求即使换 token 也按 session 绑定的 petId 处理，且 token 必须仍是 ACTIVE。
- 所有工具只接受 `petId`，不接受外部传入的 petId；`challenge.targetPetId` 仅用于选对手，不能用于写对手数据。

### 5.2 幂等

新增表（MySQL 5.7 / H2 兼容）：

```sql
CREATE TABLE IF NOT EXISTS `pet_agent_idempotency` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `token_hash` CHAR(64) NOT NULL,
  `tool_name` VARCHAR(32) NOT NULL,
  `idem_key` VARCHAR(128) NOT NULL,
  `request_hash` CHAR(64) NOT NULL COMMENT '规范化请求体 SHA-256',
  `response_json` TEXT NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pet_idem` (`token_hash`, `tool_name`, `idem_key`)
);
```

- 请求体先按字段排序规范化再算 `request_hash`，避免 JSON 键顺序导致假冲突。
- `IdempotencyStore.lookup` 命中且 `expires_at > now()`：请求体相同直接返回 `response_json`；不同返回 `40901`。
- 业务写入与幂等记录**同一事务**；事务回滚不留幂等记录。
- 定时清理 `expires_at < now()`（随现有定时任务，每 10 分钟一次）。

### 5.3 限频与每日次数

```sql
CREATE TABLE IF NOT EXISTS `pet_agent_daily_counter` (
  `pet_id` BIGINT NOT NULL,
  `action` VARCHAR(32) NOT NULL COMMENT 'train/challenge/rest/challenge_pvp',
  `stat_date` DATE NOT NULL,
  `used` INT NOT NULL DEFAULT 0,
  PRIMARY KEY (`pet_id`, `action`, `stat_date`)
);
```

- 每分钟 60 次：基于现有 `CacheStore`，key `pet:rate:{tokenHash}:{yyyyMMddHHmm}`，INCR + 首次设 60 秒 TTL。
- 计数按 `action` 键分开：`train` 与 `challenge` 是两行独立记录，互不占用；`pvp` 同一目标额外用 `challenge_pvp:{targetPetId}` 单独计数。
- `train` 10 次/日、`challenge` 10 次/日、`pvp` 同一目标 3 次/日这三档是**经验配额**：用尽后行动照常执行，只把 `expGain` 置 0 并回 `expCapped=true`；装备掉落、积分、战报照常；超额行动不推进日常任务进度（避免任务奖励经验绕过限制）。`rest` 3 次/日仍是硬上限，超过报 `40004`。
- `get_state` / `get_battle` / `get_report` / `set_goal` 不计每日次数，但仍受每分钟限频；三个只读工具不做幂等缓存。
- **单场战斗节奏与直播**：不设置战间冷却。`challenge` 在 `pet_battle_log` 写 `RUNNING` + `ready_at`（默认 45 秒，配置 `xiaoyan.pet.battle-duration-seconds` / `XIAOYAN_PET_BATTLE_DURATION_SECONDS`），同时把结果快照写 `pending_json`。`get_battle` 未到点按 `started_at → ready_at` 时间轴逐回合解锁 `newNarration` 中文战况，AI 必须转述给用户；传 `afterRound=lastRound` 只补发新回合，`nextPollAt` 默认 10 秒（配置 `xiaoyan.pet.battle-poll-seconds`）。最后一回合等到点才解锁，到点后 `RUNNING → SETTLING → FINISHED` 抢占结算，奖励只发一次。`pet.last_action_at` 为 V4 遗留字段，不再写入。
- **日常任务**：`pet_daily_quest`（Flyway V4）每天自动派发 5 条，行动成功后由服务端推进进度，达成即自动发经验与积分，无需领取；与主人通过 `set_goal` 下达的自定义任务分开存储。

### 5.4 租约

`pet_agent_key` 增加 `lease_owner VARCHAR(64)` 与 `lease_until DATETIME`。

- 续期 SQL（按凭证 id 更新，**不做会话互斥**）：

```sql
UPDATE pet_agent_key
   SET lease_owner = #{sessionId}, lease_until = DATE_ADD(NOW(), INTERVAL 30 MINUTE)
 WHERE id = #{id}
   AND status = 'ACTIVE'
```

- **2026-12-08 修订：租约不再是互斥锁，只是「最近活动」标记。** 凭证（token）每主人唯一，能拿到该凭证的会话都是同一个智能体。旧实现按 `lease_owner=sessionId` 互斥，智能体每次重连/多开会话都是新 id，结果被自己旧会话的租约挡成 `40902`（「显示被占用，其实自己占的」）。现在同一凭证的任意会话直接接管续租，绝不返回 40902；数据正确性由幂等键与原子扣分/原子计数保证，`40902` 错误码保留但不再触发。
- 每次 `tools/call` 都续期；SSE 会话关闭/超时或凭证吊销时执行释放：`UPDATE ... SET lease_owner=NULL, lease_until=NULL WHERE id=#{id}`。SSE 回调释放时**必须校验租约仍属于该会话**，否则旧连接断开会误清新连接刚写的标记。
- 主人「暂停托管」时不等待租约到期，立即释放。
- **主人一键断开连接**：`POST /api/pet/agent/connection/free`，清 `lease_owner/lease_until` 并关闭当前会话，但**不换链接、不吊销凭证**。用于想让智能体从零重连的场景（一般无需手动操作）。连接状态接口 `GET /api/pet/agent/connection` 的 `occupied` / `occupiedUntil` 现在表示「智能体最近是否活跃」，不再是「被别人占用」。

### 5.5 服务端权威与随机

- 升级属性、潜心、武器/技能掉落、战斗判定、PvP 对手战力快照全部在 `domain/` 内生成，工具层只传参数。
- 随机源使用 Java `SecureRandom`，不使用客户端传入的种子；战报把关键判定（闪避/暴击/连击/伤害）逐回合落库。
- 任何工具都不能写 `pet_attributes.exp/level`、`pet_battle_log.result`、`pet_ranking_snapshot`，这些只能由 domain 服务在事务内更新。

### 5.6 审计

每次 `tools/call`（含成功与失败）写 `pet_event_log`，字段：`pet_id`、`action=工具名`、`payload_json`（入参去掉 token/idempotencyKey 的摘要）、`created_at`。失败记录额外带 `code`，供面板「最近动作」和主人排障。

---

## 6. 数据表增补清单

在 `docs/backend/03-宠物大乐斗-数据表设计.md` 的 Flyway `V3__pet_battle_schema.sql` 中追加：

```sql
ALTER TABLE `pet_agent_key`
  ADD COLUMN `token_enc` VARCHAR(256) NOT NULL DEFAULT '' COMMENT '加密存储的完整凭证，用于展示链接',
  ADD COLUMN `lease_owner` VARCHAR(64) DEFAULT NULL COMMENT '当前租约 sessionId';
```

新增 `pet_agent_idempotency`、`pet_agent_daily_counter`（DDL 见 5.2、5.3）。

> MySQL 5.7 不支持 `ADD COLUMN IF NOT EXISTS`，V3 是新建脚本，直接写 `ADD COLUMN` 即可；H2 测试用同一脚本时需确认语法兼容，必要时为 H2 单独放 `schema-h2.sql`（与现有 Flyway/H2 分工保持一致）。

---

## 7. 前端连接面板（面向不懂技术的主人）

### 7.1 展示接口

`GET /api/pet/agent/connection` 返回：

```json
{
  "status": "ACTIVE | PAUSED | NONE",
  "petName": "小墨",
  "link": "https://<host>/p/PET_xxxxxxxx...",
  "createdAt": "...",
  "lastUsedAt": "...",
  "aiStatus": "ONLINE | OFFLINE | PAUSED",
  "todayActions": 12
}
```

- `status=NONE` → `link` 为空，显示「开启托管」按钮。
- `status=PAUSED` → `link` 为空，显示「恢复托管」按钮。
- 连接页不出现 `mcpServers`、Bearer、工具名等技术词；工具清单放到右上角「规则」弹层的 Agent 版，主人版只讲玩法。

### 7.2 页面文案（原样落地）

```
AI 托管已开启
复制下面这条链接，发给你的智能体，它就会自动照料宠物。

[ https://<host>/p/PET_xxxx...        ]  [复制]

怎么用：
1  复制上面的链接
2  发给 AI，说「按链接里的说明接管我的宠物」
3  回来刷新这个页面，就能看到它的历练和战绩

[暂停托管]  [重置链接]

小字：链接里已经写好智能体需要的一切说明，你不需要配置任何东西。
      请不要把链接公开发布；别人拿到也能操作你的宠物。
```

- 「暂停托管」= `POST /api/pet/agent/connection/pause`，二次确认。
- 「重置链接」= `POST /api/pet/agent/connection/reset`，二次确认，提示旧链接立即失效。
- 复制统一走 `src/shared/utils/clipboard.ts`（含降级回退），toast「链接已复制」。
- 创建宠物成功后自动切到连接页，提示「宠物已创建，复制链接给智能体就能开始」。

---

## 8. 实现顺序建议

1. **地基**：V3 表 + `AgentLinkService`（生成/加密/解析/落地页）+ 主人侧连接接口。
2. **通道**：SSE 握手、session store、JSON-RPC 分发、鉴权、错误映射。
3. **读工具**：`get_state`、`get_battle`、`get_report` —— 先让智能体「看得见」，且不做幂等缓存。
4. **写工具**：`train` → `configure` → `rest` → `challenge` → `play_battle` → `set_goal`，逐个接 domain；`play_battle` 是对话式 AI 的一口气入口。
5. **横切**：幂等、限频、每日次数、租约、审计 —— 写工具实现时同步接入，不要最后补。
6. **前端**：连接页改造 + 规则弹层文案统一；其余 4 个页签按交互稿实现。
7. **验证**：见第 9 节。

---

## 9. 测试清单（编码阶段直接照做）

| 层 | 用例 |
| --- | --- |
| 链接 | 生成链接 → `format=json` 得到配置；吊销后访问显示失效页；`token_enc` 可解出原 token |
| 协议 | SSE 首帧 endpoint；initialize/tools/list/ping；未知 method 返回 -32601 |
| 鉴权 | 无 token 401；吊销 token 401；跨宠物 session 无法读写 |
| 幂等 | 同 key 同参数重放只扣一次体力；同 key 不同参数返回 40901 |
| 限频 | 61 次/分钟返回 42901；train/challenge 各自计数互不影响；第 11 次仍成功但 `expGain=0`、`expCapped=true`，照常掉装备；rest 第 4 次返回 40004 |
| 租约 | 同一凭证的第二 session 直接接管（不再 40902，智能体自己重连不会被自己挡）；30 分钟无活动自动过期；暂停/断开后立即释放 |
| 战斗节奏 | challenge 只返回 battleId/readyAt，不含 result/rounds；未到 readyAt 的 get_battle 按时间给出 newNarration 战况（afterRound 去重），AI 需转述给用户；最后一回合到点解锁并结算；并发 get_battle 奖励只发一次；上一场结算后可立刻开下一场 |
| 一口气模式 | play_battle 一次调用即返回 FINISHED + rounds/narration + 奖励，无视 battleDurationSeconds；同幂等键重放不重复开战/发奖；与 challenge 共用每日配额 |
| 任务 | set_goal 新建覆盖旧任务；DONE 回写状态；任务页可展示进度 |
| 日常任务 | 每天派发 5 条；历练 3 次后 `train3` 变 DONE 且奖励经验/积分到账；超额行动不推进任务进度；次日重新派发 |
| 装备 | 初始武器 Lv.1；`PetLoot.tier(1/10/20/30/49)=1/2/3/4/5`；高级段掉率严格低于低级段；重复掉落升星并取更高等级 |
| 战间无冷却 | 同一宠物连续 challenge，第二场在第一场 get_battle 返回 FINISHED 后可立即开始 |
| 行动无冷却 | 连续两次 train 立即成功；上一场战斗 get_battle 返回 FINISHED 后立刻 challenge 成功 |
| 前端 | 连接页只显示链接；复制成功；暂停/重置二次确认；规则弹层 Agent 版与落地页同源 |

---

## 10. 明确不做

- 不提供 HTTP 版智能体写接口（所有写操作只能经 MCP 工具）。
- 不支持 stdio 传输；只做 SSE，降低首版复杂度。
- 不做 MCP resources / prompts / sampling。
- 不在主人端展示凭证、endpoint 或工具清单；主人只需要一条链接。

---

## 11. 部署与排障（托管通道连不上 / 500）

### 11.1 前置确认：先分清"真 500"还是"AI 编的话术"

AI 客户端（豆包/千问等）在连不上 MCP 时会自行生成一段"服务异常 500、等 20 分钟再试、关闭托管重开"的说辞。
**这段不等于服务器日志**。排查第一步永远是拿真实 HTTP 状态：

```bash
# 1) 落地页：应返回 200 且能看到「智能体托管说明」
curl -i https://<你的域名>/p/<PET_token>

# 2) 机器配置：应返回 200 且 url 是 https、带 ?token=
curl -s "https://<你的域名>/p/<PET_token>?format=json"

# 3) SSE 握手：应返回 200 text/event-stream，并立刻收到 endpoint 事件
curl -N -i "https://<你的域名>/mcp/pet-battle/sse?token=<PET_token>"
```

- 三条都是 200 → 后端正常，问题在 AI 客户端是否处于"能调用工具"的模式（见 2.3 终端矩阵）。
- 第 3 条卡住/超时 → nginx 没关 SSE 缓冲（见 11.2），或反代没转发 `/mcp/**`。
- 第 3 条返回 401 + `凭证` → 链接被暂停/重置，去宠物页重新生成。
- 正常情况下不会再返回 409：同一凭证重连会自动接管租约。若仍看到 40902，说明是旧版服务端，可让主人点连接页「断开智能体连接」或从零重连；不处理则 30 分钟后自动过期。
- 返回 500 → 才是真的服务端异常，看后端日志 stacktrace。

### 11.2 nginx 反向代理 SSE 必需配置

SSE 是长连接流式响应。nginx 默认开启 `proxy_buffering`，会把响应攒够才吐给客户端，
导致 AI 客户端"连上后挂住、随后断开"，被误报成服务异常。**必须**为 `/mcp/` 单独配：

```nginx
server {
    listen 443 ssl;
    server_name 你的域名;

    # 静态站点（前端根目录）
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host $host;
    }

    # MCP 托管通道：SSE 必须关缓冲、拉长超时
    location /mcp/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host $host;
        proxy_buffering off;          # 关键：SSE 实时推送
        proxy_cache off;              # 关键：不缓存事件流
        proxy_read_timeout 3600s;     # 关键：长连接不被 60s 掐断
        gzip off;                     # 关键：不压缩事件流
        chunked_transfer_encoding on;
    }
}
```

配套的最稳做法是在后端启动环境设 `XIAOYAN_PUBLIC_BASE_URL=https://你的域名`，
让落地页生成的 SSE 地址不依赖转发头推导（见 2.4 节）。

### 11.3 错误码与 HTTP 状态对照

| 场景 | HTTP | Body code | 处理 |
| --- | --- | --- | --- |
| 凭证无效/已暂停 | 401 | 40001 | 去宠物页重新生成链接 |
| 宠物不存在 | 401 | 40002 | 同上 |
| 租约冲突（旧版才有） | 409 | 40902 | 现版本同凭证自动接管不会触发；若旧版报此错，点「断开智能体连接」或等待 30 分钟过期 |
| 幂等键冲突 | 409 | 40901 | 换一个 UUID 幂等键 |
| 调用过于频繁 | 429 | 42901 | 降低轮询频率到建议值 |
| 其他业务错误 | 400 | 4xxxx | 看 message |
| 真正服务端异常 | 500 | 500 | 看后端 stacktrace |

> `McpException` 必须在 `GlobalExceptionHandler` 里特判成上面的语义化状态，绝不能落到通用
> `Exception` 分支——否则客户端只显示"服务异常"，把可恢复问题误判成宕机（2026-12-08 修复）。
