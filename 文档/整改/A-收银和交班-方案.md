# 整改 A：收银和交班 · 实现方案（定稿）

> 2026-11-30 Claude 起草，同一天按两路评审改成这一版定稿。草稿原样留在同一个文件夹的 `A-收银和交班-方案-草稿.md`；两路评审一共 33 条意见，逐条怎么处理的见第 12 节。
> 依据：`文档/05-开发文档.md` 第 5 节"过目规矩"那张表和"整改计划"A 那一行；`文档/规矩清单-2026-11-29.md` 第一部分第 2、3、4 题，第三、四、五、七部分里跟 A 有关的条目，第八部分的原话；`文档/03-决策记录.md` 第 31、117、118、119 行；`文档/02-系统设计.md` 第 2.1、2.4 节；`文档/06-设计规范.md`（界面文字照第 1.5、1.7 节）。
> 这份只写怎么做，不改代码。写的时候逐个对过现在的代码（2026-11-30 的样子，自动测试 123 条），评审说的几处也去代码和本机数据库里核过（数据库是 REPEATABLE-READ，查进行中的班走 `uk_tenant_open`）。
> 规矩清单的编号（比如 1f-38）指清单第八部分那一条。
> 标"Claude 定"的，是 Claude 自己定、用户还没看过的做法，A 做完后合在第 11 节那张表里请用户过目。标"待用户定"的两处，开工前先问（第 0.1 节）。

## 0. 先说结论

- 骨架是三样新东西：**营业日**（每一班开班时定下它算哪一天，之后这一班里发生的一切都算那天）、**结清记录**（每次结清、反结账各记一条，业绩、提成、单数、份数、优惠都从这里算，反结账靠"冲红"）、**门店设置**（核心里的一张表，放固定备用金）。
- 现在的"今天、本周、本月"全按时间段查（早 6 点切），这一步统一改成按营业日查。
- 自动开班只发生在"这件事做成了"的那个事务里，控制器里先开班的四处全删。按住班次的写法也重写：草稿那种"先加锁查、查不到再插"在没班时两个人同时开台会撞上数据库死锁（评审抓到的），改成不会互相卡死的写法（3.0.2）。
- 收齐后单子照旧结清，桌子要点"清台"才空。没清台时客人再点，从这张桌点"加单"，自动接一张新单；对已结清的桌直接点开台会被拦住："A3 已结清，先清台"。先喝后结的店收钱时可以一步"结清并清台"。
- 反结账：结清那一刻的样子存一份；反结账记一条负的，改完再结清记一条正的。原来那天那班一分不动，差额落在改的那天那班。业绩、提成、每人单数、指定酒款份数一起冲。结清后退过款的单不能反结账（Claude 定，理由见 3.0.4）。
- 交班后店主能改这一班的实点现金、备用金、现金支出，每次留痕，交班单上写明谁几点从多少改成多少（1f-44，照用户定的"交班后只有老板能改，改了留痕"补上）。
- 正式环境：打包的总配置不再默认用本机那套；"模拟顾客已付"的开关挪到只在本机的 `代码/.env.local`；不是本机配置时开着就拒绝启动。顺带把底座的"模拟登录"一起挡在正式环境外面（同一个根子，见 3.0.9）。
- 工作量：数据库 6 个脚本（013 到 018）；后端改 40 来个文件（含 9 个数据对象、12 个控制器）、新加 11 个；商家端 15 个页面和组件；店铺后台 1 页新的、改 4 个文件；测试新加约 70 条。比草稿多了交班后改账、按住班次的新写法、提成表各列一起冲三块，量大概多两成。按第 9 节拆成 8 个工作包，地基包先做完，其余可以几个人同时写。

### 0.1 开工前先问用户的两件事（待用户定，一次问一个）

这两件都是草稿里 Claude 猜的或者自己加的，评审要求开工前问。方案按推荐写；用户答得不一样，改哪几处写在每一问后面。

**第 1 问：没班时，哪些操作会自动开一班？**

你定的是"开台、收款这些真做成了才开班"。草稿里 Claude 又加了五样，请你定这五样：

| 操作 | 推荐 | 为什么 |
| --- | --- | --- |
| 点单（含已结清的桌再点接的新单） | 开 | 交了班还有一桌在喝、又加一轮，这一轮要落在某一班里，"本班出品"才数得到（3c-8） |
| 反结账 | 开 | 你定的"差额记在改的那一天、那一班"，没有班就没处记 |
| 现金支出 | 不开，没班时提示"先开班" | 现在就是这样；开班现在人人能点，多点一下；凌晨交完班有人记一笔，不会开出一个记在昨天的空班 |
| 撤台 | 不开 | 不动钱；有班就记在这一班（交班单"整单作废"用），没班不记 |
| 存酒、取酒、延期、作废 | 不开 | 不动钱；有班就记在这一班、交班单上列出来（你定的"营业中存取酒记在这一班"）；白天没开门取一瓶不开班 |

其余照你定的：开台、收款（现金、团购券、扫码到账）、退款、退单、赠送、结清，没班时自动开；出码、取消收款码、出品、清台、换桌、并台、改优惠，不开班。

问完怎么改：答案不一样的那几样，只换 3.0.2 表里那一行用的按法（`hold` / `holdIfOpen` / `requireOpen`）和 `bar-autoshift` ③ 的期望。要在 WP1、WP2 写到这几处调用之前问完；WP0 不受影响。

**第 2 问：交班单上的"作废"指的是什么？**

你定的交班单要列"打折、抹零、赠送、退款、作废"，系统里另外还有"退单"（退掉一样酒）。推荐：**"作废"就是退单**。交班单照界面上的叫法写"退单"（几份、多少钱、谁退的）；整张单的酒全退光、又撤了台的，在退单下面多一行小字"其中整单作废 2 单"，只写单数，不再另算一份钱（钱已经在退单里了，另算会重复）。

问完怎么改：按推荐做的话，两种意思都照顾到了，这一问不挡开工。你要是说"作废另有所指"，只改交班单上那一行和 `bar-shift-report` ②。

## 1. 总览：这一步要做的 16 条落到哪

| # | 要做的 | 规矩编号 | 主要在 |
| --- | --- | --- | --- |
| 1 | 自动开班：保留；用固定备用金；做成了才开；"开班"人人能点 | 第 2 题（1f-33、1f-34、1f-35、1f-补3、3c-补4）、1f-31 | 3.0.2、3.0.6、3.2（BarShiftLock、BarShiftService、各控制器）、5.6、5.7、6 |
| 2 | 点清台才空；没清台再点接新单；结清并清台；业绩提成交班照旧按结清那一刻 | 第 3 题（1d-12、1e-11） | 3.0.3、3.2（BarOrderService、BarPayService）、5.2、5.4 |
| 3 | 反结账：没交班的店主和有退款权限的能做，交了班的只有店主；留痕；差额记在改的那天那班 | 第 4 题（1d-20、1e-1） | 3.0.4、3.0.5、3.2、5.4、5.5、5.6 |
| 4 | 营业日跟着班走；工作台、提成表、记账、出品、小结、优惠星期几、存酒到期都跟着走；本周从周一、本月从 1 号；店员工作台看本班；第二天还没交班提醒店主 | 第三部分第 1 条（1e-30、1e-31、1e-32、1f-48、3b-18、3b-29、3c-4、3c-5、4a-22、4c-4、3a-7、1f-47）；顺带 3c-8 的数据部分 | 3.0.1、3.2（BarBizDayService 和各报表类）、5.7 |
| 5 | 交班单分开列打折、减免、抹零、作废；交班前逐张列没结的桌；存取酒记在这一班、交班单列出来；今日订单和交班单列出每条退单赠送明细和退款原因，今日订单能往前翻 7 天 | 1f-38、1f-43、1f-39、3a-21、1e-8、1e-18、1e-24 | 3.2（BarShiftService、BarWineShiftPart）、4、5.5、5.6 |
| 6 | 交班记录营业中也能翻、不止最近 20 班 | 1f-46、第七部分第 3 条 | 3.2（BarShiftService）、4、5.6 |
| 7 | 备用金开班时填；开班后只有店主能改；改了在交班单上写谁几点从多少改成多少 | 1f-41、第七部分最后一条 | 2（016）、3.0.2、3.2、5.6 |
| 8 | 现金支出人人能记、只能删自己记的、选类别；不依赖记账模块 | 1f-42、4a-17、4a-补1；顺带 4a-13、4a-16 在现金支出这一侧 | 2（016）、3.2、5.6 |
| 9 | 收款码能选微信或支付宝 | 1d-7 | 3.2（BarPayService）、5.4 |
| 10 | 点现金、团购券先确认金额再记 | 1d-11 | 5.4 |
| 11 | 正式环境强制关掉"模拟顾客已付" | 1d-23 | 3.0.9 |
| 12 | 桌台详情的"未结"改成还差多少 | 1d-24、1e-补4 | 5.2 |
| 13 | 今日订单只减结清后的退款 | 1e-补3 | 3.0.5、3.2（BarOrderController）、5.5 |
| 14 | 按编号取正在进行的班也要交班权限 | 1f-45 | 3.2（BarShiftController） |
| 15 | 技术细节：防重复（1e-25）、岗位只补一次（1f-10）、该记班次的都按住这一班（1f-36）；码过期（1d-14）照 05 放第 2 批 | 第四部分第 1 条里编号是 1d、1e、1f 的几条 | 3.0.8、3.2（BarStaffService、BarShiftService）、2（017） |
| 16 | 交班后店主能改并留痕：交了班的单只有店主能反结账；交了班的实点现金、备用金、现金支出店主能改 | 1f-44、4a-18（第三部分"照你定的补上"） | 3.0.4、3.0.7、5.6 |

第四部分第 1 条里别的编号（3b-12、3b-22、3b-23、3b-24、3c-24、4a-1、4a-27、4a-28、4a-29、4b-21、4b-22、3a-补6、4c-补4）不是 1d 到 1f 的，归 D、E 或第 2、5 批，A 不碰。

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，`bash 代码/scripts/migrate-db.sh` 按文件名顺序执行（执行过的记在 `bar_schema_migration`，不会重复）。MySQL 的 `ADD COLUMN` 不支持"不存在才加"，脚本中途出错不能简单重跑，**执行前一定先 `bash 代码/scripts/backup-db.sh`，先在恢复出来的副本库上试跑一遍**（`restore-check.sh` 那套）。

| 文件 | 管什么 | 什么时候放进 `sql/bar/` |
| --- | --- | --- |
| `013_shop_setting.sql` | 门店设置（固定备用金、岗位补过没有） | WP0 |
| `014_biz_date.sql` | 营业日：班上加营业日；收款、退款、退单赠送、每一轮下单、现金支出、存酒记录、零散开销加营业日；每一轮下单、存酒记录加班次 | WP0 |
| `015_order_settle.sql` | 结清记录表；订单加清台、反结账几栏；每一轮下单加"补单"；退款挂到哪一次结清；收款加"结清并清台" | WP0 |
| `016_shift_trace.sql` | 备用金和实点现金的改动记录；现金支出加类别、删掉留痕 | WP0 |
| `017_request_id.sql` | 防重复：几张表加"操作编号"和唯一索引 | WP0 |
| `018_backfill_a.sql` | 补老数据（只补空的，跑几遍结果都一样） | WP0 写好放在 `backend/sql/bar-later/`，在副本库上试过；**联调时才挪进 `sql/bar/`**（见 2.3） |

013 到 017 只改结构、不动数据。所有新表都带 `tenant_id`、`creator`、`create_time`、`updater`、`update_time`、`deleted` 这几栏（照现有表的写法），`tests/schema.test.mjs` 会查。

### 2.2 每个脚本的内容

**013_shop_setting.sql**

新表 `bar_shop_setting`（每家店一行，核心，不属于任何增值模块）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `float_amount` | int NOT NULL DEFAULT 0 | 固定备用金，单位：分。自动开班直接用它；手动开班时先填好它 |
| `positions_seeded` | bit(1) NOT NULL DEFAULT b'0' | 新店自带的三个岗位补过没有。只补一次 |

索引：`UNIQUE KEY uk_tenant (tenant_id)`。这一行平时不存在也没关系：读的时候没有就当默认值（备用金 0、没补过），只有店主保存设置、第一次补岗位时才插（3.0.6）。

**014_biz_date.sql**

| 表 | 加的栏 | 索引 |
| --- | --- | --- |
| `bar_shift` | `biz_date date NULL`（营业日：开班那一刻往前推 6 小时的日期，之后不变）；`auto_action varchar(10) NULL`（自动开班时在做什么：开台、点单、收款、到账、退款、退单、赠送、结清、反结账） | `idx_tenant_biz (tenant_id, biz_date)` |
| `bar_payment` | `biz_date date NULL`（到账时属于哪个营业日；等待支付、已取消的是空） | `idx_tenant_biz` |
| `bar_refund` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_order_adjust` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_order_batch` | `shift_id bigint NULL`（下单时属于哪一班）、`biz_date date NULL` | `idx_tenant_shift`、`idx_tenant_biz` |
| `bar_cash_expense` | `biz_date date NULL` | `idx_tenant_biz` |
| `bar_wine_log` | `shift_id bigint NULL`、`biz_date date NULL` | `idx_tenant_shift`、`idx_tenant_biz` |
| `bar_ledger_expense` | `biz_date date NULL`（记在哪个营业日：今天的就是今天的营业日，补记的就是那一天） | `idx_tenant_biz` |

**015_order_settle.sql**

`bar_order` 加几栏、改一个说明：

| 栏 | 说明 |
| --- | --- |
| `cleared_at datetime NULL`、`cleared_by bigint NULL` | 清台的时间和人 |
| `reopen_count int NOT NULL DEFAULT 0` | 反结账过几次。状态是进行中、这里大于 0，就是"反结账中" |
| `reopened_at datetime NULL`、`reopened_by bigint NULL` | 最近一次反结账的时间和人 |
| `open_key`（`MODIFY COLUMN open_key bigint NULL COMMENT ...`，只改说明） | 从"进行中时等于桌号"改成"占着这张桌时等于桌号：进行中，或者结清了还没清台"。唯一索引 `uk_one_open_order_per_table` 不动 |

`bar_order_batch` 加 `backfill bit(1) NOT NULL DEFAULT b'0'`：这一轮是反结账时的"补单"（补记账，酒早就上过了），下单时直接记成已出品。

新表 `bar_order_settle`（结清和反结账的记录，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `order_id` | bigint NOT NULL | 哪张单 |
| `type` | tinyint NOT NULL | 1 结清；2 反结账（冲掉 `ref_id` 那一次结清） |
| `ref_id` | bigint NULL | 反结账冲掉的是哪一条结清记录 |
| `table_no`、`guests`、`opened_by` | varchar(16)、int、bigint | 当时的桌号、人数、谁开的台（今日订单要显示） |
| `total_amount`、`discount_rate`、`reduce_amount`、`wipe_zero` | int、int、int、bit(1) | 当时的合计和整单优惠 |
| `rate_off`、`reduce_off`、`wipe_off` | int NOT NULL DEFAULT 0 | 打折、减免、抹零各让掉多少（交班单分开列靠这三个） |
| `pay_amount` | int NOT NULL | 应收 |
| `discount_by`、`promo_id`、`promo_name` | bigint、bigint、varchar(12) | 谁给的优惠、用的哪条预设优惠 |
| `items` | json NOT NULL | 当时每样酒的样子：`[{itemId, productId, productName, orderedBy, chargeQty, amount}]`，`chargeQty` = 点的 − 退的 − 送的，`amount` = 单价 × `chargeQty` |
| `rule_at` | datetime NULL | 提成按哪个时刻生效的规则算：这张单第一次结清的时刻 |
| `shift_id` | bigint NULL | 发生时属于哪一班（老数据、没班时是空） |
| `biz_date` | date NOT NULL | 发生时属于哪个营业日 |
| `operated_by` | bigint NULL | 谁结清的、谁反结账的（老数据是空） |
| `operated_at` | datetime NOT NULL | 什么时候 |

索引：`idx_tenant_order (tenant_id, order_id)`、`idx_tenant_shift (tenant_id, shift_id)`、`idx_tenant_biz (tenant_id, biz_date)`、`UNIQUE KEY uk_tenant_ref (tenant_id, ref_id)`（一次结清只能被冲一次，`NULL` 不受限）。

草稿里的 `refund_before`（反结账时已经退掉多少）删了：结清后退过款的单不能反结账（3.0.4），这一栏永远是 0。

`bar_refund` 加 `settle_id bigint NULL`（结清之后才退的：从哪一次结清里扣），索引 `idx_tenant_settle`。
`bar_payment` 加 `clear_table bit(1) NOT NULL DEFAULT b'0'`（扫码的：这一笔到账、正好收齐时顺手清台）。

**016_shift_trace.sql**

新表 `bar_shift_change_log`（备用金、实点现金的改动记录，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `shift_id` | bigint NOT NULL | 哪一班 |
| `field` | tinyint NOT NULL | 1 备用金 2 实点现金 |
| `stage` | tinyint NOT NULL | 1 开班时（填的跟固定备用金不一样）2 营业中店主改 3 交班后店主改 |
| `from_amount`、`to_amount` | int NOT NULL | 从多少改成多少，单位：分。开班那一行的"从"是固定备用金 |
| `changed_by`、`changed_at` | bigint NOT NULL、datetime NOT NULL | 谁、几点 |

索引 `idx_tenant_shift`。

`bar_cash_expense`：

