---
name: 1kb-qa-redteam
description: >-
  ARCHIVED/MANUAL-ONLY: Legacy 3-way Flash red-team workflow for 1Kb POS.
  Replaced in normal workflow by helium-audit.py (Decision-2 auto-tiering) plus
  L3 back-to-back Opus 5.5 / Carbon High diff audit. Only invoke when the user
  explicitly requests the legacy redteam_audit.py script.
---

# 1Kb 历史三路并行验收脚本（已降级为手动备选）

> ⚠️ **状态说明（2026-12-25）**：日常审计已统一升级为 `python3 代码/scripts/helium-audit.py`（内置 `gemini-decision-2` 自动定 L1/L2/L3）+ L3 发版前背对背只读异构终审（`Opus 5.5` / `Carbon High`）。**除非老板明确点名要求跑旧脚本 `redteam_audit.py`，否则不要主动触发本技能。**

## 手动点名启用时的纪律
1. 先跑本机 0-Token 门禁：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all`（分包各 ≤ 2 MB / 总包 ≤ 20 MB）；
2. 脚本内硬锁定 `model="flash"`，仅跑 1 次，严禁多轮循环；
3. 关注点须覆盖现行目录 `v62/` 与 **`sub-shop/`**（含 `wx.showModal` ≤ 4 字、`virtualHost: true`、无 SVG/`<Transition>`、分单位、锁序、多租户隔离）；
4. 报出的 P0/P1 一律先写测/`grep` 证伪后再改。
