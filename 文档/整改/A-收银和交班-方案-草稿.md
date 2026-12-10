# 整改 A：收银和交班 · 实现方案

> 2026-11-30 Claude 起草。依据：`文档/05-开发文档.md` 第 5 节"过目规矩"那张表和"整改计划"A 那一行；`文档/规矩清单-2026-11-29.md` 第一部分第 2、3、4 题、第三到第五部分和第七部分里跟 A 有关的条目、第八部分的原话；`文档/03-决策记录.md` 第 31、117、118、119 行；`文档/02-系统设计.md` 第 2.1、2.4 节；`文档/06-设计规范.md`（界面文字照第 1.7 节）。
> 这份只写怎么做，不改代码。写的时候逐个对过现在的代码（2026-11-30 的样子，自动测试 123 条）。
> 规矩清单的编号（比如 1f-38）指清单第八部分那一条。

## 0. 先说结论

- 这一步的骨架是三样新东西：**营业日**（每一班开班时定下它算哪一天，之后这一班里发生的一切都算那天）、**结清记录**（每次结清、反结账各记一条，业绩、提成、单数、优惠都从这里算，反结账靠"冲红"）、**门店设置**（核心里的一张表，放固定备用金）。
- 现在的"今天、本周、本月"全是按时间段查（早 6 点切），这一步统一改成按营业日查。所有用到 `BarStatsService.dayStart/dayEnd/weekStart/monthStart` 的地方都要改；几个包同时写的时候先把这四个方法标成"不再用"，联调时删掉，编译报错的地方就是还没改的地方。
- 自动开班只发生在"这件事做成了"的那个事务里，控制器里先开班的四处全删。
- 收齐后单子照旧结清，但桌子要点"清台"才空；没清台再点，自动在这桌接一张新单。
- 反结账：把原来那次结清原样存一份，反结账时记一条负的，改完再结清记一条正的。原来那天那班的数一分不动，差额落在改的那天那班。
- 工作量：数据库 5 个脚本、后端改 20 多个类（新加 7 个）、商家端 10 个页面和组件、店铺后台 1 页新的、测试新加约 40 条。按第 9 节拆成 7 个工作包，地基包先做完，其余可以几个人同时写。

## 1. 总览：15 条落到哪一节

| # | 要做的 | 规矩编号 | 主要在 |
| --- | --- | --- | --- |
| 1 | 自动开班：保留；用固定备用金；做成了才开；"开班"人人能点 | 第 2 题（1f-33、1f-34、1f-35、1f-补3、3c-补4）、1f-31 | 3.0.2、3.0.5、3.2（BarShiftLock、BarShiftService、各控制器）、4、5.6、5.7、6 |
| 2 | 点清台才空；没清台再点接新单；结清并清台 | 第 3 题（1d-12、1e-11） | 3.0.3、3.2（BarOrderService、BarPayService）、4、5.2、5.4 |
| 3 | 反结账：没交班的店主和有退款权限的能做，交了班的只有店主；留痕；差额记在改的那天那班 | 第 4 题（1d-20、1e-1）、1f-44 | 3.0.4、3.2（BarSettleService 等）、4、5.4、5.5、5.6 |
| 4 | 营业日跟着班走；工作台、提成表、记账、出品、小结、优惠星期几、存酒到期都跟着走；本周从周一、本月从 1 号；店员工作台看这一班；第二天还没交班提醒店主 | 第三部分第 1 条（1e-30、1e-31、1e-32、1f-48、3b-18、3b-29、3c-4、3c-5、4a-22、4c-4、3a-7、1f-47）；顺带 3c-8 的数据部分 | 3.0.1、3.2（BarBizDayService 和各报表类）、5.7 |
| 5 | 交班单分开列打折、减免、抹零、作废；交班前逐张列没结的桌；存取酒记在这一班并列出来；今日订单和交班单列出每条退送明细和退款原因，今日订单能往前翻 7 天 | 1f-38、1f-43、1f-39、3a-21、1e-8、1e-18、1e-24 | 3.2（BarShiftService、BarShiftReportHook、BarWineShiftPart）、4、5.5、5.6 |
| 6 | 交班记录营业中也能翻、不止最近 20 班 | 1f-46、第七部分第 3 条 | 3.2（BarShiftService）、4、5.6 |
| 7 | 备用金开班时填；开班后只有店主能改；改了在交班单上写谁几点从多少改成多少 | 1f-41、第七部分最后一条 | 2（016）、3.2、4、5.6 |
| 8 | 现金支出人人能记、只能删自己记的、选类别；不依赖记账模块 | 1f-42、4a-17、4a-补1；顺带 4a-13、4a-16 在现金支出这一侧 | 2（016）、3.2、4、5.6 |
| 9 | 收款码能选微信或支付宝 | 1d-7 | 3.2（BarPayService）、5.4 |
| 10 | 点现金、团购券先确认金额再记 | 1d-11 | 5.4 |
| 11 | 正式环境强制关掉"模拟顾客已付" | 1d-23 | 3.0.7 |
| 12 | 桌台详情的"未结"改成还差多少 | 1d-24、1e-补4 | 5.2 |
| 13 | 今日订单只减结清后的退款 | 1e-补3 | 3.2（BarOrderController）、5.5 |
| 14 | 按编号取正在进行的班也要交班权限 | 1f-45 | 3.2（BarShiftController） |
| 15 | 技术细节：防重复（1e-25）、岗位只补一次（1f-10）、该记班次的都按住这一班（1f-36）；码过期（1d-14）照计划放第 2 批 | 第四部分第 1 条里的 1d、1e、1f 几条 | 3.0.6、3.2（BarStaffService、BarShiftService）、2（017） |

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，`bash 代码/scripts/migrate-db.sh` 按文件名顺序执行。MySQL 的 `ADD COLUMN` 不支持"不存在才加"，脚本中途出错不能简单重跑，**执行前一定先 `bash 代码/scripts/backup-db.sh`**，先在恢复出来的副本库上试跑一遍（`restore-check.sh` 那套）。

| 文件 | 管什么 |
| --- | --- |
| `013_shop_setting.sql` | 门店设置（固定备用金、岗位补过没有） |
| `014_biz_date.sql` | 营业日：班上加营业日；收款、退款、退单赠送、每一轮下单、现金支出、存酒记录、零散开销加营业日；每一轮下单、存酒记录加班次 |
| `015_order_settle.sql` | 结清记录表；订单加清台、反结账几栏；退款挂到哪一次结清；收款加"结清后清台" |
| `016_shift_trace.sql` | 备用金改动记录；现金支出加类别、删掉留痕 |
| `017_request_id.sql` | 防重复：几张表加"操作编号"和唯一索引 |

所有新表都带 `tenant_id`、`creator`、`create_time`、`updater`、`update_time`、`deleted` 这几栏（照现有表的写法），`tests/schema.test.mjs` 会查。

### 2.2 每个脚本的内容

**013_shop_setting.sql**

新表 `bar_shop_setting`（每家店一行，核心，不属于任何增值模块）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `float_amount` | int NOT NULL DEFAULT 0 | 固定备用金，单位：分。自动开班直接用它；手动开班时先填好它 |
| `positions_seeded` | bit(1) NOT NULL DEFAULT b'0' | 新店自带的三个岗位补过没有。只补一次 |

索引：`UNIQUE KEY uk_tenant (tenant_id)`。

补老数据：凡是 `bar_position` 里出现过的店（含已删的岗位），插一行 `positions_seeded = 1`：
`INSERT INTO bar_shop_setting (float_amount, positions_seeded, tenant_id) SELECT 0, b'1', tenant_id FROM bar_position GROUP BY tenant_id;`
别的店第一次读设置时再插（照 `BarLedgerService.setFeeRate` 那种"插不进就重查"的写法）。

**014_biz_date.sql**

