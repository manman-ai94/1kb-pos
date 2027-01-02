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
1. 已获得老板明确的发版授权（**老板只要点头「发版 / 发体验版」，即打包授权下方全部 5 步闭环，含 `git push --tags` 与 Google Drive 同步，禁止只发体验版却漏推 GitHub 或漏同步 Drive**）；
2. 已通过 `bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all` 全量 0-Token 门禁（主包/各分包 ≤ 2 MB、总包 ≤ 20 MB、0 禁用语法/DOM）；
3. **审计与游标收口（SOP v1.3.0）**：执行 `bash 代码/scripts/core-diff.sh --stat [上版tag]`（返回 `exit 10` 表示无核心变更可跳过 L3）；命中核心变更时，已完成切片异步审后的游标增量补审 + `Helium (High)` 前端钱/防重专审（`--only fe`）+ 跨切片「锁序与不变量清单」核验（整版核心 < 800 行可一次性审完），资金/锁/死锁/越权/幂等类问题（无论 P0/P1）已由原检出方增量复验清零，且已落盘 `文档/交接单/<版本号>-audit.md`（含 `P0=0`）；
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
   bash 代码/scripts/upload-mp-tiyan.sh <版本号如v1.8.0> "<中文版本备注>"
   ```
   确认输出含 `✔ upload`、**主包 ≤ 2 MB、各分包 ≤ 2 MB、总包 ≤ 20 MB**，并核对上传回执（`文档/整改/过程记录/上传回执/`）。
4. **同步项目总账、GitHub 与 Google Drive（原地覆盖，缺一不可）**：
   - 刷新 `文档/协作总线.md` 第 2 节精简快照与 `文档/整改/进度记录.md`；
   - 运行 `python3 代码/scripts/sync-notebooklm-drive.py --version <v版本号> --desc "<摘要>"` 完成固定 ID 原地覆盖并更新 `文档/notebooklm-drive-manifest.json`；
   - 提交总账/进度/审计记录/回执/`manifest.json`，打 `<v版本号>` 标签并执行 `git push origin v0.6.0-prep && git push origin <v版本号>`。
5. **发版收尾 0-Token 机械核对（必须全绿才准汇报“发版完成”，先传 `VER` 参数）**：
   ```bash
   VER=<v版本号>
   [ -n "$VER" ] && [ -z "$(git status --short)" ] && [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/v0.6.0-prep)" ] && git ls-remote --tags origin "refs/tags/$VER" | grep -q "$VER" && grep -q "\"version\": \"$VER\"" 文档/notebooklm-drive-manifest.json && [ -f "文档/交接单/${VER}-audit.md" ] && grep -q "P0=0" "文档/交接单/${VER}-audit.md" && echo "OK: RELEASE CLOSED ($VER)"
   ```
6. **简报格式**：版本号与后端/SQL 状态 · 门禁与审计摘要（测试数 / 主包与分包大小 / audit 文件结论）· 真机重点验收路径（≤ 3 条）。
