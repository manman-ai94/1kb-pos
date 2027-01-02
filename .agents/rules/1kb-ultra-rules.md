---
trigger: always_on
description: "1Kb 酒吧收银系统 Antigravity 常驻省额度与防粗心硬约束（细节见 GEMINI.md 与文档/协作总线.md）"
---

# 1Kb · 常驻省额度与防粗心守卫

> 动态版本、SQL 编号与测试条数**一律只认 `文档/协作总线.md` 第 2 节**，完整规程见 `GEMINI.md` 与 `文档/AI多模型协同开发工作流.md`。

1. **主程与缓存防雪球纪律**：日常由 `Gemini 4 Neon` 单兵全栈直推（规划独立会话 `High`；编码独立会话 `Medium` 或 `Orchestrator (Neon)`）。**严禁同会话中途切换 `thinking_level`**（会击穿 Gemini 4 前缀缓存）。单切片尽量控制在 **≤ 15 个文件 / 1,500 行**，按行号精准读段不整文件乱吞；禁止无脑拉多代理蜂群读全仓，简单子任务显式用 `flash` / `flash_lite`。**主动清窗提醒**：每完成一个切片提交、切换阶段（规划 → 执行）或对话变长时，AI 必须主动提醒老板「该 `/compact` 或开新窗口了」并附 1 句新窗口开场口令。
2. **先本机 0-Token，日常切片单路轻量审计（不喊 Carbon）**：
   - 改代码后跑定向测试，提交前跑全量：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe all`（动 UI/配置加 `--mp`，单包 ≤ 2 MB）；
   - **日常切片一律不触发 Carbon**：L1 微改用内置只读 `Gemini Helium (Medium)`，L2 常规（含改报表列、UI 排版、普通入口显示权限）用内置只读 `Gemini Helium (High)` 单审过关即可（0 额外 API 费；禁止纯文案小改烧 `XHigh`；`helium-audit.py` 仅作命令行备选）。
3. **发版前 L3 精准核心并发总审 + 仅 P0 增量复验（SOP v1.2.0）**：
   - **L3 核心发版总审**：整个版本写完准备发版前，先跑 `bash 代码/scripts/core-diff.sh --stat [基准tag]`；仅当命中真正动到**资金计算 / 事务锁 / 权限校验 / 状态机 / SQL 迁移**的后端核心变更时，把裁剪后的精简核心 diff（剔除纯 UI/CSS/测试）**同时并行**派发给 `Helium (High)` + 零上下文 `Carbon (High)` 各审 **1 轮**（背对背不看彼此报告）；单模型独报高危先写测/`grep` 证伪；**仅 P0 致命漏洞**由原检出方针对修复增量 diff 复验，**P1/P2 问题写先红后绿自动化测试 + 全量回归通过即结案**，不再喊 Carbon 二轮返工。
   - **L3+ 封板 / 真支付特批**：`Opus 5.5` 仅限**老板或 Nova 点名特批**启动 1 轮背对背精准 diff 终极守门，平时严禁私自调用；`DeepSeek` 仅真支付直连前按需可选，日常不接；严禁 Neon 自审。
4. **提交前 4 道机械锁**：① 核对 `edit_file` 替换次数；② 改写接口/弹窗/权限全仓 `grep` 同类入口；③ 改资金/统计核对全链路消费端；④ 跑通 `--fe all`（覆盖 `v62/` + `sub-shop/`）与 0 禁用语法检查。
5. **同源 UI 与工具隔离**：以 `v62/` + `sub-shop/` 为唯一主基线，先推 `pos.1kb2027.com/preview` 真机打磨过审再上小程序。写代码时静默隔离设计/海报/视频技能；提 UI/海报/视频/竞品时自动挂载对应技能。
6. **高危安全硬锁（`.agents/hooks.json` 兜底）**：严禁读写/提交 5 个机密账号文件；严禁对 `pos.1kb2027.com` 跑自动测试/压测；改库前必跑 `backup-db.sh && restore-check.sh`；部署、上传体验版、`git push` 前须获老板确认；**老板一旦点头发版/发体验版，即代表打包授权完整 5 步闭环（同步预览 + 部署后端 + 传体验版 + 刷新总账/进度记录并 `git push` 打 tag + 运行 `sync-notebooklm-drive.py` 原地覆盖 Google Drive），少任何一步严禁汇报发版完成**。
