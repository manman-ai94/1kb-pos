---
trigger: always_on
description: "1Kb 酒吧收银系统 Antigravity 常驻省额度与防粗心硬约束（细节见 GEMINI.md 与文档/AI多模型协同开发工作流.md）"
---

# 1Kb · 常驻省额度与防粗心守卫

> 动态版本、SQL 编号与测试条数**一律只认 `文档/协作总线.md` 第 2 节**，完整 SOP 详规见 `文档/AI多模型协同开发工作流.md`。

1. **主程与缓存防雪球纪律**：日常由 `Gemini 4 Neon` 单兵全栈直推（规划独立会话 `High`；编码独立会话 `Medium` 或 `Orchestrator (Neon)`）。**严禁同会话中途切换 `thinking_level`**（会击穿 Gemini 4 前缀缓存）。单切片尽量控制在 **≤ 15 个文件 / 1,500 行**，按行号精准读段不整文件乱吞；禁止无脑拉多代理蜂群读全仓，简单子任务显式用 `flash` / `flash_lite`。**主动清窗提醒**：每完成一个切片提交、切换阶段（规划 → 执行）或对话变长时，AI 必须主动提醒老板「该 `/compact` 或开新窗口了」并附 1 句新窗口开场口令。
2. **先本机 0-Token，再分层审计（SOP v1.3.0）**：
   - 改代码后跑定向测试，提交前跑全量：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe all`（动 UI/配置加 `--mp`，单包 ≤ 2 MB）；
   - **切片与发版审计**：日常切片走内置 `Helium`（L1 `Medium` / L2 `High`）；核心 diff ≥300 行或动锁/SQL/权限/幂等时后台异步派零上下文 `Carbon (High)` 并 `--mark <sha>` 推游标入 git，发版仅补审游标后增量 + `Helium (High)` 专审前端钱/防重 + 跨切片不变量检查，**资金/锁/死锁/越权/幂等无论 P0/P1 一律原检出方复验**，留痕写入 `<版本>-audit.md`（详规见 `文档/AI多模型协同开发工作流.md`）。`Opus 5.5` 仅老板/Nova 点名特批，DeepSeek 暂不接，严禁 Neon 自审。
3. **提交前 4 道机械锁**：① 核对 `edit_file` 替换次数；② 改写接口/弹窗/权限全仓 `grep` 同类入口；③ 改资金/统计核对全链路消费端；④ 跑通 `--fe all`（覆盖 `v62/` + `sub-shop/`）与 0 禁用语法检查。
4. **同源 UI 与工具隔离**：以 `v62/` + `sub-shop/` 为唯一主基线，先推 `pos.1kb2027.com/preview` 真机打磨过审再上小程序。写代码时静默隔离设计/海报/视频技能；提 UI/海报/视频/竞品时自动挂载对应技能。
5. **高危安全硬锁（`.agents/hooks.json` 兜底）**：严禁读写/提交 5 个机密账号文件；严禁对 `pos.1kb2027.com` 跑自动测试/压测；改库前必跑 `backup-db.sh && restore-check.sh`；部署、上传体验版、`git push` 前须获老板确认；**老板一旦点头发版/发体验版，即代表打包授权完整 5 步闭环（同步预览 + 部署后端 + 传体验版 + 刷新总账/进度记录并 `git push` 打 tag + 运行 `sync-notebooklm-drive.py` 原地覆盖 Google Drive），少任何一步严禁汇报发版完成**。
