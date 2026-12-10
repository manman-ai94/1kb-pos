# 1Kb 酒吧收银系统 6.3 · 给 Claude 的「零弯路 100% 还原」交接契约

> **当前状态：逐页评审打磨中（尚未全端定稿，收到老板「6.3 定稿」指令前，Claude 请勿提前改动 `代码/`）**
> **唯一视觉与交互母本**：同目录 [1kb_v63_studio.html](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/1kb_v63_studio.html)（内置离线全量 Tailwind + 独立 `<style id="v63-styles">`）

---

## 一、为什么 6.3 能保证 100% 还原、绝不走弯路（铁律 4 条）

1. **禁止“看图自己重画”，一律从母本原样搬运**：
   - 6.3 所有新增视觉样式全部收口在 `1kb_v63_studio.html` 的 `<style id="v63-styles">` 中，全部采用**小程序 100% 原生合法扁平类名**（`.k63-*`，零特殊符号、零 `*` / `:has()` 选择器、零内嵌 `<svg>`、零 `<Transition>`）。
   - Claude 落地时直接把 `<style id="v63-styles">` 合并进样式文件，并按 1:1 映射表原样搬运对应函数的 DOM 结构与类名，**无需凭肉眼猜字号、间距与色值**。
2. **Canvas 2D 实收脉搏直接搬运绘制函数**：
   - `1kb_v63_studio.html` 里的 `drawPulse63Frame()` 与 `v63SampleSmooth()` 全程仅用标准 Canvas 2D API（三层光纤贝塞尔曲线、差值光晕带、瑞士表盘底刻、红宝石呼吸灯、弹簧过冲、手指跟手划查），可直接迁入 `代码/app/src/v62/PulseChart.vue` 的小程序 `<canvas type="2d">`。
3. **100% 保留 v0.5.5 已签收的真业务修复与后端红线**：
   - 严禁回退 0.5.5 任何已过测逻辑（没收定金不占桌、预订锁台防误点、多瓶存酒黑卡切换且隐藏转赠、顶部任务 5 秒轮询、签单严密隔离、盲盘不卡下一班）。
4. **落地后走「像素级并排复验」闭环**：
   - Claude 落地完 `0.6.0` 候选版后，照旧截微信开发者工具模拟器图，调用本机 `agy`（Gemini）与 `1kb_v63_studio.html` 逐屏像素级复核，直到零偏差再上传体验版。

---

## 二、6.3 母本函数 ↔ Claude `v62/` 组件 1:1 映射表

| 评审站 | 6.3 母本入口（`1kb_v63_studio.html`） | 对应前端文件（`代码/app/src/v62/`） | 当前评审状态 |
| --- | --- | --- | --- |
| **第 1 站：老板看板** | `renderBossDashboard()` + `drawPulse63Frame()` + `openV63ReconModal()` + `openV63TeamModal()` | `views/BossDashboard.vue`、`PulseChart.vue` + 新增对账/业绩弹层 | 已释放 AI 模块，极净舒展（待最终确认） |
| **第 2 站：居中独立「AI」页** | `renderAiAssistantView()` + 老板底栏升级为 5 格居中 AI（`看板 / 桌台 / AI / 订单 / 更多`，店员仍定死 3 格） | 新增 `views/AiAssistantView.vue` + 底栏组件 | 已放好 6 大能力功能表蓝图，待逐项评审 |
| **第 3 站：桌台与开台/点单/结账** | `renderTablesView()` / `renderEmptyTableSheet()` / `renderTableDetailSheet()` / `renderOrderingView()` / `renderCheckoutView()` | `views/TablesView.vue`、`OrderingView.vue`、`CheckoutView.vue`、`overlays/EmptyTableSheet.vue` 等 | 待老板逐屏精修 |
| **第 4 站：订单与反结账** | `renderOrdersView()` / `openOrderDetailModal()` | `views/OrdersView.vue`、`overlays/OrderDetailModal.vue` | 待老板逐屏精修 |
| **第 5 站：更多 / 订台 / 酒柜 / 提成 / 老板账本** | `renderMoreView()` / `renderReservationsView()` / `renderLockersView()` / `renderCommissionsView()` | `views/MoreView.vue`、`ReservationsView.vue`、`LockersView.vue`、`CommissionsView.vue` | 已合入 0.5.5 账号/订台管理/老板账本，待逐屏精修 |
| **第 6 站：客人端** | `renderGuestView()` / `openGuestLockerModal()` / `openCrossTableGiftModal()` | `views/GuestView.vue`、`overlays/GuestLocker.vue`、`CrossTableGift.vue` 等 | 已合入 0.5.5 多瓶黑卡且隐藏转赠，待逐屏精修 |

---

## 三、6.3 新增后端 / 推送需求预登记（定稿后统一评审排期）

1. **营业额 vs 实收分层字段**：`BarStatsService` 输出折前营业额、实收、赠酒、优惠让利、会员扣卡消费、当日会员充值（预收现金流，严格不掺入实收）。
2. **双基准同刻对比接口**：今日按营业日（06:00 切日）返回「昨日此时」与「上周同星期此时」实收曲线；无历史数据时返回空，前端自动隐去不造假。
3. **AI 经营助手 4 路实时信号**：优先用后端真数据规则引擎产出（异常退单漏水 / 逾期签单 / 临期存酒 / 在桌超时未续杯），零胡编。
4. **微信《今日小结》定时推送**：支持打烊交班后或次日 **14:00** 自动推送给老板微信（推荐关联服务号模板消息或企微机器人，附脱敏黑金战报图）。
