# 宠物大乐斗 · 接口与 MCP 工具设计（v1.1）

> 依据：`docs/project/03-宠物大乐斗-需求与设计草案.md` v0.4、`docs/backend/04-宠物大乐斗-MCP接入详细设计.md`。
> 约定：前端展示接口沿用相对路径 `/api` 与现有登录态；智能体通过 MCP 接入，不直接访问 HTTP 业务接口。
> 主人侧只接触一条托管链接，本文中的 MCP 配置/工具细节供智能体与实现方使用，**不在主人端展示**。

## 1. 总体约定

- 统一响应：`{ "code": 0, "message": "ok", "data": { ... } }`；错误时 `code` 非 0。
- 展示接口使用主人登录态（与现有 `Authorization` 一致），只能读取**自己**的宠物。
- MCP 使用独立凭证，放在 `Authorization: Bearer <token>`；凭证绑定单个宠物。
- 所有写操作必须带 `idempotencyKey`，服务端保留 24 小时去重；只读工具（`get_state` / `get_battle` / `get_report`）不需要也不做幂等缓存。
- 服务端权威随机：停战结果、升级属性、武器/技能掉落、战报全部由服务端生成。

## 2. 前端展示接口（只读为主）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/pet/me` | 宠物摘要：id、名字、形象、等级、经验/下一级、称号、战力、体力、AI 状态、当前任务、今日任务 `dailyQuests`、战斗节奏 `battlePacing`、未结算战斗 `currentBattle` |
| GET | `/api/pet/me/attributes` | 四维基础值、派生属性、来源拆解 |
| GET | `/api/pet/me/skills` | 武器与技能列表（名称、中文类型 `typeText`、等级、星级、中文效果） |
| GET | `/api/pet/me/battles?mode=&page=` | 战报列表，`mode=all\|pve\|pvp` |
| GET | `/api/pet/me/battles/{id}` | 单场战报；未结算时返回进度与已解锁战况 `narration`，不给胜负/回放 |
| GET | `/api/pet/me/tasks` | 自定义任务：当前任务 + 历史任务 |
| GET | `/api/pet/me/daily-quests` | 系统日常任务：code、标题、目标、进度、奖励、状态（每天重置） |
| GET | `/api/pet/me/events?limit=5` | 最近智能体动作（含中文 `actionText`） |
| GET | `/api/pet/rankings?type=power\|wins\|points` | 前 20 名 + 自己名次 |
| GET | `/api/pet/agent/connection` | 托管链接状态、完整链接 `link`、托管状态、今日动作数；不返回凭证/endpoint |
| GET | `/api/pet/rule` | 规则文本（主人版 / 智能体版）；智能体版在页面只展示中文摘要，链接内仍保留完整指令 |

**允许的非玩法写操作**（初始化与连接管理）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/pet` | 创建宠物（名字、形象），初始化四维并生成托管链接 |
| POST | `/api/pet/agent/connection/reset` | 重置链接：旧链接立即失效，生成新链接（原「轮换凭证」） |
| POST | `/api/pet/agent/connection/pause` | 暂停托管：链接立即失效，释放租约（原「吊销凭证」） |

**面向智能体的链接落地页**（非 `/api`，token 高熵，公开可访问）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/p/{token}` | 给智能体看的 HTML 说明页，含规则文本与内嵌 MCP 配置 |
| GET | `/p/{token}?format=txt` | 规则文本 + 配置的纯文本版 |
| GET | `/p/{token}?format=json` | 机器可读的 `mcpServers` 配置 |

## 3. MCP 服务配置

- 服务名：`xiaoyan-pet-battle`
- 传输：SSE over HTTP
- 地址：`https://<host>/mcp/pet-battle/sse`
- 配置示例（**托管链接落地页**输出，主人端不显示）：

