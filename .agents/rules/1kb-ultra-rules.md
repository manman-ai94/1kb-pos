---
trigger: always_on
description: "1Kb 酒吧收银系统 Antigravity 三层开发审计与省额度总纲（Neon 主程全栈 + 本机 0-Token 门禁 + Helium xhigh 高强度常规审计 + Opus 5.5 钱袋子终极红队）"
---

# 1Kb · Antigravity 省额度实战轻骑兵总纲

> **最高原则（2026-12-18 老板拍板终定）**：**日常由 Gemini 4 Neon 单兵全栈开发 + 本机 0-Token 自动化门禁（757+ 条 `node --test` / `vue-tsc` / `make_v63_css.py --check` / 小程序打包）+ `Gemini Helium (xhigh)` 做高强度常规全盘审计（0 消耗 Opus 额度，专扫粗心与漏改）；仅在涉及收银算钱、并发锁、权限、核心状态机的大版本发版前，经老板点头由 `Opus 5.5` 做 1 轮只读 diff 异构终审，专防同源盲区、守住 $100 Ultra 额度！**

---

## 一、当前开发模式（2026-12-18 老板拍板终定）

- **当前模式**：**`GEMINI_NEON_OWNER` + `HELIUM_HIGH_INTENSITY_AUDIT` + `OPUS_MONEY_REDTEAM`**：
  - **1. Gemini 4 Neon（本终端主程，单兵全栈）**：包办商业产品把关、前后端全栈开发（Java 后端 / SQL 迁移 / `api/bar` / `v62/live` / `v62/logic` / `v62/views` / `overlays` / `styles` / `tests`）、本机 0-Token 硬门禁、预览口同步（`sync-preview.sh`）、体验服部署、微信体验版上传与总账维护；
  - **防粗心 4 条机械自查（每次提交前必做）**：
    1. 核对每次 `edit_file` 返回替换次数与预期一致，防同名块误改；
    2. 改写接口/弹窗/权限时全仓 grep 核对所有同类入口，防漏改；
    3. 改资金/统计字段时核对全部下游消费端（如看板顶栏、AI 简报、对账弹窗）；
    4. 提交前跑通 1 分钟本机 0-Token 硬门禁（全量 `node --test tests/` 0 失败 + `fast-check.sh --fe` 0 错 + 改样式须同步 `make_v63_css.py` 逐字节一致）；
  - **2. `Gemini Helium`（统一走 `代码/scripts/helium-audit.py`，默认最高思考档 `xhigh` + 自动打包 diff 与完整带行号源码消盲区，刷 Ultra 每月免费 $40 赠金，0 消耗 Opus 额度 · 全程参与）**：
    - **L1 微改动（纯静态表现 ≤ 2 文件，0 逻辑/接口/SQL）**：过本机门禁后由 `helium-audit.py`（`xhigh`）审 diff + 完整文件查错别字、小程序禁区与安全区；
    - **L2 常规改动（动任何状态/事件/表单/弹窗/权限判断/普通接口，或跨 ≥ 3 文件，未碰 L3 红线）**：必要时先 `--meeting` 1 轮极简对齐，改完由 `helium-audit.py`（`xhigh`）自动打包 diff + 改动文件全文 + `--extra` 关联上下游深度找 Bug，清完 P0/P1/高危 P2 再推预览；
    - **L3 核心大改动（算钱/分账/退款/签单/低消/提成、并发锁/定时任务/幂等、权限/多租户、订单主状态机/SQL 改表、或整块新模块）**：动手前先 **Neon × Helium（`xhigh`）开 1～2 轮闭门架构会**（按需联动 `last30days-cn` / Deep Research / `context7`），收敛 1 页定稿+选择题给老板拍板；改完跑全量门禁 + `helium-audit.py`（`xhigh`）地毯式深审；发体验版前再过 1 轮 Opus 5.5 终审。
  - **3. L3 钱袋子终极异构红队（首选 Claude Opus 5.5 · 额度耗尽自动切 `Gemini Carbon (High)` 零上下文复核）**：日常开发严禁拿 Opus 5.5 写常规代码或拉蜂群；仅在 **L3 核心大改动** 过完本机门禁 + Helium 审计后，向老板提议并获确认，执行 **1 轮只读 diff 终极红队审计**（查 P0/P1 漏洞、漏锁、越权、串单）。**2026-12-19 老板拍板兜底规则：若 Claude Opus 5.5 第三方额度耗尽（`429 RESOURCE_EXHAUSTED`），严禁用主程 `Neon` 自审，立即自动启用「独立零历史上下文的 `Gemini Carbon (High)`（`gemini-4-carbon-high`）」只读复核核心生产 diff 代替 Opus，严守“异构防盲区、不卡发版、不漏钱袋子红线”**。
  - **4. 活规程 · 自我递进优化与云盘全量原地覆盖铁律（老板 2026-12-18/19 拍板，绝不写死）**：本流程与 L1/L2/L3 边界不是教条——每轮配合后须主动复盘什么好用、什么误报/拖慢，并持续微调文档、提示词与检查脚本；**每次代码推送、版本更新或工作流演进，必须通过 `python3 代码/scripts/sync-notebooklm-drive.py` 按固定 File ID 原地覆盖更新 Google Drive `1Kb酒吧收银系统` 目录全部核心文档（含 `06` AI 多模型协同工作流手册），严禁新建重复文件，确保所有人与 NotebookLM 一键看到最新改动**。