| 表 | 加的栏 | 索引 |
| --- | --- | --- |
| `bar_shift` | `biz_date date NULL`（营业日：开班那一刻往前推 6 小时的日期，之后不变）；`auto_action varchar(10) NULL`（自动开班时在做什么：开台、点单、收款……） | `idx_tenant_biz (tenant_id, biz_date)` |
| `bar_payment` | `biz_date date NULL`（到账时属于哪个营业日；等待支付、已取消的是空） | `idx_tenant_biz` |
| `bar_refund` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_order_adjust` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_order_batch` | `shift_id bigint NULL`（下单时属于哪一班）、`biz_date date NULL` | `idx_tenant_shift`、`idx_tenant_biz` |
| `bar_cash_expense` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_wine_log` | `shift_id bigint NULL`、`biz_date date NULL` | `idx_tenant_shift`、`idx_tenant_biz` |
| `bar_ledger_expense` | `biz_date date NULL`（记在哪个营业日：今天的就是今天的营业日，补记的就是那一天） | `idx_tenant_biz` |

补老数据（顺序：先班，后别的）：

1. `UPDATE bar_shift SET biz_date = DATE(opened_at - INTERVAL 6 HOUR);`
2. 有班次的跟着班：收款（只补 `status = 1`）、退款、退单赠送、现金支出 `LEFT JOIN bar_shift` 取 `s.biz_date`；没班次的（1f 之前的老数据）按老规矩 `DATE(时间 - INTERVAL 6 HOUR)`：收款用 `paid_at`、退款用 `refunded_at`、退单赠送用 `operated_at`。
3. 每一轮下单、存酒记录原来没班次：按"落在哪一班的开班到交班之间"补班次和营业日（`JOIN bar_shift s ON s.tenant_id = x.tenant_id AND x.时间 >= s.opened_at AND (s.closed_at IS NULL OR x.时间 < s.closed_at) AND s.deleted = 0`），对不上的按老规矩补营业日、班次留空。这是老数据的近似，不影响以后。
4. 零散开销：`DATE(spent_at - INTERVAL 6 HOUR)`（补记的是那天中午，减 6 小时还是那一天）。

**015_order_settle.sql**

`bar_order` 加几栏、改一个说明：

| 栏 | 说明 |
| --- | --- |
| `cleared_at datetime NULL`、`cleared_by bigint NULL` | 清台的时间和人。老的已结清单补 `cleared_at = closed_at`（以前收齐就空桌） |
| `reopen_count int NOT NULL DEFAULT 0` | 反结账过几次。状态是进行中、这里大于 0，就是"反结账中" |
| `reopened_at datetime NULL`、`reopened_by bigint NULL` | 最近一次反结账的时间和人 |
| `open_key`（只改说明） | 从"进行中时等于桌号"改成"占着这张桌时等于桌号：进行中，或者结清了还没清台"。唯一索引 `uk_one_open_order_per_table` 不动 |

新表 `bar_order_settle`（结清和反结账的记录，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `order_id` | bigint NOT NULL | 哪张单 |
| `type` | tinyint NOT NULL | 1 结清；2 反结账（冲掉 `ref_id` 那一次结清） |
| `ref_id` | bigint NULL | 反结账冲掉的是哪一条结清记录 |
| `table_no`、`guests`、`opened_by` | | 当时的桌号、人数、谁开的台（今日订单要显示） |
| `total_amount`、`discount_rate`、`reduce_amount`、`wipe_zero` | | 当时的合计和整单优惠 |
| `rate_off`、`reduce_off`、`wipe_off` | int NOT NULL DEFAULT 0 | 打折、减免、抹零各让掉多少（交班单分开列靠这三个） |
| `pay_amount` | int NOT NULL | 应收 |
| `discount_by`、`promo_id`、`promo_name` | | 谁给的优惠、用的哪条预设优惠 |
| `items` | json NOT NULL | 当时每样酒的样子：`[{itemId, productId, productName, orderedBy, chargeQty, amount}]`，`chargeQty` = 点的 − 退的 − 送的 |
| `refund_before` | int NOT NULL DEFAULT 0 | 只有反结账那条有：冲掉之前，那一次结清之后已经退掉的钱 |
| `rule_at` | datetime NULL | 提成按哪个时刻生效的规则算：这张单第一次结清的时刻 |
| `shift_id` | bigint NULL | 发生时属于哪一班（老数据可能是空） |
| `biz_date` | date NOT NULL | 发生时属于哪个营业日 |
| `operated_by` | bigint NULL | 谁结清的、谁反结账的（老数据是空） |
| `operated_at` | datetime NOT NULL | 什么时候 |

索引：`idx_tenant_order (tenant_id, order_id)`、`idx_tenant_shift (tenant_id, shift_id)`、`idx_tenant_biz (tenant_id, biz_date)`、`UNIQUE KEY uk_tenant_ref (tenant_id, ref_id)`（一次结清只能被冲一次，`NULL` 不受限）。

`bar_refund` 加 `settle_id bigint NULL`（结清之后才退的：从哪一次结清里扣），索引 `idx_tenant_settle`。
`bar_payment` 加 `clear_table bit(1) NOT NULL DEFAULT b'0'`（这一笔收齐之后顺手清台；扫码的到账时照它做）。

补老数据：

1. 每张已结账（`status = 1`）的老单插一条 `type = 1` 的结清记录：合计、优惠照单上的；`rate_off = total - FLOOR((total * rate + 50) / 100)`，`reduce_off = 打折后 - GREATEST(0, 打折后 - reduce)`，`wipe_off = 减免后 - pay_amount`；`items` 用 `JSON_ARRAYAGG(JSON_OBJECT(...))` 从 `bar_order_item` 现取（老单结清后改不了，现在的就是当时的；没有明细的用 `JSON_ARRAY()`）；`shift_id = closed_shift_id`；`biz_date = COALESCE(那一班的营业日, DATE(closed_at - INTERVAL 6 HOUR))`；`rule_at = operated_at = closed_at`；`operated_by` 留空。
2. 结清之后才退的老退款（`after_settle = 1`）补 `settle_id` = 那张单的那条结清记录。

**016_shift_trace.sql**

新表 `bar_shift_float_log`（备用金改动记录，只增不改）：`shift_id`、`from_amount`、`to_amount`、`changed_by`、`changed_at`；索引 `idx_tenant_shift`。

`bar_cash_expense`：

| 栏 | 说明 |
| --- | --- |
| `category tinyint NOT NULL DEFAULT 4` | 类别：1 进货 2 冰块水果 3 维修 4 其他（跟记账的零散开销同一套）。老数据都是 4 |
| `note`（改成可空） | 补一句说明，可以不填 |
| `removed_by bigint NULL`、`removed_at datetime NULL` | 删掉的人和时间。删了不真删，划掉留痕；不用底座的 `deleted`，那个一删就查不到了 |

**017_request_id.sql**

`bar_payment`、`bar_refund`、`bar_order_adjust`、`bar_order_batch`、`bar_cash_expense` 各加 `request_id varchar(36) NULL`（前端每次操作带的编号），加 `UNIQUE KEY uk_tenant_request (tenant_id, request_id)`。老数据是空，唯一索引不管空值。

### 2.3 老数据补完以后的样子

- 以前的班都有营业日。演示店二楼酒馆现在开着的那一班（11-29 15:42 开的）补完是 11-29，今天 11-30 打开会提示"11月29日的班未交班"，这是对的，交掉就好。
- 以前的单都有一条结清记录；以前的已结清单都是"已清台"。
- 以前交了的班，存下来的交班单里没有这次新加的几项（打折减免抹零分开、作废、明细……），页面上没有就不显示，不重算。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 营业日怎么定

- **一班的营业日**：开班那一刻往前推 6 小时的日期（凌晨 0 点到 5:59 开的班算前一天），开班时写进 `bar_shift.biz_date`，之后不变。手动开班、自动开班一样。
- **每一样东西算哪天**：发生的那一刻跟着当时那一班，记下 `shift_id` 和 `biz_date`（都从 `BarShiftLock.hold()` 拿）：收款到账、退款、退单赠送、结清和反结账、每一轮下单、现金支出、存取酒。所以过了半夜 12 点、甚至过了早上 6 点，只要这一班没交，都算开班那天。
- **"今天"算哪天**：有进行中的班，就是这一班的营业日；没有，就是现在往前推 6 小时的日期。例：周六凌晨 2 点刚交完周五的班，"今天"还是周五（老板这时看到的是今晚的数）；周六下午 3 点还没开班，"今天"是周六，数都是 0。
- **本周、本月**：本周 = 今天所在那周的周一到今天；本月 = 今天所在那个月的 1 号到今天。都按营业日。
- **查数一律按营业日的区间查**（两头都含），不再按时间段。顺带根治了"数据库时间四舍五入，刚收的一笔比此刻晚半秒"那个老问题。
- **忘了交班的提醒**：进行中那一班的营业日，早于"现在往前推 6 小时的日期"（也就是过了第二天早上 6 点还没交），就算"未交班"。老板工作台待办最上面一条"11月29日的班未交班"，店员工作台的本班、交班页上也标红。系统不自动交班（用户定的是只提醒）。
  - 这条提醒要紧的场景：周五的班凌晨 2 点交了，2:10 有人给还没走的那桌送了一杯，系统自动开了一班，营业日是周五（2:10 往前推 6 小时）；要是没人交，周六晚上的生意都会算到周五。第二天早上 6 点以后就会提醒。
- **老数据**：见 2.2 的 014。
- **6 点这个数**只写在 `BarBizDayService.CUT_HOUR` 一处。定稿门店设置里"营业日 06:00"那一项以后做的时候，只改这一处去读门店设置。

各处怎么跟着改：

| 哪里 | 现在 | 改成 |
| --- | --- | --- |
| 老板工作台（今天、本周、本月、单数、店员业绩、送退款那一行、收款方式） | 早 6 点切的时间段 | 营业日区间。"较上周X"比上周同一营业日、到同一钟点（营业日 = 今天 − 7，并且到账时间早于"现在 − 7 天"）。走势从今天最早那一班的开班钟头画起 |
| 店员工作台"我的业绩" | 今天 | 本班（进行中这一班里我的业绩）；没有进行中的班就是 0，显示"未开班" |
| 今日订单 | 早 6 点以后结清的单 | 营业日 = 今天的结清记录；能翻到 7 天前 |
| 员工页（后台）本月业绩 | 按时间算的本月 | 营业日的本月 |
| 业绩排行、提成表、我的提成 | 1 号早 6 点到下月 1 号早 6 点 | 营业日的月份；"我的"多一项本班 |
| 记账（今天、本月、补记昨天、"今天记的"、店员能删今天的） | 时间段 | `biz_date`。今天 = 今天的营业日，昨天 = 今天的营业日 − 1 |
| 出品（今天、本周、本月） | 按下单时间的时间段 | 每一轮下单的 `biz_date`；"本班"改成按每一轮下单记下的班次数（顺带把 3c-8 的数据部分做了） |
| 每日小结（看哪一天、那一天的每个数） | 时间段 | 营业日。"关店了给今天的"：今天的营业日里有交过的班、而且现在没有进行中的班 |
| 预设优惠的星期几 | `dayStart(now)` 的星期 | 今天的营业日是星期几（第 8 题按下单时间算是第 D 步的事，这一步把方法签名改成收"营业日 + 钟点"，D 直接按每一轮传） |
| 存酒到期 | 日历日期，半夜 12 点换天 | 存的时候：到期日 = 这一次存酒那一班的营业日 + 天数；看的时候：还剩几天 = 到期日 − 今天的营业日；延期从"到期日和今天的营业日里晚的那个"往后加 |
| 商家端顶上的日期 | 手机的日历日期 | 今天的营业日（`/bar/shop/me` 多回一个 `bizDate`） |

#### 3.0.2 自动开班"做成了才开"

- 现在的毛病：开台、收款、模拟到账、退款四个接口在控制器里先调 `shiftService.ensureOpen()`，单独存下一个班，再去做事；事情没做成，班已经开了（1f-补3）。出码（等客人付）也会开班（3c-补4）。
- 改法：**删掉这四处 `ensureOpen()`，也删掉 `BarShiftService.ensureOpen()` 本身。开班只发生在 `BarShiftLock.hold(动作)` 里**。`hold` 在这次操作自己的事务里、锁单之后调用（顺序还是"先订单、后班次"）；后面哪一步出错，整个事务回滚，刚插进去的那一班也一起没了。
- 会自动开班的（都是做成了才开）：开台、点单（新加，原因见下）、现金和团购券收款、扫码到账、退款、退单、赠送、结清（含 0 元单）、撤台（点过酒的）、反结账、现金支出、存酒取酒延期作废。
- 不开班的：出码（等待支付）、取消收款码、出品、清台、换桌、并台、撤台（没点过酒的）。
- 点单为什么也要按住一班：出品的"本班"、出品按营业日算，都要每一轮下单记下班次（3c-8 的例子：交了班还有一桌没走、又加一轮，现在这一轮哪一班都数不到）。
- 自动开的班：备用金 = 门店设置里的固定备用金（没设是 0）；`auto_opened = 1`；`auto_action` 记"开台"这样的两三个字；开班人记做这件事的人；营业日照 3.0.1。界面上写"20:03 自动开班 · 阿杰开台"。
- 手动开班：人人能点（1f-31），填备用金，先填好固定备用金，可以改成别的数；已经有班了报"已经开班了"。
- 两个人同时开：`uk_tenant_open` 唯一索引兜底，跟现在一样。

#### 3.0.3 清台

- **怎么表示"结清了没清台"**：订单 `status = 1`（已结账），`open_key` 仍等于桌号。清台就是把 `open_key` 清空，记下 `cleared_at`、`cleared_by`。`open_key` 的意思从"进行中"变成"占着这张桌"，唯一索引不变，所以一张桌同时还是只挂一张单（进行中的，或者已结清没清台的）。
- **收齐、结清**：`BarPayService.close()` 不再清 `open_key`（除非这次带了"结清后清台"）。业绩、提成、交班照旧按结清那一刻算（写结清记录，见 3.0.4），跟清不清台无关。
- **清台**：新接口 `/bar/order/clear`，人人能点；已经清过的再点不报错（两台手机同时点不会冒红字）；没结清的单不能清台。
- **没清台前客人再点**：`placeOrder` 收到的单是"已结清、还占着这张桌"的，在同一个事务里：锁住这张旧单 → 清台（`cleared_by` = 我）→ 在这张桌开一张新单（人数照旧单，开台人是我）→ 这一轮落在新单上 → 返回新单号。两个人同时在同一张已结清的桌上再点：第二个人锁到旧单时它已经清台了，提示"这张桌刚接了新单，刷新后再点"。
- **开台碰上已结清的桌**：顺手清台再开（不再报"已经开台了"）。写法：先不加锁地查这张桌挂着谁；挂着的是已结清的单，就按编号锁住它，锁住之后再核对一遍"还挂着这张桌、还是已结清"，清台，再插新单。不用"按桌号加锁查"，因为两个人同时给一张空桌开台时，那样会撞上 MySQL 的间隙锁、一个人吃到死锁报错；按编号锁、插新单靠唯一索引，跟现在一样干净。
- **结清并清台**：收款接口和结清接口多一个 `clearTable`。现金、团购券、0 元单当场照做；扫码的记在那一笔等待支付的收款上（`bar_payment.clear_table`），到账时照它做。界面上是结账页收钱那一栏的一个"结清后清台"小开关，记在这台设备上：先喝后结的店开一次就一直开着（第 5.4 节）。
- **跟撤台的关系**：撤台只对进行中、没酒没钱的单（不变），单子作废；清台只对已结清的单，单子不动，只把桌腾出来。
- **其他几处**：换桌的目标桌挂着已结清的单 → 拦住，"A3 已结清，先清台"；并台两头都要是进行中的单（现在就是）；已结清没清台的桌照样能出品（先付后喝的店常见），清台不拦待出品，界面上第一下点清台时如果还有待出品，按钮变成"1 轮待出品 · 确认清台"。

#### 3.0.4 反结账

**谁能做**：单子是已结账；看这张单最近一次结清是在哪一班：那一班还没交 → 店主或者岗位开了退款的人；已经交了（老数据没班次的也按交了算）→ 只有店主。写在 `BarPermService.requireReopen(boolean shiftClosed)` 一处，以后要单独加"反结账"开关只改这里。

**做了什么**（一个事务）：锁单（第一件事）→ 核对是已结账 → 找这张单最近一条结清记录 S → 查权限 → `hold("反结账")` → 写一条反结账记录 V（把 S 原样抄一份，`type = 2`，`ref_id = S.id`，`refund_before` = S 之后已经退掉的钱）→ 单子改回进行中：`status = 0`，`pay_amount`、`closed_at`、`closed_shift_id` 清空（要用 `LambdaUpdateWrapper.set(..., null)`，`updateById` 不写空值），`reopen_count + 1`，记 `reopened_at`、`reopened_by`。`open_key` 不动。

**跟"一张桌同时只开一张单"不打架**：反结账不去抢桌子。

- 这张单还占着桌（结清了没清台）：它就留在这张桌上，变回进行中，桌台图上标"反结账"。
- 已经清了台（桌上可能已经有新客人的单）：它不占桌（`open_key` 是空），只在今日订单、交班页的未结名单、老板待办里出现，标"反结账"。改完重新结清也不回桌。

**反结账期间能改什么**：

- 改优惠：打折、减免、抹零、预设优惠都能改，收过钱也能改（平常收过钱就锁死，这里放开）；岗位的"最多优惠到几折"照查。
- 退单、赠送：照常，权限照查。
- 补单：在这张单上加酒，**加的这一轮直接记成已出品**（是补记账，不是新做的酒），不进待出品。界面上叫"补单"。
- 收款、退款：照常。反结账中的单是进行中的单，这时候退的款算"结清前退的"，不扣业绩（业绩已经由反结账那条冲掉了）。
- 不能：换桌、并台、撤台（报"反结账的单不能换桌"这样的话）。

**改完的钱对不上怎么办**：改完应收比已收少（多收了）→ 允许先停在"多收 ¥X"，要先退款，不像平常那样直接拦；应收比已收多 → 接着收。

**怎么再结清**：收款收齐自动结清（跟平常一样）；退款退到正好、改优惠改到正好、或者本来就不差钱，点"结清"。多收着的时候点结清 → "多收了 X 元，先退款"。退单赠送改到正好时，反结账的单**不**自动结清（平常会），免得人还没改完单子就关了。

**重新结清**写一条新的结清记录 S2；提成用的规则版本沿用这张单第一次结清那一刻（`rule_at`），免得借反结账换成新规则多拿或少拿。

**报表怎么算（冲红）**——这是这一步最要紧的一处：

- 结清记录 S（正）：算在 S 发生的那天那班：业绩（按 S 存下的每样酒摊）、提成、单数 +1、打折减免抹零、优惠用了一次。
- 结清后退款 R（负）：算在退款那天那班，从它挂的那次结清 S 的样子里摊（`bar_refund.settle_id`），不再按"现在单上的酒"摊。
- 反结账 V（负）：算在反结账那天那班：把 S 当初给每个人的业绩和提成，减掉 S 之后已经被退款扣掉的那部分，一起冲掉；单数 −1；打折减免抹零各冲掉；优惠少用一次。冲掉的业绩按人算 = S 给这个人的 − 这个人在 S 之后被退款扣掉的（每一笔退款都用同一个摊法，所以一分不差）；提成同理用现有的"累计扣回"算法。
- 重新结清 S2（正）：算在重新结清那天那班。
- **原来那天那班的数一分不动**（交了的交班单本来就存死了；工作台、提成表、记账、小结也都不会变）。差额 = −V + S2，正好落在改的那天那班。
- **不重复、不漏**：任何一段时间里，一张单的贡献 = 这段时间里它的结清记录 − 反结账记录 − 结清后的退款；整个一生加起来 = 最后那次结清 − 它之后的退款，跟这张单现在的样子对得上。
- 为什么要把结清那一刻的样子存一份：反结账之后单上的酒会变（退单、补单），原来那天的业绩必须按当时的样子算，不能按现在的。

例子（全店提成 5%）：

1. 周五（班 1）：A5 两杯金汤力 136 元，打 9 折，应收 122.40，现金收齐 → S：阿杰业绩 +122.40，提成 +6.12，单数 +1，打折 13.60。周五交班。
2. 周六（班 2）店主发现 9 折打错了，应该 8 折：反结账 → V：周六 阿杰业绩 −122.40，提成 −6.12，单数 −1，打折 −13.60。
3. 改成 8 折，应收 108.80，已收 122.40，多收 13.60 → 退现金 13.60（结清前退款，不动业绩；周六实收 −13.60、现金退款 13.60）→ 点结清 → S2：周六 阿杰业绩 +108.80，提成 +5.44，单数 +1，打折 27.20。
4. 结果：周五原样 122.40；周六业绩 −13.60、提成 −0.68、单数 0、打折 +13.60、实收 −13.60；两天合起来 108.80，就是改对之后的数。班 2 的交班单上写"A5 · 20:10 · 店主 · 反结账 ¥122.40 → ¥108.80"。

对各处的影响：

| 哪里 | 怎么算 |
| --- | --- |
| 业绩（工作台、员工页、交班单每个人、小结"谁卖得最多"） | 结清记录正、反结账记录负、结清后退款负，各按自己的营业日（或班次） |
| 提成（提成表、我的提成） | 同上；提成表多三栏"反结账几单、冲回的业绩、冲回的提成"，导出也多这几栏 |
| 单数 | 结清记录条数 − 反结账记录条数 |
| 交班单 | 打折、减免、抹零按上面正负算；多一块"反结账"列出这一班里每一次（谁、几点、改前改后）；原来那一班的交班单不重算，但看它的时候页面上另外标出"这一班结的 A5 后来在 11-30 被店主反结账"（现查，不改存下来的数） |
| 实收、记账收入、收款方式、现金账、手续费 | 只看钱：反结账本身不动钱，改出来的差额通过那一班的退款或补收体现，自然落在改的那天那班 |
| 出品 | 照旧从点单记录现数：补单的那一轮算补单那天；反结账时退掉的酒照"后来退的从下单那天扣"（第 11 题"出品后退单列"是 D 的事，D 做完以后做好端上去的酒退了也照算） |
| 小结 | 收入（钱）、单数（结清记录）、业绩都跟着上面走 |
| 预设优惠用了几次、让了多少 | 结清记录 +1、反结账 −1；送酒照旧按赠送记录 |
| 今日订单 | 一行一条结清或反结账记录：原来那天那一行照旧、标"已反结账"；反结账那天多一行"反结账 −¥122.40"，重新结清那天一行 ¥108.80。某一天的合计 = 这一天的结清 − 反结账，跟这一天的业绩合计对得上 |

#### 3.0.5 固定备用金存哪

存核心的新表 `bar_shop_setting.float_amount`，不放进记账模块的 `bar_ledger_setting`（交班是免费核心，关掉记账也得能用）。读写走新的 `BarShopSettingService`。店主在店铺后台"门店设置"里填（第 6 节）。

#### 3.0.6 防重复（1e-25）和该记班次的都按住这一班（1f-36）

- **防重复**：现在两个人同时退同一笔钱只会成功一次（锁单管住了），但**同一个人连点两下**、或者网络重试，会被当成两次：比如一笔 100 元收款，"确认退款 30"点了两下，就退了 60。改法：收款、退款、退单、赠送、点单、现金支出这六个接口多收一个可选的 `requestId`（前端每次打开确认面板、每次点下单生成一个），存进 `request_id`，唯一索引兜底；锁单之后先查"这个编号做过没有"，做过就原样返回上次的结果，不再做一遍。现金支出不锁单，靠唯一索引：插不进就查出那一笔返回。
- **都按住这一班**：现在记现金支出、删现金支出、改备用金用的是"查一下有没有进行中的班"，没有"按住"它，跟交班同时发生时可能记进已经算完账的那一班。改成这几样也在事务里调 `hold()`（改备用金是锁住这一班那一行）；加上新记班次的点单、撤台、反结账、存取酒，交班要等它们都做完才开始算账。
- **岗位只补一次（1f-10）**：现在员工页一打开，店里一个岗位都没有就补三个，店主删光了还会补回来（店长全开、7 折），两个人同时第一次打开还可能补两遍。改成只在这家店第一次打开时补一次：锁住门店设置那一行，看 `positions_seeded`，没补过才补、补完记上。店主删光了就是空的，加员工前要先建一个岗位。
- **码过期（1d-14）**：照 05 的计划放第 2 批接真支付时做，这一步不碰。

#### 3.0.7 正式环境强制关掉"模拟顾客已付"（1d-23）

- 删掉 `backend/yudao-server/src/main/resources/application-local.yaml` 里的 `bar.fake-pay: true`，让打包进程序的所有配置文件里**都没有这一项**（代码里默认就是关）。
- 本机开发由 `代码/scripts/start-backend.sh` 在启动命令里加 `--bar.fake-pay=true`（`restart-backend.sh` 走的也是它，测试照样能用）。这样谁拿打好的 jar 照原样启动，不管用的是哪套配置，"模拟顾客已付"都是关的；只有明着带这个参数才开。
- `BarPayService` 启动时如果是开着的，打一行醒目的警告日志"模拟到账已打开，只能在本机开发用"。
- 新加一条测试：`resources` 下所有 `application*.yaml` 里不许出现 `fake-pay`（第 7 节）。
- `代码/说明.md` 上线清单那一句改成："启动命令里不要带 `--bar.fake-pay=true`；配置文件里已经没有这一项"。

### 3.1 新加的类

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarBizDayService` | service | 营业日：`CUT_HOUR = 6`；`static naturalDate(LocalDateTime)`（往前推 6 小时的日期）；`today()`；`todayRange()`、`weekRange()`、`monthRange()`、`static monthRange(YearMonth)`、`static day(LocalDate)`；`static overdue(BarShiftDO open, LocalDateTime now)`；`record DateRange(LocalDate from, LocalDate to)` |
| `BarShopSettingService` | service | 门店设置：`get()`（没有就插一行默认的）、`fixedFloat()`、`saveFloat(int)`、`seedPositionsOnce(Runnable seeder)` |
| `BarSettleService` | service | 结清记录：`record(order, held)` 结清时写正的；`reverse(order, held)` 反结账时写负的；`latestSettle(orderId)`、`firstRuleAt(orderId)`、`listByDates(range)`、`listByShift(shiftId)`、`listByOrder(orderId)`、`refundsAgainst(settleIds)`；`static inReopen(order)`（进行中而且 `reopenCount > 0`）；`static off(total, rate, reduce, wipe, pay)` 算打折减免抹零各让多少 |
| `BarShiftReportHook` | service（接口） | 模块往交班单里加东西的口子：`void fill(Long shiftId, BarShiftDO.Report report)`。照 `BarTotalChangedHook` 的写法，用到时才去找实现，核心不认识实现的是谁 |
| `BarWineShiftPart` | service（存酒模块的一部分） | 实现 `BarShiftReportHook`：店里开着存酒，就把这一班的存取酒记录填进交班单的 `wine` 那一块；没开就什么都不填 |
| `BarOrderSettleDO`、`BarShopSettingDO`、`BarShiftFloatLogDO` | dal/dataobject | 对应三张新表。`BarOrderSettleDO.items` 用 `JacksonTypeHandler`（照 `BarShiftDO.report` 的写法，`autoResultMap = true`） |
| `BarOrderSettleMapper`、`BarShopSettingMapper`、`BarShiftFloatLogMapper` | dal/mysql | 照现有的 `BaseMapperX` 写法 |
| `BarShopSettingController`（也可以并进 `BarShopController`） | controller/admin/shop | `/bar/shop/setting`、`/bar/shop/setting-save` |