| 栏 | 说明 |
| --- | --- |
| `category tinyint NOT NULL DEFAULT 4` | 类别：1 进货 2 冰块水果 3 维修 4 其他（跟记账的零散开销同一套）。老数据都是 4 |
| `note`（`MODIFY COLUMN note varchar(50) NULL`） | 补一句说明，可以不填 |
| `removed_by bigint NULL`、`removed_at datetime NULL` | 删掉的人和时间。删了不真删，划掉留痕；不用底座的 `deleted`（那个一删就查不到了） |

**017_request_id.sql**

`bar_payment`、`bar_refund`、`bar_order_adjust`、`bar_order_batch`、`bar_cash_expense` 各加 `request_id varchar(36) NULL`（前端每次操作带的编号），加 `UNIQUE KEY uk_tenant_request (tenant_id, request_id)`。老数据是空，唯一索引不管空值；两家店用同一个编号互不影响。

### 2.3 补老数据（018_backfill_a.sql）

**为什么单独放、联调时才放进去**：WP0 跑完 013–017 以后，到 WP1–3 写完之前，老代码要是还在本机库里收款、结清（比如手点演示店），写下的行没有营业日、没有结清记录。所以补老数据的语句全写成"只补空的"，单独放一个文件：WP0 写好放 `backend/sql/bar-later/018_backfill_a.sql`（`migrate-db.sh` 只认 `sql/bar/*.sql`，放在这里不会被执行），在副本库上手动跑一遍核对；联调时挪进 `sql/bar/`，`restart-backend.sh` 会在新代码起来之前跑它一次。正式上线时它跟着 013–017 跑一次。

顺序和内容：

1. 门店设置：凡是 `bar_position` 里出现过的店（含已删的岗位），没有设置行的插一行 `positions_seeded = 1`：`INSERT INTO bar_shop_setting (float_amount, positions_seeded, tenant_id) SELECT 0, b'1', p.tenant_id FROM bar_position p WHERE NOT EXISTS (SELECT 1 FROM bar_shop_setting s WHERE s.tenant_id = p.tenant_id) GROUP BY p.tenant_id;`（直接写 SQL，不经过底座的"已删除"过滤）。
2. 班：`UPDATE bar_shift SET biz_date = DATE(opened_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;`
3. 有班次的跟着班：收款（只补 `status = 1`）、退款、退单赠送、现金支出，`biz_date IS NULL` 的用 `JOIN bar_shift` 取 `s.biz_date`；没班次的（1f 之前的老数据）按老规矩 `DATE(时间 - INTERVAL 6 HOUR)`：收款用 `paid_at`、退款用 `refunded_at`、退单赠送用 `operated_at`。
4. 每一轮下单、存酒记录原来没班次：`biz_date IS NULL` 的，按"落在哪一班的开班到交班之间"补班次和营业日（`JOIN bar_shift s ON s.tenant_id = x.tenant_id AND x.时间 >= s.opened_at AND (s.closed_at IS NULL OR x.时间 < s.closed_at) AND s.deleted = 0`），对不上的按老规矩补营业日、班次留空。这是老数据的近似，不影响以后。
5. 零散开销：`biz_date IS NULL` 的补 `DATE(spent_at - INTERVAL 6 HOUR)`（补记的是那天中午，减 6 小时还是那一天）。
6. 老的已结清单都算已清台（以前收齐就空桌）：`UPDATE bar_order SET cleared_at = closed_at WHERE status = 1 AND open_key IS NULL AND cleared_at IS NULL;`（新代码结清了还占着桌的单 `open_key` 不是空，不会被误标）。
7. 结清记录：每张已结账（`status = 1`）、还没有 `type = 1` 记录的单，插一条：合计、优惠照单上的；`rate_off = total - FLOOR((total * rate + 50) / 100)`，`reduce_off = 打折后 - GREATEST(0, 打折后 - reduce)`，`wipe_off = 减免后 - pay_amount`；`items` 用 `JSON_ARRAYAGG(JSON_OBJECT(...))` 从 `bar_order_item` 现取（老单结清后改不了，现在的就是当时的；没有明细的用 `JSON_ARRAY()`）；`shift_id = closed_shift_id`；`biz_date = COALESCE(那一班的营业日, DATE(closed_at - INTERVAL 6 HOUR))`；`rule_at = operated_at = closed_at`；`operated_by` 留空。
8. 结清之后才退的老退款（`after_settle = 1 AND settle_id IS NULL`）补 `settle_id` = 那张单最后一条 `type = 1` 的记录。

WP0 的核对：在副本库上跑完以后，查"`biz_date` 还是空的行数"（收款只看已到账的）应该是 0；已结账的单和 `type = 1` 记录一一对上；再跑一遍，所有行数不变。

### 2.4 老数据补完以后的样子

- 以前的班都有营业日。演示店二楼酒馆现在开着的那一班（11-29 15:42 开的）补完是 11-29，今天 11-30 打开会提示"11月29日 未交班"，这是对的，交掉就好。
- 以前的单都有一条结清记录；以前的已结清单都是"已清台"。
- 以前交了的班，存下来的交班单里没有这次新加的几项（打折减免抹零分开、明细……），页面上没有就不显示，不重算。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 营业日怎么定

- **一班的营业日**：开班那一刻往前推 6 小时的日期（凌晨 0 点到 5:59 开的班算前一天），开班时写进 `bar_shift.biz_date`，之后不变。手动开班、自动开班一样。（推 6 小时、6 点切，是照现在的 6 点和定稿门店设置里"06:00 前计入前一日"定的，Claude 定。）
- **每一样东西算哪天**：发生的那一刻跟着当时那一班，记下 `shift_id` 和 `biz_date`（都从 3.0.2 的"按住"拿）：收款到账、退款、退单赠送、结清和反结账、每一轮下单、现金支出、存取酒。所以过了半夜 12 点、甚至过了早上 6 点，只要这一班没交，都算开班那天。没有班时发生的（撤台、存取酒，看第 1 问的答案）：`shift_id` 空，`biz_date` = 现在往前推 6 小时的日期。
- **"今天"算哪天**：有进行中的班，就是这一班的营业日；没有，就是现在往前推 6 小时的日期。例：周六凌晨 2 点刚交完周五的班，"今天"还是周五（老板这时看到的是今晚的数）；周六下午 3 点还没开班，"今天"是周六，数都是 0。
- **本周、本月**：本周 = 今天所在那周的周一到今天；本月 = 今天所在那个月的 1 号到今天。都按营业日。
- **查数一律按营业日的区间查**（两头都含），不再按时间段。顺带根治"数据库时间四舍五入，刚收的一笔比此刻晚半秒"那个老问题。
- **忘了交班的提醒**：进行中那一班的营业日，早于"现在往前推 6 小时的日期"（也就是过了第二天早上 6 点还没交），就算"未交班"（Claude 定）。老板工作台待办最上面一条"11月29日 未交班"；店员工作台的本班、交班页上也标红。系统不自动交班（用户定的是只提醒）。
- **6 点这个数**只写在 `BarBizDayService.CUT_HOUR` 一处。定稿门店设置里"营业日 06:00"那一项以后做的时候，只改这一处去读门店设置。

各处怎么跟着改：

| 哪里 | 现在 | 改成 |
| --- | --- | --- |
| 老板工作台（今天、本周、本月、单数、店员业绩、送退款那一行、收款方式） | 早 6 点切的时间段 | 营业日区间。"较上周X"比上周同一营业日、到同一钟点（营业日 = 今天 − 7，并且到账时间早于"现在 − 7 天"）。走势从今天最早那一班的开班钟头画起 |
| 店员工作台"我的业绩" | 今天 | 本班（进行中这一班里我的业绩）；没有进行中的班就是 0，写"未开班" |
| 今日订单 | 早 6 点以后结清的单 | 营业日 = 那一天的结清记录；能翻到 7 天前 |
| 员工页（后台）本月业绩 | 按时间算的本月 | 营业日的本月 |
| 业绩排行、提成表、我的提成 | 1 号早 6 点到下月 1 号早 6 点 | 营业日的月份；"我的"多一项本班 |
| 记账（今天、本月、补记昨天、"今天记的"、店员能删今天的） | 时间段 | `biz_date`。今天 = 今天的营业日，昨天 = 今天的营业日 − 1 |
| 出品（今天、本周、本月） | 按下单时间的时间段 | 每一轮下单的 `biz_date`；"本班"按每一轮下单记下的班次数（3c-8 的数据部分） |
| 每日小结（看哪一天、那一天的每个数） | 时间段 | 营业日。"关店了给今天的"：今天的营业日里有交过的班、而且现在没有进行中的班 |
| 预设优惠的星期几 | `dayStart(now)` 的星期 | 今天的营业日是星期几（第 8 题按下单时间算是 D 的事，这一步把方法签名改成收"营业日 + 钟点"，D 直接按每一轮传） |
| 存酒到期 | 日历日期，半夜 12 点换天 | 存的时候：到期日 = 这一次存酒的营业日 + 天数；看的时候：还剩几天 = 到期日 − 今天的营业日；延期从"到期日和今天的营业日里晚的那个"往后加 |
| 商家端顶上的日期 | 手机的日历日期 | 今天的营业日（`/bar/shop/me`、`/bar/work/boss`、`/bar/shift/current` 都回 `bizDate`，用最近取到的那个） |

#### 3.0.2 按住班次、自动开班

**现在的两个毛病**：

1. 开台、收款、模拟到账、退款四个接口在控制器里先调 `shiftService.ensureOpen()`，单独存下一个班再去做事；事情没做成，班已经开了（1f-补3）。出码也会开班（3c-补4）。
2. `BarShiftLock.hold()` 的写法是"先按状态 `FOR SHARE` 查进行中的班，查不到再插"。本机库是 REPEATABLE-READ，这个查询走 `uk_tenant_open` 按店铺扫（已 EXPLAIN 核过）：查不到时两个事务都给这家店的班次索引加上间隙锁，然后各自插班都要等对方，数据库判死锁、把其中一个整个回滚，前端看到"系统异常"。现在靠控制器里先单独 `ensureOpen()` 躲开了；把 `ensureOpen()` 删掉以后就会暴露（没班时两个店员同时开两张桌）。现有的并发测试都锁在同一张单上，碰不到。

**改法**：删掉四处 `ensureOpen()`，也删掉 `BarShiftService.ensureOpen()` 本身。开班只发生在 `BarShiftLock` 里，在这次操作自己的事务里、锁单之后调用（顺序还是"先订单、后班次"）；后面哪一步出错，整个事务回滚，刚插进去的那一班也一起没了。`BarShiftLock` 有三种按法：

| 方法 | 有进行中的班 | 没有进行中的班 |
| --- | --- | --- |
| `Held hold(String action)`、`Held hold(String action, Long openerId)` | 按住它，返回 | 自动开一班，按住，返回 |
| `Held holdIfOpen()` | 按住它，返回 | 返回 `null`，不开班 |
| `Held requireOpen()` | 按住它，返回 | 报 `SHIFT_NOT_OPEN` |

`record Held(Long id, LocalDate bizDate)`。按住的意思跟现在一样：对这一班那一行加共享锁，直到事务结束；交班要先拿这一行的独占锁，所以会等所有按住它的操作做完才算账（1f-36）。

**写法（不能再用"先加锁查、查不到再插"）**：

```
按住(要不要开班, 动作, 开班人):
  最多试 3 次：
    ① 普通读（不加锁）：这家店状态是进行中的班
       有 → 按编号加锁读：SELECT … WHERE id = ? FOR SHARE（只锁这一行，没有间隙锁）
            还是进行中 → 返回它
            已经被交掉了 → 往下走
    ② 不开班的两种按法：holdIfOpen 返回 null；requireOpen 报 SHIFT_NOT_OPEN
    ③ 直接插一班（不先查）：备用金 = 固定备用金（只读，3.0.6）、auto_opened = 1、auto_action = 动作、
       opened_by = 开班人（没给就是登录的人）、biz_date = 现在往前推 6 小时的日期
       插进去了 → 返回它
       撞唯一键（别人刚开）→ 加锁读：SELECT … WHERE open_key = 1 FOR SHARE（唯一索引等值，锁那一行）
            读到 → 返回它；读不到（刚好又被交掉）→ 再试一次
  3 次都没成 → 报 SHIFT_BUSY"正在交班，再点一次"
```

要点：凡是"插不进就重查"，一律用加锁读。同一个事务里先做过普通读的话，REPEATABLE-READ 下再用普通读看不到别人刚提交的那一行。

**哪些操作用哪种按法**（待用户定，第 1 问；下表是推荐）：

| 按法 | 操作 | 动作两三个字（写进 `auto_action`） |
| --- | --- | --- |
| `hold`（没班自动开） | 开台、点单（含接新单）、现金和团购券收款、扫码到账、退款、退单、赠送、结清（含 0 元单）、反结账 | 开台、点单、收款、到账、退款、退单、赠送、结清、反结账 |
| `holdIfOpen`（有班记班，没班不开） | 撤台（只为记 `closed_shift_id`，交班单"整单作废"用）；存酒、取酒、延期、作废 | — |
| `requireOpen`（没班就报错） | 记现金支出、删进行中这一班的现金支出 | — |
| 不碰班次 | 出码（等客人付）、取消收款码、出品、清台、换桌、并台、改优惠 | — |

- 扫码到账用 `hold("到账", 这一笔的 received_by)`：开班人记出码的人。接上真支付以后到账通知没有登录的人，`getLoginUserId()` 是空，而 `opened_by` 不许空，所以签名这一步就定好（评审提的）。
- 自动开的班：备用金 = 门店设置里的固定备用金（没设是 0）；界面上写"20:03 自动开班 · 阿杰开台"。
- **手动开班**：人人能点（1f-31）；备用金框先填好固定备用金，可以改；不填就用固定的。填的跟固定的不一样时，在改动记录里记一行"开班 · 阿杰 · ¥500 → ¥0"（`stage = 1`），交班单上照样显示（Claude 定，堵"开班时把备用金填成 0、交班时把多出来的拿走"这个口子）。已经有班了报"已经开班了"；先普通读查有没有，再直接插，撞唯一键也报"已经开班了"（不加锁读，不会有间隙锁）。开班和那一行记录在同一个事务里。
- **交班、改备用金都带班次编号**：`close(shiftId, cashCounted)`、`setFloat(shiftId, amount)`。按编号锁住那一班（`FOR UPDATE`，只锁这一行），不是进行中的报 `SHIFT_CHANGED`"这一班已经交了，刷新后再看"。防的是：手机停在旧页面上，旧班其实已经在平板上交了、又自动开了新班，一点"交班"交掉的是新班。

#### 3.0.3 清台

- **怎么表示"结清了没清台"**：订单 `status = 1`（已结账），`open_key` 仍等于桌号。清台就是把 `open_key` 清空，记下 `cleared_at`、`cleared_by`。`open_key` 的意思从"进行中"变成"占着这张桌"，唯一索引不变，所以一张桌同时还是只挂一张单（进行中的，或者已结清没清台的）。
- **收齐、结清**：`BarPayService.close()` 不再清 `open_key`（除非这次带了"结清并清台"）。业绩、提成、交班照旧按结清那一刻算（写结清记录，3.0.5），跟清不清台无关。
- **清台**：新接口 `/bar/order/clear`，人人能点；锁单；必须是已结账；已经清过的直接返回成功（两台手机同时点不冒红字）；没结清的报 `ORDER_NOT_SETTLED`。
- **没清台前客人再点**：店员在这张已结清的桌上点"加单"，进点单页，下单时 `placeOrder` 收到的单是"已结清、还占着这张桌"的，在同一个事务里：锁住这张旧单（第一件事，不限状态的锁法，锁完再判断）→ 还占着桌：清台（`cleared_by` = 我）→ 在这张桌插一张新单（人数照旧单，开台人是我，`open_key` = 桌号；旧单那一项是本事务刚清掉的，插得进）→ 这一轮落在新单上 → `hold("点单")`。旧单已经不占桌了（刚被别人清台或接了新单）：报 `ORDER_TABLE_CHANGED`"A3 刚有变动，刷新后再点"。两个人同时在同一张已结清的桌上再点：第二个人锁到旧单时它已经清台了，收到这句话，只多出一张新单。
- **开台碰上已结清的桌：拦住**。报 `ORDER_TABLE_SETTLED`"A3 已结清，先清台"，跟换桌一样（评审改的；草稿是"顺手清台再开"，那等于绕过了用户定的"点清台才空"：桌台图没刷新的手机会把还坐着客人的桌开给新客人）。写法：先普通读这张桌挂着谁（`open_key` = 桌号）；挂着进行中的报"已经开台了"，挂着已结清的报"A3 已结清，先清台"；没挂就直接插新单，撞唯一键时用加锁读（`FOR SHARE`）再看一次挂着谁、报对应那句。插进去之后 `hold("开台")`。
- **结清并清台**（用户定的"先喝后结的店结账时可以一步结清并清台"）：收款接口和结清接口多一个 `clearTable`。做成一步到位的按钮，不是记在设备上的开关（评审改的）：
  - 现金、团购券：确认面板里，这一笔正好收齐时多一个"结清并清台"按钮（5.4）。
  - 0 元单：结账页"结清"旁边多一个"结清并清台"。
  - 扫码：出码那一屏有一个"结清并清台"的小开关，只管这一笔，不带到下一单；记在这一笔等待支付的收款上（`bar_payment.clear_table`），到账、正好收齐时照它清台；没收齐的不清。
  - 这张单已经不占桌（反结账、桌上换了新单）的，不显示这个按钮，后端也只在"还占着桌"时清。
