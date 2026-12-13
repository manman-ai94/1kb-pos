---
name: 1kb-feature-delivery
description: >-
  Use in FULL_OWNERSHIP coding mode to implement 1Kb POS backend Java/SQL features,
  frontend uni-app v62/v63 views, and run 0-token silent targeted verification via
  fast-check.sh without wasting LLM quota.
---

# 1Kb 极简省流全栈交付 SOP（0-Token 传感器驱动）

## 一、极简全栈开发流（同源真网页实时调优、严禁多代理蜂群、严禁刷屏日志）
0. **凡涉及 UI / 弹层 / 交互改动，必经同源实时网页工作台给老板确认后再发小程序**：
   - 以小程序现行发布版源码（`代码/app/src/v62/`）为唯一主基线；改完立即运行 `bash 代码/scripts/start-web-studio.sh` 在 Chrome 实时网页工作台（`http://localhost:5190/studio.html`，四档机型 + 微信胶囊对齐线）供老板实测调优；
   - 确认定稿后零人工二次复刻，跑 `fast-check.sh --fe --mp` 验证零禁用语法与样式完整，经老板确认后同步发版小程序。
1. **先对 ≤5 行计划**：复杂改动先列「改哪几个文件 + 核心边界」，对准再动手，防跑偏返工。
2. **精准读段 + 3 秒静音单测**：
   - 按下方速查表**只读目标行段**（严禁通读两千行大文件，严禁满仓乱 `grep`）；
   - 改库前必跑：`bash 代码/scripts/backup-db.sh && bash 代码/scripts/restore-check.sh`；
   - 开发中一律用**静音校验器**（成功只吐 1 行，省掉 95% 日志 Token）：
     ```bash
     bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --build v63-member
     bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe
     ```
3. **封版提交 + 一版一清窗**：
   - 整批改完最后跑 1 次：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all`（改了前端交互再加跑 1 次模拟器走查）；
   - 更新 `文档/协作总线.md` 并 `git commit` 后，**立即提醒老板 `/compact` 或新开窗口**（守住 30k 上下文甜点区）。

## 二、业务 → 源码 → 定向单测 1:1 直达地图（免搜索税）
| 业务域 | 后端核心 (`.../module/bar/service/`) | 前端核心 (`代码/app/src/v62/`) | 3 秒定向单测简称 |
| --- | --- | --- | --- |
| 开台/点单/搭台/联台 | `BarOrderService`、`BarMinSpendService` | `live/tables.ts`、`views/TablesView.vue` | `bar-order` `v62-sub` `v62-link` `v62-minspend` |
| 收款/退款/签单/原位 | `BarPayService`、`BarSettleService` | `live/orders.ts`、`views/CheckoutView.vue` | `bar-pay` `v62-credit` `v62-inplace` `v62-split` |
| 支付通道/资金安全 | `BarPayChannelService`、`paychannel/*` | `overlays/WhiteQrPaymentModal.vue` | `v68-pay-channel` `v69-pay-safety` |
| 呼吧台收现 | `BarCashCallService` | `live/tables.ts`、`overlays/PendingCashSheet.vue` | `v63-cash-call` |
| 会员储值/扣卡/撤回 | `BarMemberService` | `live/member.ts`、`overlays/MemberSheet.vue` | `v63-member` |
| 盲盘交班/备用金/支出 | `BarShiftService`、`BarLedgerService` | `live/more.ts`、`overlays/ShiftCloseModal.vue` | `bar-shift` `v62-shift` `bar-ledger` |
| 存酒/到期唤醒/取酒 | `BarWineService`、`BarWakeService` | `live/wake.ts`、`overlays/LockerWakeSheet.vue` | `bar-wine` `v63-wine-wake` `v62-wine-use` |
| 老板看板/业绩提成 | `BarStatsService`、`BarPerfService`、`BarShareService` | `live/board.ts`、`views/BossDashboard.vue` | `v62-pulse` `v62-board-range` `v64-team-rank` |
| 员工岗位/权限/门店设置 | `BarPermService`、`BarStaffService` | `live/shop.ts`、`overlays/Shop*Sheet.vue` | `bar-staff` `v66-shop-manage` `v67-open-ready` |
| 客人扫码/赠酒/任务 | `BarGuestService`、`BarLiveService` | `live/guest.ts`、`views/GuestView.vue` | `v62-guest` |
| AI 简报/漏水雷达 | `BarAiCopilotService`、`BarDigestService` | `live/risk.ts` | `v67-ai-copilot` `bar-digest` |

## 三、绝不可破的代码硬红线（写时自检）
- **后端**：金额全用整数「分」；事务第一句必先锁单/锁行再查 `requestId`；新表必带 `tenant_id` 与双店隔离单测；涉外部通道接口加 `@BarNoDeadlockRetry`。
- **前端**：6.3 样式只由 `make_v63_css.py` 生成；组件必带 `virtualHost: true`；禁内嵌 `<svg>` / `<Transition>` / `uni.showModal`；真数据专属块包 `v-if="live.on"`；顶栏接 `--cap-right`、底栏抽屉接 `k64-safe-b` / `k64-sheet-pad`。
