---
name: 1kb-release-tiyan
description: >-
  Use when deploying a QA-approved 1Kb POS backend build to the staging server
  (pos.1kb2027.com) and/or uploading a new WeChat Mini Program experience build
  (体验版). Enforces strict safety checks, DB backup, and release documentation.
---

# 1Kb 体验环境与小程序体验版安全发布 SOP

## 发布前置硬门禁（少一条不准发）
1. 已获得老板明确的发版授权（或本轮任务已明确授权自动上传指定版本号）；
2. 已通过 `bash 代码/scripts/qa-gate.sh --no-gemini` 全量门禁；
3. 已通过 `1kb-qa-redteam` 三路并行红蓝验收且结论为【通过】；
4. 代码已干净 `git commit`，无未跟踪临时垃圾文件。

## 发布禁区（铁律，违者立刻停止）
- 严禁对着体验环境 `pos.1kb2027.com` 跑 `node --test` 或压测；
- 严禁修改、打印或外泄体验环境真实账号密码；
- 严禁在微信公众平台点击「提交审核」、严禁触碰 AppSecret 与上传密钥；
- 体验环境最近 30 分钟内有真人在使用时，除非老板明确要求 `--force`，否则不强行重启后端。

## 标准发布步骤
1. **更新体验环境后端**（后端或 SQL 有改动时必跑；纯前端改动可跳过并在简报中写明）：
   ```bash
   bash 代码/deploy/tiyan/deploy-tiyan.sh
   ```
   该脚本自动完成：检查在线使用情况 → 数据库备份 → 校验并上传新包 → 执行增量 SQL 迁移 → 重启服务 → 跑通 3 项线上自查。
2. **构建并上传微信小程序体验版**：
   ```bash
   bash 代码/scripts/upload-mp-tiyan.sh <版本号如0.6.5> "<中文版本备注>"
   ```
   确认终端输出含 `✔ upload`、包体积 < 1 MB，并核对生成的回执文件（`文档/整改/过程记录/上传回执/`）。
3. **同步项目总账**：
   - 更新 `文档/协作总线.md` 第 2 节「当前版本快照」（体验版版本号、SQL 编号、包校验码前 16 位、测试条数）与对应小结；
   - 更新 `文档/整改/进度记录.md` 末尾记录本轮上线实况、未在真机验过的点与待老板拍板事项。
4. **给老板的简报格式**：
   - 版本号与后端包状态（是否更新了后端 / 执行了哪条 SQL）；
   - 门禁与红蓝验收摘要（测试数 / 走查数 / 主包大小）；
   - 真手机重点验收路径（3 条以内，一眼就能上手试）。