- **跟撤台的关系**：撤台只对进行中、没酒没钱的单（不变），单子作废；清台只对已结清的单，单子不动，只把桌腾出来。
- **其他几处**：换桌的目标桌挂着已结清的单 → 报 `ORDER_TABLE_SETTLED`；并台两头都要是进行中的单（现在就是）；已结清没清台的桌照样能出品（先付后喝的店常见）；清台不拦待出品，界面上第一下点清台时如果还有待出品，按钮变成"1 轮待出品 · 确认清台"。
- **打烊后没清的桌**：已结清没清台的桌会留到第二天，桌台图上显示"已结清"，点进去"清台"再开。这一步不加"交班页一键清台"，也不做"交班时顺手清台"（一天多班的店交班时客人可能还坐着）。要不要加一键清台列进第 11 节请用户定。

#### 3.0.4 反结账

**谁能做**：单子是已结账；看这张单最近一次结清（S）是在哪一班：那一班还开着 → 店主或者岗位开了退款的人；已经交了（老数据没班次的也按交了算）→ 只有店主。

**判断要在按住班次之后做**（评审改的；草稿先查权限再按住，查完到按住之间那一班可能被交掉，有退款权限的店员就反结账了已交班的单）。写在 `BarPermService.requireReopen(boolean shiftStillOpen)` 一处，以后要单独加"反结账"开关只改这里。

**不能反结账的**：

- 没结清的：报 `ORDER_NOT_SETTLED`。
- **结清后退过款的：报 `REOPEN_HAS_REFUND`"结清后退过款的单不能反结账"**（Claude 定）。为什么：这种单一反结账，结清后退给客人的钱会被当成"还差"，屏幕上写"还差 ¥20"，店员会找客人再收一次（评审抓到的）。要么另设一套"带过去的退款"算法（还差、业绩、提成、冲红四处都要跟着改），要么拦住。拦住最省事，钱照样能再退款改对；代价是这种单上的折扣、酒改不了。列进第 11 节请用户看。

**做了什么**（一个事务）：

1. 锁单（第一件事）。
2. 核对：已结账；没有结清后的退款（`bar_refund` 里这张单 `after_settle = 1` 的条数是 0）。
3. 找 S：这张单最后一条 `type = 1`、还没被冲掉的结清记录。
4. `held = hold("反结账")`（按第 1 问的答案）。
5. 查权限：`requireReopen(held != null && S.shift_id != null && S.shift_id 等于 held.id)`。相等说明 S 那一班还开着、而且被这次操作按住了（交班要等它做完）；不相等或者 S 没有班次，只放行店主。权限不够就报错，整个事务回滚，第 4 步顺手开的班也一起撤掉。
6. 写一条反结账记录 V：把 S 原样抄一份，`type = 2`，`ref_id = S.id`，`shift_id`、`biz_date` 用这次的（没班时班次空、营业日照 3.0.1），`operated_by`、`operated_at` 是这次的。
7. 单子改回进行中：`status = 0`，`pay_amount`、`closed_at`、`closed_shift_id` 清空（要用 `LambdaUpdateWrapper.set(..., null)`，`updateById` 不写空值），`reopen_count + 1`，记 `reopened_at`、`reopened_by`。`open_key` 不动。

**跟"一张桌同时只开一张单"不打架**：反结账不去抢桌子。

- 这张单还占着桌（结清了没清台）：它就留在这张桌上，变回进行中，桌台图上标"反结账"。
- 已经清了台（桌上可能已经有新客人的单）：它不占桌（`open_key` 是空），只在今日订单、交班页的未结名单、老板待办里出现，标"反结账"。改完重新结清也不回桌。

**反结账期间能做什么**（下表里"例外"的几条是 Claude 定的，合进第 11 节请用户过目）：

| # | 做法 | 平时的规矩 | 为什么 |
| --- | --- | --- | --- |
| ① | 收过钱也能改优惠：打折、减免、抹零、预设优惠都能改、换、取消；岗位的"最多优惠到几折"照查；有扫码在等时照样不让改 | 1d-15、4b-10：收过一笔钱后优惠锁死 | 反结账本来就是为了改打错的折 |
| ② | 改完应收比已收少（多收了）可以先停着，底部写"多收 ¥X"，要先退款才能结清；平常退单赠送会直接拦 | 1e-10：退完会多收的要先退款 | 改的人要一样一样改，中间难免多收一会儿 |
| ③ | 退单赠送改到正好时不自动结清，要点"结清"；收款收齐照样自动结清 | 1e-11：改完正好收齐自动结清 | 免得人还没改完单子就关了 |
| ④ | 重新结清时，提成用这张单第一次结清那一刻生效的规则（`rule_at`） | 3b-1：按结清那一刻的规则 | 免得借反结账换成新规则多拿或少拿 |
| ⑤ | 不能换桌、并台、撤台（报"反结账的单不能换桌"这样的话） | 新加的限制 | 改账期间不挪单，账好对 |
| ⑥ | "补单"：从结账页的"补单"进点单页下的那一轮，直接记成已出品（`backfill = 1`、`made = 1`），不进待出品；桌台详情上的"加单"照常进待出品 | 平常下单都进待出品 | 补单是补记账，酒早就上过了；客人还在、真加一杯的照常做 |
| ⑦ | 出品不跟"差额记在改的那天"走：反结账时退掉的酒，照 3c-3 从原来下单那天扣；补单那一轮算补单那天 | 3c-2、3c-3 照现在 | 出品数的是做了几杯酒、按下单时间算；D 做完"出品后退单列"以后，做好端上去的酒退了照算出品 |
| ⑧ | 结清后退过款的单不能反结账 | 用户定的"结清的单能重新打开改" | 见上面"不能反结账的" |
| ⑨ | 已经清了台的单反结账后不占桌，改完也不回桌 | — | 桌上可能已经是新客人了 |

- 收款、退款照常。反结账中的单是进行中的单，这时候退的款算"结清前退的"，不扣业绩（S 已经被 V 冲掉了）。
- 补单只在单子处于反结账中时认 `backfill`，别的时候传了报 `BACKFILL_NOT_IN_REOPEN`。

**怎么再结清**：收款收齐自动结清（跟平常一样）；退款退到正好、改优惠改到正好、或者本来就不差钱，点"结清"。多收着的时候点结清 → `PAY_OVERPAID`"多收了 X 元，先退款"。重新结清写一条新的结清记录 S2（`rule_at` 照 ④）。

#### 3.0.5 结清记录和报表（冲红）——这一步最要紧的一处

**记什么**：

- 结清时写 S（`type = 1`）：当时的合计、优惠、应收，每样酒的样子（谁点的、收钱的几份、多少钱），班次、营业日、谁、几点。
- 反结账时写 V（`type = 2`）：S 的样子原样抄一份。
- 结清后的退款 R：`bar_refund.settle_id` 记它从哪一次结清里扣（这张单最后一条没被冲掉的 S）。

**每一条记录给了谁多少，只看它自己存下的样子**（不看单子现在的样子；反结账之后单上的酒会变，原来那天的数必须按当时的样子算）：

| 算什么 | S（正） | V（负） | R（负） |
| --- | --- | --- | --- |
| 每人业绩 | 应收按 S 里各人收钱的酒的金额比例摊（`allocate`，跟现在同一个摊法） | −（S 给每个人的） | −（这笔退款按它挂的那次 S 的样子摊） |
| 全店单数 | +1 | −1 | 不变 |
| 每人单数 | S 里有他收钱的酒 +1 | −1（同一批人） | 不变 |
| 提成（模块） | 按 S 的样子和 `rule_at` 那一版规则算：按比例的、指定酒款的、指定酒款份数、每款酒份数和提成 | 每一样都减掉 S 给的 | 按它挂的 S 累计扣回（现在的算法，只是按"哪一次结清"累计，不再按"哪张单"） |
| 打折、减免、抹零 | +`rate_off`、`reduce_off`、`wipe_off`，记在 `discount_by` 名下 | 各减掉 | 不变 |
| 预设优惠用量 | 有 `promo_id` 的算 1 次，让了 `rate_off + reduce_off`（跟现在一样：结清才算，不算抹零，4b-14） | −1 次、减掉 | 不变 |

因为结清后退过款的单不能反结账，V 冲的就是 S 给的全部，不用再减"之后已经扣回的"。

**按哪一段算**：S、V、R 各按自己的 `biz_date`（今天、本周、本月、某一天、某个月）或 `shift_id`（本班、交班单）。

**结果**：

- 原来那天那班的数一分不动（交了的交班单本来就存死了；工作台、提成表、记账、小结也都不会变）。差额 = −V + S2，正好落在改的那天那班。
- 任何一段时间里，一张单的贡献 = 这段时间里它的结清记录 − 反结账记录 − 结清后的退款；整个一生加起来 = 最后那次结清 − 它之后的退款，跟这张单现在的样子对得上。
- 提成表上反结账再结清、什么都没改的单：单数、指定酒款份数、规则页的本月份数都不变（评审改的：草稿只冲了钱，这几列会翻倍）。

例子（全店提成 5%）：

1. 周五（班 1）：A5 两杯金汤力 136 元，打 9 折，应收 122.40，现金收齐 → S：阿杰业绩 +122.40，提成 +6.12，单数 +1，打折 13.60。周五交班。
2. 周六（班 2）店主发现 9 折打错了，应该 8 折：反结账 → V：周六 阿杰业绩 −122.40，提成 −6.12，单数 −1，打折 −13.60。
3. 改成 8 折，应收 108.80，已收 122.40，多收 13.60 → 退现金 13.60（结清前退款，不动业绩；周六实收 −13.60、现金退款 13.60）→ 点结清 → S2：周六 阿杰业绩 +108.80，提成 +5.44，单数 +1，打折 27.20。
4. 结果：周五原样 122.40；周六业绩 −13.60、提成 −0.68、单数 0、打折 +13.60、实收 −13.60；两天合起来 108.80，就是改对之后的数。班 2 的交班单上写"A5 · 20:10 · 店主 · 反结账 ¥122.40 → ¥108.80"。

对各处的影响：

| 哪里 | 怎么算 |
| --- | --- |
| 业绩（工作台、员工页、交班单每个人、小结"谁卖得最多"） | 上表的 S 正、V 负、R 负，各按自己的营业日或班次 |
| 单数（全店、每人） | S 条数 − V 条数 |
| 提成表、我的提成 | 单数、指定酒款份数是净数（S − V）；钱分开列：结清的、退款扣回的、反结账冲回的（新的两栏：冲回的业绩、冲回的提成），最后一栏是净数。"退款扣回明细"里多反结账冲回的行（谁、哪张单、几点、冲回多少），原因写"反结账"。导出也一样 |
| 规则页"本月卖了几份、提了多少" | S 加、V 减（3b-31 照现在：退款不减） |
| 交班单 | 打折、减免、抹零、单数按上面正负算；多一块"反结账"，列出这一班里每一次（桌号、谁、几点、改前应收、改后应收：重新结清了就是新的应收，还没结就空着）；原来那一班的交班单不重算，看它的时候另外标出"这一班结的 A5 后来在 11-30 被店主反结账"（现查，不改存下来的数） |
| 实收、记账收入、收款方式、现金账、手续费 | 只看钱：反结账本身不动钱，改出来的差额通过那一班的退款或补收体现，自然落在改的那天那班 |
| 出品 | 照 3c-2、3c-3 按下单时那一班现数（上面例外 ⑦） |
| 小结 | 收入（钱）、单数（结清记录）、业绩都跟着上面走 |
| 预设优惠用了几次、让了多少 | 上表；送酒照旧按赠送记录（按 `biz_date`） |
| 今日订单 | 一行一条结清或反结账记录。结清行的金额 = 应收 − 这次结清之后退掉的（只减结清后的退款，1e-补3）；反结账行的金额 = −应收；被冲掉的那次结清标"已反结账"。例子里周五一行 ¥122.40（已反结账），周六两行"反结账 −¥122.40""结清 ¥108.80"。顶上的单数 = 结清行 − 反结账行，金额 = 各行相加。往回翻的日子，合计会随后来的退款变（结清行减的是"之后退掉的"，不管哪天退的），这是"只减结清后的退款"本来的样子（Claude 定，写明，不跟业绩合计去对） |

#### 3.0.6 固定备用金、门店设置

- 存核心的新表 `bar_shop_setting.float_amount`，不放进记账模块的 `bar_ledger_setting`（交班是免费核心，关掉记账也得能用）。读写走新的 `BarShopSettingService`。店主在店铺后台"门店设置"里填（第 6 节）。
- `fixedFloat()`、`get()` **只读**：没有那一行就当默认值（备用金 0），不插行（评审改的：草稿在开台、收款的事务里插这一行，两个人同时第一次操作会撞键；插入本身也会带来间隙锁）。
- 插行只在两处，都不在收银的事务里：店主保存设置（`saveFloat`：先查；没有就插，撞唯一键就再查；再改）；第一次补岗位（3.0.8）。

#### 3.0.7 交班后店主改账（1f-44、4a-18）

用户定过"交班后发现记错了，只有老板能改，改了留痕"（02 第 2.4 节三处细节第 3 条；03 第 31 行），规矩清单把 1f-44、4a-18 放在"照你定的补上，不用再问"。1f-44 的例子是"交班时把 3650 误填成 365，这一班永远显示少 3285"，反结账管不着，所以这一步补上（草稿只做了反结账那一半）：

- **能改什么**（具体哪几样是 Claude 定的）：交了的那一班的实点现金、备用金；补记一笔现金支出、删一笔现金支出。只有店主。单子上的错走反结账（3.0.4）。
- **怎么改**：
  - 实点现金、备用金：`POST /bar/shift/amend {shiftId, field, amount}`。事务里按编号锁住那一班（`FOR UPDATE`），必须是已交班（进行中的报 `SHIFT_NOT_CLOSED`，营业中改备用金走 `/bar/shift/float`）；改 `cash_counted` 或 `float_amount`，记一条改动（`stage = 3`）；重算现金那一块。一样的数不记。
  - 现金支出：`/bar/shift/expense-add` 带 `shiftId`（交了的班）补记，`biz_date` 是那一班的营业日；`/bar/shift/expense-delete` 删的那一笔属于交了的班时只有店主能删。都在锁住那一班之后做，做完重算现金那一块。
- **重算现金那一块**：只动存下来的交班单里这几样：`floatAmount`、`cashExpense`（没删的现金支出之和）、`cashExpected` = 备用金 + 现金收入 − 现金退款 − 现金支出，`bar_shift.cash_diff` = 实点 − 应有，交班单里的改动记录列表。收款、单数、业绩这些存下来的数不动。
- **怎么留痕**：交班单上每改一次一行"11-30 10:05 店主 · 实点现金 ¥365 → ¥3,650"；补记的现金支出写"交班后补记"；删掉的划线写"店主 11-30 10:06 删"。交班记录列表里的"多/少"跟着新的差额。
- 记账（开通了的店）按营业日读现金支出，补记、删了跟着变，这就是"记错的改对"。

#### 3.0.8 防重复（1e-25）、该记班次的都按住这一班（1f-36）、岗位只补一次（1f-10）

- **防重复**：现在两个人同时退同一笔钱只会成功一次（锁单管住了），但**同一个人连点两下**、或者网络重试，会被当成两次：一笔 100 元收款，"确认退款 30"点了两下，就退了 60。改法：收款、退款、退单、赠送、点单、现金支出这六个接口多收一个可选的 `requestId`（前端每次打开确认面板、每次点下单、每次点出码生成一个；同一次操作重试用同一个），存进 `request_id`，唯一索引兜底。
  - 锁单之后先用加锁读（`FOR SHARE`）查"这个编号做过没有"：做过、而且这次的参数跟上次一样（同一张单或同一笔收款、同一样酒，同一个金额、份数、方式）→ 原样返回上次的结果，不再做一遍；参数不一样 → 报 `REQUEST_ID_REUSED`"操作编号重复了，刷新后再试"。
  - 现金支出不锁单：直接插，撞唯一键就用加锁读查出那一笔、核对参数后返回。
  - 收款码每次点"出码"都是新编号，取消了再出码不会拿回那笔已取消的。
- **都按住这一班**：现在记现金支出、删现金支出、改备用金只是"查一下有没有进行中的班"，没按住，跟交班同时发生时可能记进已经算完账的那一班。改成：记、删现金支出用 `requireOpen()`；改备用金锁住那一班那一行；加上新记班次的点单（`hold`）、撤台和存取酒（`holdIfOpen`）、反结账（`hold`）。交班要等它们都做完才开始算账。
- **岗位只补一次**：现在员工页一打开，店里一个岗位都没有就补三个，店主删光了还会补回来（店长全开、7 折），两个人同时第一次打开还可能补两遍。改成 `BarShopSettingService.seedPositionsOnce(seeder)`：先确保门店设置那一行存在（不在事务里：没有就插，撞键就算了）；再开一个短事务锁住这一行（`FOR UPDATE`，唯一索引等值，只锁这一行），`positions_seeded` 是 0 才补、补完记 1。老店在 018 里已经记成 1。店主删光了就是空的，加员工前要先建一个岗位（Claude 定，列进第 11 节）。
- **码过期（1d-14）**：照 05 的计划放第 2 批接真支付时做，这一步不碰。

#### 3.0.9 正式环境强制关掉"模拟顾客已付"（1d-23）

根子是"打包的总配置 `application.yaml` 默认用本机那套（`spring.profiles.active: local`）"。本机那套里除了 `bar.fake-pay: true`，还开着底座的"模拟登录"（`yudao.security.mock-enable: true`：请求头带 `Bearer test` 加任意用户编号，不用密码就能冒充任何人，底座注释里写着线上一定要关），图片验证码也是关的。草稿只把 fake-pay 挪进启动脚本，没治根子（评审抓到的）。改法：

