# 1Kb 酒吧收银系统 6.3 · 给 Claude 的「100% 原模原样复刻」交接契约

> **最后更新**：2026-12-10（已对齐老板最终定稿版，零旧口径残留）
> **当前执行范围**：老板已拍板先推 **`0.6.0-Prep`（拆雷 + 5 铁轨）→ `0.6.0-Batch1`（已定稿的第 1 站老板看板 + 第 2 站桌台 5 态与现金隔离 + 存酒唤醒续期 + 完整会员储值后端）**；AI 经营助手 / 订单页 / 更多页留待明天精修定稿后再走 `0.6.0-Batch2`。
> **唯一视觉与交互母本（以最终落盘版为准）**：
> - HTML 母本：[1kb_v63_studio.html](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/1kb_v63_studio.html)
> - 最终像素验收基准图：[preview_dashboard.png](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/preview_dashboard.png)、[preview_tables.png](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/preview_tables.png)、[preview_cash_sheet.png](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/preview_cash_sheet.png)、[preview_staff_qr.png](file:///Users/man/酒吧收银系统/界面稿/6.3-全端升级方案/preview_staff_qr.png)

---

## 一、保证 100% 原模原样复刻的 4 条铁律（严禁看图手画！）

1. **所有 6.3 样式由脚本从 `1kb_v63_studio.html` 自动提取编译，严禁手抄色值/字号/间距**：
   - 先实现 `界面稿/6.3-全端升级方案/make_v63_css.py`，直接解析 `1kb_v63_studio.html` 中的 `<style id="v63-styles">`（注意：自动剥离已在 `App.vue` 里的 base64 `Outfit` 字体，并将 `v63-styles` 末尾 16 条含方括号/伪类的工具类规则如 `.text-\[\#F4F6FA\]`、`.divide-y > :not([hidden]) ~ :not([hidden])` 自动转义为小程序原生合法规则），输出独立文件 `代码/app/src/styles/k63.css`（**不破坏原 `tw62.css` 与 6.2 演示基线**）。
   - DOM 结构、`.k63-*` 类名、文案、排序、交互逻辑一律按下方映射表 1:1 搬运，**逐像素对齐 `preview_dashboard.png` 与 `preview_tables.png`**。
2. **Canvas 2D 60fps 光纤流光 `实收脉搏` 原样搬运**：
   - 直接将 `1kb_v63_studio.html` 中的 `drawPulse63Frame()` 与 `v63SampleSmooth()` 迁入 `代码/app/src/v62/PulseChart.vue` 的小程序 `<canvas type="2d">`，100% 保留：3 层光纤贝塞尔曲线、差值光晕带、虚线对比基准、**2.8s 循环白芯绯红光纤流光彗星 + 终点共振脉冲波纹**、手指跟手激光划查与阻尼弹簧过冲。
   - **微信真机注意**：若 `<canvas type="2d">` 在 `virtualHost: true` 组件内遇到 `createSelectorQuery().in(proxy)` 查找问题，可单独对该画布容器取消 `virtualHost` 或用独立 wrapper 实测通过后再合入。
3. **100% 保留 0.5.5 已签收红线 + 同步修死 `0.6.0-Prep` 4 颗雷**：
   - 严禁回退 0.5.5 任何已过测逻辑；
   - 结清恢复空台（`clearTable=true`）前**必先修 `BarPayService.close()` 搭台主单提升 Bug**，并清理联台指针。
4. **落地后自动走 `qa-gate.sh` → `agy`（Gemini）像素级并排复验**：
   - 必须附 `git diff v0.5.5..HEAD --stat` + 563+ 后端测试结果 + 真模拟器实拍拼图（必含：老板看板今日/昨日、5 渠道流光盘、实收脉搏、存酒唤醒列表/已过期续期/单客直拨、桌台 5 态、店员端纯白扫码牌、老板端待收现金确认入箱）。

---

## 二、6.3 母本函数 ↔ `v62/` 1:1 映射与最终锁定规格

| 评审站 | 6.3 母本入口（`1kb_v63_studio.html`） | 对应前端文件（`代码/app/src/v62/`） | 最终锁定规格（Batch1 必 100% 还原） |
| --- | --- | --- | --- |
| **第 1 站：老板看板（已终稿 · Batch1 落地）** | `renderBossDashboard()` + `drawPulse63Frame()` + `openV63ReconModal()` + `openV63TeamModal()` + `openLockerExpiringModal()` + `renderLockerGuestDetailSheet()` + `openRenewLockerModal()` | `views/BossDashboard.vue`、`PulseChart.vue`、`overlays/`（对账、营销业绩、存酒唤醒/续期） | 1. 顶栏与胶囊平齐：**`今日 / 昨日 / 本周 / 本月`**（4 档真联动）；<br>2. 主数：`48px` 铂金 `今日营业额 ›` + 细银竖线 `今日充值 › +¥X`；下方 `实收 · N单 · 客单` + `未结 ¥X`；<br>3. **5 渠道流光光谱盘**：顶边 5 段式比例光谱条 + 扫光动效，`微信支付`（呼吸点）/`支付宝`/`现金`/`团购`/`会员消费` 各配圆点与平滑比例轨；<br>4. **60fps 光纤流光 `实收脉搏`**（`118px` Canvas 2D，并排 `较昨日` + 动态星期 `较上周四`）；<br>5. **存酒到期唤醒条**（按客合并、4 分段 `3天内/7天内/已过期/已唤醒`、每人下方手机号 `uni.makePhoneCall` 一键直拨、已过期行内 `续期` +7/15/30/60 天与 `一键全续 30 天`、3 天防打扰冷却、去掉“派给营销”）；<br>6. **营销业绩卡**：独立顶行 `营销业绩` / `完整排行 ›`；`NO.1`（半透烟熏绯红玻璃章）+ `阿杰`（`15.5px` / `¥2,860` `22px`）；单根两端渐隐细银分割线；下方 `② 林夕`（亮铂金环）| `③ 小陈`（冷石墨银环，`14px` 名 / `16px` 金额）。 |
| **第 2 站：桌台 5 态与现金隔离（已终稿 · Batch1 落地）** | `renderTablesView()` + `getTableVisualState()` + `renderTableCard()` + `renderTableDetailSheet()` + `openStaffQrPaySheet()` + `requestCashierForCash()` + `openPendingCashSheet()` + `confirmCashDrawerIn()` | `views/TablesView.vue`、`overlays/TableDetailSheet.vue`、`overlays/WhiteQrPaymentModal.vue`、新增吧台待收现金确认弹层 | 1. 顶行与胶囊平齐：**`全部 / 大厅 / 吧台 / 露台 / 包厢`**（点 `全部` 一键清空状态+区域回全场，筛选时红线自动熄灭）；<br>2. **单排无框 5 态圆点条**（零方框、无「待清台」）：**`空台`**（提亮拉丝岩灰）、**`预订`**（暮光紫 `#B088FF` + 45° 斜纹 + 左紫条）、**`开台`**（琥珀暖黄 `#F0B44C`：`¥0 · 已开台·待点酒`）、**`消费`**（绯烟红 `#FF4D6D`：`已付消费中`）、**`后结`**（冰川蓝 `#5C9BFF`：`后结未付`）；<br>3. **3 列 `152px` 雕塑大卡片**，结清后桌台**直接恢复空台**（取消待清台步骤）；<br>4. **角色现金隔离**：服务员端**彻底取消手工收银/代收现金界面**，桌台详情底部仅 `加单` + `让客人扫码买单`（直出高对比纯白底收款码 + 底部 `客人付现金 · 呼吧台`）；仅当有现金呼叫时桌台上方才浮出单行绯红条 `● 吧台待收现金 · 去入箱 ›`，由老板/吧台收银一键 `收到钞票 · 确认现金入箱`（外场仅只读不可入箱）。 |
| **第 3–5 站：AI 经营助手 / 订单页 / 更多页（Batch2 · 明天再抠）** | `renderAiAssistantView()` / `renderOrdersView()` / `renderMoreView()` | `views/AiAssistantView.vue`、`OrdersView.vue`、`MoreView.vue` | **今晚先保持 0.5.5 原样不动**（底栏若暂未切 5 格居中 AI，Batch1 可先保持现有 4 格待 Batch2 一并切 5 格，或预留入口但不做未定稿 UI）。 |
| **第 6 站：客人端** | `renderGuestView()` / `openGuestLockerModal()` | `views/GuestView.vue`、`overlays/GuestLocker.vue` | 保持 0.5.5 已过测版本不动。 |

---

## 三、Batch1 配套后端硬性契约（详见 `文档/整改/6.3-全栈深度体检与双AI自动化协作方案.md`）

1. **禁止继续撑大 `BarPayService` / `BarOrderService`**：所有 Batch1 新能力全部拆独立新 Service：`BarMemberService`、`BarWineWakeService`、`BarCashCallService`。
2. **会员储值 (`078_member_card.sql` + `BarMemberService`)**：充卡不计酒水实收、现金充卡必进本班盲盘应有现金、扣卡记 `METHOD_MEMBER=5` 并于消费当天算提成、原位全退自动退回卡余额、全操作校验 `can_cash` + 行锁防透支。
3. **看板 `pulse` 接口**：补 `range=yesterday` + `yesterdayPoints` / `lastWeekPoints` 两条同刻基线数组 + `memberTopup` / `memberSpend` + `PulseStaff.orderCount`。
4. **存酒唤醒 (`BarWineWakeService`)**：`GET /bar/wine/wake-list`（按手机号归并）、`POST /bar/wine/extend-batch`（+7/15/30/60 天）、`bar_wine_remind_log`（3 天防打扰冷却）+ 事务外 `SmsSendApi` 钩子。
5. **现金隔离 (`BarCashCallService`)**：`bar_position.can_cash` 拦截外场手工现金/签单/盲盘交班；`POST /bar/pay/call-cashier` + `POST /bar/pay/cash-confirm`。

---

## 四、Gemini（`agy`）一票否决像素级验收清单（任何一项不符直接判「不通过」打回！）

> Claude 发起 `agy` 验收时，必须将微信开发者工具模拟器截图与本目录 `preview_dashboard.png`、`preview_tables.png`、`preview_cash_sheet.png`、`preview_staff_qr.png` 并排核对，**以下 6 条有一条不达标即一票否决，严禁放行上传 `0.6.0`**：

1. **样式来源铁律**：6.3 视觉样式必须经 `make_v63_css.py` 从 `1kb_v63_studio.html` 自动生成 `代码/app/src/styles/k63.css`；凡发现手抄拼凑样式、缺失类名、内嵌 `<svg>` 或 `<Transition>`，**不通过**。
2. **老板看板顶栏与 5 渠道流光盘**：必须完整呈现 `今日 / 昨日 / 本周 / 本月`（避让微信胶囊）、`今日营业额` + `今日充值`、5 渠道为 `微信支付 / 支付宝 / 现金 / 团购 / 会员消费` 且带顶边 5 段光谱条 + 扫光动效与各渠道比例轨，**缺任一项不通过**。
3. **实收脉搏 K 线动效**：必须使用 `<canvas type="2d">` 原样搬运 `drawPulse63Frame()`，具备三层光纤曲线、虚线双基准（`较昨日` + 动态星期 `较上周X`）、**2.8s 持续光纤流光彗星 + 终点共振脉冲**，**退化为静态图或 DOM 拼线直接不通过**。
4. **存酒到期唤醒与营销业绩领奖台**：存酒唤醒必须支持 4 分段、按客合并、`uni.makePhoneCall` 一键直拨与过期 `+7/15/30/60天` 续期且无「派给营销」；营销业绩必须独立顶行 `营销业绩 / 完整排行 ›`、`NO.1` 为半透烟熏绯红玻璃章（禁实心大红）、单根细银渐隐分割线、下方 `② 林夕` 亮铂金环与 `③ 小陈` 冷石墨银环（禁金色）且字号放大，**任一不符不通过**。
5. **桌台页 5 态与去清台**：顶行 `全部 / 大厅 / 吧台 / 露台 / 包厢`（点 `全部` 一键清空所有筛选）；单排无框 5 态条（`空台` 提亮拉丝岩灰 / `预订` 暮光紫斜纹+左条 / `开台` 琥珀暖黄 `#F0B44C` / `消费` 绯烟红 `#FF4D6D` / `后结` 冰川蓝 `#5C9BFF`）；彻底无「清台」状态且结清直回空台；3 列大卡片舒展铺满，**颜色/顺序/列数任一不符不通过**。
6. **服务员与吧台现金隔离**：店员视角点开消费桌**绝不可出现手工收银/代收现金界面**，仅允许 `加单` + `让客人扫码买单`（高对比纯白底收款码 + `客人付现金·呼吧台`）；老板/收银视角可一键确认现金入箱且盲盘应有现金含现金充卡，**权限可绕过直接不通过**。

