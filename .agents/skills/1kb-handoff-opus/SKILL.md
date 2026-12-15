---
name: 1kb-handoff-opus
description: >-
  Use when drafting a versioned handoff document (文档/交接单/<版本号>.md) for Claude App
  Opus 5.5, OR when reviewing Opus 5.5's completed execution receipt and git diff before
  staging deployment and WeChat Mini Program release. Enforces the exact 3-section,
  9-item contract aligned with CLAUDE.md (a994f61) and GEMINI.md.
---

# 1Kb 双 AI 标准交接与验收作业手册（Gemini ⇄ Claude App Opus 5.5）

## 场景 A：起草新版本交接单（交给 Claude App Opus 5.5 执行前）

1. **需求先过商业与口径关**：
   - 若产品经理或老板的需求有模糊口径（钱/权限/边界未定），先用大白话整理成 2–4 个选择题（可配合 `/grill-me`）让老板/产品经理拍板，**未定项单独列出，绝不替老板瞎猜**。
2. **先落全部前端 UI（0.9.4 起由 Gemini 包圆）并提交**：
   - 大版式重构先在 `http://localhost:5190/studio.html` 给老板过眼确认；小改动直接改完 `代码/app/src/v62/views/*.vue`、`overlays/*.vue`（改完由 `v62_ui_guard.py` 0.5 秒自动校验样式）；
   - 确认 `bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe` 通过后，先干净 `git commit`（保证已入库文件无未提交改动）。
3. **建分版本交接单 `文档/交接单/<版本号>.md`（一版一文件，绝不覆盖旧版）**：
   - 第一段 **「一、需求与口径约定（Gemini 起草）」** 必须写齐以下 **9 项**：
     1. **版本号与开工提交号**：目标版本号（看 `文档/协作总线.md` 第 2 节递增）+ 当前 `git rev-parse --short HEAD`；
     2. **一句话目标 + 本轮不做什么**：划清范围防蔓延；
     3. **可测验收标准**：每条需求写成「什么场景 → 点什么 → 期望看到什么数字/状态」；
     4. **钱的口径**：逐项写清是否计入实收、单数、业绩、提成、低消，以及退款/撤回/冲回规则（后端全量整数分）；
     5. **权限矩阵**：逐项明确店主 / 店长 / 收银 / 外场（对应 `BarPermService` 岗位开关）谁能操作、谁能看到；
     6. **界面与数据约定**：界面调用的函数名、读取的字段名、关键按钮的 `data-qa` 标识；
     7. **已知边界情况**：搭台、联台、换桌、跨营业日、重复点击（幂等 `requestId`）、断网弱网、已结清留桌；
     8. **未定事项**：有待定项单列，明确告知 Opus 碰到停下来问老板；
     9. **做完是否发版**：默认写「否：写完跑通门禁、补回执并 `git commit`，交回 Gemini 验收后再经老板确认发版」。
   - 预留第二段 **「二、执行回执（Opus 5.5 填写）」** 和第三段 **「三、验收结论（Gemini 填写）」** 模板骨架。
4. **提交交接单并给老板 1 句直发 Claude App 的口令**：
   - `git add 文档/交接单/<版本号>.md && git commit`；
   - 输出 1 段可直接 `/copy` 发给 Claude App（Opus 5.5）的极简接棒口令。

---

## 场景 B：验收 Opus 5.5 完成的代码（发版前必做）

1. **读回执与 `git diff`**：
   - 先读 `文档/交接单/<版本号>.md` 第二段「执行回执」与 `git log -5`、`git diff <开工提交>..HEAD`；
   - 确认 Opus 已跑通 1 分钟快门禁：全量 `node --test tests/` 0 失败 + 动了前端时 `fast-check.sh --fe` 0 错（日常不再要求 12 分钟模拟器全量走查）。
2. **三段式严格审查（改钱/权限/并发轮次必做逐行逻辑审查！）**：
   - **界面与口径核对**：对照 9 项验收标准、90/8/2 视觉铁律与字段约定逐项核验；
   - **逻辑与源码漏洞**：逐行查分单位计算、退款/低消/折扣上限、并发锁顺序（防死锁）、幂等 `requestId`、多租户隔离与越权绕过；
   - **分级结论**：按 P0（阻断发版）→ P1（影响体验）→ P2（抛光延后）清晰标 **通过 / 不通过**。
3. **写回第三段「验收结论」**：
   - 不通过：列出精确文件、行号与修复要求，提交回执并给老板 1 句退回 Opus 修复的口令；
   - 通过：写清【验收通过】，跑 `fast-check.sh --fe` 与同源包核对，向老板汇报摘要并**等待老板确认**后再按 `1kb-release-tiyan` 技能执行体验服部署与微信体验版上传。