### 3.2 改的类（按类列）

**BarShiftLock**

- 新方法 `Held hold(String action)`，`record Held(Long id, LocalDate bizDate)`。没有进行中的班就插一班：备用金 = `shopSettingService.fixedFloat()`，`auto_opened = 1`，`auto_action = action`，`biz_date = BarBizDayService.naturalDate(now)`；插不进（别人刚开了）就重查，跟现在一样。
- 老的 `Long hold()` 在地基包里先留着、内部转调新的（动作写"其他"），等各包都换完，联调时删掉。

**BarShiftService**

- 删 `ensureOpen()`。`getOpen()` 不变。
- `open(Integer floatAmount)`：不查权限（人人能点）；`floatAmount` 为空就用固定备用金；写 `biz_date`。
- `setFloat(int)`：只有店主（控制器拦）；事务里先 `FOR UPDATE` 锁住进行中的这一班（第一件事），核对还开着，改备用金，插一条 `bar_shift_float_log`。
- `addExpense(amount, category, note, requestId)`：人人能记；类别 1 到 4；备注可空；事务里 `hold("现金支出")`，写 `shift_id`、`biz_date`；`requestId` 防重复。
- `deleteExpense(id)`：事务里 `hold`，只能删进行中这一班的；只有记的人自己或店主能删；不真删，写 `removed_by`、`removed_at`；删过的再删报"这笔已经删过了"。
- `getExpenseList(shiftId)`：带上删掉的（按编号排），给页面划线用。应有现金只算没删的。
- `getClosedList(Long beforeId, int limit)`：按编号从大到小（班是一个接一个开的，编号顺序就是先后顺序），`beforeId` 往前翻，一次 20 班。
- `report(shift)` 重写：
  - 收款、退款按 `shift_id`（同现在），退款多出逐条明细（桌号、方式、金额、原因、结清前还是后、谁、几点）。
  - 单数、打折、减免、抹零、每个人给的优惠：从 `BarSettleService.listByShift` 来，结清正、反结账负。
  - 退单、赠送：按 `shift_id`（同现在），多出逐条明细（桌号、酒、几份、金额、原因、谁、几点、是不是按预设优惠送的）。
  - 作废：这一班里撤台的、点过酒的单（`status = 2`、`closed_shift_id = 这一班`），几单、原来点了多少（这些单退单金额之和）。
  - 反结账：这一班里每一条反结账记录（桌号、谁、几点、改前应收、改后应收：重新结清了就是新的应收，还没结就是空）。
  - 未结：所有进行中的单，逐张列（桌号、开台时间、还差多少、是不是反结账中）；反结账中的就算还差 0 也列上。
  - 现金：备用金（现在的）、备用金改动记录、现金收入、现金退款、现金支出（只算没删的）、应有现金。
  - 每个人的业绩：`statsService.performanceOfShift(shiftId)`（改成按结清记录算）。
  - 最后调所有 `BarShiftReportHook`（现在只有存酒）。
