# 小严漂亮 · 文档索引

文档按 **项目级 / 前端 / 后端** 分区；前端内部再按功能归档。新增功能时，在对应分区下建立独立文件夹，避免把不同功能的规则混在一份文档里。下面的目录树路径均相对于 docs 目录。

## 目录结构

```
docs/
├─ README.md                         # 本文档，总索引
├─ project/                          # 跨前后端的项目级文档
│  ├─ 01-产品与技术规范.md
│  ├─ 02-需求确认清单.md
│  ├─ 03-宠物大乐斗-需求与设计草案.md
│  └─ 04-监控画面-需求与总体设计.md       # 安卓手机 → 后端 SSE → 白名单邮箱观看（已实现）
├─ frontend/                         # 前端文档
│  ├─ 00-前端通用规范.md              # 菜单、单屏、触控等跨功能约束
│  └─ features/
│     ├─ suanyigua/                  # 算一卦
│     │  ├─ 01-易经起卦与解卦方案.md
│     │  ├─ 02-功能交互清单.md
│     │  ├─ 03-页面设计说明.md
│     │  ├─ hexagrams-data.js        # 64 卦 384 爻数据
│     │  └─ prototype.html           # 可点击原型
│     ├─ slot-machine/               # 老虎机（设计已定稿）
│     │  ├─ README.md                # 文档索引与内容边界
│     │  ├─ 01-玩法调研与需求.md
│     │  ├─ 02-玩法与数值设计.md
│     │  └─ 03-页面与交互设计.md
│     ├─ pet-battle/                 # 宠物大乐斗（详细设计）
│     │  ├─ 01-玩法与数值设计.md
│     │  ├─ 02-接口与MCP工具设计.md
│     │  └─ 03-页面交互稿.md
│     └─ monitor/                    # 监控画面（已实现）
│        └─ 01-页面与交互设计.md
├─ backend/                          # 后端文档
│  ├─ 01-后端技术方案.md
│  ├─ 02-注册登录与数据表.md
│  ├─ 03-宠物大乐斗-数据表设计.md
│  ├─ 04-宠物大乐斗-MCP接入详细设计.md  # 协议/工具 schema/托管链接
│  ├─ 05-老虎机-MCP接入设计.md
│  ├─ 06-监控画面-接口与推流设计.md     # 设备推流 / 语音对讲 / SSE+HLS / 白名单票据（已实现）
│  ├─ 07-监控画面-留存设计.md           # 旁路落盘 + ffmpeg 转 MP4 + 清理（已实现）
│  └─ 08-婴儿看护-识别与活动检测设计.md  # YOLO 微调 + 区域帧差判动静（设计稿，未编码）
└─ prototypes/                       # 可点击原型
   ├─ slot-machine-prototype.html
   └─ pet-battle-prototype.html
```

## 阅读顺序

1. 项目定位与边界：`project/01-产品与技术规范.md`、`project/02-需求确认清单.md`、`project/03-宠物大乐斗-需求与设计草案.md`。
2. 前端通用约束：`frontend/00-前端通用规范.md`（所有功能都必须遵守）。
3. 具体功能：进入 `frontend/features/<功能名>/`，依次看方案 → 交互清单 → 页面设计；算一卦的可点击原型在 `frontend/features/suanyigua/prototype.html`。宠物大乐斗按 `01-玩法与数值设计` → `02-接口与MCP工具设计` → `03-页面交互稿` 阅读；数据表见 `backend/03-宠物大乐斗-数据表设计.md`，MCP 协议/工具 schema/托管链接落地页见 `backend/04-宠物大乐斗-MCP接入详细设计.md`，可点击原型在 `prototypes/pet-battle-prototype.html`。
4. 后端能力：`backend/01-后端技术方案.md`；登录与三张表见 `backend/02-注册登录与数据表.md`。监控画面先读 `project/04-监控画面-需求与总体设计.md`，再看 `backend/06-监控画面-接口与推流设计.md` 与 `frontend/features/monitor/01-页面与交互设计.md`；留存见 `backend/07`，在其上做的婴儿识别与活动检测见 `backend/08`（含零训练环境的完整 Colab 微调方案）；安卓端源码在 `app/monitor/`。
5. 宠物大乐斗已实现：前端 `src/pet/`（页面/API/状态/样式），后端 `com.xiaoyan.feature.pet`（domain/service/api/link/mcp）+ Flyway `V3__pet_battle_schema.sql`、`V4__pet_daily_quest.sql`、`V5__pet_gear_level.sql`、`V6__pet_battle_pacing.sql`（单场战斗节奏：战间无冷却，`challenge` 开战 + `get_battle` 逐回合给 AI 战况播报并在到点结算）；验证为 `mvn -DskipFrontend=true clean test` 35/35、`npm test` 45/45、`npm run build`。

## 新增功能的文档约定

- 在 `frontend/features/<功能名>/` 下建目录，至少包含：方案、功能交互清单、页面设计说明；数据与原型随功能就近放置。
- 功能涉及后端接口时，在 `backend/01-后端技术方案.md` 的里程碑表补一行，并在后端口径中约定路径与响应。
- 菜单只放功能入口卡片，不放功能内部页面；功能内部导航由该功能自己的文档描述。
- 所有文档中的跨目录引用使用相对路径，提交前确认指向的文件存在。