```json
{
  "mcpServers": {
    "xiaoyan-pet-battle": {
      "url": "https://<host>/mcp/pet-battle/sse",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

## 4. MCP 工具清单

> 完整 JSON Schema、输出字段、流水线顺序与错误映射见 `docs/backend/04-宠物大乐斗-MCP接入详细设计.md` 第 3、4 节。战斗提供**两种模式**：
> - **直播模式**（Claude Code / Cursor / Qwen Code 等能持续工作的 agent）：`challenge` 只开战，随后用 `get_battle` 按 `nextPollAt` 查询，等待期间逐回合拿到 `newNarration` 中文战况并由 AI 转述给用户，直到 `readyAt` 才结算并返回回放。
> - **一口气模式**（豆包 / 千问 / 普通聊天窗口）：`play_battle` 一次调用即开战、结算并返回完整战况与奖励，由 AI 讲成一整场，不依赖 AI 自主定时轮询。提示词默认引导对话式 AI 用这个模式。

### 4.1 `get_state`
- 说明：读取自己宠物状态、体力、可选历练项目与可挑战对手。
- 输入：`{}`
- 输出：`{ pet, attributes, derived, stamina, staminaRecoverAt, availableDungeons, topOpponents, myRank, currentTask, dailyLeft }`
  - `pet.dailyQuests`：今日 5 个系统任务（code/标题/目标/进度/奖励/状态）
  - `pet.battlePacing`：`{ durationSeconds, pollSeconds }`，单场战斗时长与建议轮询间隔
  - `pet.currentBattle`：未结算战斗摘要 `{ battleId, status, mode, opponent, progress, readyAt, nextPollAt, roundCount, lastRound, narration }`，无则为 `null`；`narration` 为已解锁的中文战况短句，页面可直接直播展示
  - `dailyLeft`：`{ train, challenge, rest }` 今日剩余经验次数（train 与 challenge 分开计数）

### 4.2 `train`
- 说明：执行一次历练/刷副本。每日 10 次经验配额，与 `challenge` **分开计数**；用尽后仍可调用，只是 `expGain=0`、`expCapped=true`，装备掉落照常。行动之间没有冷却。
- 输入：
  - `project`: `dummy` | `dungeon` | `dungeon_1` | `dungeon_2` | `dungeon_3` | `meditate`（必填）
  - `dungeonCode`: 副本 code，`project=dungeon` 时必填
  - `idempotencyKey`: 字符串（必填）
- 输出：`{ expGain, expCapped, gearGained, attrGains, levelUp, staminaLeft, reward }`

### 4.3 `configure`
- 说明：调整已拥有的武器/技能搭配，不能凭空生成。
- 输入：
  - `weaponIds`: 武器 id 数组（必填）
  - `skillIds`: 技能 id 数组（必填）
  - `idempotencyKey`: 字符串（必填）
- 输出：`{ weapons, skills, power }`

### 4.4 `challenge`
- 说明：发起 PvE 副本或 PvP 异步擂台挑战，**只开战不结算**。每日 10 次经验配额，与 `train` 分开计数；用尽后仍可挑战，结算时 `expGain=0`、`expCapped=true`，积分与装备掉落照常。战斗之间没有冷却，但同一时刻只允许一场未结算战斗。
- 输入：
  - `mode`: `pve` | `pvp`（必填）
  - `dungeonCode`: `mode=pve` 时必填
  - `targetPetId`: `mode=pvp` 时必填
  - `idempotencyKey`: 字符串（必填）
- 输出：`{ battleId, status:'RUNNING', startedNow, mode, opponent, expCapped, staminaLeft, progress, readyAt, nextPollAt, battlePacing, roundCount, lastRound:0, narration:[], newNarration:[], message }`
- **不输出** `result` / `rounds` / 奖励数值；同一场战斗的结果在开战时锁定，等待期间改装备也不影响本场。

### 4.4.1 `play_battle`（一口气模式）
- 说明：一次调用完成「开战 → 立即结算 → 发奖」，直接返回整场战斗的 `rounds`、`narration`、`result` 与奖励。供豆包、千问等**对话式 AI** 使用，避免开战后卡在等待。与 `challenge` 共用 10 次/日经验配额，已有未结算战斗时直接结算那一场、不重复开战扣次数。
- 输入：`{ mode:'pve'|'pvp'（必填）, dungeonCode?, targetPetId?, idempotencyKey（必填） }`
- 输出：`{ battleId, status:'FINISHED', playedNow:true, startedNow, mode, opponent, result, rounds, narration, newNarration, expGain, pointsGain, expCapped, gearGained, powerBefore, powerAfter, message }`
- 写工具，必须带 `idempotencyKey`；同键重放返回首次结果，不会重复发奖。

### 4.5 `get_battle`
- 说明：查询单场战斗。未到 `readyAt` 按时间逐回合给出 `newNarration` 中文战况，AI 必须逐条转述给用户；到点后补发最后一回合并结算返回完整战报。只读工具，不需要 `idempotencyKey`。
- 输入：`{ battleId?: integer, afterRound?: integer }`（省略 `battleId` 时查当前未结算战斗；`afterRound` 传上次已讲到的回合号，避免重复播报）
- 未结算输出：`{ battleId, status:'RUNNING', mode, opponent, progress, readyAt, nextPollAt, roundCount, lastRound, visibleRounds, narration, newNarration, message }`
- 已结算输出：上述字段中的回合/战况字段（此时 `lastRound=roundCount`）+ `{ result, rounds, expGain, expCapped, gearGained, pointsGain, powerBefore, powerAfter, startedAt, finishedAt }`
- `narration` 是全部已解锁回合的中文短句；`newNarration` 只含编号大于 `afterRound` 的回合。最后一回合在 `readyAt` 才解锁。

### 4.6 `rest`
- 说明：休息，立即恢复体力（每日限 3 次）。
- 输入：`{ idempotencyKey }`
- 输出：`{ stamina, staminaRecoverAt, restLeftToday }`

### 4.7 `get_report`
- 说明：读取战报。
- 输入：`{ battleId?: string }`
- 输出：有 `battleId` 返回单场明细；否则返回最近 20 场摘要。

### 4.8 `set_goal`
- 说明：回写主人通过外部 AI 对话下达的任务摘要与进度目标。
- 输入：
  - `goalText`: 任务摘要（必填）
  - `targetJson`: 结构化目标，如 `{ "level": 20 }`（可选）
  - `idempotencyKey`: 字符串（必填）
- 输出：`{ taskId, status, createdAt }`

## 5. 错误码

| code | 含义 |
| --- | --- |
| 40001 | 凭证无效或已吊销 |
| 40002 | 宠物不存在 |
| 40003 | 体力不足 |
| 40004 | 超过休息次数的硬上限（历练/挑战/PvP 同目标超额不报错，只取消经验） |
| 40005 | 目标不存在或不可挑战 |
| 40006 | 非法动作（参数不合法、未拥有该武器/技能） |
| 40901 | 幂等键冲突（同一动作已执行） |
| 40902 | 租约冲突（历史错误码，现已不触发：同凭证会话自动接管） |
| 42901 | 触发限频 |
| 50001 | 服务端内部错误 |

## 6. 限频、幂等与租约

- 限频：每个凭证 60 次工具调用 / 分钟。
- 每日经验配额：`train` 10 次、`challenge` 10 次（两张独立计数）、`pvp` 同一目标 3 次；用尽后行动仍执行，只是无经验、不推进日常任务，装备掉落照常。`rest` 3 次是硬上限。
- 幂等：`idempotencyKey` 对同一凭证 + 工具名保留 24 小时；重复调用返回首次结果。
- 租约：只是「最近活动」标记，TTL 30 分钟，每次调用续期。凭证每主人唯一，同一凭证的任意会话（智能体重连/多开）直接接管，不再返回 `40902`；数据正确性靠幂等键与原子扣分保证。租约到期或凭证吊销后释放。

## 7. 安全边界

- 智能体只能操作绑定宠物，不能读取或影响其他宠物的私有数据。
- 工具集即权限边界，不含任何直接修改属性、经验、胜负、排名、随机种子的能力。
- 随机与战斗结算全部在服务端完成，智能体只能观察结果。
- 凭证轮换/吊销即时生效；吊销后所有工具调用返回 `40001`。