- `close(cashCounted)`：不变（交班单内容变多了）。

**BarShiftDO.Report**（交班单，交班时整块存成 JSON）新加：`rateCount/rateAmount`（打折）、`reduceCount/reduceAmount`（减免）、`wipeCount/wipeAmount`（抹零）；原来的 `discountCount/discountAmount` 保留为三样合计；`cancelCount/cancelAmount`（作废）；`reopenCount` 和 `reopens`（列表）；`unpaid`（列表）；`adjusts`（退单赠送明细）；`refunds`（退款明细）；`floatChanges`（备用金改动）；`wine`（存取酒那一块，没开通是空：存几瓶、取几次、延期、作废几次，和逐条记录：做了什么、客人称呼和手机尾号、酒名、剩多少、谁、几点）。`OperatorLine` 多 `rateOff`、`reduceOff`、`wipeOff`。新加的列表字段在类里给空列表的初值，老交班单读出来不会是空指针。

**BarOrderService**

- `openOrder(tableId, guests)`：加 `@Transactional`；照 3.0.3 处理已结清的桌；插新单后 `hold("开台")`。
- `placeOrder(orderId, items, remark, requestId)` → 返回 `PlaceResult {batchId, orderId}`：锁单（不限状态的锁法，锁完再判断）→ 进行中：照常；已结清且还占着桌：照 3.0.3 接新单；已结清已清台：报"这张桌刚接了新单，刷新后再点"（如果桌上确实有新单）或"这张单已经结束了"。`requestId` 做过就原样返回。核对完酒单之后 `hold("点单")`，这一轮写 `shift_id`、`biz_date`；单子在反结账中 → 这一轮直接 `made = true`、`made_by` = 我、`made_at` = 现在。
- `cancelOrder(id)`：反结账中的单不能撤；这张单点过酒（有轮次）→ `hold("撤台")`，写 `closed_shift_id`（交班单"作废"用）。
- 新 `clearOrder(id)`：锁单；必须是已结账；已经清过就直接返回；清空 `open_key`，写 `cleared_at`、`cleared_by`。
- 新 `reopenOrder(id)`：照 3.0.4。
- `moveOrder`：反结账中的单不能换桌；目标桌挂着已结清的单报"A3 已结清，先清台"。
- `mergeOrder`：任何一头在反结账中都不能并。
- `getOpenOrderList()` 改名 `getTableOrderList()`：进行中的单 + 已结清还占着桌的单（`open_key` 不为空）+ 反结账中不占桌的单。
- `getClosedOrderList(from, to)` 删掉（今日订单改从结清记录取）。
- 类开头的注释加清台、反结账两段规矩（3.3）。

**BarPayService**

- `setDiscount`：收过钱的单原来一律锁死，改成"反结账中的单不锁"（`BarSettleService.inReopen(order)`）；等待支付时照样锁；权限照查。
- `pay(orderId, method, amount, remark, clearTable, requestId)`：`requestId` 做过就返回那一笔；扫码的把 `clearTable` 记在这一笔上；现金、团购券当场 `hold("收款")`，写 `shift_id`、`biz_date`。
- `fakeConfirm`：照现在，`hold("收款")` 写营业日；收齐时按这一笔的 `clear_table` 决定清不清台；`method` 只认 1、2（现在就是这样，这次前端开始传）。
- `settle(orderId, clearTable)`：还差小于 0 报"多收了 X 元，先退款"。
- `refund(paymentId, amount, reason, requestId)`：`requestId` 做过就返回；已结账的单 → `after_settle = 1`、`settle_id` = 这张单最近一条结清记录；`hold("退款")` 写营业日。
- `afterTotalChanged(order)`：反结账中的单允许多收、不自动结清；别的照旧。
- `close(order, clearTable)`：`hold("结清")`；写状态、应收、结清班次、结清时间；`clearTable` 时顺手清台；调 `settleService.record(order, held)` 写结清记录（`rule_at` = 这张单第一次结清的时刻，第一次就是现在）。
- `isFakePayEnabled()` 不变；加启动时的警告日志（3.0.7）。
- 类开头注释更新（3.3）。

**BarAdjustService**

- `voidItem/giftItem(itemId, quantity, reason, requestId)`：`requestId` 做过就直接返回；`hold("退单"/"赠送")` 写 `shift_id`、`biz_date`。其余不动（多收的拦法交给 `afterTotalChanged`，反结账中的单在那里放开）。
- `giftItemByPromo` 跟着改签名，`requestId` 传空。

**BarStatsService**

- `dayStart`、`dayEnd`、`weekStart`、`monthStart`、`DAY_START_HOUR`：WP3 先加 `@Deprecated`，别的包（WP1 的今日订单、WP2 的存酒）各自改完不再用；联调时删掉，编译报错的地方就是还没改的。
- `received(DateRange)`、`receivedByMethod(DateRange)`：按 `biz_date`。
- `performance(DateRange)`、`performanceOfShift(Long shiftId)`：改成按结清记录算（3.0.4 的冲红）。`allocate` 不动。
- `bossBoard(LocalDateTime now)`：照 3.0.1 的表；多回 `bizDate`（字符串）、`weekday`；`dayStart` 变成"今天最早那一班的开班钟头"（没有就是空，不画走势）。
- 类开头注释改成按营业日、按结清记录算。

**BarPermService**

- 新 `requireOwner(String what)`：不是店主报"只有店主能{}"。
- 新 `requireReopen(boolean shiftClosed)`：照 3.0.4。
- 类开头注释补"反结账跟着退款权限走，交了班的只有店主"。

**BarStaffService**：`getPositionList()` 改成只补一次（3.0.6）。

**BarWineService**（存酒模块）

- `store/take/extend/voidWine` 写记录时 `hold("存酒"/"取酒"/"延期"/"作废")`，记录写 `shift_id`、`biz_date`。
- 到期日：存的时候 = 这一次的营业日 + 天数；延期的"今天"用营业日。
- 类开头注释补"存取酒记在这一班；到期跟营业日走"。

**BarPerfService**（业绩和提成模块）

- `sheet(DateRange)` 改成按结清记录算：结清记录用自己存下的样子和 `rule_at` 那一版规则算提成；结清后退款按它挂的那次结清扣回（累计扣回的算法不变，只是按"哪一次结清"累计，不再按"哪张单"）；反结账记录冲掉"那次结清给的 − 之前已经扣回的"，记进新的三栏 `reopenCount`、`reopenAmount`、`reopenCommission`。`Line.getAmount()` = 结清的 − 退款扣回的 − 反结账冲回的；`getCommission()` 同理。
- 新 `sheetOfShift(Long shiftId)`（店员工作台"本班的提成"）。
- 类开头注释补冲红的算法，顺手补上第 9 题要的那一句"打了折也给整份，只有整单免成 0 元才不给"。
- 业绩必须跟 `BarStatsService.performance` 一样，测试里核对（含反结账）。