1. 删掉 `backend/yudao-server/src/main/resources/application.yaml` 里的 `spring.profiles.active: local`。`start-backend.sh` 本来就显式带了 `--spring.profiles.active=local`，本机、测试、预览都不受影响；拿 jar 照原样启动、不配正式的配置就起不来，等于逼着用正式配置。
2. 删掉 `application-local.yaml` 里的 `bar.fake-pay: true`，打包进程序的配置文件里都没有这一项（代码里默认就是关）。
3. 本机打开：`代码/.env.local` 末尾加一行 `BAR_FAKE_PAY=true`（这个文件只在本机、不进版本库；改之前先备份一份，权限 600）；`start-backend.sh` 加 `--bar.fake-pay="${BAR_FAKE_PAY:-false}"`（`env.sh` 会把 `.env.local` 里的变量导出来）。脚本里不写死 `true`，没有这一行就是关的。`setup-local.mjs` 也补一句：`.env.local` 里没有 `BAR_FAKE_PAY` 时写上 `true`（新电脑照说明装一遍也能跑测试）。
4. 启动时检查：`fake-pay` 开着、而当前启用的配置里没有 `local`，就拒绝启动，报"bar.fake-pay 只能在本机开发用"。开着的时候打一行醒目的警告日志。
5. 新测试 `config.test.mjs` 查四样：`resources` 下所有 `application*.yaml` 里没有 `fake-pay`；`application.yaml` 不设默认配置（没有 `profiles.active`）；`local` 以外的配置文件里没有 `mock-enable: true`；`start-backend.sh` 里没有写死 `fake-pay=true`。
6. `代码/说明.md` 的上线清单改成："启动时用正式的配置，不要用 local；底座的 mock-enable 必须是关的；服务器上不要设 BAR_FAKE_PAY"。"怎么启动"那一节补一句本机的 `.env.local` 要有 `BAR_FAKE_PAY=true`。

这一条是安全上的事，改动只有几行，属于用户同意直接修的"毛病"；做完在汇报里跟用户说一声"顺带把底座的模拟登录也挡在正式环境外面了"。

### 3.1 新加的类和文件

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarBizDayService` | service | 营业日：`CUT_HOUR = 6`；`static LocalDate naturalDate(LocalDateTime)`（往前推 6 小时的日期）；`LocalDate today()`；`DateRange todayRange()`、`weekRange()`、`monthRange()`；`static DateRange monthRange(YearMonth)`（整月）、`static DateRange day(LocalDate)`；`YearMonth currentMonth()`；`static boolean overdue(BarShiftDO open, LocalDateTime now)`；`record DateRange(LocalDate from, LocalDate to)`（两头都含） |
| `BarShopSettingService` | service | 门店设置：`get()`、`fixedFloat()`（只读，没有那一行就是默认值）、`saveFloat(int)`（店主保存）、`seedPositionsOnce(Runnable seeder)` |
| `BarSettleService` | service | 结清记录：`record(order, held)`（结清时写 S）、`reverse(S, held)`（反结账时写 V）、`latestSettle(orderId)`、`firstRuleAt(orderId)`、`listByDates(range)`、`listByShift(shiftId)`、`listByOrder(orderId)`、`reversed(settleIds)`（哪些后来被冲掉了）、`refundsAgainst(settleIds)`（每条之后退掉多少）；`static inReopen(order)`（进行中而且 `reopenCount > 0`）；`static offs(total, rate, reduce, wipe, pay)`（打折减免抹零各让多少）；`static weights(settle)`（每个人收钱的酒一共多少） |
| `BarShiftReportHook` | service（接口） | 模块往交班单里加一块的口子：`void fill(BarShiftDO shift, BarShiftDO.Report report)`。照 `BarTotalChangedHook` 的写法，用到时才去找实现，核心不认识实现的是谁 |
| `BarWineShiftPart` | service（存酒模块的一部分） | 实现 `BarShiftReportHook`：店里开着存酒，就把这一班的存取酒记录填成交班单的一块（通用格式，见 3.2 `BarShiftDO.Report`）；没开就什么都不填 |
| `BarOrderSettleDO`、`BarShopSettingDO`、`BarShiftChangeLogDO` | dal/dataobject | 对应三张新表。`BarOrderSettleDO.items` 用 `JacksonTypeHandler`（照 `BarShiftDO.report` 的写法，`autoResultMap = true`） |
| `BarOrderSettleMapper`、`BarShopSettingMapper`、`BarShiftChangeLogMapper` | dal/mysql | 照现有的 `BaseMapperX` 写法 |

另外两个新文件：`backend/sql/bar-later/018_backfill_a.sql`（2.3）；店铺后台的设置接口放进现有的 `BarShopController`（不新开控制器）。

### 3.2 改的类（按类列）

**BarShiftLock**

- 照 3.0.2：`hold(action)`、`hold(action, openerId)`、`holdIfOpen()`、`requireOpen()`，`record Held(Long id, LocalDate bizDate)`。自动开的班备用金读 `shopSettingService.fixedFloat()`（只读）。
- 老的 `Long hold()` 在地基包里先留着（加 `@Deprecated`）、内部转调 `hold("其他")`，等各包都换完，联调时删掉。
- 类开头注释改写（3.3）。

**BarShiftService**

- 删 `ensureOpen()`。`getOpen()` 不变。
- `open(Integer floatAmount)`：不查权限（人人能点）；`floatAmount` 为空就用固定备用金；写 `biz_date`；跟固定的不一样就记一条改动（`stage = 1`）；跟插班在同一个事务里。
- `setFloat(Long shiftId, int amount)`：控制器拦店主；事务里按编号锁住那一班（`FOR UPDATE`，第一件事），不是进行中报 `SHIFT_CHANGED`；改备用金，记一条改动（`stage = 2`）。
- `amend(Long shiftId, int field, int amount)`：3.0.7。
- `addExpense(amount, category, note, requestId, shiftId)`：`shiftId` 空 → `requireOpen()`，人人能记；`shiftId` 是交了的班 → 只有店主，锁住那一班，记完重算现金那一块。类别 1 到 4；备注可空；写 `shift_id`、`biz_date`；`requestId` 防重复。
- `deleteExpense(Long id)`：先查出这一笔属于哪一班。进行中的班：`requireOpen()` 并核对是同一班；只有记的人自己或店主能删（`SHIFT_EXPENSE_NOT_YOURS`）。交了的班：只有店主，锁住那一班，删完重算现金那一块。删的写法：`UPDATE … SET removed_by = 我, removed_at = 现在 WHERE id = ? AND removed_at IS NULL`，改到 0 行报 `SHIFT_EXPENSE_REMOVED`"这笔已经删过了"（两个人同时删，后一个不会把前一个的删除人盖掉）。
- `getExpenseList(shiftId)`：带上删掉的（按编号排），给页面划线用。应有现金只算没删的。
- `getClosedList(Long beforeId)`：已交班的，按编号从大到小（班是一个接一个开的，编号顺序就是先后顺序），`beforeId` 往前翻，一次 20 班。
- `report(shift)` 重写（已交班的照旧直接用存下来的）：
  - 收款、退款按 `shift_id`（同现在），退款多出逐条明细（桌号、方式、金额、原因、结清前还是后、谁、几点）。
  - 单数、打折、减免、抹零、每个人给的打折减免抹零：从 `BarSettleService.listByShift` 来，S 正、V 负（3.0.5）。
  - 退单、赠送：按 `shift_id`（同现在），多出逐条明细（桌号、酒、几份、金额、原因、谁、几点、是不是按预设优惠送的）。
  - 整单作废（看第 2 问的答案）：这一班撤台的、点过酒的单（`status = 2`、`closed_shift_id = 这一班`、有轮次），只数几单，不算金额。
  - 反结账：这一班里每一条 V（桌号、谁、几点、改前应收、改后应收）。
  - 未结：所有进行中的单，逐张列（桌号、开台时间、还差多少、是不是反结账中）；反结账中的就算还差 0 也列上。
  - 现金：备用金（现在的）、改动记录、现金收入、现金退款、现金支出（只算没删的）、应有现金。
  - 每个人的业绩：`statsService.performanceOfShift(shiftId)`（WP3 改成按结清记录算，签名不变）。
  - 最后调所有 `BarShiftReportHook`（现在只有存酒）。
- `close(Long shiftId, int cashCounted)`：按编号锁住（`FOR UPDATE`），不是进行中报 `SHIFT_CHANGED`；其余照旧（交班单内容变多了）。
- `laterReopens(shift)`：交了的班，这一班结的单后来被反结账的（桌号、谁、几点、改前应收），现查。

**BarShiftDO.Report**（交班单，交班时整块存成 JSON）新加：`rateCount/rateAmount`（打折）、`reduceCount/reduceAmount`（减免）、`wipeCount/wipeAmount`（抹零），原来的 `discountCount/discountAmount` 保留为三样合计；`cancelCount`（整单作废几单，只数单数）；`reopenCount` 和 `reopens`（列表）；`unpaid`（列表）；`adjusts`（退单赠送明细）；`refunds`（退款明细）；`changes`（备用金、实点现金的改动记录）；`parts`（模块加的块，通用格式：`Part {module, title, cells: [{label, value}], rows: [{at, text, who}]}`，存酒填"存 3 瓶""取 2 次"这样的格子和逐条记录）。`OperatorLine` 多 `rateOff`、`reduceOff`、`wipeOff`。新加的列表在类里给空列表的初值，老交班单读出来不会是空指针。核心的交班单里不出现跟存酒有关的字段（评审改的）。

**BarCashExpenseDO**：多 `bizDate`、`category`、`removedBy`、`removedAt`、`requestId`；类别常量 `CATEGORY_STOCK = 1, CATEGORY_FRESH = 2, CATEGORY_REPAIR = 3, CATEGORY_OTHER = 4` 放在这里（核心），记账模块引用它（评审改的：常量原来在收费的 `BarLedgerService`）。

**BarOrderService**

- `openOrder(tableId, guests)`：加 `@Transactional`；照 3.0.3 拦住已结清的桌；插新单后 `hold("开台")`。
- `placeOrder(orderId, items, remark, requestId, backfill)`：返回这一轮的编号（**出参不改**，还是一个编号；前端下完单回桌台页按桌找单，用不着新单号，所以 `bar-adjust`、`bar-ordering` 不用为这个改）。锁单（不限状态，锁完再判断）→ `requestId` 做过就原样返回 → 进行中：照常；已结清且还占着桌：照 3.0.3 接新单；已结清不占桌、撤台、并走：报 `ORDER_TABLE_CHANGED` 或 `ORDER_NOT_OPEN` → 核对酒单 → `hold("点单")`，这一轮写 `shift_id`、`biz_date` → `backfill` 为真时（只认反结账中的单）这一轮 `backfill = 1`、`made = 1`、`made_by` = 我、`made_at` = 现在 → `totalNotifier.changed(order)`（照旧）。
- `cancelOrder(id)`：反结账中的单报 `ORDER_IN_REOPEN`；这张单点过酒（有轮次）→ `holdIfOpen()`，有班就写 `closed_shift_id`（交班单"整单作废"用）。
- 新 `clearOrder(id)`：锁单；必须是已结账；已经清过就直接返回；清空 `open_key`，写 `cleared_at`、`cleared_by`。
- 新 `reopenOrder(id)`：照 3.0.4。
- `moveOrder`：反结账中的单报 `ORDER_IN_REOPEN`；目标桌挂着已结清的单报 `ORDER_TABLE_SETTLED`，挂着进行中的报"已经开台了"。
- `mergeOrder`：任何一头在反结账中都报 `ORDER_IN_REOPEN`。
- `getOpenOrderList()` 改名 `getTableOrderList()`：进行中的单 + 已结清还占着桌的单（`open_key` 不为空）+ 反结账中不占桌的单。
- `getClosedOrderList(from, to)` 删掉（今日订单改从结清记录取）。
- 类开头的注释加清台、反结账两段规矩（3.3）。

**BarPayService**

- `setDiscount`：收过钱的单原来一律锁死，改成"反结账中的单不锁"（`BarSettleService.inReopen(order)`）；有扫码在等时照样锁；权限照查。
- `pay(orderId, method, amount, remark, clearTable, requestId)`：锁单后 `requestId` 做过就返回那一笔；扫码的把 `clearTable` 记在这一笔上；现金、团购券当场 `hold("收款")`，写 `shift_id`、`biz_date`。
- `fakeConfirm(paymentId, method)`：照现在先在事务外查出单号再锁单；`hold("到账", payment.receivedBy)`，写 `shift_id`、`biz_date`；`method` 只认 1、2（现在就是这样，这次前端开始传）；收齐时按这一笔的 `clear_table` 决定清不清台。
- `settle(orderId, clearTable)`：还差小于 0 报 `PAY_OVERPAID`；等于 0 才结清。
- `refund(paymentId, amount, reason, requestId)`：锁单后 `requestId` 做过就返回；已结账的单 → `after_settle = 1`、`settle_id` = 这张单最后一条没被冲掉的结清记录；`hold("退款")` 写营业日。
- `afterTotalChanged(order)`：反结账中的单允许多收、不自动结清；别的照旧。
- `close(order, clearTable)`（私有）：`held = hold("结清")`；写状态、应收、结清班次、结清时间；`clearTable` 而且还占着桌时顺手清台；调 `settleService.record(order, held)` 写 S（`rule_at` = 这张单第一次结清的时刻，第一次就是现在）。
- 启动检查和警告日志（3.0.9）。`isFakePayEnabled()` 不变。
- 类开头注释更新（3.3）。

**BarAdjustService**

- `voidItem/giftItem(itemId, quantity, reason, requestId)`：锁单之后 `requestId` 做过就直接返回；`hold("退单"/"赠送")` 写 `shift_id`、`biz_date`。其余不动（多收的拦法交给 `afterTotalChanged`，反结账中的单在那里放开）。
- `giftItemByPromo` 跟着改签名，`requestId` 传空。

**BarStatsService**

- `dayStart`、`dayEnd`、`weekStart`、`monthStart`、`DAY_START_HOUR`：WP3 一开始先加 `@Deprecated`，各包改完不再用；联调时删掉，编译报错的地方就是还没改的。
- `received(DateRange)`、`receivedByMethod(DateRange)`：按 `biz_date`。
- `performance(DateRange)`、`performanceOfShift(Long shiftId)`：改成按结清记录算（3.0.5：每人业绩和每人单数都是 S 正、V 负、R 负）。`allocate` 不动。
- `bossBoard()`：照 3.0.1 的表；单数 = S − V；多回 `bizDate`（字符串）、`weekday`；`dayStart` 变成"今天最早那一班的开班钟头"（没有就是空，不画走势）。走势各钟头加起来仍然等于今天的实收（`bar-adjust` 里有这一条）。
- 类开头注释改成按营业日、按结清记录算。

**BarPermService**

- 新 `requireOwner(String what)`：不是店主报 `OWNER_ONLY`"只有店主能{}"。
- 新 `requireReopen(boolean shiftStillOpen)`：店主放行；`shiftStillOpen` 而且有退款权限放行；`shiftStillOpen` 但没有退款权限报 `REOPEN_DENIED`；否则报 `REOPEN_OWNER_ONLY`。
- 类开头注释补"反结账跟着退款权限走，交了班的只有店主"。

**BarStaffService**：`getPositionList()` 改成 `shopSettingService.seedPositionsOnce(...)` 那一套（3.0.8）。

**BarWineService**（存酒模块）

- `store/take/extend/voidWine` 写记录时 `holdIfOpen()`（按第 1 问的答案），记录写 `shift_id`（没班是空）、`biz_date`。
- 到期日：存的时候 = 这一次的营业日 + 天数；延期的"今天"用营业日。
- 类开头注释补"存取酒记在这一班；到期跟营业日走"。

**BarPerfService**（业绩和提成模块）

- `sheet(DateRange)` 改成按结清记录算：S 用自己存下的样子和 `rule_at` 那一版规则算提成，加进每人的结清业绩、按比例提成、指定酒款提成、指定酒款份数、单数，和每款酒的份数、提成；V 把 S 给的每一样都减掉（单数、份数直接减；钱记进新的 `reopenAmount`、`reopenCommission`，`reopenCount` +1），并在明细里加一行反结账冲回；R 按它挂的那次 S 累计扣回（算法不变，只是按"哪一次结清"累计）。`Line.getAmount()` = 结清的 − 退款扣回的 − 反结账冲回的；`getCommission()` 同理。`Deduction` 多 `kind`（refund / reopen）。
- 新 `sheetOfShift(Long shiftId)`（店员工作台"本班的提成"）。
- 类开头注释补冲红的算法，顺手补上第 9 题要的那一句"打了折也给整份，只有整单免成 0 元才不给"。
- 业绩必须跟 `BarStatsService.performance` 一样，测试里核对（含反结账）。

**BarLedgerService**（记账模块）

- 所有时间段改营业日：`summary(month)`（本月只算到今天的营业日）、`day(date)`、`spending(DateRange)`、`hasSpendingBefore(LocalDate)`、`expenses(range)`、`cashExpenses(range)`、`getEntries(month)`。
- 所有查 `bar_cash_expense` 的地方（`cashExpenses`、`hasSpendingBefore`）都加"没删的"（`removed_at IS NULL`）。小结走的是这两个方法，跟着就对了。
- `addExpense`：今天、补记的日期都写 `biz_date`。
- `deleteExpense`、`getMineToday`：按 `biz_date` 判断"今天"。
- `currentMonth()`、`parseMonth()` 改成实例方法（要查进行中的班）。
- 类别常量改引用 `BarCashExpenseDO`。
- 类开头那句"一天跟营业日走（早 6 点到次日早 6 点）"改掉。

**BarOutputService**（出品模块）：`board(DateRange)` 按每一轮的 `biz_date`；新 `boardOfShift(Long shiftId)` 按每一轮的 `shift_id`。类开头"按下单的时间算在哪一天、哪一班"改成"按下单时那一班"。

**BarDigestService**（小结模块）：`latestDate()`、`digest(date)` 全改营业日；单数 = S − V。

**BarPromoService**（预设优惠模块）

- `inTime(promo, LocalDate bizDate, LocalTime time)`：星期几看营业日，钟点看时间。现在调用的地方传"今天的营业日 + 现在的钟点"。
- `apply/remove`：收过钱的单原来不能用打折满减，改成反结账中的不拦（跟手动打折一致，例外 ①）。这一处是反结账的功能，文件归 WP3（一个文件只归一个包），由 WP1 的 `bar-reopen` ② 测，联调时跑。
- `usage(DateRange)`：打折满减从结清记录数（S 正、V 负），送酒从赠送记录的 `biz_date` 数。

**控制器**

| 类 | 改什么 |
| --- | --- |
| `BarOrderController` | 删 `open` 里的 `ensureOpen()`；`place` 收 `requestId`、`backfill`（出参不变）；新 `clear`、`reopen`；`void-item`、`gift-item` 收 `requestId`；`open-list` 多几个字段（4.2）；`closed-list` 收 `date`、改从结清记录取；新 `day-log`；`get` 多几个字段 |
| `BarPayController` | 删 `pay`、`fake-confirm`、`refund` 里的 `ensureOpen()`；`pay` 收 `clearTable`、`requestId`；`settle` 收 `clearTable`；`refund` 收 `requestId`；`info` 多几个字段 |
| `BarShiftController` | `open` 去掉权限；`float` 只有店主、收 `shiftId`；新 `amend`（店主）；`expense-add` 去掉权限、收类别、`requestId`、`shiftId`；`expense-delete` 去掉权限（服务里管）；`close` 收 `shiftId`；`list` 收 `beforeId`；`get` 取进行中的班要交班权限（1f-45）；`current`：没有交班权限的人，`expenses` 只回他自己记的那几笔，有交班权限的人和店主回全部；`ShiftVO` 多几个字段（4.2） |
| `BarShopController` | `me` 多回 `bizDate`；新 `setting`（登录了就能看）、`setting-save`（店主） |
| `BarWorkController` | `mine` 改成本班；`boss` 多回 `bizDate`、`weekday` |
| `BarStaffController` | 员工名单的本月业绩用营业日的本月 |
| `BarPerfController` | 时间段改营业日；`mine` 多回本班；月度表的 `from/to` 换成 `fromDate/toDate`（字符串），每行多反结账三栏，导出第一页多两列、第二页多反结账的行 |
| `BarLedgerController` | 跟着 `parseMonth` 改实例方法 |
| `BarOutputController` | 时间段改营业日；本班改按班次 |
| `BarDigestController` | 往前 60 天、不给明天的，都按营业日算 |
| `BarPromoController` | `list` 的本月用量、`usable` 的"现在能不能用"改营业日 |
| `BarWineController` | "今天"改营业日 |

**配置和脚本**：照 3.0.9 改 `application.yaml`、`application-local.yaml`、`start-backend.sh`、`setup-local.mjs`、`.env.local`；`scripts/seed-demo.mjs` 演示收款带 `clearTable: true`（不然演示店几张桌一直挂着"已结清"），重复跑时先把演示店挂着的已结清的桌清台。

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarBizDayService` | 营业日的五句话：一班算哪天、每一样东西跟着班走、"今天"算哪天、本周本月、忘了交班的提醒；6 点只写在这里 |
| `BarShiftLock` | 三种按法各给谁用；自动开班只在这里开、做成了才开（跟这次操作同一个事务）、用固定备用金、记下是谁在做什么时开的；为什么不能"先加锁查、查不到再插"（间隙锁死锁）；重查一律用加锁读 |
| `BarSettleService` | 结清记录只增不改；结清正、反结账负、结清后退款挂在哪次结清；为什么要存当时的样子；业绩、提成、单数、份数、优惠一律从这里算 |
| `BarOrderService` | 清台（结清 ≠ 空桌；再点接新单；开台碰上已结清的桌拦住；结清并清台；跟撤台的区别）；反结账（谁能做、什么时候判断、不能反结账的、能改什么、补单直接算出品、不占桌的情况） |
| `BarPayService` | 反结账中的单能改优惠、可以先多收着、退单赠送不自动结清；结清并清台；防重复；模拟到账只在本机配置能开 |
| `BarShiftService` | 开班人人能点、开班填的跟固定的不一样要留痕；备用金开班后只有店主改、留痕；现金支出人人记、只删自己的（店主除外）、划线留痕、没交班权限的只看自己的；交班后店主能改实点现金、备用金、现金支出；交班单有哪些；交班记录怎么翻；交班和改备用金都认班次编号 |
| `BarShiftReportHook` | 模块怎么往交班单里加一块（通用格式，核心不认识模块的数据） |
| `BarStatsService`、`BarPerfService`、`BarLedgerService`、`BarOutputService`、`BarDigestService`、`BarPromoService`、`BarWineService` | 把"早 6 点切"的说法换成营业日；业绩提成用结清记录 |
| `BarPermService` | 反结账的权限 |
| `BarShopSettingService` | 门店设置是核心，不属于任何模块；读的时候不插行；现在只有固定备用金和"岗位补过没有" |

