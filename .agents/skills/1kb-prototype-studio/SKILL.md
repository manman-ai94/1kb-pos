---
name: 1kb-prototype-studio
description: >-
  Use when designing, refining, or iterating 1Kb POS UI prototypes (Boss Dashboard,
  Tables, AI Assistant, Orders, More, Guest pages), capturing multi-device Playwright
  reference screenshots, opening the latest prototype in Google Chrome for boss review,
  or regenerating mini-program CSS via make_v63_css.py.
---

# 1Kb 真·小程序同源网页评审台与视觉工坊（Studio）

本技能固化了 1Kb POS 的**「小程序现行真代码直上 Chrome 实时手机壳网页 → 网页热调确认 → 零复刻直接同步发版小程序」**全工具链，彻底消灭双套代码漂移与手工二次抄写。

## 关键文件路径
- **同源实时网页工作台（唯一主评审台）**：`界面稿/真机网页评审台/studio-live.html`（由 `代码/app/vite.config.ts` 在本机 H5 开发态挂载于 `http://localhost:5190/studio.html`，零字节进小程序包）
- **一键启动脚本**：`代码/scripts/start-web-studio.sh`（默认直连体验服真数据 `pos.1kb2027.com`，与微信体验版小程序 100% 实时同库同步；顶栏可一键切回本机开发库）
- **一键同步发版脚本**：`代码/scripts/sync-web-to-mp.sh`（网页调完 UI 确认后，一条命令完成同源校验 + 打包 + 上传微信体验版）
- **小程序同源真源码**：`代码/app/src/v62/`（Vue 3 + uni-app，同时编 H5 网页与微信小程序）
- **跨端样式检查与生成**：`界面稿/6.3-全端升级方案/make_v63_css.py`
- **历史离线原型参考（退作参考档案）**：`界面稿/6.3-全端升级方案/1kb_v63_studio.html`

## 视觉与跨端死规矩（每次改动前必核）
1. **90 / 8 / 2 色彩纪律**：黑曜石 `#060609`、冷石墨 `#0F0F14`、拉丝铂金银 `#CFD6E6/#E5E8F0`、绯烟红 `#C4253D`（主交易动作 / 脉搏 / 告警）；彻底零荧光网吧感。
2. **微信胶囊 0px 水平对齐**：所有一级顶栏高度对齐 `--cap-h`，右侧预留 `--cap-right`，在网页工作台开启「微信胶囊」叠加层直接肉眼核验。
3. **跨端同源合法写法**：
   - 新增样式统一写进显式 `.k63-*` 类（纯类选择器，不写标签选择器）或复用 `tw62.css` / `k63.css` 已有类，并通过 `make_v63_css.py --check` 验证 0 缺类；
   - 严禁内嵌 `<svg>`、严禁 `<Transition>`、严禁 `uni.showModal`，组件必带 `virtualHost: true`；
   - 所有大号金额、时间、桌号使用 `Outfit` + `tabular-nums`，`¥` 与数字拆分为并排元素防安卓渐变错位。

## 标准操作流（先 3 版选方向 → 再同源单源落地）
0. **大改版/新排版先出 3 套并排对比稿（老板 2026-12-13 立规）**：
   - 遇到新页面设计或版式大调，**先不动 `代码/app/` 真源码**，在 `界面稿/真机网页评审台/` 生成一份 393×852 真机比例的 **3 套独立方向并排对比页**（用 Chrome 打开让老板一眼选出方向）；选定 1 版细化定调后，再直接落进 `代码/app/src/v62/`。
1. **一键启动小程序同源实时网页工作台并弹 Chrome**：
   ```bash
   bash 代码/scripts/start-web-studio.sh
   ```
   - 浏览器打开 `http://localhost:5190/studio.html`，内嵌的就是 `代码/app/` 正在发版的小程序真代码（默认通过 Vite 代理 `/tiyan-api` 直连体验服真数据 `pos.1kb2027.com`，与微信体验版小程序 100% 实时同库同步；顶栏可随时切换「本机开发库」），并支持 `SE 375 / 15 Pro / Pro Max / 三星S25` 与 `商家真店版 / 3D 登录页 / 离线演示版 / 客人扫码页`。
2. **在 `代码/app/src/v62/` 精准调整指定功能 UI**：
   - 保存后 Chrome 1 秒热刷新（HMR；修改纯 `.ts` 逻辑后可点顶栏「强刷」），自查多机型截图确认零截断、零溢出、胶囊对齐后请老板在 Chrome 实测微调。
3. **老板确认后一键同步发版小程序**：
   ```bash
   # 本地预检同源包一致性（0-Token，不上传微信）
   bash 代码/scripts/sync-web-to-mp.sh --check-only
   # 获老板确认后，一键校验 + 打包 + 连通性抽检 + 上传微信体验版
   bash 代码/scripts/sync-web-to-mp.sh <版本号> "<更新说明>"
   ```
   - 零人工二次复刻，确认门禁全绿并获老板同意后即可同步上传体验版/正式版。