**BarLedgerService**（记账模块）

- 所有时间段改营业日：`summary(month)`（本月只算到今天的营业日）、`day(date)`、`spending(DateRange)`、`hasSpendingBefore(LocalDate)`、`expenses(range)`、`cashExpenses(range)`。
- `cashExpenses` 只取没删的。
- `addExpense`：今天、补记的日期都写 `biz_date`。
- `deleteExpense`、`getMineToday`：按 `biz_date` 判断"今天"。
- `currentMonth()`、`parseMonth()` 改成实例方法（要查进行中的班）。
- 类开头那句"一天跟营业日走（早 6 点到次日早 6 点）"改掉。

**BarOutputService**（出品模块）：`board(DateRange)` 按每一轮的 `biz_date`；新 `boardOfShift(Long shiftId)` 按每一轮的 `shift_id`。类开头"按下单的时间算在哪一天、哪一班"改成"按下单时那一班"。

**BarDigestService**（小结模块）：`latestDate()`、`digest(date)` 全改营业日；单数从结清记录来。

**BarPromoService**（预设优惠模块）

- `inTime(promo, LocalDate bizDate, LocalTime time)`：星期几看营业日，钟点看时间。现在调用的地方传"今天的营业日 + 现在的钟点"。
- `apply/remove`：收过钱的单原来不能用打折满减，改成反结账中的不拦（跟手动打折一致）。
- `usage(DateRange)`：打折满减从结清记录数（正负），送酒从赠送记录的 `biz_date` 数。

**控制器**

| 类 | 改什么 |
| --- | --- |
| `BarOrderController` | 删 `open` 里的 `ensureOpen()`；`place` 收 `requestId`、返回 `{batchId, orderId}`；新 `clear`、`reopen`；`void-item`、`gift-item` 收 `requestId`；`open-list` 多几个字段（4.2）；`closed-list` 收 `date`、改从结清记录取；新 `day-log`；`get` 多几个字段 |
| `BarPayController` | 删 `pay`、`fake-confirm`、`refund` 里的 `ensureOpen()`；`pay` 收 `clearTable`、`requestId`；`settle` 收 `clearTable`；`refund` 收 `requestId`；`info` 多几个字段 |
| `BarShiftController` | `open` 去掉权限；`float` 只有店主；`expense-add` 去掉权限、收类别和 `requestId`；`expense-delete` 去掉权限（服务里管）；`list` 收 `beforeId`；`get` 取进行中的班要交班权限；`current`、`get` 回的 `ShiftVO` 多几个字段（4.2） |
| `BarShopController` | `me` 多回 `bizDate` |
| `BarWorkController` | `mine` 改成本班；`boss` 多回 `bizDate`、`weekday` |
| `BarStaffController` | 员工名单的本月业绩用营业日的本月 |
| `BarPerfController` | 时间段改营业日；`mine` 多回本班；月度表的 `from/to` 换成 `fromDate/toDate`（字符串），每行多三栏，导出多两列 |
| `BarLedgerController` | 跟着 `parseMonth` 改实例方法 |
| `BarOutputController` | 时间段改营业日；本班改按班次 |
| `BarPromoController` | `list` 的本月用量、`usable` 的"现在能不能用"改营业日 |
| `BarWineController` | "今天"改营业日 |

**配置和脚本**：`application-local.yaml` 删 `bar.fake-pay`；`scripts/start-backend.sh` 加 `--bar.fake-pay=true`；`scripts/seed-demo.mjs` 演示收款带 `clearTable: true`（不然演示店四张桌一直挂着"已结清"）。

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarBizDayService` | 营业日的五句话：一班算哪天、每一样东西跟着班走、"今天"算哪天、本周本月、忘了交班的提醒；6 点只写在这里 |
| `BarShiftLock` | 自动开班：只在这里开、做成了才开（跟这次操作同一个事务）、用固定备用金、记下是谁在做什么时开的；哪些操作会开、哪些不会 |
| `BarSettleService` | 结清记录只增不改；结清正、反结账负、结清后退款挂在哪次结清；为什么要存当时的样子；报表一律从这里算 |
| `BarOrderService` | 清台（结清 ≠ 空桌；再点接新单；开台顺手清台；结清并清台；跟撤台的区别）；反结账（谁能做、能改什么、补单直接算出品、不占桌的情况） |
| `BarPayService` | 反结账中的单能改优惠、可以先多收着、退单赠送不自动结清；结清后清台；防重复 |
| `BarShiftService` | 开班人人能点；备用金开班后只有店主改、留痕；现金支出人人记、只删自己的（店主除外）、划线留痕；交班单有哪些；交班记录怎么翻 |
| `BarShiftReportHook` | 模块怎么往交班单里加一块 |
| `BarStatsService`、`BarPerfService`、`BarLedgerService`、`BarOutputService`、`BarDigestService`、`BarPromoService`、`BarWineService` | 把"早 6 点切"的说法换成营业日；业绩提成用结清记录 |
| `BarPermService` | 反结账的权限 |
| `BarShopSettingService` | 门店设置是核心，不属于任何模块；现在只有固定备用金和"岗位补过没有" |

### 3.4 新错误码（`ErrorCodeConstants`）

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_004_010 | `ORDER_TABLE_SETTLED` | {} 已结清，先清台 |
| 1_100_004_011 | `ORDER_NOT_SETTLED` | 这张单还没结清 |
| 1_100_004_012 | `ORDER_IN_REOPEN` | 反结账的单不能{} |
| 1_100_004_013 | `ORDER_TABLE_RENEWED` | 这张桌刚接了新单，刷新后再点 |
| 1_100_004_014 | `ORDER_DAY_INVALID` | 只能看最近 7 天的订单 |
| 1_100_004_015 | `REOPEN_OWNER_ONLY` | 这张单所在的班已经交了，只有店主能反结账 |
| 1_100_004_016 | `REOPEN_DENIED` | 反结账要有退款权限，请店主在员工页里开通 |
| 1_100_005_010 | `PAY_OVERPAID` | 多收了 {} 元，先退款 |
| 1_100_008_004 | `SHIFT_EXPENSE_NOT_YOURS` | 只能删自己记的；别人记的请店主来删 |
| 1_100_008_005 | `SHIFT_EXPENSE_REMOVED` | 这笔已经删过了 |
| 1_100_008_006 | `SHIFT_FLOAT_OWNER_ONLY` | 开班以后备用金只有店主能改 |
| 1_100_017_000 | `OWNER_ONLY` | 只有店主能{} |

## 4. 接口改动

约定：金额一律是"分"的整数；营业日一律回字符串 `"2026-11-29"`（现在 `LocalDate` 回出去有的环境是字符串、有的是 `[2026, 11, 29]`，存酒的到期日就是这样，新字段不再用 `LocalDate` 直接回）；时间照旧回毫秒。`requestId` 都是可选的、最长 36 位。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/order/clear` | 登录了就能 | `{orderId}` | `true`。没结清的报 `ORDER_NOT_SETTLED`；已经清过的也回 `true` |
| `POST /bar/order/reopen` | 服务里查：没交班的店主或有退款权限的人；交了班的只有店主 | `{orderId}` | `true` |
| `GET /bar/order/day-log` | 登录了就能（第 B 步再按"看营业数"收紧） | `date`（可选，默认今天的营业日；最多往前 7 天） | `{adjusts: [{id, orderId, tableNo, type(1 退单 2 赠送), productName, quantity, amount, reason, promo(按预设优惠送的), operatorName, operatedAt}], refunds: [{id, orderId, tableNo, method, amount, reason, afterSettle, refundedByName, refundedAt}]}`，晚的在前 |
| `GET /bar/shop/setting` | 登录了就能 | 无 | `{floatAmount}` |
| `POST /bar/shop/setting-save` | 店主（`@PreAuthorize(BarRoles.CAN_MANAGE)`） | `{floatAmount}`（0 到 10 万元） | `true` |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `GET /bar/order/open-list` | 回的单：进行中的 + 已结清还占着桌的 + 反结账中不占桌的。每张多 `onTable`（占着桌）、`settled`（已结清没清台）、`reopened`（反结账中）、`payAmount`（已结清的应收）、`paid`（已收净额）、`closedAt`、`canReopen`（已结清的单，这个人能不能反结账）。`unpaid` 意思不变（已结清的是 0） |
| `GET /bar/order/get` | 多 `onTable`、`settled`、`reopened`、`canReopen` |
| `POST /bar/order/open` | 入参出参不变；桌上挂着已结清的单时顺手清台再开 |
| `POST /bar/order/place` | 入参多 `requestId`；出参从编号改成 `{batchId, orderId}`（再点接了新单时 `orderId` 是新单） |
| `POST /bar/order/cancel` | 不变；反结账中的单报 `ORDER_IN_REOPEN` |
| `POST /bar/order/move`、`/merge` | 不变；新的两种报错（已结清的目标桌、反结账中的单） |
| `POST /bar/order/void-item`、`/gift-item` | 入参多 `requestId` |
| `GET /bar/order/closed-list` | 入参多 `date`（可选，默认今天的营业日，最多往前 7 天）。一行是一条结清或反结账记录：`{id(订单编号，点进去用), settleId, kind('settle'/'reopen'), tableNo, guests, openedByName, operatorName, closedAt(这条记录的时间), payAmount(应收), refundAmount(结清行：这次结清之后退掉的；反结账行：冲掉时已经退掉的), amount(这一行算进这一天的钱：结清行 = 应收 − 之后退掉的，反结账行是负的), reopened(这次结清后来被反结账了)}`。只减结清之后的退款（1e-补3） |
| `GET /bar/pay/info` | 多 `reopened`、`reopenCount`、`onTable`、`canReopen`、`adjusts`（这张单的退单赠送记录，带原因）、`reopens`（这张单的反结账记录：谁、几点、改前应收）。`refunds` 现在就带原因，页面这次显示出来。`remaining` 在反结账中可以是负数（多收） |
| `POST /bar/pay/pay` | 入参多 `clearTable`、`requestId` |
| `POST /bar/pay/fake-confirm` | 不变（前端这次开始传 `method`：1 微信 2 支付宝） |
| `POST /bar/pay/settle` | 入参多 `clearTable`；多收着时报 `PAY_OVERPAID` |
| `POST /bar/pay/refund` | 入参多 `requestId` |
| `POST /bar/pay/discount` | 不变；反结账中收过钱也能改 |
| `GET /bar/shift/current` | `ShiftVO` 多 `bizDate`、`overdue`（未交班）、`autoAction`；`expenses` 人人都回（每笔多 `category`、`removedByName`、`removedAt`、`canDelete`）；`report` 多 3.2 里那些（只有交班权限的人才有，同现在） |
| `POST /bar/shift/open` | 去掉交班权限；`floatAmount` 可以不填（用固定备用金） |
| `POST /bar/shift/float` | 改成只有店主；写改动记录 |
| `POST /bar/shift/expense-add` | 去掉交班权限；入参 `{amount, category(1–4), note(可空), requestId}` |
| `POST /bar/shift/expense-delete` | 去掉交班权限，服务里查"自己记的或者店主"；不真删 |
| `GET /bar/shift/list` | 入参多 `beforeId`（可选），一次 20 班，按编号从新到旧；回的还是数组，少于 20 就是翻到头了 |
| `GET /bar/shift/get` | 进行中的班要交班权限；交了的班照旧（交班或看全店的数）。交了的班多回 `laterReopens`（这一班结的单后来被反结账的：桌号、谁、几点、改前应收） |
| `GET /bar/shop/me` | 多 `bizDate` |
| `GET /bar/work/mine` | 改成本班：`{amount, orderCount, shiftId}`，没有进行中的班 `shiftId` 是空、数是 0 |
| `GET /bar/work/boss` | 多 `bizDate`、`weekday`；`dayStart` 可以是空（今天还没开过班） |
| `GET /bar/perf/mine` | 多 `shift`（本班的业绩和提成）；`today` 是今天的营业日 |
| `GET /bar/perf/month`、`/month-export` | `from/to` 换成 `fromDate/toDate`；每行和合计多 `reopenCount`、`reopenAmount`、`reopenCommission`；导出第一页多"反结账冲回的业绩""反结账冲回的提成"两列 |
| `GET /bar/output/board` | 入参出参不变；多 `fromDate`、`toDate` |
| 记账、小结、优惠、存酒、业绩排行的接口 | 入参出参不变，意思改成按营业日 |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词，短语不写整句。颜色照 1.6 节：绿 = 收到钱、已付；红 = 提醒；琥珀 = 已开台、现金。不用内嵌 svg、不用 Transition、不用 `uni.showModal`；要确认的做"点两下"或自己画的面板；几个页面共用的类放 `App.vue`。