### 3.4 新错误码（`ErrorCodeConstants`）

都对过现有的编号，不撞号（`1_100_010_000` 已经是 `ACCOUNT_IN_MULTIPLE_SHOPS`，`1_100_017` 没用过）。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_004_010 | `ORDER_TABLE_SETTLED` | {} 已结清，先清台 |
| 1_100_004_011 | `ORDER_NOT_SETTLED` | 这张单还没结清 |
| 1_100_004_012 | `ORDER_IN_REOPEN` | 反结账的单不能{} |
| 1_100_004_013 | `ORDER_TABLE_CHANGED` | {} 刚有变动，刷新后再点 |
| 1_100_004_014 | `ORDER_DAY_INVALID` | 只能看最近 7 天的 |
| 1_100_004_015 | `REOPEN_OWNER_ONLY` | 这一班已经交了，只有店主能反结账 |
| 1_100_004_016 | `REOPEN_DENIED` | 你的岗位不能反结账，请店主在员工页里开通退款 |
| 1_100_004_017 | `REOPEN_HAS_REFUND` | 结清后退过款的单不能反结账 |
| 1_100_004_018 | `BACKFILL_NOT_IN_REOPEN` | 只有反结账的单能补单 |
| 1_100_005_010 | `PAY_OVERPAID` | 多收了 {} 元，先退款 |
| 1_100_008_004 | `SHIFT_EXPENSE_NOT_YOURS` | 只能删自己记的 |
| 1_100_008_005 | `SHIFT_EXPENSE_REMOVED` | 这笔已经删过了 |
| 1_100_008_006 | `SHIFT_FLOAT_OWNER_ONLY` | 开班以后备用金只有店主能改 |
| 1_100_008_007 | `SHIFT_CHANGED` | 这一班已经交了，刷新后再看 |
| 1_100_008_008 | `SHIFT_NOT_CLOSED` | 这一班还没交 |
| 1_100_008_009 | `SHIFT_BUSY` | 正在交班，再点一次 |
| 1_100_017_000 | `OWNER_ONLY` | 只有店主能{} |
| 1_100_017_001 | `REQUEST_ID_REUSED` | 操作编号重复了，刷新后再试 |

## 4. 接口改动

