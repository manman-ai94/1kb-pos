---
name: 1kb-handoff-opus
description: >-
  Use when preparing a zero-context L3 read-only core-diff audit packet for Gemini
  Carbon High (default under SOP v1.3.0) or boss-approved Claude Opus 5.5, OR when
  the boss explicitly asks to switch back to dual-owner handoff mode with a 9-item contract.
---

# 1Kb L3 核心审打包（默认 Carbon）与双主程交接模板

> **现行默认模式（2027-01-02 · SOP v1.3.0）**：日常由 **Gemini 4 Neon** 全栈直推。本技能默认用于 **场景 A（零上下文 `Gemini Carbon (High)` 异步切片审与发版增量收口打包）**；`Claude Opus 5.5` 仅在 L3+ 封板/真支付由老板或 Nova 点名特批启用（DeepSeek 暂不接）；仅老板明确指派切回双主程接力时才用 **场景 B（9 项交接单）**。

## 场景 A：L3 异步核心审与发版增量收口打包（默认 Carbon，SOP v1.3.0）
1. **前置确认**：工作区已跟踪改动干净已提交，且已过本机 `fast-check.sh --fe [--mp] all`；运行 `bash 代码/scripts/core-diff.sh --stat`（退出码 `10` 表示未命中核心变更，无需派 Carbon）。
2. **裁剪与按域分块（默认 `-U15` + 仅加锁方法完整函数，严禁泄题/扫全仓）**：
   - **切片异步审**（核心 diff ≥ 300 行或动锁/SQL/权限/幂等）：
     `bash 代码/scripts/core-diff.sh --since <上片sha> --chunk 800 --out /tmp/l3-sN`（每块严格 ≤800 行）
     后台异步派发零上下文 `Carbon (High)` 只读审（不阻塞主程开下一片；若报 P0 且下一片改同块先停修）；清零后执行 `bash 代码/scripts/core-diff.sh --mark <已审sha> --model Carbon-High` 推进游标 `文档/交接单/.l3-audited-upto` 并提交进 git。
   - **发版前增量收口**（整版核心 < 800 行的小版本可免切片异步，发版前一次性审完）：
     ① 对 `--since <游标sha>` 未审增量补审；
     ② 派 `Helium (High)` 专审 `core-diff.sh --only fe`（前端钱与防重）及测试断言变更段；
     ③ 附 `文档/AI多模型协同开发工作流.md` 第四节「锁序与不变量清单」做跨切片检查；
     ④ **L3+ 特批**：仅老板或 Nova 明确点名时，再加开 1 轮背对背 `Opus 5.5`（遇 `429` 由 `Carbon (High)` 兜底，严禁主程 Neon 自审）。
   - **专责透镜**：查 **跨服务漏锁、死锁序、整数分/算账失衡、越权绕过、`requestId（ridKeeper 校验）` 幂等、测试减测/未归类后端告警、风控账本缺失**。
3. **证伪、按类型复验与留痕**：
   - 任何高危孤点**不投票淘汰**，先写最小复现测试或 `grep` 核实；
   - **按类型不按标签**：凡 **算错钱 / 锁 / 死锁 / 越权 / 幂等** 类问题，无论标 P0 还是 P1，一律由原检出方复验修复增量 diff；其余 P1/P2 补先红后绿自动化测试 + 全量回归通过即结案；
   - 将范围、模型与结论（含 `P0=0`）写入 `文档/交接单/<版本>-audit.md`。

## 场景 B：垂直切片 Spec / 双主程 9 项交接单（仅明确启用时）
在 `文档/交接单/<版本号>.md`（一版一文件，不覆盖旧版）写清 3 段（需求 / 执行回执 / 验收结论），第一段固定 **9 项**：
1. 版本号与开工 `git rev-parse --short HEAD`
2. 一句话目标 + 本轮不做什么
3. 可测验收标准（场景 → 动作 → 期望数字/状态）
4. 钱的口径（实收/单数/业绩/提成/低消/退款冲回，后端整数分）
5. 权限矩阵（对应 `BarPermService` 岗位开关）
6. 界面与数据约定（函数名、字段名、`data-qa`）
7. 已知边界（搭台/联台/换桌/跨日/防重 `requestId（ridKeeper 校验）`/断网）
8. 未定事项（单列，严禁臆测）
9. 做完是否发版（默认否，验收并获确认后再走 `1kb-release-tiyan`）
