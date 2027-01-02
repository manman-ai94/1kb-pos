---
name: 1kb-feature-delivery
description: >-
  Use in FULL_OWNERSHIP coding mode to implement 1Kb POS backend Java/SQL features,
  frontend uni-app v62/sub-shop views, vertical-slice tickets, and run 0-token
  silent verification via fast-check.sh and SOP v1.3.0 async core-diff review.
---

# 1Kb 极简省流全栈交付 SOP（垂直切片 + 0-Token 驱动）

## 一、标准交付流
0. **大收尾项先拆小垂直切片 + 防破缓存**：
   - 复杂/模糊需求先用 `/grill-me`（1 问 1 答榨干边界）→ 写 1 页 `SPEC` → 拆成**单个新会话能闭环的小垂直切片票据**（尽量 **≤ 15 文件 / 1,500 行**，`DB + Java + API + Vue + 测试` 一条龙）；
   - **规划会话固定 `High`，执行会话固定 `Medium` 或 `Orchestrator (Neon)`，严禁同会话中途切换 `thinking_level`**。
1. **UI 基线与预览**：以 `代码/app/src/v62/` + `代码/app/src/sub-shop/` 为唯一主基线；先推 `bash 代码/deploy/tiyan/sync-preview.sh`（或本机 `start-web-studio.sh`）确认后再上小程序。
2. **精准读段 + 3 秒静音单测**：
   - 按速查表只读目标行段；改库前必跑 `bash 代码/scripts/backup-db.sh && bash 代码/scripts/restore-check.sh`；
   - 开发中跑静音校验器：
     ```bash
     bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --build v63-member
     bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe
     ```
3. **切片提交门禁 & 异步核心审（SOP v1.3.0）**：
   - 每个切片跑 1 次：`bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all`（分包各 ≤ 2 MB / 总 ≤ 20 MB）；
   - **日常切片一审**：内置只读 `research` 子代理 `Gemini Helium`（L1 `Medium` / L2 `High`，0 额外 API 费）；
   - **切片异步核心审**：切片核心 diff ≥300 行或动锁/SQL/权限/幂等时，提交后用 `bash 代码/scripts/core-diff.sh --since <上片sha> --chunk 800 --out /tmp/l3-sN` 后台异步派零上下文 `Carbon (High)`（主程不阻塞继续下一片；报 P0 且下片改同块先停修），清零后 `--mark <已审sha>` 推游标入 git 并记入 `文档/交接单/<版本>-audit.md`；提交后**立即 `/compact` 或开新窗口**防 Token 雪球（完整发版增量收口协议见 `文档/AI多模型协同开发工作流.md`）。

## 二、业务 → 源码 → 定向单测直达地图
| 业务域 | 后端核心 (`.../module/bar/service/`) | 前端核心 (`代码/app/src/`) | 3 秒定向单测 |
| --- | --- | --- | --- |
| 开台/点单/搭台/联台 | `BarOrderService`、`BarMinSpendService` | `v62/live/tables.ts`、`v62/views/TablesView.vue` | `bar-order` `v62-sub` `v62-link` `v62-minspend` |
| 收款/退款/挂账/原位 | `BarPayService`、`BarSettleService` | `v62/live/orders.ts`、`v62/views/CheckoutView.vue` | `bar-pay` `v62-credit` `v62-inplace` `v62-split` |
| 支付通道/资金安全 | `BarPayChannelService`、`paychannel/*` | `v62/overlays/WhiteQrPaymentModal.vue` | `v68-pay-channel` `v69-pay-safety` |
| 呼吧台收现 | `BarCashCallService` | `v62/live/tables.ts`、`v62/overlays/PendingCashSheet.vue` | `v63-cash-call` |
| 会员储值/扣卡/撤回 | `BarMemberService` | `v62/live/member.ts`、`sub-shop/` | `v63-member` |
| 盲盘交班/备用金/支出 | `BarShiftService`、`BarLedgerService` | `v62/live/more.ts`、`v62/overlays/ShiftCloseModal.vue` | `bar-shift` `v62-shift` `bar-ledger` |
| 存酒/到期唤醒/取酒 | `BarWineService`、`BarWakeService` | `v62/live/wake.ts`、`v62/overlays/LockerWakeSheet.vue` | `bar-wine` `v63-wine-wake` `v62-wine-use` |
| 老板看板/业绩提成 | `BarStatsService`、`BarPerfService` | `v62/live/board.ts`、`v62/views/BossDashboard.vue` | `v62-pulse` `v62-board-range` `v64-team-rank` |
| 后台管店/员工/权限 | `BarPermService`、`BarStaffService` | **`sub-shop/`**、`v62/live/shopLite.ts` | `bar-staff` `v66-shop-manage` `v67-open-ready` |
| 客人扫码/赠酒/任务 | `BarGuestService`、`BarLiveService` | `v62/live/guest.ts`、`v62/views/GuestView.vue` | `v62-guest` |
| AI 简报/漏水雷达 | `BarAiCopilotService`、`BarDigestService` | `v62/live/risk.ts` | `v67-ai-copilot` `bar-digest` |

## 三、写时必检硬红线
- **后端**：金额全用整数「分」；事务首句先锁单/锁行再查 `requestId（ridKeeper 校验）`；新表带 `tenant_id` 与双店隔离单测；纯写库单事务才用 `@BarRetryOnDeadlock`，涉外部通道或多段提交方法必加 `@BarNoDeadlockRetry`。
- **前端**：样式只由 `make_v63_css.py` 生成；组件带 `virtualHost: true`；禁 SVG / `<Transition>` / `uni.showModal`（按钮 >4 字静默失效）；真数据包 `v-if="live.on"`；顶栏接 `--cap-right`、底栏接 `k64-safe-b` / `k64-sheet-pad`。
