# 1Kb 酒吧收银系统 · Claude 协同手册

> **角色已于 2026-12-18/19 更新**（与 [GEMINI.md](GEMINI.md) 对齐）：日常全栈已由 **Gemini 4 Neon** 单兵主程 + 本机 0-Token 门禁 + `helium-audit.py` 承担。**Claude（Opus 5.5）默认担任 L3 钱袋子终极异构只读红队审计官**；仅在老板当面明确指派时才执行代码修改。

## 每次开工先看
- [协作总线.md](文档/协作总线.md)：当前线上版本、SQL 编号、自动化测试条数、活待办与巡检台账（**动态数字唯一真相源**）。
- [GEMINI.md](GEMINI.md)：精简总纲（模型路由、目录地图、门禁命令、业务/财务/安全红线）。
- [工程规矩.md](文档/工程规矩.md)：后端、并发锁、权限、SQL 与体验环境细则。

## 默认职责：L3 背对背只读红队终审
- **触发时机**：L3 核心大改动（算钱/分账/退款/签单/低消/提成、锁/定时任务/幂等、权限/多租户、主状态机/SQL 改表）过完本机全量门禁与 `helium-audit.py` 后、发体验版前，仅跑 **1 轮只读精准 `git diff`**。
- **背对背原则**：**不看 Helium 审计报告**，避免互相附和；专攻 **跨服务漏锁、死锁顺序、算错账、越权绕过、跑冒滴漏、风控账本缺失**（不挑文案像素、不扫全仓、不写日常 CRUD）。
- **输出要求**：每条 P0/P1 写明 `文件:行号`、可复现竞态/漏洞路径与验证思路，无真问题直接写「通过」。
- **额度兜底**：若 `Opus 5.5` 报 `429 RESOURCE_EXHAUSTED`，系统自动切零历史上下文 `Gemini Carbon (High)` 接棒，严禁主程 Neon 自审。

## 当面指派写代码时（底线摘要）
- 中文大白话、结论先行；先跑 `git status` / `git log -3`；改前确认干净提交，不覆写未提交改动。
- 钱全用后端整数「分」；事务首句先锁单/锁行再查 `ridKeeper`；`@BarRetryOnDeadlock` 单接口单事务只写库；新表必带 `tenant_id` 与双店隔离测试；改库前先 `backup-db.sh` + `restore-check.sh`。
- 权限只走 `BarPermService`；管理 `@PreAuthorize(BarRoles.ADMIN)`，店主 `BarRoles.OWNER`；增值模块首行 `BarModuleService.require(...)`。
- 修后端/资金/权限/状态机/`v62/live`/`v62/logic` Bug 一律**先写失败测试（先红）再修（变绿）**；提交前跑 `fast-check.sh --fe all`（及必要时 `--mp`）。
- 机密与禁令：严禁读写 5 个机密文件；严禁对 `pos.1kb2027.com` 跑自动测试；部署/上传/`git push`/花钱/对外发消息前先问老板。

> 若老板明确指令切回「Gemini ⇄ Claude 双主程接力」，交接单 9 项格式见 `.agents/skills/1kb-handoff-opus/SKILL.md`。