约定：金额一律是"分"的整数；营业日一律回字符串 `"2026-11-29"`（现在 `LocalDate` 回出去有的环境是字符串、有的是 `[2026, 11, 29]`，存酒的到期日就是这样，新字段不再用 `LocalDate` 直接回）；时间照旧回毫秒。`requestId` 都是可选的、最长 36 位。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/order/clear` | 登录了就能 | `{orderId}` | `true`。没结清的报 `ORDER_NOT_SETTLED`；已经清过的也回 `true` |
| `POST /bar/order/reopen` | 服务里查（3.0.4） | `{orderId}` | `true` |
| `GET /bar/order/day-log` | 登录了就能（B 再按"看营业数"收紧） | `date`（可选，默认今天的营业日；最多往前 7 天） | `{adjusts: [{id, orderId, tableNo, type(1 退单 2 赠送), productName, quantity, amount, reason, promo(按预设优惠送的), operatorName, operatedAt}], refunds: [{id, orderId, tableNo, method, amount, reason, afterSettle, refundedByName, refundedAt}]}`，晚的在前 |
| `POST /bar/shift/amend` | 店主 | `{shiftId, field(1 备用金 2 实点现金), amount}` | `true`。进行中的班报 `SHIFT_NOT_CLOSED` |
| `GET /bar/shop/setting` | 登录了就能 | 无 | `{floatAmount}` |
| `POST /bar/shop/setting-save` | 店主（`@PreAuthorize(BarRoles.CAN_MANAGE)`） | `{floatAmount}`（0 到 10 万元） | `true` |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `GET /bar/order/open-list` | 回的单：进行中的 + 已结清还占着桌的 + 反结账中不占桌的。每张多 `onTable`（占着桌）、`settled`（已结清没清台）、`reopened`（反结账中）、`payAmount`（已结清的应收）、`paid`（已收净额）、`closedAt`、`canReopen`（已结清的单，这个人能不能反结账；后端照 3.0.4 的规矩先估一下给界面藏按钮，真做时以事务里的判断为准）。`unpaid` 意思不变（已结清的是 0；反结账中多收时是负数） |
| `GET /bar/order/get` | 多 `onTable`、`settled`、`reopened`、`canReopen`；每一轮多 `backfill` |
| `POST /bar/order/open` | 入参出参不变；桌上挂着已结清的单报 `ORDER_TABLE_SETTLED` |
| `POST /bar/order/place` | 入参多 `requestId`、`backfill`（只有反结账中的单认）；出参不变（这一轮的编号；再点接了新单时，这一轮在新单上） |
| `POST /bar/order/cancel` | 不变；反结账中的单报 `ORDER_IN_REOPEN` |
| `POST /bar/order/move`、`/merge` | 不变；新的两种报错（已结清的目标桌、反结账中的单） |
| `POST /bar/order/void-item`、`/gift-item` | 入参多 `requestId` |
| `GET /bar/order/closed-list` | 入参多 `date`（可选，默认今天的营业日，最多往前 7 天）。一行是一条结清或反结账记录：`{id(订单编号，点进去用), settleId, kind('settle'/'reopen'), tableNo, guests, openedByName, operatorName, closedAt(这条记录的时间), payAmount(应收), refundAmount(结清行：这次结清之后退掉的；反结账行：0), amount(结清行 = 应收 − 之后退掉的；反结账行 = −应收), reopened(这次结清后来被反结账了)}`，晚的在前。老字段 `id`、`payAmount` 意思不变；`refundAmount` 从"这张单所有的退款"改成"这次结清之后退的"（1e-补3） |
| `GET /bar/pay/info` | 多 `reopened`、`reopenCount`、`onTable`、`canReopen`、`adjusts`（这张单的退单赠送记录，带原因）、`reopens`（这张单的反结账记录：谁、几点、改前应收）。`refunds` 现在就带原因。`remaining` 在反结账中可以是负数（多收） |
| `POST /bar/pay/pay` | 入参多 `clearTable`、`requestId` |
| `POST /bar/pay/fake-confirm` | 不变（前端这次开始传 `method`：1 微信 2 支付宝） |
| `POST /bar/pay/settle` | 入参多 `clearTable`；多收着时报 `PAY_OVERPAID` |
| `POST /bar/pay/refund` | 入参多 `requestId` |
| `POST /bar/pay/discount` | 不变；反结账中收过钱也能改 |
| `GET /bar/shift/current` | `ShiftVO` 多 `bizDate`、`overdue`（未交班）、`autoAction`、`changes`、`canEditFloat`（店主）；`expenses` 每笔多 `category`、`removedByName`、`removedAt`、`canDelete`，没有交班权限的人只回自己记的；`report` 多 3.2 里那些（只有交班权限的人才有，同现在） |
| `POST /bar/shift/open` | 去掉交班权限；`floatAmount` 可以不填（用固定备用金） |
| `POST /bar/shift/float` | 改成只有店主；入参 `{shiftId, floatAmount}`；写改动记录 |
| `POST /bar/shift/expense-add` | 去掉交班权限；入参 `{amount, category(1–4，必填), note(可空), requestId?, shiftId?(交了的班，只有店主)}`；没有进行中的班、又没带 `shiftId` 报 `SHIFT_NOT_OPEN` |
| `POST /bar/shift/expense-delete` | 去掉交班权限，服务里查"自己记的或者店主"；不真删 |
| `POST /bar/shift/close` | 入参 `{shiftId, cashCounted}` |
| `GET /bar/shift/list` | 入参多 `beforeId`（可选），一次 20 班，按编号从新到旧；回的还是数组，少于 20 就是翻到头了 |
| `GET /bar/shift/get` | 进行中的班要交班权限；交了的班照旧（交班或看全店的数）。交了的班多回 `laterReopens`、`changes`、`canAmend`（店主） |
| `GET /bar/shop/me` | 多 `bizDate` |
| `GET /bar/work/mine` | 改成本班：`{amount, orderCount, shiftId}`，没有进行中的班 `shiftId` 是空、数是 0 |
| `GET /bar/work/boss` | 多 `bizDate`、`weekday`；`dayStart` 可以是空（今天还没开过班） |
| `GET /bar/perf/mine` | 多 `shift`（本班的业绩和提成）；`today` 是今天的营业日 |
| `GET /bar/perf/month`、`/month-export` | `from/to` 换成 `fromDate/toDate`；每行和合计多 `reopenCount`、`reopenAmount`、`reopenCommission`；`deductions` 每行多 `kind`；导出第一页多"反结账冲回的业绩""反结账冲回的提成"两列，第二页多反结账冲回的行 |
| `GET /bar/output/board` | 入参出参不变；多 `fromDate`、`toDate` |
| 记账、小结、优惠、存酒、业绩排行的接口 | 入参出参不变，意思改成按营业日 |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词，短语不写整句，不写解释性的小字（1.5）。颜色照 1.6 节：绿 = 收到钱、已付；红 = 提醒；琥珀 = 已开台、现金；蓝 = 支付宝。不用内嵌 svg、不用 Transition、不用 `uni.showModal`；要确认的做"点两下"或自己画的面板；几个页面共用的类放 `App.vue`。

### 5.1 共用的

- `api/bar.ts`：照第 4 节改类型和函数（`Order` 多几个字段、`placeOrder(orderId, items, remark?, requestId?, backfill?)`、`pay` 多 `clearTable` 和 `requestId`、`fakeConfirm(id, method)`、`settle(orderId, clearTable?)`、新 `clearOrder`、`reopenOrder`、`getDayLog(date?)`、`getShopSetting`、`amendShift`；`getClosedOrders(date?)`；`getShiftList(beforeId?)`；`closeShift(shiftId, cashCounted)`、`setShiftFloat(shiftId, amount)`、`addShiftExpense(amount, category, note?, requestId?, shiftId?)`；`ShiftReport` 和 `Shift` 多的字段；`Digest` 不变）。
- 新 `utils/rid.ts`：生成操作编号（时间 + 随机，36 位以内）。打开确认面板、点下单、点出码、点记上时各生成一个；同一次操作重试用同一个（`request()` 换凭证后重发本来就是同一份数据）。
- `utils/session.ts`：`me` 多 `bizDate`；另存一个"最近取到的营业日"，`me`、`work/boss`、`shift/current` 回来时都更新它。`utils/format.ts`：`today()` 用它（顶上显示的日期跟着营业日）。
- `App.vue` 新加共用的类：确认面板（`cf-` 开头：标题、大金额、一行小字、按钮，手机从底部滑出、平板居中，复用现有的 `sheet`、`mask`）；段切换（`seg`、`seg-item`、`is-on`，两段到四段都能用）；划掉的行（`is-struck`：字变灰、金额划线）；可展开的"明细"（`fold`、`fold-head`、`is-open`）。

### 5.2 桌台页和桌台详情（`pages/home/index.vue`、`components/TableDetail.vue`）

- 桌台格子三种样子：空闲；已开台（琥珀，同现在）；已结清（绿点 + "已结清" + 应收金额，不显示开了多久）。反结账中、还占着桌的格子在已开台的样子上加一个红色小标签"反结账"。只画 `onTable` 的单。
- 顶上几个数：已开台 = 占着桌、进行中的单；空闲 = 启用的桌 − 占着桌的单（已结清没清台的不算空闲）；未结 = 所有进行中的单的 `unpaid` 里**大于 0 的**加起来（反结账中多收的是负数，不能拿来抵）；待出品照旧（已结清的桌照样会有待出品）。
- 桌台详情：
  - 进行中：底下"未结"改成还差多少（`order.unpaid`），按钮"结账 ¥还差多少"（1d-24、1e-补4）；多收时写"多收 ¥X"（红）。反结账中：标题行多红色"反结账"；"加单"照常（进待出品）。
  - 已结清：状态行绿点"已结清 · 21:40"；每一轮照样能点"出品"；点酒不弹退单赠送；底下"已收 ¥386"；右上角的"换桌 · 并台"换成"反结账"（`canReopen` 才有，点两下：第一下变"确认反结账"，做完进结账页）；按钮"加单"（去点单页，下单时接新单）和主按钮"清台"（有待出品时第一下变"1 轮待出品 · 确认清台"）。
- 换桌并台选桌（`components/TablePicker.vue`）：已结清的桌不能选（灰着，写"已结清"）。

### 5.3 点单页（`pages/order/index.vue`）

- 单子是已结清的（从已结清的桌点"加单"进来）：副标题写"{几} 人 · 新单"，下单照常；后端会接一张新单。下完单回桌台页，按桌重新取单。
- 从结账页"补单"进来（地址带 `backfill=1`，只有反结账中的单）：标题"{桌号} 补单"，按钮"补单"，下单带 `backfill: true`。
- 下单带 `requestId`，按钮点了就变灰，防连点。

### 5.4 结账页（`pages/pay/index.vue`）

- **收款码选微信或支付宝**（1d-7，照定稿 V2_StaffQR）：等客人付的那一屏顶上一个两段切换"微信 | 支付宝"，默认上次选的（记在这台设备上，Claude 定）；出码时按选的传 `method`，点"模拟顾客已付"时把选的一起传过去。接真支付以后由通道告诉是哪一家，这个切换照留。这一屏还有一个"结清并清台"小开关（只管这一笔，正好收齐时才有，单子不占桌时不显示，不记在设备上）。
- **点现金、团购券先确认**（1d-11）：点"现金"或"团购券"弹确认面板：标题"现金收款"或"团购券"，大字"¥386"，小字"A3 · 还差 ¥386"；主按钮"确认收款"；这一笔正好收齐、单子还占着桌时多一个次按钮"结清并清台"；点面板外面关掉。确认才发请求，带 `requestId`（打开面板时生成）。
- **0 元单**：主按钮"结清"，占着桌时旁边一个次按钮"结清并清台"。
- **已结清那一屏**：大字"已结清 ¥386"；主按钮"清台"（这张单还占着桌才有），次按钮"反结账"（`canReopen` 才有，点两下），没有这两样时主按钮是"返回"。
- **反结账中**：标题后面红色"反结账"；优惠那一块收过钱也能点（还是按岗位的最多几折）；账单逐样列出来（不合并），点一样弹退单赠送的面板（复用 `components/ItemAdjust.vue`）；账单最后一行"＋ 补单"，去点单页（`backfill=1`）；还差小于 0 时底部写"多收 ¥13.60"（红），收款按钮换成"先退款"，已收那一栏每一笔都能点开退款；还差等于 0 时主按钮"结清"。
- **明细**：退单、赠送、退款（带原因）、反结账记录，都收进页面最下面一个"明细"，点开才展开（标题写条数）；平时的结账页不常驻这一块（评审改的，照 06 第 1.5 节"次要的点开才出现"）。

### 5.5 今日订单（`pages/orders/index.vue`）

- 顶上一个日期切换"‹ 11月29日 周五 ›"，往前最多 7 天，今天往后不能翻；标题是今天时叫"今日订单"，别的日子叫"订单"。
- 下面一个四段切换"订单 · 退单 · 赠送 · 退款"（评审改的：草稿的"退送"是自己造的缩写）。
- 订单：一行一条记录。结清行"A3 · 21:40 · 2 人 · 小周"，右边金额（只减结清后的退款），小标签"已退 ¥20""已反结账"；反结账行"A5 · 20:10 反结账 · 店主"，金额"−¥122.40"（红）。点一行进结账页。顶上"12 单 · ¥3,860"：单数 = 结清行 − 反结账行，金额 = 各行相加（B 再只给能看营业数的人）。
- 退单、赠送：一行"A3 · 金汤力 × 1 · 熟客"，下面小字"小周 21:30"，右边 ¥68；按预设优惠送的多一个小标签"优惠"。
- 退款：一行"A3 · 现金 · 客人不满意"，下面小字"店主 22:05 · 结清后"，右边 ¥20。

### 5.6 交班页（`pages/shift/index.vue`）

- 标题行小字："11月29日 周五 · 18:00 开班 · 小周"，自动开的写"18:00 自动开班 · 阿杰开台"；未交班时后面一个红标签"未交班"。
- **还没开班**：大字"未开班"、备用金框（先填好固定备用金）、"开班"按钮，人人都有（1f-31）。不再写"开台、收款时会自动开班……"那句整句（评审改的）。
- **有班，这个人没有交班权限**：一张小卡片"18:00 开班 · 小周"；下面"现金支出"那一块（只有自己记的几笔，加"记一笔"），看不到钱。不再写"这一班的账要有交班权限的人才能看"那句。
- **有班，有交班权限**（交班单的样子）：
  1. 本班实收和四种收款方式（同现在）。
  2. 格子：订单、未结、打折、减免、抹零、赠送、退单、退款，有反结账时多一格"反结账"。每格金额加一行小字（几单、几份、几笔）；有整单作废时，退单那一格下面多一行"其中整单作废 2 单"（看第 2 问的答案）。
  3. 未结的桌：逐张列"A3 · 21:05 开台 · 还差 ¥120"，反结账中的标"反结账"，点一行进结账页（1f-43）。
  4. 明细（点开才展开，标题写条数）："退单 6""赠送 3""退款 2""反结账 1""存取酒 4"（开通存酒的店才有这一项，按交班单里的 `parts` 画）。每一行带原因、谁、几点。
  5. 每个人：业绩、几单；谁给了多少打折、减免、抹零、赠送、退单、退款（同现在，优惠拆成三样）。
  6. 现金盘点：备用金一行，店主多一个"改"，改了下面一行小字"21:05 店主 ¥0 → ¥500"（开班时填得跟固定的不一样的，也有一行"开班 ¥500 → ¥0"）；现金收入、现金退款；现金支出逐笔"冰块水果 · 买冰块 · 小周 21:30 − ¥80"，自己记的（店主是全部）后面一个"删"（点两下：第一下变"确认删"，3 秒不点自己恢复），删掉的那一行划线、写"小周 22:10 删"，不算进应有现金；"记一笔"展开：类别四个胶囊（进货、冰块水果、维修、其他，复用 `fm-chips`）、金额、备注（可不填）、"记上"；应有现金；实点现金。
  7. 交班：点两下；有未结的桌时第一下变"3 桌未结 · 确认交班"。请求带这一班的编号。
- **交班记录**：有交班权限或者能看全店的数，就一直显示在最下面（有班的时候也显示，1f-46），一次 20 班，底下"更多"往前翻。
- **看一张交了的交班单**：同上面的样子，只看；这一班结的单后来被反结账的，最上面一行红色小字"A5 11-30 20:10 店主 反结账"。店主看时，实点现金、备用金后面各一个"改"，现金支出能"删"、能"补记"；改过的每一样下面一行小字"11-30 10:05 店主 ¥365 → ¥3,650"，补记的写"交班后补记"。
- 老交班单里没有的那几项（打折减免抹零分开、明细……）就不显示。

### 5.7 工作台（`components/WorkStaff.vue`、`components/WorkBoss.vue`）

- 店员版："我的业绩"改成本班：大字是本班业绩，下面小字"本班 · 3 单"（开通了提成再加"· 提成 ¥X"，用 `perf.shift`）；没开班写"未开班"。桌台那一块的空闲数扣掉已结清没清台的；未结只加大于 0 的。最下面"本班"那一块：没班时小字"未开班"（不再写"开台、收款时会自动开班"），按钮"开班"（人人都有）；有班时有交班权限的是"交班"，没有的是"现金支出"（都进交班页）；未交班时小字变红"11月29日 未交班"。
- 老板版：待办最上面多一条"11月29日 未交班"（红点，小字"18:00 开班 · 小周"），点了进交班页；"未结"那一条也算上反结账中的单；"较上周X"的星期几用 `weekday`；最下面"本班"那一块没班时小字"未开班"；没有交班权限但能看全店数的人，按钮是"交班记录"。

### 5.8 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 桌台状态 | 空闲、已开台、已结清、反结账 |
| 按钮 | 清台、加单、补单、反结账、确认反结账、结清、结清并清台、确认收款、开班、交班、确认交班、改、删、确认删、记一笔、记上、补记、更多 |
| 收款 | 现金收款、团购券、收款码、微信、支付宝、多收 ¥X、先退款 |
| 交班单格子 | 订单、未结、打折、减免、抹零、赠送、退单、退款、反结账、其中整单作废 N 单 |
| 交班页 | 未开班、自动开班 · 阿杰开台、未交班、备用金、现金支出、进货、冰块水果、维修、其他、应有现金、实点现金、交班后补记、交班记录 |
| 今日订单 | 今日订单、订单、退单、赠送、退款、已退、已反结账、结清后、结清前、优惠 |
| 工作台 | 本班、未开班、11月29日 未交班 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

- 新页面 `views/shop/settings/index.vue`（门店设置，类名前缀 `st-`）：照定稿 V2_AdminSettings 的版式，这一步只放做得出来的：标题"门店设置"；一张卡片"交班"：一行"固定备用金"（¥ 输入框，0 到 10 万元，最多两位小数），不写说明小字；一个银色主按钮"保存"。店名、地址、营业时间、收款、打印机这些等对应功能做了再加，这一步不放空架子。
- `router/modules/remaining.ts`：`/shop` 下加 `settings`。
- `views/shop/ShopLayout.vue`：导航加"门店设置"，只给店主（`me.owner`）。
- `api/bar/index.ts`：加 `getShopSetting`、`saveShopSetting`；`PerfMonth` 类型跟着 4.2 改。
- `views/shop/commission/index.vue`：提成表有反结账冲回时多显示一列"反结账冲回"（业绩和提成），没有就不显示，合计照旧对得上；"退款扣回明细"里反结账的行原因写"反结账"；`from/to` 换成新字段。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`）

- `sql(q)`：从 `schema.test.mjs` 挪过来共用（用本机库的账号跑一句 SQL，只在测试自己建的店里改数）。
- `rid()`：生成操作编号。
- `bizToday()`：跟后端同一个规则算"现在往前推 6 小时的日期"。
- `setShiftBizDate(shop, shiftId, date)`：把某一班的营业日改成某一天（营业日的测试用，不用等到第二天）。
- `setSettleBizDate(shop, settleId, date)`：把某一条结清记录的营业日改成某一天（跨月反结账的测试用）。
- `currentShiftId(who)`：取进行中那一班的编号（交班、改备用金要带）。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `bar-autoshift.test.mjs`（WP2） | ① 店主设固定备用金 500，服务员开台 → 自动开班，备用金 500、`autoAction` 是"开台"、开班人是阿杰、营业日对。② 没有班时这些失败的操作都不开班：给已开台的桌开台、给已结清的桌开台、出码再取消、收款填多了、退款退多了、换到有人的桌。③（按第 1 问的答案）点单、退单、赠送、0 元单结清、反结账在没有班时会开班，记下动作；记现金支出报 `SHIFT_NOT_OPEN`；撤台、存酒（开通了）不开班，记录上没有班次、营业日对。④ 开班人人能点：没任何权限的服务员能开班；不填备用金用固定的、填了用填的，填的不一样时改动记录里有"开班"那一行；已经开了再开报错；五个人同时点只开一班。⑤ **没有班时的并发**：先留两张上一班没结的单，交班；然后同时发 5 个开台（5 张空桌）、2 个给留下的单点单、2 个现金收款、1 个赠送，全部成功、没人报错，只开出一班；交班再来一遍，连跑三遍。⑥ 模拟到账时没有班：开班人是出码的人。⑦ B 店的固定备用金不影响 A 店 |
| `bar-float-expense.test.mjs`（WP2） | ① 开班后有交班权限的收银改不了备用金，店主能改；每次改都有记录（从多少到多少、谁、几点），交班单上有；带旧班的编号改报 `SHIFT_CHANGED`。② 服务员能记现金支出；类别必填、备注可不填；金额、类别填错的存不进；没有进行中的班报 `SHIFT_NOT_OPEN`。③ 服务员删不了收银记的，能删自己的；店主能删任何人的；删掉的还在列表里、写着谁几点删的、不算进应有现金；删过的再删报 `SHIFT_EXPENSE_REMOVED`；两个请求同时删同一笔，只成功一个。④ 没有交班权限的人在 `current` 里只看得到自己记的；有交班权限的看全部。⑤ 开通记账的店，记账里只算没删的现金支出；小结"跟平时比"也不算删掉的。⑥ 同一个 `requestId` 记两次只有一笔 |
| `bar-shift-amend.test.mjs`（WP2） | ① 交班时实点现金填成 365（应有 3650）→ 店主改成 3650：现金差额变 0，交班单里多一行改动，实收、单数、业绩这些数不变。② 店主改交了的班的备用金：应有现金、差额跟着变。③ 店主给交了的班补记一笔现金支出、删一笔：应有现金、差额跟着变；开通记账的店那一天的支出跟着变。④ 收银、服务员都改不了交了的班。⑤ 对进行中的班调 `amend` 报 `SHIFT_NOT_CLOSED`。⑥ B 店改不了 A 店的班 |
| `bar-shift-report.test.mjs`（WP2） | ① 一晚的账：打折、减免、抹零分开列（各几单、多少钱、谁给的），三样加起来等于原来的"优惠"。②（按第 2 问的答案）点过酒又全退掉再撤台的单，"其中整单作废"算一单；没点过酒的撤台不算；退单的份数、金额跟没撤台时一样（不重复算钱）。③ 未结逐张列，金额等于各桌还差的；反结账中的单也列。④ 退单、赠送、退款逐条带原因。⑤ 存取酒：开通存酒的店，这一班存了几瓶、取了几次、谁做的都在交班单的 `parts` 里；没开通的店交班单上没有这一块。⑥ 交班记录：开着班也能翻；连交 25 班，第一页 20、第二页 5，不重不漏。⑦ 只开了"看全店的数"的人按编号取不到进行中那一班的账；有交班权限的能；交了的两种都能看。⑧ 带旧班的编号交班报 `SHIFT_CHANGED`，新开的班不受影响。⑨ 交了的班里结的单后来被反结账，看那一班时 `laterReopens` 里有 |
| `bar-clear.test.mjs`（WP1） | ① 收齐后单子已结账，桌子还占着（`settled = true`）；清台后空出来；清两次不报错；没结清的清不了。② 没清台再点：这张桌接一张新单（从 `open-list` 按桌找到），旧单还是已结账、已清台；两个人同时在这张桌再点，只多出一张新单，另一个收到 `ORDER_TABLE_CHANGED`。③ 已结清的桌直接开台被拦（`ORDER_TABLE_SETTLED`）；清台后才能开。④ 结清并清台：现金一步、扫码带开关到账时、0 元单结清，桌子都马上空；扫码带了开关但这一笔没收齐的，不清。⑤ 换不到已结清的桌；并不进已结清的单。⑥ 结清了还没清台，工作台业绩、交班单已经算上。⑦ 已结清没清台的单照样能出品 |
| `bar-reopen.test.mjs`（WP1） | ① 权限：这一班还开着，店主、有退款权限的能反结账，没有的报 `REOPEN_DENIED`；交了班之后有退款权限的报 `REOPEN_OWNER_ONLY`，店主能；没结清的报 `ORDER_NOT_SETTLED`；五个人同时点只成功一次。② 反结账后：收过钱也能改手动优惠（权限照查）、能用和取消预设优惠（这一条要 WP3 的改动，联调时跑）；能退单赠送；从结账页补单的那一轮直接算出品、不在待出品里，桌台详情上加单的那一轮照常在待出品里；不是反结账的单传 `backfill` 报错；改少了先退款才能结清（`PAY_OVERPAID`）；收款收齐自动结清；不能换桌、并台、撤台。③ 还占着桌的单反结账后还在这张桌；已经清台、桌上有新单的，反结账后不占桌，新单不受影响，重新结清也不回桌。④ 3.0.5 那个例子的每个数：原来那一班（交了）的交班单不变、那天的业绩提成单数不变；反结账那一班记差额、交班单有反结账记录；工作台业绩和提成表一致。⑤ **提成表各列**：反结账、什么都不改、再结清：每人单数、指定酒款份数、规则页本月份数、提成合计都跟反结账前一样；冲回的业绩和提成在新的两栏里，明细里有反结账冲回的行。⑥ 结清后退过款的单报 `REOPEN_HAS_REFUND`。⑦ 优惠用量：反结账再结清只算一次。⑧ **跨月**：用 `setSettleBizDate`、`setShiftBizDate` 把结清放到上个月最后一天并交班，这个月反结账再结清：上个月那张提成表不变，这个月的表里有冲回和新结清。⑨ 结清和重新结清之间改了提成规则：重新结清仍按第一次结清那一刻的规则算。⑩ 今日订单：原来那天一行（标已反结账）；反结账那天两行（−、+），顶上单数、金额对 |
| `bar-bizday.test.mjs`（WP3） | 用 `setShiftBizDate` 把进行中那一班的营业日改到前几天：① 这时收的钱、结的单、点的酒，工作台的今天、今日订单（不带日期）、本班业绩、出品的今天、记账的今天、业绩排行的今天，都算在那一天。② 改到上个月最后一天：进上个月的提成表、记账月份。③ 营业日早于"现在往前推 6 小时"→ `overdue = true`；交班后再开台，新开的班营业日是 `bizToday()`。④ 只在某个星期几能用的优惠，按营业日的星期几判断。⑤ 存一瓶 30 天的：到期日 = 那一班的营业日 + 30；交班后"还剩几天"按今天的营业日。⑥ 小结：今天的营业日有交过的班、现在没班，才给今天的。⑦ 今日订单带日期能往前翻 7 天，再往前报错；B 店看不到。⑧ 本周从周一、本月从 1 号（按营业日） |
| `bar-dedupe.test.mjs`（WP1） | 收现金、退款、退单、赠送、点单：同一个 `requestId` 发两次，只做一次、第二次回同一个结果；同一个编号五个请求同时发，只做一次；不同编号照常各做各的；同一个编号换了参数（退另一笔、换金额）报 `REQUEST_ID_REUSED`；出码再取消、再出码（新编号）是一笔新的等待支付 |
| `config.test.mjs`（WP1） | 3.0.9 第 5 步那四样 |

