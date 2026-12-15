---
trigger: always_on
description: "1Kb 酒吧收银系统 Antigravity 开发、全自动工具调度与省额度实战总纲（本机 0-Token 门禁为主、禁用 Opus 5.5 与重型多轮蜂群）"
---

# 1Kb · Antigravity 省额度实战轻骑兵总纲

> **最高原则（2026-12-13 老板明令）**：**把周额度每一分都花在真刀真枪写功能上！靠本机 0-Token 自动化脚本（`node --test` / `vue-tsc` / 样式检查 / 模拟器脚本）守质量，绝不靠烧一堆顶配大模型子代理反复读全仓代码！**

---

## 一、当前开发状态与双 AI 协作分工（2026-12-16 老板拍板终定）

- **当前模式**：**`GEMINI_PRODUCT_UI` ⇄ `OPUS_CORE_EXEC`**（双 AI 串行接力，各走各的订阅额度）：
  - **Gemini（本终端）**：商业产品把关、前端 UI 设计与实时调优（`v62/views/*.vue`、`overlays/*.vue`、`styles/`、`界面稿/`）、起草分版本交接单 `文档/交接单/<版本号>.md`（9 项齐全）、验收 Opus 代码（改钱的轮次同步做逻辑审查）、执行体验服部署与微信体验版上传、维护总账；
  - **Claude Opus 5.5（老板 Claude App 原生执行）**：按 `文档/交接单/<版本号>.md` 写 Java 后端/SQL 迁移/自动化测试与前端接口状态层（`api/bar/`、`v62/live/`、`v62/logic/`），跑通 1 分钟快门禁（`node --test` 全量 + 动了前端时 `fast-check.sh --fe`）后干净 `git commit`，把结果写进交接单「执行回执」并提交，交棒回 Gemini；Gemini 写完界面后 Opus 做「对接复核」（接力顺序和快路径见 CLAUDE.md / GEMINI.md）；
  - 双方**严格串行接力（一方 `git commit` 后另一方才动；干净标准为已入库文件无未提交改动）**，严禁并发改同一批文件；若老板当面指令 Gemini 直接顺手改小 Bug，仍可直接闭环。
- **UI「小程序发布版同源上网页 → 网页热调确认 → 直接同步发版小程序」铁律（老板 2026-12-13 拍板终定）**：
  1. **以微信小程序现行发布版源码（`代码/app/src/v62/`）为唯一主基线（Single Source of Truth）**，彻底告别双套脱节代码与手工二次抄写复刻；
  2. **先出 3 版挑方向 → 选定细化 → 同源实时网页工作台确认（老板 2026-12-13 拍板补充）**：凡涉及新页面或较大版式重构，**先不动真代码，画 3 套截然不同的真机比例并排对比稿给老板选定方向**；选定后再细化并落进真源码（`代码/app/src/v62/`），（涉及新增数据层的页面，过眼阶段只用静态方案或纯静态壳定字段，等数据层落好后再落进真源码接数据）通过 Chrome 同源手机壳工作台（`bash 代码/scripts/start-web-studio.sh` → `http://localhost:5190/studio.html`）真点真测、1 秒热更新微调；
  3. **确认即同源发版小程序**：老板在网页工作台点完确认后，跑本机 0-Token 门禁（`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp`），零二次复刻直接打包上传微信体验版/正式版（旧离线原型 `1kb_v63_studio.html` 退作历史视觉参考，不再拿它全量覆写小程序）。

---

## 二、省 Token 与高效交付五大死规矩（绝不可破）

1. **彻底禁用第三方高扣费模型（Opus 5.5 / Sonnet 5.5）**
   - 严禁通过 `agy --model claude-*` 或子代理调用任何 Claude 模型（第三方池扣周额度极狠，且长文件易超时白扣额度）。
2. **禁止滥用多代理蜂群与多轮红队循环**
   - 日常写功能、修 Bug **一律在当前主会话单兵直推**，只精准 `read_file` 需要改的那几段行号，严禁动不动拉 3 路、6 路子代理去通读几千行大文件；
   - **禁止多轮 `run_workflow` 循环审查**：日常改动只跑本机 **0-Token 硬门禁**；仅在整个大版本发版前且老板需要时，才可跑 **1 次** `flash` 轻量档单路 diff 抽检（严禁 `model="inherit"` 继承 `Carbon` 顶配跑子代理）。
3. **质量 100% 靠本机 0-Token 硬工具说话**
   - 后端改完直接跑定向测试 `node --test tests/<对应测试>.test.mjs`（几秒跑完，0 Token），提交前跑一遍全量 `node --test tests/` + `vue-tsc --noEmit` + `make_v63_css.py --check` + 小程序打包检查（全部在 Mac 本机 CPU 运行，**0 Token**）；
   - **日常取消 114 项微信模拟器全量走查**（脚本已过时、耗时 12 分钟）；发版靠 `upload-mp-tiyan.sh` 自带的 15 秒模拟器连体验服校验，只在大改开台 / 结账主流程且老板要求时跑专项走查（届时要先修脚本）。
4. **日常模型选型与工具全自动按需挂载（零手动开关）**
   - 日常开发建议主窗口常驻 **`Gemini 4 Neon`**；任何必须派发的简单辅助子任务显式指定 `Model: "flash"` 或 `"flash_lite"`；
   - **所有设计/视频/海报插件常驻不关，由 AI 自动识别任务挂载**：写收银代码时绝不乱读设计/视频技能（走 `1kb-feature-delivery` + `fast-check.sh`）；老板一提改界面自动调 `1kb-prototype-studio` / `mobbin` / `frontend-design`；一提做海报/视频/查爆款自动调 `canva-*` / `canvas-design` / `gemini-omni-flash-api` / `last30days-cn`，绝不让老板手动开关任何插件。
5. **高危安全红线零容忍（`.agents/hooks.json` 本机 0-Token 硬锁兜底）**
   - 严禁读取、打印、提交 5 个机密账号文件（`.env.local`、`.env.tiyan`、`*账号.md`、`给何吉的留言.txt`）；
   - 严禁对体验环境 `pos.1kb2027.com` 跑自动化测试或压测；
   - 每次数据库变更前必跑本机 `backup-db.sh` + `restore-check.sh`；
   - 部署体验服、上传体验版、`git push` 前必须先问老板确认；每完成一个干净版本及时 `/compact` 或开新会话减少历史上下文重复计费。
