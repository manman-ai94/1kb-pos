---
name: 1kb-qa-redteam
description: >-
  Use when conducting independent, rigorous QA audits on 1Kb POS code changes,
  simulator screenshots, or release candidates. Runs a 3-way parallel Red-Team
  workflow via run_workflow covering financial/concurrency redlines, mini-program
  cross-platform gates, and pixel-level 6.3 visual fidelity.
---

# 1Kb 轻量只读验收官（仅大版本发版前按需跑 1 次 · 锁定 Flash 省额度档）

> ⚠️ **省 Token 铁律（2026-12-13 老板立规）**：日常提交**禁止调用本工作流**（日常只跑本机 0-Token `qa-gate.sh --no-gemini`）；仅在老板明确要求大版本发版前独立抽检时运行 **1 次**，且脚本内已硬锁定 `model="flash"`，严禁使用 `Carbon` 或 `Opus 5.5`，严禁多轮死循环重跑！

## 触发时机
- 每次准备提交版本或上传体验版（`0.6.x`）之前；
- 涉及钱（收款、退款、反结账、会员储值/扣卡/撤回、提成、签单、盲盘交班）或权限改造后；
- 涉及新页面 / 多机型适配改动并完成四档实拍拼图后。

## 执行步骤
1. **先确保本地硬门禁已跑过**（若未跑，先执行）：
   ```bash
   bash 代码/scripts/qa-gate.sh --no-gemini "<本轮改动摘要>"
   ```
2. **调用 `run_workflow` 执行三路并行红蓝对抗脚本**：
   - `ScriptPath`: `/Users/man/酒吧收银系统/.agents/skills/1kb-qa-redteam/scripts/redteam_audit.py`
   - `Args`:
     ```json
     {
       "summary": "本轮改动一句话摘要",
       "base_ref": "HEAD~1",
       "screenshots": [
         "/Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/模拟器实拍-0.6.x/拼图/..."
       ]
     }
     ```
3. **三路并发审查职责**：
   - **路 1 · 财务、权限与并发红线官**：核查后端分单位算账、行锁顺序、`ridKeeper` 防重、`@BarRetryOnDeadlock` 单事务铁律、`tenant_id` 多租户隔离、签单隔离、充卡计业绩/扣卡不计业绩、混付退款归零、盲盘公式。
   - **路 2 · 小程序跨端与工程门禁官**：核查 `virtualHost: true`、零 `<svg>` / `<Transition>` / `uni.showModal`、无 `??`/`?.`、动态胶囊 `--cap-*` 与安全区 `--safe-b` / `k64-sheet-pad`、前端绝不拿明细覆盖后端合计、权限隐藏敏感列。
   - **路 3 · 6.3 视觉像素对照官**：逐张核对四档实拍拼图与 `preview_*.png` 母本，查 90/8/2 配色、胶囊 0px 对齐、基线对齐、红雾层次、窄屏截断防折行、长屏无留黑、矮屏无裁切。
4. **严格输出与打回规则**：
   - 三路结果由脚本汇总，输出标准三段式验收报告（**一、界面差异；二、逻辑与源码漏洞；三、下一步优先级 P0→P1→P2**），逐项标 **【通过】 / 【不通过】**；
   - **只要存在任意 1 条 P0 或未解决的 P1，一律判定【不通过】**，打回修完后必须重跑门禁与复验，绝不带病发版。