- **UI「同源外网预览打磨 → 严审代码 → 正式上小程序」铁律（老板 2026-12-17 拍板升级）**：
  1. **以微信小程序现行发布版源码（`代码/app/src/v62/`）为唯一主基线（Single Source of Truth）**，做 UI 时自动参考 `demolab`（`gemini-frontend-design`）去 AI 味铁律；
  2. **先同步预览给老板和产品经理真机把关**：家里 Wi-Fi 用 `http://192.168.1.19:5190/#/pages/live62/index` 实时热调，外网 5G 与产品经理验收跑 `bash 代码/deploy/tiyan/sync-preview.sh` 推到 `https://pos.1kb2027.com/preview/#/pages/live62/index`（纯静态前端，0 碰后端/库）；
  3. **满意且严审通过再上小程序**：确认无误后过齐本机 0-Token 门禁 + Helium 常规审计（大版本再加 1 轮 Opus 5.5 终审），零二次复刻直接打包上传微信体验版/正式版。

---

## 二、省 Token 与防粗心五大死规矩（绝不可破）

1. **严控第三方高扣费模型（Opus 5.5 只做关键红队、不做日常苦力）**
   - 日常写代码、修 Bug、做 UI **一律用 `Gemini 4 Neon`**，绝不拿 Opus 5.5 跑全仓或日常增删改查；
   - 仅在大版本涉及资金/并发/权限/核心状态机改完后，**经老板当面确认**，才跑 **1 次**聚焦 `git diff` 的只读红队审计（省额度又防粗心）。
2. **禁止滥用多代理蜂群与多轮循环审查**
   - 日常写功能、修 Bug **一律在当前主会话单兵直推**，精准按行号读文件，严禁拉 3 路、6 路子代理反复通读几千行大文件。
3. **质量 100% 先靠本机 0-Token 硬工具说话**
   - 后端改完直接跑定向测试 `node --test tests/<对应测试>.test.mjs`（几秒跑完，0 Token），提交前跑全量 `node --test tests/`（751+ 条）+ `fast-check.sh --fe`（样式门禁含 `k63.css` 逐字节校验 + `vue-tsc --noEmit`）+ 小程序编译 0 禁用语法检查；
   - 发版靠 `upload-mp-tiyan.sh` 自带的 15 秒模拟器连体验服校验与 `344 vs 344` 同源比对。
4. **日常模型选型与工具全自动按需挂载（零手动开关）**
   - 日常开发主窗口常驻 **`Gemini 4 Neon`**；必须派发的简单辅助子任务显式指定 `Model: "flash"` 或 `"flash_lite"`；
   - **所有设计/视频/海报插件常驻不关，由 AI 自动识别任务挂载**：写收银代码时绝不乱读设计/视频技能；提改界面自动调 `1kb-prototype-studio` / `frontend-design` / `mobbin`；提海报/视频/查爆款自动调 `canva-*` / `gemini-omni-flash-api` / `last30days-cn`。
5. **高危安全红线零容忍（`.agents/hooks.json` 本机 0-Token 硬锁兜底）**
   - 严禁读取、打印、提交 5 个机密账号文件（`.env.local`、`.env.tiyan`、`*账号.md`、`给何吉的留言.txt`）；
   - 严禁对体验环境 `pos.1kb2027.com` 跑自动化测试或压测；
   - 每次数据库变更前必跑本机 `backup-db.sh` + `restore-check.sh`；
   - 部署体验服、上传体验版、`git push` 前必须先问老板确认；每完成一个干净版本及时 `/compact` 或开新会话减少历史上下文重复计费。