`bar-pay.test.mjs`（WP1）里再加一条：出码后选支付宝、客人付了 → 记成支付宝，交班单、老板工作台的支付宝有数。

`isolation.test.mjs`（WP2）补：B 店看不到 A 店的门店设置、改不了；B 店清不了 A 店的台、反结账不了 A 店的单；B 店拿 A 店已结清的单号点单报"单子不存在"，A 店那张桌上没有多出新单；两家店用同一个 `requestId` 各收各的；B 店的今日订单、退单赠送退款明细里没有 A 店的；B 店删不了 A 店的现金支出、看不到 A 店的改动记录、改不了 A 店交了的班；A 店的交班单里没有 B 店的存取酒。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `bar-shift.test.mjs`（WP2） | 没人点开班自动开 | 多查 `autoAction` 是"开台"、备用金是固定备用金（没设是 0） |
| 同上 | 开班要有交班权限 | 改成服务员也能开；"五个人同时点只开一班""已经开了不能再开""备用金不能是负数、不能带小数"照留 |
| 同上 | 一晚的账 | 服务员能记现金支出；记的时候带类别；改备用金换成店主、带 `shiftId`；删掉的那笔还在 `expenses` 里、写着删了；`discountAmount` 照旧 1360，另查 `rateAmount = 1360` |
| 同上 | 交班 | 带 `shiftId`；交班记录的取法跟着改（`beforeId`）；"没有进行中的班，记不了支出"照留 |
| `bar-staff.test.mjs`（WP2） | 没给权限的事一样都做不了（含开班） | 开班拿掉（人人能开），换成"改备用金"做不了；交班带 `shiftId` |
| `bar-wine.test.mjs`（WP2） | — | 照理不用改；存取酒多了班次和营业日，跑一遍看 |
| `bar-pay.test.mjs`（WP1） | 收齐自动关单，桌子空出来 | 改成：收齐后已结账、桌子还占着（在 `open-list` 里，`settled = true`），清台后同一张桌能再开 |
| 同上 | 结清之后什么都不能再动 | "点单"那一句改成：已经清了台的单点不了；还占着桌的单再点会接新单（这一种挪到 `bar-clear` 测） |
| `bar-order.test.mjs`、`bar-ordering.test.mjs`、`bar-adjust.test.mjs`（WP1） | — | `place` 出参没变，照理不用改；结清后桌子不空、同一张桌再开台会被拦，哪条红了逐条看 |
| `bar-ledger.test.mjs`（WP3） | 交班时记的现金支出自动进账 | 记现金支出带类别 |
| `bar-perf.test.mjs`（WP3） | 工作台上我的业绩 | 数不变（都在同一班里），多查 `perf/mine` 的 `shift` |
| `bar-output.test.mjs`、`bar-digest.test.mjs`（WP3） | 交班 | 交班带 `shiftId`（先用 `currentShiftId` 取） |
| `bar-promo.test.mjs`（WP3） | — | 照理不用改，跑一遍看 |

以上"跑一遍看"的，哪条红了逐条看是规矩变了还是改错了，规矩变了的照上面这样改，并写进完成记录。

### 7.4 跑法和怎么算过

- 先在数据库副本上跑通 013–018，再在本机库跑；`node --test tests/` 全过，连跑两遍都过（有好几条是并发的）。
- 新加的测试约 70 条，加上原来的 123 条。
- 测试全过以后，Claude 用店主（erlou）、调酒师（xiaozhou）、服务员（ajie）三个账号，在手机、平板、电脑三种尺寸，把下面这一晚点一遍：服务员开班（固定备用金）→ 开台点单 → 先付后喝的桌收款后"已结清"、再点"加单"接新单 → 先喝后结的桌在确认面板里"结清并清台" → 收款码选支付宝 → 现金确认面板 → 退单赠送退款 → 服务员记现金支出、删自己的 → 店主改备用金 → 反结账一张（没交班时调酒师做、交班后店主做）→ 今日订单四个切换、往前翻 → 交班（逐张未结、明细）→ 店主改交了的班的实点现金 → 交班记录。截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的完成记录。

## 8. 对后面 B–E 的影响、留的口子

**定稿跟草稿不一样、B–E 的方案要跟着对一下的几处**（B–E 的方案都是照 A 草稿写的）：

| 哪里 | 草稿 | 定稿 | 牵动谁 |
| --- | --- | --- | --- |
| 自动开班的范围 | 现金支出、撤台、存取酒延期作废也自动开 | 推荐不开（待用户定，第 1 问）：现金支出没班报"先开班"；撤台、存取酒用 `holdIfOpen()` | E 的"记一笔勾钱箱现金"（直接调核心的现金支出）碰到没班要提示先开班；E 的存酒编辑、撤销取酒跟着用 `holdIfOpen()`（E 方案第 10 节第 13 条已经留了这个口子） |
| 按住班次 | `hold(动作)` 一种 | `hold(动作)`、`hold(动作, 开班人)`、`holdIfOpen()`、`requireOpen()` 四个；返回 `Held(id, bizDate)` 不变 | B、C、D、E 里写 `hold(...)` 的地方照 3.0.2 的表选 |
| 开台碰上已结清的桌 | 顺手清台再开 | 拦住，报"A3 已结清，先清台" | C 的套餐点单、E 的"已结清的桌直接存酒"照这个来 |
| 结清后清台 | 结账页一个记在设备上的小开关 | 一步到位的"结清并清台"按钮：确认面板里正好收齐时才有 | C 的团购券确认面板（C 方案 5.4 节第 7 步写的"结清后清台的开关"）改成同样的按钮 |
| 反结账 | 结清后退过款的也能反结账（`refund_before`） | 结清后退过款的不能反结账，`refund_before` 删了 | C 的"团购券退款要先反结账再退"碰到结清后已经退过别的钱的单，反结账会被拦，C 要另说；D 的冲红公式里"减掉 S 之后已经扣掉的"在 A 里恒为 0，照写不影响 |
| 补单 | 反结账中的单下单一律算已出品 | 只有带 `backfill: true` 的那一轮算 | D 的"反结账中退已出品那一轮"照这个分 |
| `place` 出参 | 改成 `{batchId, orderId}` | 不改，还是这一轮的编号 | 写测试、前端的照旧用 |
| 交班单里模块的一块 | 核心交班单里一个存酒专用的 `wine` 字段 | 通用的 `parts`（`Part {module, title, cells, rows}`） | E 的 `BarWineShiftPart` 照通用格式填；C 选"直接加进核心交班单"不受影响 |
| 交班、改备用金 | 不带班次编号 | 带 `shiftId` | 写测试的照带 |
| 交班后改账 | 没做 | 店主能改交了的班的实点现金、备用金、现金支出（3.0.7） | E 的记账页"删"按钮：交了的班的现金支出，店主能删 |
| 现金支出类别常量 | 在记账的 `BarLedgerService` | 在核心的 `BarCashExpenseDO` | E 引用核心的 |
| 补老数据 | 写在 014、015 里，跑一次 | 单独的 `018_backfill_a.sql`，只补空的，联调时才放进去 | B–E 的脚本号从 019 往后排；B–E 自己的补老数据也照这个写法 |

**B 权限和员工**：

- "看全店的数"拆成"看营业数""看账和提成"以后，交班记录、交了的交班单、今日订单顶上的合计、`day-log` 要换成新开关；这一步都还用 `canShift`/`canSeeShop`，改的地方集中在 `BarShiftController.requireView` 和今日订单。
- "每人卖了多少"收进业绩和提成模块：这一步把店员"我的业绩"改成本班，但还没按模块藏；B 照收费表收。
- 赠送每班上限（第 10 题）：赠送记录已经有班次、有人，按"这一班、这个人"加起来就是；这一步没改赠送的拦法。
- 反结账以后要单独一个开关的话，只改 `BarPermService.requireReopen`。
- 岗位只补一次（1f-10）这一步做了，B 做"默认选权限最少的岗位"时不用再管补岗位；B 改新店自带岗位的样子，改 `seedPositionsOnce` 里传进去的那一段。

**C 团购项目**：结清记录现在有打折、减免、抹零三样让利；C 要加"团购差额"时给 `bar_order_settle` 加一栏、交班单加一格，照这一步的写法加。团购券"只能整张退"加在 `BarPayService.refund`；交班单按平台列，直接加进核心的交班单或者用 `parts`。

**D 优惠、出品、业绩**：

- 欢乐时光按下单时间：每一轮下单已经有营业日和下单时间，`BarPromoService.inTime` 已经改成收"营业日 + 钟点"，D 按每一轮传。
- 按分类打折的预设优惠，在单上本来就记成减免，所以 A 的交班单把它算在"减免"里（评审提的）。A 不另加标记：D 要做"交班单分开列预设和手动""按分类打折只摊到打了折的那几杯"，会给结清记录加 `promo_off` 把预设优惠让的钱单独拿出来（D 方案已经这样写了），到时候一起归。
- 每条优惠在交班单上用了几次：结清记录里有 `promo_id`，正负一加就是。
- 退款勾退哪几杯、只扣点这几杯的人：退款已经挂到"哪一次结清"，结清的样子里有每一样酒和谁点的，D 加一张退款明细表就能按杯扣。
- 出品能翻以前的日子、班次、月份：每一轮下单已经有营业日和班次，D 只做界面和接口参数。本班出品按下单班次这一步已经做了（3c-8 的数据部分）。
- "出品后退单列"：D 给退单记录加"出品后"标记，交班单的退单明细里加一列就行。反结账时退掉的酒怎么算，A 定的是照 3c-3（例外 ⑦），D 做完以后已出品的退掉照算出品。
- 优惠记在每次改的人头上（1d-5）：这一步结清记录照旧只记最后改的人，D 改的时候结清记录要跟着拆。

**E 存酒、记账、小结**：

- "记一笔"勾"钱从钱箱拿的"：直接调这一步的现金支出（带类别）；记账里把现金支出按类别归，不再单列"现金支出"一类。没班时现金支出报"先开班"（按第 1 问的答案）。
- 第一个月从开始用那天摊：第一笔收款的营业日 = `bar_payment` 里最早的 `biz_date`。
- 零散开销删掉留痕：照这一步现金支出的 `removed_by`、`removed_at` 写法（用"改到几行"防两个人同时删）。
- 存酒的默认天数、过期要店主延期、报对手机号：建立在这一步改好的"今天的营业日"上。
- 小结"比到同一钟点、按记账天数平均"：用这一步的营业日区间；"平时"不算删掉的现金支出。

**第 2 批（真收款、扫码点单）**：收款码的微信、支付宝由通道的到账通知说了算；"结清并清台"记在那一笔收款上，真到账通知照样能用；到账时按住班次用 `hold("到账", 收款人)`，不依赖登录的人；`request_id` 那一套可以直接拿来防通道重复通知；客人扫码下单要"按桌下单"时，复用这一步"已结清的桌接新单"的那段；码过期（1d-14）在那时做。

**定稿门店设置里的"营业日 06:00"**：以后做门店设置的完整页面时，把 `BarBizDayService.CUT_HOUR` 换成读 `bar_shop_setting` 的一栏。

**文档**：A 做完以后回写 05 的 A 完成记录、CLAUDE.md 里的"要记住的几件事"（营业日、结清记录、三种按住班次、清台、反结账、交班后改账、`.env.local` 里的 `BAR_FAKE_PAY`）、02 第 2.1 节第 6 步（收齐后要清台）和第 2.4 节（营业日的定法、交班后改账能改哪些）。13 处文档改正在"收尾"一步统一做。

## 9. 工作包划分

**动手前**：`bash 代码/scripts/backup-db.sh` 备份数据库；代码整份拷一份到项目外的备份文件夹（`rsync` 跳过 `node_modules`、`target`、`dist`）；`代码/.env.local` 另外备份一份（权限 600）。按用户的规矩，不存版本（不 `git commit`），除非用户说。第 0.1 节两问要在 WP1、WP2 写到那几处之前问完。

**顺序**：WP0 先做完 → WP1、WP2、WP3、WP4-0、WP5 可以同时写 → WP4a、WP4b 在 WP4-0 之后同时写 → 联调 → 点一遍。WP1–3 的新测试大多要几个包的改动都在才能过，所以测试在联调时一起跑；各包写完先保证能编译。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| WP0 地基 | 数据库脚本、数据对象、新的几个核心类、错误码、权限的两个新方法、测试帮手 | `backend/sql/bar/013_shop_setting.sql`、`014_biz_date.sql`、`015_order_settle.sql`、`016_shift_trace.sql`、`017_request_id.sql`；`backend/sql/bar-later/018_backfill_a.sql`；`dal/dataobject/` 下 `BarShiftDO`、`BarOrderDO`、`BarPaymentDO`、`BarRefundDO`、`BarOrderAdjustDO`、`BarOrderBatchDO`、`BarCashExpenseDO`、`BarWineLogDO`、`BarLedgerExpenseDO`，新的 `BarOrderSettleDO`、`BarShopSettingDO`、`BarShiftChangeLogDO`；`dal/mysql/` 下新的 `BarOrderSettleMapper`、`BarShopSettingMapper`、`BarShiftChangeLogMapper`；`enums/ErrorCodeConstants.java`；`service/` 下新的 `BarBizDayService`、`BarShopSettingService`、`BarSettleService`、`BarShiftReportHook`，改 `BarShiftLock`（3.0.2 的四个方法，老的 `hold()` 先留着转调）、`BarPermService`；`tests/lib.mjs` | 无。交付标准：能编译；013–017 在副本库和本机库都跑通；018 在副本库上跑过、按 2.3 核对过、跑第二遍行数不变；原来 123 条测试照样全过 |
| WP1 收银 | 清台、反结账、结清记录的写入、收款码选支付宝、结清并清台、防重复、模拟到账、今日订单接口、正式环境关掉模拟 | `service/BarOrderService.java`、`service/BarPayService.java`、`service/BarAdjustService.java`；`controller/admin/order/BarOrderController.java`、`controller/admin/pay/BarPayController.java`；`backend/yudao-server/src/main/resources/application.yaml`、`application-local.yaml`；`scripts/start-backend.sh`、`scripts/setup-local.mjs`、`scripts/seed-demo.mjs`；`代码/.env.local`（加一行）；`代码/说明.md`；测试 `bar-clear`、`bar-reopen`、`bar-dedupe`、`config`（新），`bar-pay`、`bar-order`、`bar-ordering`、`bar-adjust`（改） | WP0 |
| WP2 交班 | 开班、备用金、现金支出、交班单、交班记录、交班后改账、门店设置接口、岗位只补一次、存取酒记班次和进交班单 | `service/BarShiftService.java`、`service/BarStaffService.java`、`service/BarWineService.java`，新的 `service/BarWineShiftPart.java`；`controller/admin/shift/BarShiftController.java`、`controller/admin/shop/BarShopController.java`、`controller/admin/wine/BarWineController.java`；测试 `bar-autoshift`、`bar-float-expense`、`bar-shift-amend`、`bar-shift-report`（新），`bar-shift`、`bar-staff`、`bar-wine`、`isolation`（改） | WP0。交班单里的"每个人业绩"调 WP3 的 `performanceOfShift`（签名不变）；反结账记录、单数、打折减免抹零从 `BarSettleService`（WP0）读 |
| WP3 营业日和报表 | 工作台、员工页本月业绩、提成、记账、出品、小结、优惠改营业日和结清记录 | `service/BarStatsService.java`、`BarPerfService.java`、`BarLedgerService.java`、`BarOutputService.java`、`BarDigestService.java`、`BarPromoService.java`；`controller/admin/work/BarWorkController.java`、`staff/BarStaffController.java`、`perf/BarPerfController.java`、`ledger/BarLedgerController.java`、`output/BarOutputController.java`、`digest/BarDigestController.java`、`promo/BarPromoController.java`；测试 `bar-bizday`（新），`bar-perf`、`bar-ledger`、`bar-output`、`bar-digest`、`bar-promo`（改） | WP0 |
| WP4-0 商家端共用 | 接口类型和函数、操作编号、营业日、共用样式 | `app/src/api/bar.ts`、`app/src/utils/session.ts`、`app/src/utils/format.ts`、新的 `app/src/utils/rid.ts`、`app/src/App.vue` | 第 4 节的接口约定（不用等后端写完） |
| WP4a 商家端收银页 | 桌台、桌台详情、选桌、点单、结账、今日订单 | `app/src/pages/home/index.vue`、`components/TableDetail.vue`、`components/TablePicker.vue`、`components/ItemAdjust.vue`、`pages/order/index.vue`、`pages/pay/index.vue`、`pages/orders/index.vue` | WP4-0；真点要等 WP1 |
| WP4b 商家端交班和工作台 | 交班页（含交班后改账）、两版工作台 | `app/src/pages/shift/index.vue`、`components/WorkStaff.vue`、`components/WorkBoss.vue` | WP4-0；真点要等 WP2、WP3 |
| WP5 店铺后台 | 门店设置页、提成表多一列 | `admin-web/src/views/shop/settings/index.vue`（新）、`admin-web/src/router/modules/remaining.ts`、`admin-web/src/views/shop/ShopLayout.vue`、`admin-web/src/api/bar/index.ts`、`admin-web/src/views/shop/commission/index.vue` | 第 4 节的接口约定；真点要等 WP2、WP3 |

