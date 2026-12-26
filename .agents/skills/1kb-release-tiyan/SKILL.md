---
name: 1kb-release-tiyan
description: >-
  Use when deploying a QA-approved 1Kb POS backend build to the staging server
  (pos.1kb2027.com) and/or uploading a new WeChat Mini Program experience build
  (体验版). Enforces strict safety checks, DB backup, subpackage 2MB limits,
  and Google Drive in-place sync.
---

# 1Kb 体验环境与小程序体验版安全发布 SOP

## 发布前置硬门禁（少一条不准发）
1. 已获得老板明确的发版授权（或本轮任务已明确授权自动上传指定版本号）；
2. 已通过 `bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all` 全量 0-Token 门禁（主包/各分包 ≤ 2 MB、总包 ≤ 20 MB、0 禁用语法/DOM）；
3. 已通过 `python3 代码/scripts/helium-audit.py` 自动分级审计且 P0/P1 清零；**L3 核心大改动**已另过 1 轮背对背只读异构终审（`Opus 5.5`；`429` 自动切零上下文 `Carbon High`）；
4. 代码已干净 `git commit`，无未跟踪临时垃圾文件。

## 发布禁区（铁律）
- 严禁对着体验环境 `pos.1kb2027.com` 跑 `node --test` 或压测；
- 严禁修改、打印或外泄体验环境真实账号密码；
- 严禁在微信公众平台点击「提交审核」、严禁触碰 AppSecret 与上传密钥；
- 体验环境最近 30 分钟内有真人在使用时，除非老板明确要求 `--force`，否则不强行重启后端。

## 标准发布步骤
1. **同步外网静态预览口**（前端有改动时）：`bash 代码/deploy/tiyan/sync-preview.sh`；
2. **更新体验环境后端**（后端或 SQL 有改动时必跑）：`bash 代码/deploy/tiyan/deploy-tiyan.sh`（自动查在线、备份库、传包、跑增量 SQL、重启、3 项线上自查）；
3. **构建并上传微信小程序体验版**：
   ```bash
   bash 代码/scripts/upload-mp-tiyan.sh <版本号如v1.1.2> "<中文版本备注>"
   ```
   确认输出含 `✔ upload`、**主包 ≤ 2 MB、各分包 ≤ 2 MB、总包 ≤ 20 MB**，并核对上传回执（`文档/整改/过程记录/上传回执/`）。
4. **同步项目总账与 Google Drive（原地覆盖）**：
   - 刷新 `文档/协作总线.md` 第 2 节快照与 `文档/整改/进度记录.md`；
   - 经老板确认 `git push` + tag 后运行：`python3 代码/scripts/sync-notebooklm-drive.py --version <版本号> --desc "<摘要>"`。
5. **简报格式**：版本号与后端/SQL 状态 · 门禁与审计摘要（测试数 / 主包与分包大小 / 审计等级）· 真机重点验收路径（≤ 3 条）。