### 5.1 共用的

- `api/bar.ts`：照第 4 节改类型和函数（`Order` 多几个字段、`placeOrder` 回 `{batchId, orderId}`、`pay` 多 `clearTable` 和 `requestId`、`fakeConfirm(id, method)`、新 `clearOrder`、`reopenOrder`、`getDayLog`、`getShopSetting`；`getClosedOrders(date?)`；`getShiftList(beforeId?)`；`ShiftReport` 和 `Shift` 多的字段；`Digest` 不变）。
- 新 `utils/rid.ts`：生成操作编号（时间 + 随机，36 位以内）。打开确认面板、点下单、点记上时各生成一个；同一次操作重试用同一个（`request()` 换凭证后重发本来就是同一份数据）。
- `utils/session.ts`：`me` 多 `bizDate`。`utils/format.ts`：`today()` 有 `me.bizDate` 就用它（顶上显示的日期跟着营业日）。
- `App.vue` 新加共用的类：确认面板（`cf-` 开头：标题、大金额、一行小字、两个按钮，手机从底部滑出、平板居中，复用现有的 `sheet`、`mask`）；两段切换（`seg`、`seg-item`、`is-on`）；划掉的行（`is-struck`：字变灰、金额划线）。

### 5.2 桌台页和桌台详情（`pages/home/index.vue`、`components/TableDetail.vue`）

- 桌台格子三种样子：空闲；已开台（琥珀，同现在）；已结清（绿点 + "已结清" + 应收金额，不显示开了多久）。反结账中、还占着桌的格子在已开台的样子上加一个红色小标签"反结账"。只认 `onTable` 的单，反结账中不占桌的不画在格子上。
- 顶上几个数：已开台 = 占着桌、进行中的单；空闲 = 启用的桌 − 占着桌的单（已结清没清台的不算空闲）；未结、待出品照旧（已结清的桌照样会有待出品）。
- 桌台详情：
  - 进行中：底下"未结"改成还差多少（`order.unpaid`），按钮"结账 ¥还差多少"（1d-24、1e-补4）。反结账中：标题行多红色"反结账"；"加单"变成"补单"。
  - 已结清：状态行绿点"已结清 · 21:40"；每一轮照样能点"出品"；点酒不弹退单赠送；底下"已收 ¥386"；右上角的"换桌 · 并台"换成"反结账"（`canReopen` 才有，点两下：第一下变"确认反结账"，做完进结账页）；按钮"加单"（去点单页，下单时接新单）和主按钮"清台"（有待出品时第一下变"1 轮待出品 · 确认清台"）。
- 换桌并台选桌（`components/TablePicker.vue`）：已结清的桌不能选（灰着，写"已结清"）。

### 5.3 点单页（`pages/order/index.vue`）

- 单子是已结清的（从已结清的桌点"加单"进来）：副标题写"{几} 人 · 新单"，下单照常；后端会接一张新单。
- 单子在反结账中：标题"{桌号} 补单"，按钮"补单"。
- 下单带 `requestId`，按钮点了就变灰，防连点。

### 5.4 结账页（`pages/pay/index.vue`）

- **收款码选微信或支付宝**（1d-7，照定稿 V2_StaffQR）：等客人付的那一屏顶上一个两段切换"微信 | 支付宝"，默认上次选的（记在这台设备上）；出码时按选的传 `method`，点"模拟顾客已付"时把选的一起传过去。接真支付以后由通道告诉是哪一家，这个切换照留。
- **点现金、团购券先确认**（1d-11）：点"现金"或"团购券"弹确认面板：标题"现金收款"或"团购券"，大字"¥386"，小字"A3 · 还差 ¥386"，主按钮"确认收款"、次按钮"取消"。确认才发请求，带 `requestId`。
- **结清后清台**：收钱那一栏在几个收款按钮上面加一个小开关"结清后清台"（照"抹零"那种胶囊），记在这台设备上。开着时收款、结清都带 `clearTable: true`。
- **已结清那一屏**：大字"已结清 ¥386"；主按钮"清台"（这张单还占着桌才有），次按钮"反结账"（`canReopen` 才有，点两下），没有这两样时主按钮是"返回"。
- **反结账中**：标题后面红色"反结账"；优惠那一块收过钱也能点（还是按岗位的最多几折）；账单那一块逐样列出来（不合并），点一样弹退单赠送的面板（复用 `components/ItemAdjust.vue`）；账单下面一个"补单"的文字链接，去点单页；还差小于 0 时，底部写"多收 ¥13.60"（红），收款按钮换成提示"先退款"，已收那一栏每一笔都能点开退款；还差等于 0 时主按钮"结清"。最下面列反结账记录："20:10 店主 反结账 · 原应收 ¥122.40"。
- **退款原因、退送明细**：已收那一栏的退款显示原因；账单下面多一小块"退送"，列这张单的退单赠送（酒、几份、原因、谁、几点）。

### 5.5 今日订单（`pages/orders/index.vue`）

- 顶上一个日期切换"‹ 11月29日 周五 ›"，往前最多 7 天，今天往后不能翻；标题是今天时叫"今日订单"，别的日子叫"订单"。
- 下面一个三段切换"订单 · 退送 · 退款"。
- 订单：一行一条记录。结清行"A3 · 21:40 结清 · 2 人 · 小周"，右边金额（只减结清后的退款），小标签"已退 ¥20""已反结账"；反结账行"A5 · 20:10 反结账 · 店主"，金额"−¥122.40"（红）。点一行进结账页。顶上"12 单 · ¥3,860"：单数 = 结清行 − 反结账行，金额 = 各行相加（第 B 步再只给能看营业数的人）。
- 退送：一行"A3 · 金汤力 × 1 · 赠送 · 熟客"，下面小字"小周 21:30"，右边 ¥68。
- 退款：一行"A3 · 现金 · 客人不满意"，下面小字"店主 22:05 · 结清后"，右边 ¥20。

### 5.6 交班页（`pages/shift/index.vue`）

- 标题行小字："11月29日 周五 · 18:00 开班 · 小周"，自动开的写"18:00 自动开班 · 阿杰开台"；未交班时后面一个红标签"未交班"。
- **还没开班**：备用金框先填好固定备用金，"开班"按钮人人都有（1f-31）。
- **有班，这个人没有交班权限**：一张小卡片"18:00 开班 · 小周"；下面"现金支出"那一块（列表和记一笔，见下），看不到钱。
- **有班，有交班权限**（交班单的样子）：
  1. 本班实收和四种收款方式（同现在）。
  2. 格子：订单、未结、打折、减免、抹零、赠送、退单、作废、退款，有反结账时多一格"反结账"。每格金额加一行小字（几单、几份、几笔）。
  3. 未结的桌：逐张列"A3 · 21:05 开台 · 还差 ¥120"，反结账中的标"反结账"，点一行进结账页（1f-43）。
  4. 明细（点开才展开，标题写条数）："退单和赠送 6""退款 2""反结账 1""存取酒 4"（开通存酒的店才有这一项）。每一行带原因、谁、几点。
  5. 每个人：业绩、几单；谁给了多少打折、减免、抹零、赠送、退单、退款（同现在，优惠拆成三样）。
  6. 现金盘点：备用金一行，店主多一个"改"，改了下面一行小字"21:05 店主 ¥0 → ¥500"（每次改一行）；现金收入、现金退款；现金支出逐笔"冰块水果 · 买冰块 · 小周 21:30 − ¥80"，自己记的（店主是全部）后面一个"删"（点两下：第一下变"确认删"，3 秒不点自己恢复），删掉的那一行划线、写"小周 22:10 删"，不算进应有现金；"记一笔现金支出"展开：类别四个胶囊（进货、冰块水果、维修、其他，复用 `fm-chips`）、金额、备注（可不填）、"记上"；应有现金；实点现金。
  7. 交班：点两下；有未结的桌时第一下变"3 桌未结 · 确认交班"。
- **交班记录**：有交班权限或者能看全店的数，就一直显示在最下面（有班的时候也显示，1f-46），一次 20 班，底下"更多"往前翻。
- **看一张交了的交班单**：同上面的样子，只看不改；这一班结的单后来被反结账的，最上面一行红色小字"A5 11-30 20:10 店主 反结账"。
- 老交班单里没有的那几项（打折减免抹零分开、作废、明细……）就不显示。

### 5.7 工作台（`components/WorkStaff.vue`、`components/WorkBoss.vue`）

- 店员版："我的业绩"改成本班：大字是本班业绩，下面小字"本班 · 3 单"（开通了提成再加"· 提成 ¥X"，用 `perf.shift`）；没开班写"未开班"。桌台那一块的空闲数扣掉已结清没清台的。最下面"本班"那一块：没班时按钮"开班"（人人都有）；有班时有交班权限的是"交班"，没有的是"现金支出"（都进交班页）；未交班时小字变红"11月29日开班 · 未交班"。
- 老板版：待办最上面多一条"11月29日的班未交班"（红点，小字"18:00 开班 · 小周"），点了进交班页；"未结"那一条也算上反结账中的单；"较上周X"的星期几用 `weekday`；最下面"本班"那一块，没有交班权限但能看全店数的人，按钮是"交班记录"。

### 5.8 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 桌台状态 | 空闲、已开台、已结清、反结账 |
| 按钮 | 清台、加单、补单、反结账、确认反结账、结清、确认收款、取消、开班、交班、确认交班、删、确认删、记上、更多 |
| 收款 | 现金收款、团购券、收款码、微信、支付宝、结清后清台、多收 ¥X、先退款 |
| 交班单格子 | 订单、未结、打折、减免、抹零、赠送、退单、作废、退款、反结账 |
| 交班页 | 自动开班 · 阿杰开台、未交班、备用金、现金支出、进货、冰块水果、维修、其他、应有现金、实点现金、交班记录 |
| 今日订单 | 订单、退送、退款、已退、已反结账、结清后、结清前 |
| 工作台 | 本班、未开班、11月29日的班未交班 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

