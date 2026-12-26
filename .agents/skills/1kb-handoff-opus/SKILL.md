---
name: 1kb-handoff-opus
description: >-
  Use when preparing a back-to-back L3 read-only diff audit packet for Claude Opus 5.5
  (or fallback zero-context Gemini Carbon High), OR when the boss explicitly asks to
  switch back to dual-owner Gemini <-> Claude handoff mode with a 9-item contract.
---

# 1Kb L3 异构终审打包与双主程交接模板

> **现行默认模式（2026-12-18/25）**：日常由 **Gemini 4 Neon** 全栈直推，不再每版走双 AI 串行交接。本技能默认用于 **场景 A（L3 背对背异构终审）**；仅在老板明确指派切回双主程接力时使用 **场景 B（9 项交接单）**。

## 场景 A：L3 背对背只读 diff 终审打包（默认）
1. **前置确认**：本机 `fast-check.sh --fe [--mp] all` 全绿，且 `helium-audit.py` 命中 L3（高危 P0/P1 已修净复测）。
2. **精准投喂（严禁泄题、严禁扫全仓）**：
   - 仅传精准生产 `git diff <base>..HEAD` + 必要的上下游片段（不含测试噪音、**绝不附带 Helium 报告**，防止模型互相附和）；
   - 指定专责透镜：查 **跨服务漏锁、死锁序、整数分/算账失衡、越权绕过、跑冒滴漏、风控账本缺失**；
   - 额度兜底：若 `Opus 5.5` 返回 `429 RESOURCE_EXHAUSTED`，立刻改由独立零历史上下文的 `Gemini Carbon (High)` 接棒，严禁主程 Neon 自审。
3. **证伪与收口**：
   - 只要任意一模型独报高危 P0/P1，**不投票淘汰**；先写最小复现测试或 `grep` 核实；
   - 确认真 Bug → 先红后绿修复 → 重跑全量门禁与复审清零后，再交老板确认发版。

## 场景 B：垂直切片 Spec / 双主程 9 项交接单（仅明确启用时）
在 `文档/交接单/<版本号>.md`（一版一文件，不覆盖旧版）写清 3 段（需求 / 执行回执 / 验收结论），第一段固定 **9 项**：
1. 版本号与开工 `git rev-parse --short HEAD`
2. 一句话目标 + 本轮不做什么
3. 可测验收标准（场景 → 动作 → 期望数字/状态）
4. 钱的口径（实收/单数/业绩/提成/低消/退款冲回，后端整数分）
5. 权限矩阵（对应 `BarPermService` 岗位开关）
6. 界面与数据约定（函数名、字段名、`data-qa`）
7. 已知边界（搭台/联台/换桌/跨日/防重 `requestId`/断网）
8. 未定事项（单列，严禁臆测）
9. 做完是否发版（默认否，验收并获确认后再走 `1kb-release-tiyan`）