**联调**（WP1–3 都交了之后，一个人做）：把 `backend/sql/bar-later/018_backfill_a.sql` 挪进 `backend/sql/bar/`；删掉 `BarShiftLock` 里老的 `hold()` 和 `BarStatsService` 里还剩的时间方法，全量编译；`bash scripts/restart-backend.sh --build`（会先跑 018）；`node --test tests/` 连跑两遍；`node scripts/seed-demo.mjs`；再接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **冲红要几处报表同时改对**：业绩、提成（含单数、份数、每款酒）、单数、优惠用量都换成从结清记录算，`BarStatsService` 和 `BarPerfService` 两边要一模一样，任何一处漏改都会让业绩、提成、交班单三边对不上，靠 `bar-reopen` ④⑤⑧ 兜。老单补结清记录用 SQL 现取明细，如果哪张老单结清后明细被动过（照理不会），那张单以后的退款扣回会有几分钱的差。
2. **按住班次的新写法**：评审在本机库上核过死锁的路子，新写法只锁具体那一行、插不进用加锁读重查；`bar-autoshift` ⑤ 连跑三遍兜着。极少数"刚撞键、那一班又刚好被交掉"的情况会重试，试三次都不成报"正在交班，再点一次"。
3. **"到第二天还没交班"从几点算**：定的是"过了第二天早上 6 点"（跟营业日的切法一致）。开到早上 7 点的店，6 点到 7 点会提前看到提醒；嫌早可以改成第二天中午 12 点，只改 `BarBizDayService.overdue` 一处。
4. **结清后退过款的单不能反结账**：是 Claude 为了省事收窄的，钱照样能再退款改对，但这种单上的折扣和酒改不了。用户要是不同意，要另做"带过去的退款"：还差、业绩、提成、冲红四处都要跟着改，量不小。
5. **数据库脚本不能重跑**：MySQL 不支持"列不存在才加"，013–017 中途出错要从备份恢复再跑。所以先在副本库试。018 写成只补空的，可以重跑。
6. **老交班单**里没有这次新加的那几项，页面上就不显示，不补算（补算会让存下来的交班单变样）。
7. **营业日相关的测试靠改数据库**：用 SQL 把测试店那一班、那一条结清记录的营业日改到前几天来模拟"过了半夜、过了一天、跨月"，不是真等时间过去；改的只是测试自己建的店。
8. **服务器时区**：营业日按服务器的时间算，上线时服务器要设北京时间（`说明.md` 上线清单里已经有这一条）。
9. **商家端改动面大**（15 个页面和组件），交班页几乎重写，结账页多了反结账的样子。每一屏都要照 06 的减法规矩查一遍：交班单的格子从 6 个变成 8 到 9 个，明细都收进"点开才展开"里；反结账中的结账页能点的东西多，要在手机上看实际效果再收。
10. **按分类打折的预设优惠**在 A 的交班单上算在"减免"里，D 做完才归到预设优惠（第 8 节）。演示店的"欢乐时光"就是这种，A 点一遍时会看到。

## 11. Claude 定的、A 做完请用户过目的

照 1d 到 4c 的办法，A 做完后把这张表拿给用户一条一条看。反结账的九条例外见 3.0.4 那张表（① 到 ⑨），这里不重复。

| # | 做法 | 为什么 |
| --- | --- | --- |
| 1 | 反结账的九条例外（3.0.4 表 ① 到 ⑨），其中第 ⑧ 条"结清后退过款的单不能反结账"是收窄了你定的规矩 | 见 3.0.4 |
| 2 | 一班的营业日 = 开班那一刻往前推 6 小时的日期；"今天" = 进行中那一班的营业日，没班时按现在往前推 6 小时 | 照现在的 6 点和定稿门店设置的"06:00" |
| 3 | 过了第二天早上 6 点还没交班就提醒 | 跟营业日的切法一致 |
| 4 | 手动开班填的备用金跟固定的不一样，交班单上记一行"开班 ¥500 → ¥0" | 堵"开班时填 0、交班时拿走多出来的"这个口子 |
| 5 | 交班后店主能改的是实点现金、备用金、现金支出（补记、删），单子上的错走反结账 | 照你定的"交班后只有老板能改，改了留痕"，具体哪几样是 Claude 定的 |
| 6 | 没有交班权限的人在交班页只看得到自己记的现金支出 | 现在没交班权限的人看不到这一班的钱 |
| 7 | 现金支出删了不真删，划线写谁几点删的 | 你定的"删掉的划线写谁几点删的" |
| 8 | "结清并清台"只在这一笔正好收齐时出现，在收款确认面板、0 元结清旁、出码那一屏；不记在设备上 | 防止有人开了忘了关，悄悄回到"收齐就空" |
| 9 | 打烊后已结清没清台的桌留到第二天，点进去清台再开；没做"交班页一键清台"，要不要加请你定 | 一键清台是新做法；交班时自动清台在一天多班的店会把还坐着客人的桌清掉 |
| 10 | 收款码默认上次选的微信或支付宝（记在这台设备上） | 少点一下 |
| 11 | 岗位删光了不再自动补回三个 | 删掉的"店长全开"不会自己复活 |
| 12 | 今日订单往回翻的日子，合计会随后来的退款变 | "只减结清后的退款"本来的样子 |
| 13 | 同一个操作编号只做一次；换了参数报错 | 防连点两下退两次钱 |
| 14 | 门店设置页这一步只放固定备用金 | 别的设置等对应功能做了再放，不放空架子 |
| 15 | 按分类打折的预设优惠在交班单上暂时算在"减免"里，D 做完归到预设优惠 | 见第 10 节第 10 条 |

## 12. 评审意见的处理

两路评审：评审一（11 条，看跟用户定的规矩对不对得上）、评审二（22 条，看代码、并发和数据）。每一条都去代码、文档里核过。

### 评审一

| # | 意见 | 核实 | 处理 |
| --- | --- | --- | --- |
| 1 | 必须改：开台碰上已结清的桌会悄悄清台，跟"点清台才空"冲突 | 对。03 第 118 行用户定的是"店员点清台才空"，草稿让没刷新的手机能绕过去 | 照改：拦住，报"A3 已结清，先清台"（3.0.3）；接新单只留"加单"这一条路；`bar-clear` ③ 改成被拦、清台后才能开；草稿里"先不加锁查、再按编号锁"那段删了。"第二天还挂着已结清的桌"不靠开台解决，"交班页一键清台"作为新做法列进第 11 节第 9 条请用户定 |
| 2 | 必须改：自动开班多了五种，超出"开台、收款这些" | 对。03 第 117 行；现在的代码只有记现金支出要先有班，撤台、点单、存取酒都不开班 | 照改：列为开工前第 1 问（0.1），按评审的推荐写：点单、反结账开；现金支出要先有班；撤台、存取酒有班记班、没班不开。代码上改成三种按法（3.0.2），答案不一样只换调用；`bar-autoshift` ③ 按答案测 |
| 3 | 必须改："作废"的意思是猜的，按草稿算法会跟退单重复算钱 | 对。02 第 2.4 节的交班单清单里没有"退单"；撤台前必须先把酒退光（1e-12），作废金额早就在退单里 | 照改：列为开工前第 2 问；默认按推荐：退单照旧单列，"其中整单作废 N 单"只数单数，写在退单下面一行；`cancelAmount` 删掉 |
| 4 | 建议改：1f-44 交班后改账只做了反结账，点错的实点现金还改不了 | 对。02 第 2.4 节三处细节第 3 条、03 第 31 行、规矩清单第三部分（1f-44、4a-18） | 照改：店主能改交了的班的实点现金、备用金、补记和删现金支出，留痕，现金那一块重算（3.0.7），放进 WP2，新加 `bar-shift-amend`；`bar-float-expense` ① 里"交班后谁都改不了"那句删了。编排给的"1f-44 只指反结账"不是用户的话，照用户定的原话做 |
| 5 | 建议改：反结账放开的几条规矩没逐条列，出品口径没点明 | 对 | 照改：3.0.4 里写成九条例外的表（标明是第二部分哪条的例外、为什么），合进第 11 节第 1 条；出品挑了"不跟改的那天走，照 3c-3 从下单那天扣"（例外 ⑦） |
| 6 | 建议改："结清后清台"做成了记在设备上的常开开关 | 对。用户定的是"结账时可以一步结清并清台" | 照改：做成一步到位的"结清并清台"按钮（确认面板里正好收齐时、0 元结清旁、出码那一屏只管这一笔），不记在设备上（3.0.3、5.4） |
| 7 | 小问题：几处用词不合 06 | 对 | 照改：①今日订单四段"订单 · 退单 · 赠送 · 退款"，交班页明细同样分"退单""赠送"；②门店设置去掉"自动开班时使用"那行小字；③"11月29日 未交班"；④交班页、两版工作台上那几句整句提示删掉或换成"未开班"（5.6、5.7） |
| 8 | 小问题："某一天的合计跟这一天的业绩对得上"不成立 | 对。结清行减的是之后不管哪天的退款，业绩按退款那天扣 | 照改：删掉这句和对应的测试；写明往回翻的日子合计会随后来的退款变（3.0.5，第 11 节第 12 条） |
| 9 | 小问题：没有交班权限的人能看到别人记的现金支出 | 对。第二部分"没开交班的人只看得到几点开的班" | 照改：没有交班权限的人只回、只显示自己记的（4.2、5.6），加测试 |
| 10 | 小问题：结账页太挤 | 对。06 第 1.5 节 | 照改：退单、赠送、退款原因、反结账记录收进"明细"，点开才展开；平时不常驻（5.4） |
| 11 | 小问题：核心交班单里有存酒专用字段 | 对。"核心固定，模块独立" | 照改：交班单只留通用的 `parts`，存酒按通用格式填（3.2） |

### 评审二

| # | 意见 | 核实 | 处理 |
| --- | --- | --- | --- |
| 1 | 必须改：`hold()` 先加锁查、查不到再插，没班时并发会死锁 | 对。本机库查过是 REPEATABLE-READ，那句查询 EXPLAIN 走 `uk_tenant_open`、按店铺扫；现有并发测试碰不到 | 照改：3.0.2 的新写法（普通读 → 按编号加锁；没有就直接插，撞键用唯一索引等值加锁读；凡重查都用加锁读）；`bar-autoshift` ⑤ 加没班时的并发，连跑三遍 |
| 2 | 必须改：结清后退过款的单一反结账就显示"还差"，店员会再收一次 | 对。`BarPayService.quote` 里进行中的单 还差 = 应收 −（收到的 − 所有退款），结清后退的也在里面 | 选了评审给的"更省事"那条：结清后退过款的单不能反结账（3.0.4，Claude 定，第 11 节第 1 条、第 10 节第 4 条）；`refund_before` 删了；测试改成"被拦"。没选"带过去的退款"算法，是因为它要改还差、业绩、提成、冲红四处，正是这一步最容易出错的地方 |
| 3 | 必须改：提成表的冲红只冲了钱，单数、份数会翻倍 | 对。`BarPerfService.sheet` 给每人单数、`fixedQuantity`、`products` 都加；`BarStatsService` 每人 `orderCount` 也加 | 照改：V 把 S 给的单数、指定酒款份数、每款酒份数和提成一起冲；`BarStatsService` 每人单数也冲；明细加反结账冲回的行（3.0.5、3.2）；加 `bar-reopen` ⑤ 和跨月的 ⑧ |
| 4 | 必须改："模拟顾客已付"只治表面，本机那套还开着模拟登录；开关又写进通用启动脚本 | 对。`application.yaml` 默认 `active: local`；`application-local.yaml` 里 `mock-enable: true`、验证码关；底座过滤器注释写着线上一定要关 | 照改：删默认配置；开关挪进 `.env.local`，启动脚本只读 `BAR_FAKE_PAY`、默认 false；不是本机配置开着就拒绝启动；`config.test` 查四样；上线清单补 mock-enable（3.0.9）。属于用户同意直接修的毛病，做完在汇报里说一声 |
| 5 | 必须改：交班、改备用金不认是哪一班 | 对。现在 `close`、`setFloat` 都是对"现在进行中的那一班"做 | 照改：都带 `shiftId`，按编号锁住，不是进行中报 `SHIFT_CHANGED`（3.0.2）；旧测试里的交班都补上 `shiftId`（7.3）；加 `bar-shift-report` ⑧ |
| 6 | 建议改：反结账先查权限后按住，中间那一班可能被交掉 | 对 | 照改：锁单 → 找 S → 按住 → 比 S 的班次和按住的那一班，不够就整个回滚（3.0.4） |
| 7 | 建议改：门店设置在收银事务里插行 | 对。草稿 `get()` 没有就插，`setFeeRate` 那种重查用的是普通读 | 照改：`fixedFloat()`、`get()` 只读，缺行当默认值；插行只在店主保存、第一次补岗位时，不在收银事务里（3.0.6、3.0.8） |
| 8 | 建议改：反结账期间真点的酒被记成已出品 | 对 | 照改：只有结账页"补单"传 `backfill: true` 的那一轮算已出品，桌台详情的"加单"照常进待出品；后端只在反结账中认；加 `bar_order_batch.backfill`（3.0.4 例外 ⑥）；`bar-reopen` ② 测 |
| 9 | 建议改：自动开班的范围（撤台、存取酒） | 同评审一第 2 条 | 合成开工前第 1 问。两位评审对现金支出的推荐不一样，方案推荐"没班时提示先开班"：现在就是这样，开班现在人人能点，凌晨交完班记一笔也不会开出一个记在昨天的空班 |
| 10 | 建议改：到账通知没有登录的人，开班会因为开班人为空失败 | 对。`bar_shift.opened_by` 不许空 | 照改：`hold(动作, 开班人)`，到账时传这一笔的收款人（3.0.2） |
| 11 | 建议改：老数据回填只跑一次，WP0 到联调之间老代码写的行会漏 | 对。`migrate-db.sh` 每个脚本只执行一次 | 照改：补老数据的语句都写成只补空的，单独放 `018_backfill_a.sql`，WP0 在副本库试过，联调时才放进 `sql/bar/`（2.3） |
| 12 | 建议改：开班时备用金没留痕 | 对 | 照改：手动开班填的跟固定的不一样，记一行"开班"（3.0.2，第 11 节第 4 条） |
| 13 | 小问题：今日订单合计"对得上"不成立 | 同评审一第 8 条 | 照改 |
| 14 | 小问题：`place` 出参改了 `bar-adjust` 会红；缺几条测试 | 对。`bar-adjust` 的 `orderWith`、`bar-ordering` 都拿返回值当这一轮的编号 | 改法不同：`place` 出参不改（前端下完单回桌台页按桌找单，用不着新单号），所以这两个文件不用为这个改。缺的测试照补：别家店拿已结清的单号点单、两家店同一操作编号（`isolation`），同一编号换参数报错、取消后再出码是新的一笔（`bar-dedupe`）；前端每次出码都是新编号 |
| 15 | 小问题：按分类打折的预设优惠会算进"减免" | 对。`BarPromoService` 把它记成减免 | 暂不改：A 照单上记的样子算在减免；D 的方案已经要给结清记录加 `promo_off` 把预设优惠单独拿出来，到时候一起归；现在加标记 D 很可能要拆。写进第 8 节、第 10 节第 10 条、第 11 节第 15 条 |
| 16 | 小问题：作废金额会跟退单重复 | 同评审一第 3 条 | 照改：只数单数，不算金额 |
| 17 | 小问题：两个人同时删现金支出、计数会算进删掉的 | 对。`hasSpendingBefore` 直接数 `bar_cash_expense` | 照改：删用 `UPDATE … WHERE removed_at IS NULL` 看改到几行；交班、记账里所有查现金支出的地方都加"没删的"（小结走记账的方法，跟着就对了）（3.2） |
| 18 | 小问题：多收时 `unpaid` 是负数，桌台页直接相加会算小 | 对。`home/index.vue` 直接加所有的；`WorkBoss` 只加大于 0 的 | 照改：桌台页、店员工作台只加大于 0 的；多收在桌台详情和结账页单独写"多收 ¥X"（5.2、5.7） |
| 19 | 小问题：核心认识了存酒的字段，类别常量在收费的记账里 | 对。`BarLedgerService` 第 49 行 | 照改：`parts`；类别常量挪到 `BarCashExpenseDO`（3.2） |
| 20 | 小问题：开台碰上已结清的桌，锁住旧单后核对不过怎么办 | 草稿的写法确实没交代 | 不再需要：开台改成直接拦住（评审一第 1 条），这段写法删了 |
| 21 | 小问题：反结账中能用预设优惠，改动在 WP3、测试在 WP1 | 对 | 照改（写明）：`BarPromoService` 仍归 WP3（一个文件只归一个包），`bar-reopen` ② 加预设优惠那一条，联调时跑（3.2） |
| 22 | 小问题：结清不清台，第二天一片已结清 | 对 | 不在 A 里加新做法：开台被拦、点进去清台再开；不做"交班时顺手清台"（一天多班的店交班时客人可能还坐着）；"交班页一键清台"列进第 11 节第 9 条请用户定 |