- 新页面 `views/shop/settings/index.vue`（门店设置，类名前缀 `st-`）：照定稿 V2_AdminSettings 的版式，这一步只放做得出来的：标题"门店设置"；一张卡片"交班"：一行"固定备用金"（¥ 输入框，0 到 10 万元，最多两位小数）+ 小字"自动开班时使用"；一个银色主按钮"保存"。店名、地址、营业时间、收款、打印机这些等对应功能做了再加，这一步不放空架子。
- `router/modules/remaining.ts`：`/shop` 下加 `settings`。
- `views/shop/ShopLayout.vue`：导航加"门店设置"，只给店主（`me.owner`）。
- `api/bar/index.ts`：加 `getShopSetting`、`saveShopSetting`；`PerfMonth` 类型跟着 4.2 改。
- `views/shop/commission/index.vue`：提成表有反结账冲回时多显示一列"反结账冲回"（业绩和提成），没有就不显示，合计照旧对得上；`from/to` 换成新字段。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`）

- `sql(q)`：从 `schema.test.mjs` 挪过来共用（用本机库的账号跑一句 SQL，只在测试自己建的店里改数）。
- `rid()`：生成操作编号。
- `bizToday()`：跟后端同一个规则算"现在往前推 6 小时的日期"。
- `setShiftBizDate(shop, shiftId, date)`：把某一班的营业日改成某一天（营业日的测试用，不用等到第二天）。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `bar-autoshift.test.mjs`（WP2） | ① 店主设固定备用金 500，服务员开台 → 自动开班，备用金 500、写着是阿杰开台时开的、营业日对。② 没有班时这些失败的操作都不开班：给已开台的桌开台、出码再取消、收款填多了、退款退多了、换到有人的桌。③ 点单、退单、赠送、现金支出、存酒（开通了）在没有班时会开班，记下动作。④ 开班人人能点：没任何权限的服务员能开班；不填备用金用固定的、填了用填的；已经开了再开报错；五个人同时点只开一班。⑤ B 店的固定备用金不影响 A 店 |
| `bar-float-expense.test.mjs`（WP2） | ① 开班后有交班权限的收银改不了备用金，店主能改；每次改都有记录（从多少到多少、谁、几点），交班单上有；交班后谁都改不了。② 服务员能记现金支出；类别必填、备注可不填；金额、类别填错的存不进。③ 服务员删不了收银记的，店主能删任何人的；删掉的还在列表里、写着谁几点删的、不算进应有现金；删过的不能再删。④ 开通记账的店，记账里只算没删的现金支出。⑤ 同一个 `requestId` 记两次只有一笔 |
| `bar-shift-report.test.mjs`（WP2） | ① 一晚的账：打折、减免、抹零分开列（各几单、多少钱、谁给的），三样加起来等于原来的"优惠"。② 作废：点过酒又全退掉再撤台的单算一单；没点过酒的撤台不算。③ 未结逐张列，金额等于各桌还差的；反结账中的单也列。④ 退单赠送、退款逐条带原因。⑤ 存取酒：开通存酒的店，这一班存了几瓶、取了几次、谁做的都在交班单上；没开通的店交班单上没有这一块。⑥ 交班记录：开着班也能翻；连交 25 班，第一页 20、第二页 5，不重不漏。⑦ 只开了"看全店的数"的人按编号取不到进行中那一班的账；有交班权限的能；交了的两种都能看 |
| `bar-clear.test.mjs`（WP1） | ① 收齐后单子已结账，桌子还占着（`settled = true`）；清台后空出来；清两次不报错；没结清的清不了。② 没清台再点：这张桌接一张新单，返回新单号，旧单还是已结账；两个人同时在这张桌再点，只多出一张新单。③ 已结清的桌直接开台：顺手清台再开。④ 结清并清台：现金一步、扫码到账时、0 元单结清，桌子都马上空。⑤ 换不到已结清的桌；并不进已结清的单。⑥ 结清了还没清台，工作台业绩、交班单已经算上。⑦ 已结清没清台的单照样能出品 |
| `bar-reopen.test.mjs`（WP1） | ① 权限：这一班还开着，店主、有退款权限的能反结账，没有的不行；交了班之后只有店主能；没结清的不能；五个人同时点只成功一次。② 反结账后收过钱也能改优惠（权限照查）、能退单赠送、能补单（补的直接算出品，不在待出品里）；改少了先退款才能结清；收款收齐自动结清；不能换桌、并台、撤台。③ 还占着桌的单反结账后还在这张桌；已经清台、桌上有新单的，反结账后不占桌，新单不受影响，重新结清也不回桌。④ 3.0.4 那个例子的每个数：原来那一班（交了）的交班单不变、那天的业绩提成单数不变；反结账那一班记差额、交班单有反结账记录；业绩和提成表一致；今日订单两天各几行、合计多少。⑤ 结清后退过款再反结账：两次加起来一分不差。⑥ 优惠用量：反结账再结清只算一次 |
| `bar-bizday.test.mjs`（WP3） | 用 `setShiftBizDate` 把进行中那一班的营业日改到前几天：① 这时收的钱、结的单、点的酒，工作台的今天、今日订单（不带日期）、本班业绩、出品的今天、记账的今天、业绩排行的今天，都算在那一天。② 改到上个月最后一天：进上个月的提成表、记账月份。③ 营业日早于"现在往前推 6 小时"→ `overdue = true`；交班后再做事，新开的班营业日是 `bizToday()`。④ 只在某个星期几能用的优惠，按营业日的星期几判断。⑤ 存一瓶 30 天的：到期日 = 那一班的营业日 + 30；交班后"还剩几天"按今天的营业日。⑥ 小结：今天的营业日有交过的班、现在没班，才给今天的。⑦ 今日订单带日期能往前翻 7 天，再往前报错；B 店看不到 |
| `bar-dedupe.test.mjs`（WP1） | 收现金、退款、退单、赠送、点单：同一个 `requestId` 发两次，只做一次、第二次回同一个结果；同一个编号五个请求同时发，只做一次；不同编号照常各做各的 |
| `config.test.mjs`（WP1） | `backend/yudao-server/src/main/resources/` 下所有 `application*.yaml` 里没有 `fake-pay` |

`bar-pay.test.mjs`（WP1）里再加一条：出码后选支付宝、客人付了 → 记成支付宝，交班单、老板工作台的支付宝有数。

`isolation.test.mjs`（WP2）补：B 店看不到 A 店的门店设置、改不了；B 店清不了 A 店的台、反结账不了 A 店的单；B 店的今日订单、退送退款明细里没有 A 店的；B 店删不了 A 店的现金支出、看不到 A 店的备用金改动；A 店的交班单里没有 B 店的存取酒。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `bar-shift.test.mjs`（WP2） | 没人点开班自动开 | 多查 `autoAction` 是"开台"、备用金是固定备用金（没设是 0） |
| 同上 | 开班要有交班权限 | 改成服务员也能开；"五个人同时点只开一班""已经开了不能再开"照留 |
| 同上 | 一晚的账 | 服务员能记现金支出；记的时候带类别；改备用金换成店主；删掉的那笔还在 `expenses` 里、写着删了；`discountAmount` 照旧 1360，另查 `rateAmount = 1360` |
| 同上 | 交班 | 交班记录的取法跟着改（`beforeId`） |
| `bar-staff.test.mjs`（WP2） | 没给权限的事一样都做不了（含开班） | 开班拿掉（人人能开），换成"改备用金"做不了 |
| `bar-pay.test.mjs`（WP1） | 收齐自动关单，桌子空出来 | 改成：收齐后已结账、桌子还占着（在 `open-list` 里，`settled = true`），清台后同一张桌能再开 |
| 同上 | 结清之后什么都不能再动 | "点单"那一句改成：已经清了台的单点不了；还占着桌的单再点会接新单（这一种挪到 `bar-clear` 测） |
| `bar-ledger.test.mjs`（WP3） | 交班时记的现金支出自动进账 | 记现金支出带类别 |
| `bar-perf.test.mjs`（WP3） | 工作台上我的业绩 | 数不变（都在同一班里），多查 `perf/mine` 的 `shift` |
| `bar-adjust.test.mjs`、`bar-order.test.mjs`、`bar-ordering.test.mjs`、`bar-output.test.mjs`、`bar-digest.test.mjs`、`bar-promo.test.mjs`、`bar-wine.test.mjs` | — | 照理不用改；新规矩下跑一遍，哪条红了逐条看是规矩变了还是改错了，规矩变了的照上面这样改，并写进完成记录 |

### 7.4 跑法和怎么算过

- 先在数据库副本上跑通 5 个脚本，再在本机库跑；`node --test tests/` 全过，连跑两遍都过（有好几条是并发的）。
- 新加的测试约 40 条，加上原来的 123 条。
- 测试全过以后，Claude 用店主（erlou）、调酒师（xiaozhou）、服务员（ajie）三个账号，在手机、平板、电脑三种尺寸，把下面这一晚点一遍：开班（固定备用金）→ 开台点单 → 先付后喝的桌收款后"已结清"、再点接新单 → 先喝后结的桌"结清后清台" → 收款码选支付宝 → 现金确认面板 → 退单赠送退款 → 服务员记现金支出、删自己的 → 店主改备用金 → 反结账一张（没交班时调酒师做、交班后店主做）→ 今日订单三个切换、往前翻 → 交班（逐张未结、明细）→ 交班记录。截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的完成记录。

## 8. 对后面 B–E 的影响、留的口子

- **B 权限和员工**：
  - "看全店的数"拆成"看营业数""看账和提成"以后，交班记录、交了的交班单、今日订单顶上的合计、`day-log` 要换成新开关；这一步都还用 `canShift`/`canSeeShop`，改的地方集中在 `BarShiftController.requireView` 和今日订单。
  - "每人卖了多少"收进业绩和提成模块：这一步把店员"我的业绩"改成本班，但还没按模块藏；B 照收费表收。
  - 赠送每班上限（第 10 题）：赠送记录已经有班次、有人，按"这一班、这个人"加起来就是；这一步没改赠送的拦法。
  - 反结账以后要单独一个开关的话，只改 `BarPermService.requireReopen`。
  - 岗位只补一次（1f-10）这一步做了，B 做"默认选权限最少的岗位"时不用再管补岗位。
- **C 团购项目**：结清记录现在有打折、减免、抹零三样让利；C 要加"团购差额"时给 `bar_order_settle` 加一栏、交班单加一格，照这一步的写法加。团购券"只能整张退"加在 `BarPayService.refund`；交班单按平台列，用 `BarShiftReportHook` 同样的口子，或者直接加进核心的交班单。
- **D 优惠、出品、业绩**：
  - 欢乐时光按下单时间：每一轮下单已经有营业日和下单时间，`BarPromoService.inTime` 已经改成收"营业日 + 钟点"，D 按每一轮传。
  - 每条优惠在交班单上用了几次：结清记录里有 `promo_id`，正负一加就是。
  - 退款勾退哪几杯、只扣点这几杯的人：退款已经挂到"哪一次结清"，结清的样子里有每一样酒和谁点的，D 加一张退款明细表就能按杯扣。
  - 出品能翻以前的日子、班次、月份：每一轮下单已经有营业日和班次，D 只做界面和接口参数。本班出品按下单班次这一步已经做了（3c-8 的数据部分）。
  - "出品后退单列"：D 给退单记录加"出品后"标记，交班单的退送明细里加一列就行。
  - 优惠记在每次改的人头上（1d-5）：这一步结清记录照旧只记最后改的人，D 改的时候结清记录要跟着拆。
- **E 存酒、记账、小结**：
  - "记一笔"勾"钱从钱箱拿的"：直接调这一步的现金支出（带类别）；记账里把现金支出按类别归，不再单列"现金支出"一类。
  - 第一个月从开始用那天摊：第一笔收款的营业日 = `bar_payment` 里最早的 `biz_date`。
  - 零散开销删掉留痕：照这一步现金支出的 `removed_by`、`removed_at` 写法。
  - 存酒的默认天数、过期要店主延期、报对手机号：建立在这一步改好的"今天的营业日"上。
  - 小结"比到同一钟点、按记账天数平均"：用这一步的营业日区间。
- **第 2 批（真收款、扫码点单）**：收款码的微信、支付宝由通道的到账通知说了算；"结清后清台"已经记在那一笔收款上，真到账通知照样能用；`request_id` 那一套可以直接拿来防通道重复通知；客人扫码下单要"按桌下单"时，复用这一步"已结清的桌接新单"的那段；码过期（1d-14）在那时做。
- **定稿门店设置里的"营业日 06:00"**：以后做门店设置的完整页面时，把 `BarBizDayService.CUT_HOUR` 换成读 `bar_shop_setting` 的一栏。
- **文档**：A 做完以后回写 05 的 A 完成记录、CLAUDE.md 里的"要记住的几件事"（营业日、结清记录、`hold(动作)`、清台）、02 第 2.1 节第 6 步（收齐后要清台）和第 2.4 节（营业日的定法）。13 处文档改正在"收尾"一步统一做。

## 9. 工作包划分

**动手前**：`bash 代码/scripts/backup-db.sh` 备份数据库；代码整份拷一份到项目外的备份文件夹（`rsync` 跳过 `node_modules`、`target`、`dist`）。按用户的规矩，不存版本（不 `git commit`），除非用户说。

**顺序**：WP0 先做完 → WP1、WP2、WP3、WP4-0、WP5 可以同时写 → WP4a、WP4b 在 WP4-0 之后同时写 → 联调 → 点一遍。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| WP0 地基 | 数据库脚本、数据对象、新的几个核心类、错误码、权限的两个新方法、测试帮手 | `backend/sql/bar/013_shop_setting.sql`、`014_biz_date.sql`、`015_order_settle.sql`、`016_shift_trace.sql`、`017_request_id.sql`；`dal/dataobject/` 下 `BarShiftDO`、`BarOrderDO`、`BarPaymentDO`、`BarRefundDO`、`BarOrderAdjustDO`、`BarOrderBatchDO`、`BarCashExpenseDO`、`BarWineLogDO`、`BarLedgerExpenseDO`，新的 `BarOrderSettleDO`、`BarShopSettingDO`、`BarShiftFloatLogDO`；`dal/mysql/` 下新的 `BarOrderSettleMapper`、`BarShopSettingMapper`、`BarShiftFloatLogMapper`；`enums/ErrorCodeConstants.java`；`service/` 下新的 `BarBizDayService`、`BarShopSettingService`、`BarSettleService`、`BarShiftReportHook`，改 `BarShiftLock`（新 `hold(动作)`，老的先留着转调）、`BarPermService`；`tests/lib.mjs` | 无。交付标准：能编译，5 个脚本在副本库和本机库都跑通，原来 123 条测试照样全过 |
| WP1 收银 | 清台、反结账、结清记录的写入、收款码选支付宝、结清后清台、防重复、模拟到账、今日订单接口 | `service/BarOrderService.java`、`service/BarPayService.java`、`service/BarAdjustService.java`；`controller/admin/order/BarOrderController.java`、`controller/admin/pay/BarPayController.java`；`backend/yudao-server/src/main/resources/application-local.yaml`；`scripts/start-backend.sh`、`scripts/seed-demo.mjs`；`代码/说明.md`；测试 `bar-clear`、`bar-reopen`、`bar-dedupe`、`config`（新），`bar-pay`、`bar-adjust`、`bar-order`、`bar-ordering`（改） | WP0 |
| WP2 交班 | 开班、备用金、现金支出、交班单、交班记录、门店设置接口、岗位只补一次、存取酒记班次和进交班单 | `service/BarShiftService.java`、`service/BarStaffService.java`、`service/BarWineService.java`，新的 `service/BarWineShiftPart.java`；`controller/admin/shift/BarShiftController.java`、`controller/admin/shop/BarShopController.java`（或新的 `BarShopSettingController.java`）、`controller/admin/wine/BarWineController.java`；测试 `bar-autoshift`、`bar-float-expense`、`bar-shift-report`（新），`bar-shift`、`bar-staff`、`bar-wine`、`isolation`（改） | WP0。交班单里的"每个人业绩"调 WP3 的 `performanceOfShift`（签名不变）；反结账记录、作废从 `BarSettleService`（WP0）读 |
| WP3 营业日和报表 | 工作台、员工页本月业绩、提成、记账、出品、小结、优惠改营业日和结清记录 | `service/BarStatsService.java`、`BarPerfService.java`、`BarLedgerService.java`、`BarOutputService.java`、`BarDigestService.java`、`BarPromoService.java`；`controller/admin/work/BarWorkController.java`、`staff/BarStaffController.java`、`perf/BarPerfController.java`、`ledger/BarLedgerController.java`、`output/BarOutputController.java`、`digest/BarDigestController.java`（看需要）、`promo/BarPromoController.java`；测试 `bar-bizday`（新），`bar-perf`、`bar-ledger`、`bar-output`、`bar-digest`、`bar-promo`（改） | WP0 |
| WP4-0 商家端共用 | 接口类型和函数、操作编号、营业日、共用样式 | `app/src/api/bar.ts`、`app/src/utils/session.ts`、`app/src/utils/format.ts`、新的 `app/src/utils/rid.ts`、`app/src/App.vue` | 第 4 节的接口约定（不用等后端写完） |
| WP4a 商家端收银页 | 桌台、桌台详情、选桌、点单、结账、今日订单 | `app/src/pages/home/index.vue`、`components/TableDetail.vue`、`components/TablePicker.vue`、`components/ItemAdjust.vue`（只在需要时小改）、`pages/order/index.vue`、`pages/pay/index.vue`、`pages/orders/index.vue` | WP4-0；真点要等 WP1 |
| WP4b 商家端交班和工作台 | 交班页、两版工作台 | `app/src/pages/shift/index.vue`、`components/WorkStaff.vue`、`components/WorkBoss.vue` | WP4-0；真点要等 WP2、WP3 |
| WP5 店铺后台 | 门店设置页、提成表多一列 | `admin-web/src/views/shop/settings/index.vue`（新）、`admin-web/src/router/modules/remaining.ts`、`admin-web/src/views/shop/ShopLayout.vue`、`admin-web/src/api/bar/index.ts`、`admin-web/src/views/shop/commission/index.vue` | 第 4 节的接口约定；真点要等 WP2、WP3 |

**联调**（WP1–3 都交了之后，一个人做）：删掉 `BarShiftLock` 里老的 `hold()` 和 `BarStatsService` 里还剩的时间方法，全量编译；`bash scripts/restart-backend.sh --build`；`node --test tests/` 连跑两遍；`node scripts/seed-demo.mjs`；再接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **"作废"是什么意思**：用户定的交班单要列"打折、抹零、赠送、退款、作废"，代码里已经有"退单"。这里把"作废"定成"点过酒又整单撤掉的单"（几单、原来点了多少），退单照旧单列。如果用户说的"作废"就是退单，改成只把"退单"改名叫"作废"就行，工作量很小。开工前最好问一句。
2. **"到第二天还没交班"从几点算**：定的是"过了第二天早上 6 点"（跟营业日的切法一致）。开到早上 7 点的店，6 点到 7 点会提前看到提醒；如果嫌早，可以改成第二天中午 12 点，只改 `BarBizDayService.overdue` 一处。
3. **点单、存取酒也会自动开班**：这是为了每一轮下单、每一次存取酒都落在某一班里（交班单要列、出品要按班数）。代价是交完班以后有人加一轮、或者白天来取一瓶存酒，都会开出新的一班（备用金是固定的，营业日照规则算），要有人交。比用户定的"开台、收款这些"多了两样，算不算扩大范围，可以跟用户提一句。
4. **反结账的冲红是这一步最复杂的地方**：业绩、提成、单数、优惠用量四处都要换成从结清记录算，`BarStatsService` 和 `BarPerfService` 两边要一模一样，测试里专门核对。老单补结清记录用 SQL 现取明细，如果哪张老单结清后明细被动过（照理不会），那张单以后的退款扣回会有几分钱的差。
5. **反结账期间的三个小规矩是 Claude 定的**：补单直接算已出品；退单赠送改到正好时不自动结清（收款收齐照样自动结清）；多收着可以先停着、要先退款。都是为了"改完再结"顺手，需要用户点的时候看一眼。
6. **"结清后清台"记在每台设备上**，不是店里的统一设置。一家店两种习惯都有时这样最灵活；要是用户想要"店里统一"，挪到门店设置是小改。
7. **交班后改实点现金没有做**：1f-44 的例子是"交班时把 3650 元误填成 365 元"，这一步按任务说的把"交班后店主能改并留痕"落在反结账上，管的是单子；交班单上填错的实点现金、记错的现金支出，交了班还是谁都改不了。要不要加"店主改实点现金，留痕"，要问用户（加的话改动很小）。
8. **岗位只补一次会改一个看得见的行为**：店主把岗位删光，不再自动补回三个，员工页是空的，要先建岗位才能加人。为的是删掉的"店长全开"不会自己复活。
9. **数据库脚本不能重跑**：MySQL 不支持"列不存在才加"，脚本中途出错要从备份恢复再跑。所以先在副本库试。
10. **老交班单**里没有这次新加的那几项，页面上就不显示，不补算（补算会让存下来的交班单变样，违背"交了班的数不再变"）。
11. **营业日相关的测试靠改数据库**：用 SQL 把测试店那一班的营业日改到前几天来模拟"过了半夜、过了一天"，不是真等时间过去；改的只是测试自己建的店。
12. **服务器时区**：营业日按服务器的时间算，上线时服务器要设北京时间（`说明.md` 上线清单里已经有这一条）。
13. **商家端改动面大**（10 个页面和组件），交班页几乎重写。每一屏都要照 06 的减法规矩查一遍：交班单的格子从 6 个变成 9 到 10 个，明细都收进"点开才展开"里，手机上还是要看实际效果再收。

**最没把握的三处**：第 1 条"作废"的意思是猜的；第 4 条冲红要四处报表同时改对，任何一处漏改都会让业绩、提成、交班单三边对不上，靠测试兜；第 3 条点单和存取酒也开班，是为了数据完整多加的，用户可能觉得超出了"开台、收款这些"。
