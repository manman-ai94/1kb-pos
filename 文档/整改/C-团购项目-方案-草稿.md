# 整改 C：团购项目 · 实现方案

> 2026-11-30 Claude 起草。依据：`文档/05-开发文档.md` 第 5 节"过目规矩"第 6、7 条和"整改计划"C 那一行，第 3、4 节；`文档/规矩清单-2026-11-29.md` 第一部分第 6、7 题（含"调研结果"），第二部分"团购券按记的金额全额算收入"那一组，第四部分"点现金、团购券先确认金额"，第七部分第 6、7 题的两条"现在写得不准"，第八部分 1d-8、1d-11、1d-21、1d-22、1d-补2、1e-19、1e-20、1f-12、1f-38、3b-5、3b-6、4a-23、4a-24 的原话；`文档/03-决策记录.md` 第 121 行（第 6、7 条的决定）；`文档/02-系统设计.md` 第 2.1、2.4、2.5、2.6 节；`文档/06-设计规范.md` 第 1.5、1.6、1.7 节；`reports/团购验券做法调研.md` 最后一节"给 1Kb 的建议"；整改 A 的方案（`文档/整改/A-收银和交班-方案.md`，2026-11-30 16:47 那一版）。
> 读的代码是改动前的备份 `备份/整改前-2026-11-30/代码`。C 在 A 做完之后写，下面凡是说"A 的"，指 A 方案里写定的类、表、方法（`bar_order_settle`、`BarSettleService`、`hold(动作)`、`requestId`、`clearTable`、反结账等）。写这份时 B 的方案还没出来，跟 B 有关的地方写成"用 B 定下的那一道"。
> 只写怎么做，不改代码。凡是 Claude 自己定、用户没定过的做法，标"（Claude 定）"。规矩清单的编号（比如 1d-8）指清单第八部分那一条。

## 0. 先说结论

- **放哪**：团购项目放**免费核心**（Claude 定）。05 第 4 节的收费表里没写它；它是免费的"结账收款"（"现金等手动记"）和"酒单"的一部分，而且它是堵"把现金记成团购券"这个口子的，做成收费的话，没开通的店口子还开着。调研报告也建议以后接上平台核销同样不单独收钱。
- **数据**：团购项目**单独一张表** `bar_groupon`，套餐和代金券都在里面，每一条只属于一个平台（美团或抖音）。店铺后台在**酒单页里加一类"团购"**来建，照用户说的"在酒单里建团购项目"（Claude 定：放酒单页，数据不跟酒水混在一张表里）。
- **套餐进单**：单上一行"套餐"带钱（团购价 × 份数），下面几行"杯"不带钱、只管出品。管钱的（应收、业绩、提成）只看套餐那一行；管活的（待出品、吧台、出品统计）只看下面那几杯。
- **应收的算法改一处**：团购套餐**不参加打折、减免、抹零、预设优惠**；代金券的"团购优惠"（券面 − 售价）最后减，不看折扣权限（Claude 定前半句，后半句是用户定的）。
- **收券**：新接口 `/bar/pay/groupon`。结账页点"团购券"出一个面板：选美团或抖音 → 点单上的套餐或店里的代金券（没建的点"手填"）→ 金额自动带出、张数默认 1 → 券码选填（App 和小程序能调相机扫，网页版只能手输）→ 确认。原来"填个金额就算收到"那条路关掉。
- **退券**：只能整笔退；单子已经结清的，先反结账（A 做的）再退（Claude 定）。退的时候提醒去平台撤销。
- **交班单**：在 A 改过的交班单上加一块：按平台列张数和金额、手填单列、按店员列张数、逐笔明细；格子里多一格"团购优惠"。
- **提成**：提成规则里多一栏"团购套餐每份提多少"（可以填 0）。
- **记账**：算法不用改。收入本来就是收款之和，现在记进来的是团购价、售价，自然就"按客人买券花的钱算"了；只改说明文字。
- **量**：数据库 4 个脚本；后端新 5 个类、改 20 个左右；商家端新 4 个文件、改 9 个；店铺后台新 1 个、改 3 个；测试新 4 个文件约 30 条，改 3 个旧文件。按第 9 节拆成 8 个包，地基包做完以后其余可以同时写。

## 1. 总览：每一条落到哪一节

| # | 要做的 | 依据 | 主要在 |
| --- | --- | --- | --- |
| 1 | 团购项目放免费核心还是收费模块 | 05 第 4 节（没写）；调研"给 1Kb 的建议"第 6 节第 7 条 | 0、8.5 |
| 2 | 老板建团购项目：套餐写清含哪几杯，代金券写几元代几元；每条属于美团或抖音 | 第 6、7 题；03 第 121 行；1d-补2 | 2（030）、3.0.1、3.2（BarGrouponService）、4.1、6.1 |
| 3 | 套餐按团购价卖，点了以后吧台照样按杯做、出品按杯算 | 第 7 题 | 2（031）、3.0.2、3.2（BarOrderService、BarOutputService）、5.2、5.3 |
| 4 | 套餐怎么退单、能不能送 | 第 7 题推出来的（Claude 定） | 3.0.2、3.2（BarAdjustService）、5.3 |
| 5 | 收团购券按券价结清，不用折扣权限；套餐不再被打折 | 第 7 题；03 第 121 行 | 3.0.3、3.2（BarPayService、BarPromoService） |
| 6 | 结账：选平台、点项目、金额自动带出、张数默认 1、券码选填、能扫码；没建项目的记"手填" | 第 6 题；1d-8、1f-12；1d-11（先确认金额） | 3.0.4、4.1、5.4 |
| 7 | 代金券：收入按售价，券面和售价的差记成团购优惠 | 第 6 题"调研结果"；03 第 121 行 | 3.0.4、3.0.6 |
| 8 | 团购券只能整张退，退时提醒去平台撤券 | 第 6 题；1e-19、1e-20 | 3.0.5、5.4 |
| 9 | 交班单按平台列张数和金额，手填单列，再按店员列张数 | 第 6 题；1f-38 | 3.0.8、3.2（BarShiftService）、5.5 |
| 10 | 团购的钱在记账里怎么算，跟第二部分那条对齐 | 第二部分（4a-24、4a-25）；4a-23 | 3.0.6 |
| 11 | 业绩、提成按券价算；套餐的提成在提成规则里单设（可以设 0） | 第 7 题；3b-5、3b-6 | 3.0.7、3.2（BarStatsService、BarPerfService）、6.2 |
| 12 | 收券不用权限、记在动手记的人名下（照旧） | 1d-21、1d-22、1f-12 | 3.0.4 |
| 13 | 不做：团购自动验券（改范围，另外问） | 05 整改计划"不在这一轮" | 8.5 |

清单第七部分对第 6、7 题的两条"现在写得不准"，改的是题面里对"现在"的描述，不影响用户定的做法，这里不另外处理。

## 2. 数据库改动

都放 `代码/backend/sql/bar/`，用 C 的号段 030–039，`bash 代码/scripts/migrate-db.sh` 按文件名顺序执行。照 A 的提醒：`ADD COLUMN` 不能重跑，**执行前先 `bash 代码/scripts/backup-db.sh`**，先在恢复出来的副本库上试跑。

| 文件 | 管什么 |
| --- | --- |
| `030_groupon.sql` | 新表 `bar_groupon`（团购项目） |
| `031_groupon_order.sql` | 订单明细分"普通、套餐、套餐里的一杯"；订单加"团购套餐部分""团购优惠" |
| `032_groupon_payment.sql` | 收款加团购券的几栏；以前记的团购券补成"手填" |
| `033_groupon_report.sql` | A 的结清记录加两栏；提成规则加"团购套餐" |

新表带 `tenant_id`、`creator`、`create_time`、`updater`、`update_time`、`deleted`（照现有表的写法），`tests/schema.test.mjs` 会查。

**030_groupon.sql**

新表 `bar_groupon`（团购项目，核心，不属于任何增值模块）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `platform` | tinyint NOT NULL | 平台：1 美团（含大众点评） 2 抖音 |
| `type` | tinyint NOT NULL | 类型：1 套餐 2 代金券。建好以后不能改（Claude 定） |
| `name` | varchar(16) NOT NULL | 名称，比如"双人特调"。同一个平台里不重名 |
| `price` | int NOT NULL | 套餐：团购价；代金券：售价（客人买券花的钱）。单位：分 |
| `face` | int NULL | 代金券的券面（一张能抵多少），单位：分。套餐是空 |
| `contents` | json NULL | 套餐里有什么，一行一组：`[{qty, productIds:[…], names:[…]}]`。`productIds` 只有一款就是固定的，几款就是"任选"；`names` 是保存时的酒名。代金券是空 |
| `enabled` | bit(1) NOT NULL DEFAULT b'1' | 启用着没有 |
| `sort` | int NOT NULL DEFAULT 0 | 排序，小的在前 |

索引：`KEY idx_tenant (tenant_id)`。

**031_groupon_order.sql**

`bar_order_item`：

| 栏 | 说明 |
| --- | --- |
| `kind tinyint NOT NULL DEFAULT 0`（放 `batch_id` 后面） | 0 普通；1 团购套餐（这一行带钱，不算出品份数）；2 套餐里的一杯（出品用，金额 0） |
| `parent_id bigint NULL` | 套餐里的一杯：属于哪一行套餐 |
| `groupon_id bigint NULL` | 团购套餐那一行：哪个团购项目 |
| `groupon_platform tinyint NULL` | 团购套餐那一行：下单时项目属于哪个平台（抄下来，项目以后改了删了也认得出） |
| `set_qty int NULL`（放 `gift_quantity` 后面） | 套餐里的一杯：每份套餐里有几杯。退几份套餐，这几杯就跟着退几倍 |
| `product_id`（只改说明） | `MODIFY COLUMN product_id bigint NOT NULL COMMENT '哪款商品。团购套餐那一行是 0'` |

`bar_order`：

| 栏 | 说明 |
| --- | --- |
| `groupon_amount int NOT NULL DEFAULT 0`（放 `total_amount` 后面） | 单上团购套餐的合计（退掉的不算），单位：分。这部分不参加打折、减免、抹零。`total_amount` 里照样含它 |
| `groupon_off int NOT NULL DEFAULT 0`（放 `reduce_amount` 后面） | 代金券的团购优惠：抵掉的钱 − 收的钱，单位：分 |

老数据不用补：以前没有套餐，默认值就对。

**032_groupon_payment.sql**

`bar_payment`（只有团购券的收款才填，别的方式都是空）：

| 栏 | 说明 |
| --- | --- |
| `groupon_type tinyint NULL`（放 `method` 后面） | 团购券怎么记的：1 套餐 2 代金券 3 手填 |
| `groupon_platform tinyint NULL` | 1 美团 2 抖音。以前记的团购券是空（不知道） |
| `groupon_id bigint NULL` | 哪个团购项目。手填的是空 |
| `groupon_item_id bigint NULL` | 套餐券：付的是单上哪一行套餐 |
| `groupon_name varchar(16) NULL` | 记的时候项目的名字 |
| `coupon_count int NULL` | 几张券 |
| `coupon_offset int NULL` | 代金券：一共抵掉多少（不超过当时普通酒水还差的钱），单位：分 |
| `coupon_code varchar(500) NULL` | 券码，选填，几张用空格隔开 |

补老数据：`UPDATE bar_payment SET groupon_type = 3, coupon_count = 1 WHERE method = 4 AND groupon_type IS NULL;`（以前记的团购券都算"手填、平台未记"）。

**033_groupon_report.sql**

`bar_order_settle`（A 的 015 建的表，放 `wipe_off` 后面）：

| 栏 | 说明 |
| --- | --- |
| `groupon_amount int NOT NULL DEFAULT 0` | 当时的团购套餐部分 |
| `groupon_off int NOT NULL DEFAULT 0` | 当时的团购优惠。`pay_amount = total_amount − rate_off − reduce_off − wipe_off − groupon_off` |

`bar_commission_rule`（放 `products` 后面）：`groupons json NULL`，团购套餐每份提多少：`[{grouponId, name, platform, amount}]`，`amount` 单位是分。在这里的套餐按份给，不按比例算。老规则是空，等于"没有单设的套餐"。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 团购项目

- 两种：**套餐**（平台上卖的"双人特调 99 元"，到店换几杯酒）和**代金券**（"58 代 100"：客人花 58 买、到店抵 100）。
- 每一条只属于一个平台（Claude 定）。同一个套餐在美团、抖音都卖的，建两条；两边常常价钱不一样，以后接自动核销也是一个平台一个编号。
- 平台只有美团（含大众点评）、抖音两个，照用户定的"选美团或抖音"。快手、小红书这类要不要加"其他"，见第 10 节。
- 套餐的内容：一行一组，每组几杯、哪几款酒。一款就是固定的；几款就是"任选"，点的时候店员挑。
- 限制（Claude 定）：名称 1 到 16 个字，同一个平台不重名；团购价、售价大于 0、最多 10 万元；代金券券面不能低于售价；套餐 1 到 10 组，每组 1 到 20 杯，任选一组最多 20 款、不重复；内容里的酒必须是本店酒单上的；一家店最多 100 条（停用的也算，删掉的不算）。
- 停用：点单页、结账面板里都不出现；已经点在单上的照常结。删除：标记删除，旧单、旧收款上抄着名字，照样显示。
- 酒单上删一款酒时，它要是在没删的团购套餐里，拦住并说出是哪个套餐（Claude 定）。不这么拦的话，老板删了酒，晚上店员点这个套餐才报错。沽清、下架不拦：点这个套餐时才报"已沽清或下架"。

#### 3.0.2 套餐在单上怎么存

例子：美团"双人特调"团购价 99，内容是金汤力 1、莫吉托 1、盐烤坚果 1（原价 152）。一桌点 2 份，这一轮在 `bar_order_item` 里是这样：

| 行 | kind | product_id | 名称 | 单价 | 份数 | 金额 | set_qty | parent_id |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 套餐 | 1 | 0 | 双人特调 | 9900 | 2 | 19800 | 空 | 空 |
| 杯 | 2 | 金汤力 | 金汤力 | 0 | 2 | 0 | 1 | 套餐那一行 |
| 杯 | 2 | 莫吉托 | 莫吉托 | 0 | 2 | 0 | 1 | 套餐那一行 |
| 杯 | 2 | 盐烤坚果 | 盐烤坚果 | 0 | 2 | 0 | 1 | 套餐那一行 |

- 这一轮"几份"（`item_count`）是 6（杯数）；这一轮金额、单上合计、`groupon_amount` 各加 198。
- 套餐那一行：`groupon_id`、`groupon_platform`、名称抄下来；`spec_text` 放内容摘要"金汤力 · 莫吉托 · 盐烤坚果"（抄下来）；没有图片；`ordered_by` 是点单的人。
- 下面几杯：真的酒款编号，名字、图片抄下来；规格用默认的：每组取第一个不加价的选项，没有不加价的就取第一个，加价不收（Claude 定）。要少冰这类，写在这一轮的备注里（现在每一轮就有备注）。`ordered_by` 跟套餐那一行一样。
- 任选：这一组一共几杯，店员挑够为止，可以重复挑同一款。点 n 份时 n 份按同一种挑法；客人要不同挑法就分开加（Claude 定）。同一款酒在几组里都出现的，合成一行杯，`set_qty` 相加。
- 价钱只认 `bar_groupon.price`，前端不传价钱（照"钱由后端算"）。以后改了团购价，已经点的不变（照"下单时抄价格"）。
- 校验（锁单之后）：项目存在、启用、是套餐；固定的和挑中的每一款都在酒单上、在售（沽清、下架报 `PRODUCT_NOT_ON_SALE`；酒单上删了报 `GROUPON_PRODUCT_GONE`）；任选挑的酒必须在这一组里、杯数刚好（不对报 `GROUPON_PICK_INVALID`）；份数 1 到 99。
- 插入：先插套餐那一行拿到编号，再批量插下面几杯（`parent_id`）。

**以后所有读订单明细的代码都照这张表分**（写进 `BarOrderService` 开头的注释）：

| 谁 | 看哪几种 |
| --- | --- |
| 管钱的：应收、业绩、提成、结清记录、预设优惠、退款摊到谁头上 | kind 0 和 1。kind 2 金额是 0，不进结清记录 |
| 管活的：待出品、吧台单子、出品统计、从单上选酒存酒（E） | kind 0 和 2。kind 1 不算份数 |
| 退单、赠送 | kind 0 照旧；kind 1 只能整份退、不能送；kind 2 不能单独动 |

**退套餐**（Claude 定）：

- 点套餐那一行退，退几份，下面每一杯就退"几份 × set_qty"杯；这一轮"几份"减掉这些杯；单上合计、`groupon_amount` 减"团购价 × 份数"；退单记录记在套餐那一行，金额按这一行的单价也就是团购价算（照 1e-7"按单上的单价记、不管打没打折"）。要退单权限，原因照旧四选一。
- 套餐里的一杯不能单独退、送（报 `GROUPON_ITEM_LOCKED`）。客人只要换一杯的，退掉整份套餐再点（任选的套餐重挑）。
- 套餐不能送（报 `GROUPON_NO_GIFT`），它是客人用券买的。
- 这一行已经收了团购券的那几份不能退，要先退券（报 `GROUPON_VOID_RECORDED`），跟"多收了要先退款再退单"同一个道理。

并台：跟着点单记录整轮挪过去（现在就是），`to` 那张单的 `groupon_amount` 加上 `from` 的。换桌、撤台不用改。

#### 3.0.3 应收怎么算（改一处）

```
普通部分 N  = 合计 − 团购套餐部分（groupon_amount）
打折后      = N × 折扣，四舍五入到分
减免后      = 打折后 − 减免（最少到 0）
抹零后      = 抹零时去掉角和分，否则就是减免后
应收        = 抹零后 + 团购套餐部分 − 团购优惠（groupon_off）
```

- 为什么套餐不打折（Claude 定）：团购价是平台上卖定的，一张券正好付一份套餐；再打折，套餐那部分就比券价少，券记不进去（会"收多了"），等于同一份东西打了两次折。行业里一般也是"团购商品不参加店内其他优惠"。
- 只有套餐的单：打折、减免报 `GROUPON_NO_DISCOUNT`；抹零点了也没变化（普通部分是 0）。
- 岗位的"最多优惠到几折"按 N 算：`permService.requireDiscount(N, rate, reduce, 减免后)`。
- 预设优惠：满减的门槛、整单打折看 N；按分类打折、送一杯只看 kind 0 的行。
- 结账页的"优惠" = N − 抹零后（打折、减免、抹零）；"团购优惠"单独一行。
- A 的结清记录：`rate_off = N − 打折后`，`reduce_off = 打折后 − 减免后`，`wipe_off = 减免后 − 抹零后`，`groupon_off = 团购优惠`，新加的 `groupon_amount` 照抄。
- 每条测试都核对的式子：**应收 = 合计 − 打折 − 减免 − 抹零 − 团购优惠**；**代金券一共抵掉的 ≤ 普通部分的抹零后**。

#### 3.0.4 收团购券（三种记法）

接口 `POST /bar/pay/groupon`。一个事务：

1. 锁单（第一件事，照 A 的 `lockOpenOrder`，反结账中的单也是进行中，能记）。
2. 带了 `requestId` 而且做过：原样返回那一笔（A 的防重复）。
3. 有扫码在等客人付：`PAY_HAS_PENDING`；还差 ≤ 0：`PAY_NOTHING_TO_PAY`。
4. 按记法：

| 记法 | 店员选的 | 金额 | 校验 |
| --- | --- | --- | --- |
| 套餐 | 单上哪一行套餐（`itemId`）、张数 | 这一行下单时的团购价 × 张数（不看项目现在的价） | 这一行在这张单上、是套餐；张数 ≤ 这一行没退的份数 − 已经收了券的张数，不然 `GROUPON_SET_FULL` |
| 代金券 | 哪个代金券（`grouponId`）、张数 | 售价 × 张数；抵掉 = min(券面 × 张数, 可抵的)；团购优惠 += 抵掉 − 售价 × 张数 | 项目启用、是代金券；可抵的 ≥ 售价 × 张数，不然 `GROUPON_VOUCHER_SHORT` |
| 手填 | 平台、金额、张数 | 填的数 | 平台是 1 或 2；0 < 金额 ≤ 还差；没有团购优惠 |

   - "可抵的" = 还差 − 单上套餐还没收券的那部分（`groupon_amount` − 已收的套餐券的钱，最少 0）。也就是：**代金券只抵普通酒水**，套餐留给它自己的券（Claude 定）。
   - 代金券抵不满券面的，只抵到还差的数（客人不找零）；还差的钱比这几张券的售价合计还少时不能用，不然店里记的收入比客人消费的还多（Claude 定）。提示里让店员改记"手填"。
   - 张数 1 到 20，默认 1。
5. 券码：选填；去掉首尾空格，按空格拆开，最多跟张数一样多，每个 4 到 100 个字符，合起来不超过 500。每个码去查本店 180 天内记过、没退的团购券，记过就报 `GROUPON_CODE_USED`，说出在哪天哪张桌收过（Claude 定，防同一张券记两次；退过的码能再记）。
6. `hold("收款")`（A 的），拿到班次和营业日。
7. 插一笔收款：`method = 4`、已收、金额、收的人是我、到账时间是现在、团购券那几栏、`request_id`、`clear_table`。
8. 代金券的话 `groupon_off` 加上这次的团购优惠（数据库和 order 对象都改），再走原来的"到账"（已收加上去，收齐自动结清；带了"结清后清台"就照 A 的清台）。

例子：

- 单上全是普通酒，合计 168，用一张"58 代 100"：抵 100，收入 58，团购优惠 42；应收 126，已收 58，还差 68。
- 合计只有 80：抵 80，收入 58，团购优惠 22；应收 58，正好收齐，自动结清。
- 合计 50：50 比售价 58 还少，报"还差 50 元，不够用 1 张（售价 58 元）；要记就用手填"。
- 单上有"双人特调"99（还没收券）加 136 的普通酒：还差 235，可抵的是 235 − 99 = 136，能用；用完以后还差 135，其中 99 留给套餐券。

其他：

- 原来的 `/bar/pay/pay` 再收到 `method = 4` 一律拦住（`GROUPON_USE_PANEL`），"填个金额就算收到"那条路关掉。
- 收券不用任何权限，记在点确认的人名下（1d-21、1d-22、1f-12 照旧）。团购优惠不看折扣权限（用户定的）。
- 1d-11"点团购券先确认金额"：面板本身就是先看金额再点确认，A 给团购券做的那个确认面板不要了（见 8.2）。
- 守住"代金券一共抵掉的 ≤ 普通部分的抹零后"：在 `afterTotalChanged`（退单、赠送、并台、预设优惠重算之后都会走）、`setDiscount`（反结账中改优惠）、预设优惠的用和取消（反结账中）里都查一遍，不满足就整个操作不做，报 `GROUPON_VOUCHER_UNCOVERED`："代金券抵了 100 元，改完普通酒水只剩 80 元，先退券"。

#### 3.0.5 退券

在 A 的 `BarPayService.refund` 里，锁单之后、收款是团购券时多三条：

- 单子已经结清：报 `GROUPON_REFUND_REOPEN`"这张单已经结清，团购券要先反结账再退"（Claude 定）。理由：结清时应收已经按 A 的结清记录定死了，代金券的团购优惠没法跟着退回去；先反结账，退券、改单、再结，两天的账都对。没交班的单，反结账要的权限跟退款一样（退款权限），不会多卡人；交了班的单只有店主能反结账（见第 10 节第 5 条）。
- 只能**整笔退**：这一笔一分没退过，并且退的金额等于这一笔的金额，不然报 `GROUPON_REFUND_WHOLE`"团购券只能整笔退：58 元"（Claude 定：一笔里记了两张、只退一张的，整笔退了再按一张重新记。这样不会出现"一张券退一半"，也不用一张一张算代金券抵了多少）。
- 代金券退了，`groupon_off` 减回这一笔的团购优惠，"还差"加回这一笔抵掉的钱（售价 + 团购优惠）。
- 其余照 A：要退款权限；原因照旧四选一；单子没结清，退的钱当"收错改回"，不扣业绩；`hold("退款")`。
- 套餐券退了，套餐那一行就变成"没收券"，可以重新收，也可以退单。
- 以前记的团购券（补成了手填）照同样的规矩。

#### 3.0.6 记账口径

- 收入就是实收（收款 − 退款，`BarStatsService.received`，没变）。现在团购券记进来的是：套餐 = 团购价 × 张数，代金券 = 售价 × 张数，手填 = 填的数。所以第二部分"团购券按记的金额全额算收入"照旧成立，而"记的金额"现在就是客人买券花的钱，跟用户定的"收入按客人买券花的钱算"对上了。
- 团购优惠（券面 − 售价）不是收入，也不是支出：应收里已经减掉了，账上本来就没进来。
- 平台扣的佣金照旧不自动算，老板照平台账单记一笔"其他"（第二部分那条不变）。接上平台核销以后能拿到"商家应得"，到时候再定要不要自动算。
- 手续费只算扫码，不算团购券（不变）。
- 对齐以后的说法（写进 `BarLedgerService` 开头注释，收尾时写进 02 第 2.6 节）："团购券按客人买券的价钱算收入：套餐按团购价，代金券按售价，手填的按填的数；券面比售价多的那部分是团购优惠，在应收里减掉，不算收入也不算支出；平台扣的佣金照平台账单记一笔'其他'。"

#### 3.0.7 业绩和提成

- **业绩**：一张单结清时，套餐那一行按它自己的金额（团购价 × 收钱的份数）整份给点它的人；剩下的（应收 − 套餐部分）按普通酒的金额比例摊给点普通酒的人。代金券的团购优惠、普通酒的打折，只摊在普通酒上（Claude 定。原来是整张单按金额比例摊，普通酒打了 8 折，点套餐的人也跟着少，跟"业绩按券价算"对不上）。
  - 写成一个方法 `BarStatsService.allocateOrder(pay, items)`，`BarStatsService` 和 `BarPerfService` 都用它（两边必须一样）；A 的冲红算"S 当初给每个人多少"也用它。
  - 防御：应收比套餐部分还少（照规矩不会出现）就退回原来的"整张单按比例摊"。
- **结清之后的退款**（只会是现金、扫码；团购券要先反结账）：只从普通酒那几行摊，不碰套餐那一行；单上只有套餐时才摊给套餐（Claude 定，D 做"退款勾退哪几杯"时换成按杯）。
- **提成**：
  - 规则多一栏"团购套餐"：每个套餐每份提多少，可以填 0（就是这个套餐不算提成）。跟别的规则一样，每保存一次一版，按结清那一刻那一版算。
  - 套餐那一行：规则里设了，每份 × 收钱的份数（这一行分到钱才给，客人自助的不给，照指定酒款的写法）；没设，它分到的业绩按全店比例算。
  - 套餐里的杯金额是 0，不进结清记录，不算任何提成，哪怕那款酒设了"每份 30"（Claude 定）。
  - 退款扣回、反结账冲回照 A 的算法，套餐提成算在"给过的提成"里一起按比例扣。
  - 提成表每人多两栏"套餐提成""套餐份数"（份数只数设了每份金额的套餐），合计、导出跟着加；规则里没有套餐时界面上不显示这两栏。
  - 规则页每个套餐也显示本月卖了几份、提了多少（照指定酒款）。
  - 删掉的套餐：规则页标"已删除"，保存时自动去掉、不报错（Claude 定，跟 D 要给酒款做的"自动去掉并提示"一样）。
- 第 9 题"打了折也给整份"：套餐不参加打折，不受影响。

#### 3.0.8 交班单的团购那一块

加在 A 改过的交班单（`BarShiftDO.Report`）上：

| 新字段 | 怎么算 |
| --- | --- |
| `grouponRows`：`[{platform, manual, count, amount}]` | 本班收的团购券减本班退的（净数），按（平台，是不是手填）分行；以前没记平台的，平台是空，界面写"平台未记" |
| `grouponRefundCount`、`grouponRefundAmount` | 本班退了几张、多少（毛数，给"其中退券"用） |
| `grouponOffCount`、`grouponOffAmount` | 本班结清的单里的团购优惠：结清记录记正的、反结账记负的，跟 A 的打折、减免、抹零同一个算法 |
| `groupons`：逐笔明细 | 本班收的每一笔：桌号、平台、记法、项目名、张数、金额、抵掉的、券码、谁、几点、后来退了没有 |
| `OperatorLine` 加 `couponCount`、`couponManualCount` | 本班这个人收了几张、其中手填几张（毛数） |

- 钱和张数按收券、退券那一刻记下的班算；团购优惠按结清的班算。跨班的单就跟 A 定的一样："钱算在收到的那一班，优惠算在结清的那一班"。
- 核对：`grouponRows` 的金额加起来 = 交班单上"团购券"那一项（A 的四种收款方式里那个数）。测试里查。
- 平台那几行是净数，拿去跟经营宝、来客当天的验券记录比；按人是毛数，看谁收得特别多（调研：按员工数用券次数，揪出明显比同事多的人）。（Claude 定）
- 以前交了的班存下来的交班单里没有这一块，页面上不显示，不补算（照 A）。

### 3.1 新加的类

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarGrouponDO` | dal/dataobject | 对应 `bar_groupon`。常量 `PLATFORM_MEITUAN = 1`、`PLATFORM_DOUYIN = 2`、`TYPE_SET = 1`、`TYPE_VOUCHER = 2`；内部类 `Line {Integer qty; List<Long> productIds; List<String> names;}`，`contents` 用 `JacksonTypeHandler`（`autoResultMap = true`） |
| `BarGrouponMapper` | dal/mysql | 照现有的 `BaseMapperX` 写法 |
| `BarCouponQuery` | service | 只读：团购券收款的几个查法，给点单、结账、交班单、桌台详情共用。`recordedByItem(orderId)`（每一行套餐已经收了几张没退的券）、`recordedOf(orderId, itemId)`、`setCouponNet(orderId)`（套餐券收了多少钱、没退的）、`voucherOffset(orderId)`（代金券一共抵了多少、没退的）、`findActiveCode(code)`（这个码在 180 天内记过、没退的那一笔）。"没退的"= 已收并且 `refunded_amount = 0`（退券都是整笔退） |
| `BarGrouponService` | service | 团购项目的增删改查和校验：`getList()`（全部，按平台、排序、编号）、`create`、`update`（类型不能改）、`setEnabled`、`delete`（标记删除）、`setsUsing(productId)`（哪些没删的套餐用到这款酒）；静态的 `contentText(g)`（"金汤力 · 莫吉托 · 盐烤坚果""58 代 100"）、`platformName(p)` |
| `BarGrouponController` | controller/admin/groupon | `/bar/groupon/` 下五个接口（4.1），收和回的 VO 写在类里（照 `BarPromoController`） |

### 3.2 改的类（按类列）

**数据对象**

- `BarOrderItemDO`：加 `kind`、`parentId`、`grouponId`、`grouponPlatform`、`setQty`；常量 `KIND_NORMAL = 0`、`KIND_SET = 1`、`KIND_IN_SET = 2`。
- `BarOrderDO`：加 `grouponAmount`、`grouponOff`。
- `BarPaymentDO`：加 `grouponType`、`grouponPlatform`、`grouponId`、`grouponItemId`、`grouponName`、`couponCount`、`couponOffset`、`couponCode`；常量 `GROUPON_SET = 1`、`GROUPON_VOUCHER = 2`、`GROUPON_MANUAL = 3`。
- `BarCommissionRuleDO`：加 `List<FixedSet> groupons`，`FixedSet {Long grouponId; String name; Integer platform; Integer amount;}`。
- `BarOrderSettleDO`（A 的）：加 `grouponAmount`、`grouponOff`；`items` 里每一项加 `kind`、`grouponId`（老记录没有这两项，读出来按普通的算）。
- `BarShiftDO.Report`：加 3.0.8 那几样，列表给空列表的初值（老交班单读出来不会是空指针）；`OperatorLine` 加两个数；新内部类 `GrouponRow`、`GrouponLine`。

**BarCatalogService**

- `deleteProduct(id)`：先调 `grouponService.setsUsing(id)`，有的话报 `GROUPON_PRODUCT_IN_USE`"{酒名} 在团购套餐「{套餐名}」里，先从套餐里去掉再删"。

**BarOrderService**

- `PlaceItem` 加 `grouponId`、`picks`（`[{line, productId, quantity}]`，只给任选的组）。`productId` 和 `grouponId` 必须有且只有一个。
- `placeOrder`：按 3.0.2 处理套餐（直接读 `BarGrouponMapper`、`BarProductMapper`，不调 `BarGrouponService`，免得几个包互相等）；这一轮 `item_count` 加杯数；单上 `total_amount`、`groupon_amount` 一起加。A 加的 `requestId`、`hold("点单")`、补单直接算出品、已结清的桌接新单，都照 A，套餐走同一条路。
- `mergeOrder`：`to` 的 `groupon_amount` 加上 `from` 的。
- 类开头注释：加"套餐怎么进单"那几句和 3.0.2 那张"谁看哪几种"的表。

**BarAdjustService**

- `adjust`：锁单之后读到这一行，kind 2 报 `GROUPON_ITEM_LOCKED`；kind 1 赠送报 `GROUPON_NO_GIFT`；kind 1 退单按 3.0.2：退之后剩下的份数不能少于 `couponQuery.recordedOf(orderId, itemId)`，不然 `GROUPON_VOID_RECORDED`；下面每一杯 `void_quantity += 份数 × set_qty`；这一轮 `item_count` 减掉这些杯；单上 `total_amount`、`groupon_amount` 一起减；退单记录照旧一条（记在套餐那一行）。之后照旧 `totalNotifier.changed(order)`、`payService.afterTotalChanged(order)`。
- 类开头注释：加"套餐只能整份退、不能送；套餐里的酒不能单独动；收了券的先退券"。

**BarOutputService**

- `board`、A 加的 `boardOfShift`：跳过 kind 1 的行；kind 2 照普通的数（送的份数永远是 0）。
- 类开头注释：加"套餐按里面的杯算，套餐那一行不算份数"。

**BarPromoService**（预设优惠模块，改的是它读核心字段的地方）

- `deal`：满减门槛、整单打折用 `N = total_amount − groupon_amount`；按分类打折只取 kind 0 的行。
- `apply` 送一杯：只挑 kind 0 的行。
- `apply`、`remove` 写完之后调 `payService.afterTotalChanged(order)`（反结账中改优惠时，代金券的检查在里面；平常的单这时还没收过钱，调了也不会结清）。
- 类开头注释：加"预设优惠不碰团购套餐"。

**BarPayService**

- `static payable(total, grouponAmount, rate, reduce, wipe, grouponOff)`：按 3.0.3。老的四个参数的写法先留一个转调（`grouponAmount`、`grouponOff` 传 0），联调时删掉，编译报错的地方就是还没改的。
- `quote(order)`：用新算法；`Quote` 加 `grouponAmount`、`grouponOff`；`discount` 改成"打折 + 减免 + 抹零"（团购优惠不算在里面）。
- `setDiscount`：按 N 算、按 N 查权限；只有套餐的单报 `GROUPON_NO_DISCOUNT`；最后调 `requireVouchersCovered(order)`。
- `pay`：`method = 4` 报 `GROUPON_USE_PANEL`。
- 新 `payGroupon(orderId, type, itemId, grouponId, platform, count, amount, code, clearTable, requestId)`：按 3.0.4。代金券直接读 `BarGrouponMapper`，已收几张、抵了多少、券码查重用 `BarCouponQuery`，不调 `BarGrouponService`（免得 C3 等 C1）。
- `refund`：按 3.0.5 加团购券的三条。
- `afterTotalChanged`：原来的检查之后加 `requireVouchersCovered(order)`。
- 新 `requireVouchersCovered(order)`：`couponQuery.voucherOffset(orderId)` > 普通部分的抹零后，报 `GROUPON_VOUCHER_UNCOVERED`。
- `close`：A 写结清记录时把 `grouponAmount`、`grouponOff` 带上。
- 类开头注释：应收的新算法；团购券三种记法；代金券只抵普通酒；收券不看权限；只能整笔退、结清的先反结账。

**BarSettleService**（A 的）

- `static off(total, grouponAmount, rate, reduce, wipe, grouponOff, pay)`：按 3.0.3 算四样，多回一个 `grouponOff`。
- `record`：存 `groupon_amount`、`groupon_off`；`items` 只写 kind 0 和 1，每一项多存 `kind`、`grouponId`。反结账那条照 A 原样抄。

**BarShiftService**

- `report(shift)`：按 3.0.8 加团购那一块。收款：本班的团购券收款按（平台、是不是手填）加；退款：本班退的团购券，按它退的那一笔收款的平台、张数减；团购优惠：从 A 的 `BarSettleService.listByShift` 里取 `groupon_off`（正负）；明细按收款编号排；`OperatorLine` 按收的人加张数。
- 类开头注释：加交班单团购那一块怎么算（平台净数、手填单列、按人毛数、团购优惠按结清的班）。

**BarStatsService**

- 新 `static allocateOrder(int pay, List<结清记录里的一项> items)`：按 3.0.7。`performance`、`performanceOfShift`（A 改成从结清记录算的那两个）都改用它。
- 结清之后的退款按 3.0.7 只摊普通酒。
- 类开头注释：加"套餐那一行按团购价整份给点它的人，普通酒分剩下的"。

**BarPerfService**（业绩和提成模块）

- `calc`：每个人的份额用 `allocateOrder`；再分到每一行时，套餐那一行就是它自己的金额；套餐那一行的提成按 3.0.7（查规则的 `groupons`）；kind 1 不进 `products` 的统计，另记进 `Sheet.groupons`（套餐编号 → 卖了几份、提了多少）。
- 结清之后的退款按 3.0.7 只摊普通酒（跟 `BarStatsService` 一样）。
- `Line` 加 `setCommission`、`setQuantity`；`getCommission()` = 按比例的 + 指定酒款的 + 套餐的 − 退款扣回的 − 反结账冲回的（A 加的那一项）；`StaffCalc.clawback` 的"给过的提成"也加上套餐提成。
- `saveRule(rateBp, products, groupons)`：`groupons` 最多 100 个；同一个套餐只能设一次；每份 0 到 1 万元；必须是本店没删的套餐（删掉的直接去掉、不报错，3.0.7）；存的时候抄下名字和平台。
- 类开头注释：加套餐的业绩和提成那几句。

**BarLedgerService**（记账模块）：只改开头注释，加 3.0.6 最后那段话。

**控制器**

| 类 | 改什么 |
| --- | --- |
| `BarOrderController` | `PlaceItemVO`：`productId` 改成可空，加 `grouponId`、`picks`；`ItemRespVO` 加 `kind`、`parentId`、`grouponId`、`grouponPlatform`、`setQty`、`couponCount`（套餐那一行已收几张，`couponQuery.recordedByItem` 一次取全单）；A 的 `day-log` 退款那几行加 `grouponPlatform`、`grouponName`、`couponCount` |
| `BarPayController` | 新 `/groupon`；`info` 加 `grouponAmount`、`grouponOff`、`sets`（4.2），每笔收款加团购券那几栏；`refund` 不用改（规矩在服务里） |
| `BarPerfController` | `/rule` 多回 `groupons`；`/rule-save` 多收 `groupons`；`/month` 每行和合计多 `setCommission`、`setQuantity`；导出第一页多"套餐份数""套餐提成"两列 |
| `BarShiftController` | 不用改：交班单整块原样回，新字段自动带上 |

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarGrouponService` | 团购项目是什么（套餐、代金券）；一条只属于一个平台；套餐内容怎么存（固定、任选）；停用和删除；谁能管（跟酒单一样）；它是免费核心，不属于任何模块 |
| `BarCouponQuery` | "没退的团购券"怎么认；只读 |
| `BarOrderService` | 套餐进单：一行带钱、下面几杯带活；默认规格；任选怎么挑；价钱只认项目上的；3.0.2 那张"谁看哪几种"的表 |
| `BarAdjustService` | 套餐整份退、不能送；套餐里的酒不能单独动；收了券的先退券 |
| `BarPayService` | 应收的新算法；团购券三种记法和金额；代金券只抵普通酒、抵不满只抵到还差、还差比售价少不能用；收券不看权限；整笔退、结清的先反结账；"代金券抵掉的 ≤ 普通部分"这条要一直守着 |
| `BarSettleService` | 结清记录多存套餐部分和团购优惠；杯不进结清记录 |
| `BarShiftService` | 交班单团购那一块怎么算 |
| `BarStatsService`、`BarPerfService` | 套餐那一行按团购价整份给点它的人；普通酒分剩下的；结清后的退款不碰套餐；套餐提成单设 |
| `BarOutputService` | 套餐按杯算 |
| `BarPromoService` | 预设优惠不碰团购套餐 |
| `BarLedgerService` | 团购券的收入口径（3.0.6 最后那段） |

### 3.4 新错误码（`ErrorCodeConstants`）

用 `1_100_030_xxx` 段，跟建表脚本的号段对应（Claude 定。A 用了 `1_100_017_000`；建议 B、D 也各开一段，比如 `1_100_02x`、`1_100_04x`；E 的方案把新码放在存酒 011、记账 014 原有的段里往后排，跟 030 段撞不上）。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_030_000 | `GROUPON_NOT_EXISTS` | 这个团购项目不存在 |
| 1_100_030_001 | `GROUPON_INVALID` | {}（填写检查的具体一句，比如"团购价要大于 0""券面不能比售价低"） |
| 1_100_030_002 | `GROUPON_NAME_DUPLICATE` | {}上已经有同名的团购项目 |
| 1_100_030_003 | `GROUPON_TOO_MANY` | 团购项目最多建 100 个 |
| 1_100_030_004 | `GROUPON_DISABLED` | {} 已经停用了 |
| 1_100_030_005 | `GROUPON_PRODUCT_GONE` | 套餐里的 {} 已经不在酒单上了，先在后台改套餐 |
| 1_100_030_006 | `GROUPON_PICK_INVALID` | {}（比如"任选还差 1 杯""古典不在这一组里"） |
| 1_100_030_007 | `GROUPON_PRODUCT_IN_USE` | {} 在团购套餐「{}」里，先从套餐里去掉再删 |
| 1_100_030_010 | `GROUPON_ITEM_LOCKED` | 套餐里的酒跟着套餐退，点套餐那一行 |
| 1_100_030_011 | `GROUPON_NO_GIFT` | 团购套餐不能赠送 |
| 1_100_030_012 | `GROUPON_VOID_RECORDED` | 这份套餐已经收了团购券，先退券再退单 |
| 1_100_030_013 | `GROUPON_NO_DISCOUNT` | 团购套餐不参加打折和减免 |
| 1_100_030_020 | `GROUPON_USE_PANEL` | 团购券要点"团购券"来记 |
| 1_100_030_021 | `GROUPON_SET_FULL` | 这份套餐最多还能收 {} 张券 |
| 1_100_030_022 | `GROUPON_VOUCHER_SHORT` | 还差 {} 元，不够用 {} 张（售价 {} 元）；要记就用手填 |
| 1_100_030_023 | `GROUPON_VOUCHER_UNCOVERED` | 代金券抵了 {} 元，改完普通酒水只剩 {} 元，先退券 |
| 1_100_030_024 | `GROUPON_CODE_USED` | 这张券 {} 在 {} 收过 |
| 1_100_030_025 | `GROUPON_REFUND_WHOLE` | 团购券只能整笔退：{} 元 |
| 1_100_030_026 | `GROUPON_REFUND_REOPEN` | 这张单已经结清，团购券要先反结账再退 |
| 1_100_030_030 | `COMMISSION_GROUPON_INVALID` | {}（"同一个套餐只能设一次""每份提成填 0 到 10000 元""团购套餐最多 100 个"） |

## 4. 接口改动

约定照 A：金额一律"分"的整数；时间回毫秒；`requestId` 可选、最长 36 位。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `GET /bar/groupon/list` | 登录了就能看（点单页、结账页要用） | 无 | `[{id, platform, type, name, price, face, enabled, sort, contents: [{qty, productIds, names}], text（内容摘要或"58 代 100"）, listMin, listMax（套餐的原价：按现在的酒单价算，固定的加起来，任选的取最低到最高）}]`，按平台、排序、编号 |
| `POST /bar/groupon/create` | 跟酒单的增删改同一道权限（B 定下的"管酒单"那一道；B 没做成岗位开关的话，就是 `@PreAuthorize(BarRoles.CAN_MANAGE)`） | `{platform, type, name, price, face?, contents?: [{qty, productIds}], enabled?（默认 true）, sort?}` | 新编号 |
| `PUT /bar/groupon/update` | 同上 | 同上加 `id`；`type` 跟原来不一样报 `GROUPON_INVALID`"建好以后不能改类型，删了重建" | `true` |
| `PUT /bar/groupon/update-enabled` | 同上 | `{id, enabled}` | `true` |
| `DELETE /bar/groupon/delete` | 同上 | `id` | `true` |
| `POST /bar/pay/groupon` | 登录了就能（收钱不用权限） | `{orderId, type（1 套餐 2 代金券 3 手填）, itemId?（套餐：单上那一行）, grouponId?（代金券）, platform?（手填）, count（1–20，默认 1）, amount?（手填，分）, code?（最长 500）, clearTable?, requestId?}` | 这笔收款的编号 |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `POST /bar/order/place` | `items` 里每一项是 `{productId, quantity, specs}` 或者 `{grouponId, quantity, picks: [{line, productId, quantity}]}` |
| `GET /bar/order/get`、`/pending-batches` | 每一样多 `kind`、`parentId`、`grouponId`、`grouponPlatform`、`setQty`；套餐那一行多 `couponCount`（已收几张）。套餐那一行的 `productId` 是 0 |
| `GET /bar/order/day-log`（A 的） | 退款那几行多 `grouponPlatform`、`grouponName`、`couponCount` |
| `GET /bar/pay/info` | 多 `grouponAmount`、`grouponOff`；`discount` 只算打折、减免、抹零；多 `sets: [{itemId, grouponId, platform, name, unitPrice, liveQty, couponCount, batchNo}]`（单上的套餐，给团购券面板用）；`payments` 每笔多 `grouponType`、`grouponPlatform`、`grouponName`、`couponCount`、`couponOffset`、`couponCode` |
| `POST /bar/pay/pay` | `method = 4` 报 `GROUPON_USE_PANEL` |
| `POST /bar/pay/refund` | 入参不变；团购券的三条规矩（3.0.5） |
| `POST /bar/pay/discount` | 入参不变；按普通部分算、按普通部分查权限；只有套餐的单报错 |
| `GET /bar/shift/current`、`/get` | `report` 多 3.0.8 那几样（有交班权限才有 `report`，同 A） |
| `GET /bar/perf/rule` | 多 `groupons: [{grouponId, name, platform, price, amount, removed, monthQuantity, monthCommission}]`（后两个只给能看全店数的人，同指定酒款）。从没设过规则时是 `[]` |
| `POST /bar/perf/rule-save` | 多收 `groupons: [{grouponId, amount}]`，不传就是空 |
| `GET /bar/perf/month`、`/month-export` | 每行和合计多 `setCommission`、`setQuantity`；导出第一页多两列 |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词，短语不写整句。颜色照 1.6 节：紫色只表示团购券（`--violet` 已有），平台靠字区分，不另加颜色。不用内嵌 svg、不用 Transition、不用 `uni.showModal`；要确认的做成自己画的面板；几处共用的类放 `App.vue`。每一屏照 06 第 1.5 节的减法查一遍。

### 5.1 共用的

- `api/bar.ts`：`OrderItem` 加 4.2 的几项；`PlaceItem` 加 `grouponId`、`picks`；新类型 `Groupon`；新函数 `getGroupons()`、`payGroupon(body)`；`PayInfo`、`Payment` 加 4.2 的几项；`ShiftReport` 加 3.0.8 的几项；A 的 `DayLog` 退款加三项。
- 新 `utils/groupon.ts`：`PLATFORM = ['', '美团', '抖音']`；`PLATFORM_APP = ['', '美团经营宝', '抖音来客']`；`voucherText(g)`（"58 代 100"）；`couponLabel(p)`（"美团 · 双人特调 ×2"）；`codeTail(code)`（券码太长时只显示最后 6 位）。
- 新 `utils/scan.ts`：`canScan` 和 `scanCode()`。`uni.scanCode` 官方写明 App 和微信小程序都能用、H5（网页版）不能用（https://uniapp.dcloud.net.cn/api/system/barcode.html ，2026-11-30 查）。写法用条件编译，一份代码三端都行：

  ```ts
  let can = true
  // #ifdef H5
  can = false
  // #endif
  export const canScan = can
  ```

  `scanCode()` 调 `uni.scanCode({ onlyFromCamera: true, scanType: ['qrCode', 'barCode'] })`，回扫出来的字。`onlyFromCamera` 是不让从相册选图：调研里写了截图里的券码可能已经换过（Claude 定）。吧台接扫码枪的话，扫码枪就是一个键盘，光标放在券码框里扫一下就行，网页版也能用（Claude 推断，没实测）。
- `App.vue`：加一个共用的类 `gp-tag`（淡紫底、细紫边、紫字、12px 的小标签），桌台详情、点单页、结账页、交班页都用。

### 5.2 点单页（`pages/order/index.vue`，新 `components/SetPicker.vue`）

- 进页面时多取一次 `getGroupons()`，只留启用的套餐。
- 分类那一排最后多一个"团购"（有启用的套餐才有），前面一个紫色小圆点。
- 选了"团购"，列表里是套餐：没有图的位置放一个"团"字；名字（宋体）旁边一个 `gp-tag` 写"美团"或"抖音"；口味那一行换成内容摘要；价钱"¥99"；加减号。固定的酒里有沽清、下架的，或者任选的一组全都点不了，整张卡片像沽清的酒一样标"沽清"、点不了（用已经取来的酒单算）。
- 点加号：只有固定的酒，直接加进"本次"；有任选的，弹 `SetPicker`。
- `SetPicker`（手机从底部滑出，平板居中，照选规格的面板；自己的类名用 `sp-` 开头）：
  - 上面是名字和平台标签、团购价。
  - 固定的几行只是字："金汤力 × 1"。
  - 任选的一组：一行小字"任选 2 杯"，下面每款一行：名字 + 小加减号；沽清的灰掉。
  - 份数：加减号。
  - 主按钮"加入 ¥99"；任选没挑够时按钮是灰的，写"还差 1 杯"。
- "本次"里套餐那一行：名字写"美团 · 双人特调"，规格那一行写挑中的酒；单价是团购价。
- 下单：套餐传 `{grouponId, quantity, picks}`。

### 5.3 桌台详情、待办、退单面板

- `components/TableDetail.vue`：每一轮里，kind 1 的行画成"套餐"：名字 + `gp-tag`（平台）+ "× 份数" + 金额；它下面缩进几行小字，是它的几杯（"金汤力 × 2"，后面灰字是规格），不写钱、点了没反应。这一行的份数都收了券时，名字后面一个灰色小字"已收券"。点套餐那一行弹退单面板。kind 2 的行只画在它的套餐下面，不单独出现。
- `components/ItemAdjust.vue`：传进来的是套餐那一行时：标题"美团 · 双人特调"，下面"¥99 × 2"；"赠送"那个胶囊不显示；最多能退的份数是"没退的 − 已收券的"，是 0 的话数量那一行换成一句"已收券，先退券"。
- `components/WorkStaff.vue`：待办里"这一轮里还在单上的酒"跳过 kind 1，只列杯（吧台要做的就是这几杯）。

### 5.4 结账页（`pages/pay/index.vue`，新 `components/GrouponSheet.vue`）

- **账单**：普通酒照旧合成一行一款；套餐按"项目 + 团购价"合成一行：名字 + `gp-tag` + 份数 + 金额，下面一行灰字是它的几杯（像规格那样）；kind 2 不单独列。
- **合计那一块**：合计、优惠（打折减免抹零）、团购优惠（有才显示，"− ¥42"）、应收、已收、已退。
- **优惠那一块**：单上只有套餐时，折扣、减免两排是灰的（不写解释，点了后端也会拦）。
- **收款按钮**："现金""团购券""收款码"三个不变（A 加了"现金"的确认面板、收款码选微信支付宝）。"团购券"改成打开 `GrouponSheet`，A 给团购券做的那个确认面板去掉（8.2）。按钮上照旧写"团购券"，不写定稿上的"团购核销"，理由见第 10 节第 6 条（Claude 定）。
- **`GrouponSheet`**（手机从底部滑出，平板居中；复用 A 的 `cf-` 面板和 `seg` 两段切换）：
  1. 标题"团购券"，下面一行灰色小字"先在美团经营宝验券"（跟着选的平台变成"先在抖音来客验券"）。
  2. 两段切换"美团 | 抖音"。默认：单上有还没收券的套餐，就是第一份的平台；没有就是这台设备上次选的（存在本机，取不到就是美团）。
  3. 选项（单选，一行一个）：这个平台在单上还没收满券的套餐"双人特调 ¥99 · 待收 1 张"（同一个套餐在两轮里点过，分两行，后面加"第 2 轮"）；这个平台启用的代金券"58 代 100"；最后一行"手填"。默认选第一项。
  4. 张数：加减号，默认 1（套餐最多到"待收"的张数，别的最多 20）。选"手填"时多一个金额框（"¥"，不预填）。
  5. 券码：一个输入框，选填；能扫码的端（`canScan`）框右边一个"扫码"，扫一张往框里加一个（空格隔开）。
  6. 下面一个大数是这次的收入："¥58"；代金券多一行小字"抵 ¥100 · 团购优惠 ¥42"（抵不满时写实际抵的）。
  7. 主按钮"确认 ¥58"，带 A 的 `requestId`（打开面板时生成）和"结清后清台"的开关；出错的话错误显示在按钮上面，面板不关。
  - 面板自己的类名用 `gs-` 开头。能点的只有胶囊（平台和选项）、加减号、输入框和一个主按钮；套餐券最快是"点团购券 → 点确认"两下，代金券是"点团购券 →（换平台）→ 点券 → 确认"三四下，跟调研里给的目标一样。按 06 第 1.5 节的减法，手机上要看实际效果再收（比如只有一项可选时不显示选项那一排）。
- **已收那一栏**：团购券那一笔写"团购券"，下面一行"美团 · 双人特调 ×1"（代金券"美团 · 58 代 100 · 抵 ¥100"），有券码的后面加"…567812"。后面的链接：单子没结清、有退款权限 → "退券"；已经结清、有退款权限 → 灰的"先反结账"（点了没反应）；没有退款权限 → 不显示。
- **退券的面板**（复用退款的面板）：标题"退券"；下面一行"美团 · 双人特调 ×1 · 21:05 收"；金额不能改，写"¥99"；原因照旧四个；原因下面一行"去美团经营宝撤销验券"，抖音写"去抖音来客撤销核销 · 验后 1 小时内"（抖音的 1 小时是官方写的；美团按类目不一样，酒吧的没查实，不写时限，见调研报告"钱按顾客买券价记"一节）；主按钮"确认退券"。

### 5.5 交班页（`pages/shift/index.vue`，在 A 重写的样子上加）

- 第 1 块（本班实收和收款方式）："团购券"那一行下面缩进几行小字："美团 2 张 ¥198""抖音 1 张 ¥98""手填 · 美团 1 张 ¥99"（以前的写"手填 · 平台未记"）；本班有退券的，再一行"其中退券 1 张"。
- 第 2 块（格子）：有团购优惠时多一格"团购优惠"，金额加一行小字"N 单"。
- 第 4 块（明细，点开才展开）：多一项"团购券 N"：一行一笔"A3 · 双人特调 ×1 · 美团"，下面小字"小周 21:05 · …567812"，右边金额；后来退掉的那一行用 A 的划线样式。
- 第 5 块（每个人）：每人多一项"团购券 3 张"，有手填的写"（手填 1）"。
- 老交班单没有这些字段的，不显示。

### 5.6 今日订单（`pages/orders/index.vue`，A 的"退款"那一页）

- 退款那一行是团购券的，写"A3 · 团购券 · 美团 · 双人特调"，其余照 A。

### 5.7 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 点单页 | 团购、任选 2 杯、还差 1 杯、加入 ¥99、沽清 |
| 桌台详情 | 美团、抖音、已收券、已收券，先退券 |
| 结账页 | 团购券、团购优惠、美团、抖音、手填、待收 1 张、第 2 轮、张数、券码、扫码、抵 ¥100、确认 ¥58、退券、确认退券、先反结账、先在美团经营宝验券、先在抖音来客验券、去美团经营宝撤销验券、去抖音来客撤销核销 · 验后 1 小时内 |
| 交班页 | 团购券、手填 · 美团、平台未记、其中退券 1 张、团购优惠、手填 1 |
| 店铺后台 | 团购、新增团购项目、编辑团购项目、套餐、代金券、团购价、售价、券面、原价、固定、任选、加一组、启用、停用、团购套餐、添加套餐、套餐提成、套餐份数、已删除 |

"验券、撤销验券、核销、撤销核销、售价、团购价"是调研报告里引到的平台和同行的说法；"券面、原价、手填"是用户的原话（第 6、7 题和 03 第 121 行）；用户自己说的"券价"跟"团购价"是一个意思，后台标签用"团购价"（Claude 定）。

## 6. 店铺后台改动（`代码/admin-web/src/`）

### 6.1 酒单页加"团购"一类

- `views/shop/menu/index.vue`：分类胶囊那一排最后（"＋"后面）加一个"团购"，前面一个紫色小圆点。选了它：顶上那行字换成"团购 6 项 · 启用 5"，右边按钮换成"新增团购项目"，下面的表换成 `GrouponPanel`；别的分类照旧。能不能改，跟酒单用同一个判断（B 改成什么就用什么）。
- 新 `views/shop/menu/GrouponPanel.vue`（类名前缀 `gp-`，免得撞底座的全局样式）：
  - 表：项目（名字）、平台、类型（套餐 / 代金券）、内容（"金汤力 · 莫吉托 · 盐烤坚果"或"58 代 100"）、价格（套餐"¥99"，下面小字"原价 ¥152"；任选的写区间）、状态（启用 / 停用，点一下切换）、操作（编辑）。搜索框照旧按名字筛。
  - 编辑面板（`ShopSheet`）：平台（两段"美团 | 抖音"）；类型（两段"套餐 | 代金券"，编辑时只显示、不能改）；名称；套餐：团购价（元）、内容；代金券：售价（元）、券面（元），下面预览"58 代 100"；状态。
  - 套餐内容的编辑：一行一组：左边一个两段"固定 | 任选"，固定是一个选酒的下拉，任选是已选的酒（小胶囊，带 ×）加一个下拉往里加；右边杯数；最右边删这一行。下面"加一组"。再下面一行灰字"原价 ¥152"（按酒单现在的价算）。
  - 底部：删除（点两下：第一下变"确认删除"）、保存（银色主按钮）。照酒单页现有的写法。
  - 填错的提示用后端回的那一句。
- `api/bar/index.ts`：加 `Groupon` 类型和 `getGrouponList`、`createGroupon`、`updateGroupon`、`updateGrouponEnabled`、`deleteGroupon`；`PerfRule`、`PerfMonth` 类型跟着 4.2 加字段。

### 6.2 提成页（`views/shop/commission/index.vue`）

- "规则"那一页：店里有套餐时，"指定酒款"下面多一块"团购套餐"：一行一个"美团 · 双人特调 ¥99 · 每份 [¥ ] · 移除"（店主能改，别人只读，同指定酒款）；"添加套餐"打开一个选套餐的面板（照"添加酒款"的面板）；删掉的套餐那一行标"已删除"，保存时自动去掉。顶上那行小字加"· 团购套餐 1 个"。
- "提成表"那一页：规则里有套餐时，表多一列"套餐"（套餐提成，下面小字几份）；合计照旧对得上。导出跟着后端多两列。
- 保存规则时把 `groupons` 一起发；页面没加载到套餐时也要原样带回去，免得把已有的设置冲掉。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`）

- `addGroupon(shop, body)`：建一个团购项目，返回编号。
- 别的照 A 加好的（`sql`、`rid`、`bizToday`、`setShiftBizDate`）。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `fix-c-groupon-item.test.mjs`（C1） | ① 店主建套餐（固定、任选）和代金券：金额按分存，内容原样存取，`text`、原价对。② 填错的存不进：带小数、负数、0 元、券面比售价低、空内容、一组 0 杯或 21 杯、任选重复、不存在的酒、名称超长、同平台重名（不同平台可以同名）、第 101 个。③ 类型改不了。④ 没有管酒单权限的店员建不了、改不了、停不了、删不了，但能看列表。⑤ 停用以后点不了；删掉以后列表没有，旧单上照样显示名字。⑥ 酒单上删一款在套餐里的酒被拦，提示说出套餐名；套餐删了以后能删 |
| `fix-c-groupon-order.test.mjs`（C2） | ① 点 2 份固定套餐：单上一行套餐（单价 = 团购价，金额 = 团购价 × 2）、下面三行杯（金额 0、份数 = 每份几杯 × 2、`set_qty` 对）；这一轮几份 = 杯数；合计、`groupon_amount` 对；待出品里是那几杯。② 任选：挑够了能点；挑不够、挑了组外的酒、挑了沽清的被拒；固定的酒沽清了整个套餐点不了；同一款在两组里合成一行杯。③ 杯用默认规格（第一个不加价的），不收加价；前端乱传价钱不认；改了团购价，已经点的不变。④ 退套餐：退 1 份（共 2 份），下面每杯少 1 × set_qty，合计和 `groupon_amount` 少一份团购价，退单记录记在套餐那一行；单独退一杯被拒；送套餐、送里面的杯被拒；收了券的那份不能退，退券以后能退。⑤ 开通出品统计：按杯数、套餐那一行不算份数，退掉的不算。⑥ 打折不打套餐：手动 8 折只打普通酒，应收 = 普通 × 0.8 + 套餐；减免最多到普通酒打折后；只有套餐的单打折被拒；抹零只抹普通部分；"最多 9 折"的人在有套餐的单上打 9 折能过（按普通部分算）。⑦ 开通预设优惠：满减门槛只看普通酒；按分类打折不算套餐里的杯；"送一杯"不会送套餐里的那杯。⑧ 并台：套餐跟着挪，两张单的 `groupon_amount` 相加，钱一分不差。⑨ 每一步都核对：应收 = 合计 − 打折 − 减免 − 抹零 − 团购优惠 |
| `fix-c-groupon-pay.test.mjs`（C3） | ① 套餐券：金额 = 团购价 × 张数，记在点确认的人名下、平台和名字对；张数超过"没退的 − 已收的"被拒；单上只有套餐时收齐自动结清；五个请求同时收同一份套餐的券，只收上一张；同一个 `requestId` 发两次只记一次。② 代金券：168 的单用一张 58 代 100，收入 58、团购优惠 42、应收 126、还差 68；两张；80 的单只抵 80、团购优惠 22、自动结清；50 的单被拒；单上有没收券的套餐时只抵普通酒。③ 手填：要选平台，没有团购优惠，金额不能超过还差。④ 旧路子关上：`/bar/pay/pay` 用 4 被拒。⑤ 券码：选填；没退过的同一个码再收被拒（提示在哪张桌收过）；退了券以后同一个码能再收；比张数多的码被拒。⑥ 退券：要退款权限；金额不是整笔被拒；代金券退了团购优惠减回去、还差加回抵掉的钱；结清的单直接退被拒，反结账以后能退，再结清以后两天合起来一分不差；套餐券退了以后套餐能退单。⑦ 用了代金券以后退普通酒，退到不够抵被拒（先退券）；反结账中改优惠也一样。⑧ 交班单：平台行是净数（本班收的减本班退的）、手填单列、以前补成手填的写平台未记；团购优惠按结清的班；每个人的张数和手填张数；逐笔明细；平台行加起来 = 交班单的"团购券"。⑨ 开通记账：收入里团购券按团购价、售价算，跟工作台实收一致；团购优惠不进支出。⑩ 没开通任何模块的店照样能建项目、点套餐、收券、看交班单（免费核心） |
| `fix-c-groupon-perf.test.mjs`（C4） | 开通业绩和提成：① 套餐那一行按团购价整份算给点它的人，普通酒打 8 折时套餐的业绩不变；代金券的团购优惠只摊给普通酒；工作台业绩 = 提成表业绩（两边一样）。② 规则里套餐设每份 10 元：按份给；设 0：不算；没设：按团购价那份乘比例；套餐里的麦卡伦设了每份 30 也不另给；改规则只管之后结的单。③ 结清之后退现金，只从普通酒那几行扣，套餐那一行的业绩和提成不动。④ 反结账有套餐和代金券的单，再结清，原来那天不变、差额落在反结账那天。⑤ 规则里删掉的套餐标"已删除"，保存时去掉、不报错；同一个套餐设两次、负数、超过 1 万元被拒。⑥ 提成表和导出多了套餐两栏，合计对得上 |

`isolation.test.mjs`（C1）补：B 店的团购项目列表里没有 A 店的；B 店按编号改不了、停不了、删不了 A 店的；B 店用 A 店的酒建不了套餐；B 店点不了 A 店的套餐；B 店在 A 店的单上收不了券、退不了 A 店的券；B 店的交班单里没有 A 店的团购券。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `bar-perf.test.mjs`（C4） | 第 60 行、第 213 行整块比较 `/bar/perf/rule` | 期望值多 `groupons: []` |
| 其余旧文件 | — | 照理不用改：以前的单没有套餐、没有代金券，新算法算出来一样。全跑一遍，哪条红了逐条看是规矩变了还是改错了，规矩变了的照上面这样改，并写进完成记录 |

### 7.4 跑法和怎么算过

- 先在数据库副本上跑通 030–033，再在本机库跑；`node --test tests/` 全过，连跑两遍（有并发的）。
- 编译微信小程序版，确认 `#ifdef H5` 那一段编得过（这台电脑没有微信开发者工具，扫码没法真试，照实写进完成记录）。
- 测试全过以后，Claude 用店主（erlou）、调酒师（xiaozhou）、服务员（ajie）三个账号，在手机、平板、电脑三种尺寸点一遍：店主在后台建"双人特调"（美团，固定）、"微醺两杯"（抖音，招牌任选 2 杯）、"58 代 100"（美团代金券）；删一款在套餐里的酒被拦 → 阿杰点两种套餐，待出品是杯，小周出品 → 结账：套餐券两下收完；另一桌普通酒用代金券、看团购优惠；手填一笔；网页版没有扫码按钮 → 有套餐的单打 8 折只打普通酒 → 店主退一张券，看撤销提示；结清的单退券提示先反结账，反结账后退 → 交班单的团购那一块 → 后台给套餐设提成，看提成表 → 记账收入。截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的完成记录。

## 8. 跟 A 和别的步骤的衔接、要留的口子

### 8.1 沿用 A 的

- 收券、退券都在这次操作自己的事务里、锁单之后 `hold("收款")`、`hold("退款")`，班次和营业日照 A；没有班时照 A 的规矩自动开班（做成了才开）。
- 防重复用 A 的 `requestId`；"结清后清台"用 A 的 `clearTable`；收齐自动结清、清台照 A。
- 反结账照 A：反结账中的单是进行中的单，能收券、退券、退套餐；反结账中退的券算"结清前退的"，不扣业绩。
- 交班单照 A 的样子往里加，团购是核心，直接加进 `BarShiftService.report`，不走 `BarShiftReportHook`（A 留了两种写法，选直接加）。
- 团购优惠照 A 给打折、减免、抹零的写法，存进结清记录、按结清的班算，反结账冲红一样冲。
- 营业日、本周本月照 A；团购这一步没有自己的时间段算法。

### 8.2 跟 A 打架、或者要改 A 写好的东西

1. **结账页团购券的确认面板**：A 的 5.4 给"现金""团购券"都做了确认面板。C 把"团购券"那一支换成 `GrouponSheet`（它本身就先显示金额再确认，1d-11 照样满足），A 那个面板只留给现金。
2. **`/bar/pay/pay` 收 4**：A 的 `pay()` 照旧收团购券；C 改成一律拦住，团购券只能走 `/bar/pay/groupon`。A 的测试里没有用 4 收款的，不受影响。
3. **应收的算法**：A 的 `BarSettleService.off(total, rate, reduce, wipe, pay)` 改成 C 的七个参数、多回一个 `grouponOff`；`BarPayService.payable`、`quote` 跟着改。没有套餐、没有代金券的单，算出来跟 A 一样。
4. **结清记录**：A 的 `bar_order_settle` 加两栏；`items` 里加 `kind`、`grouponId`，并且不再写 kind 2（杯）。
5. **结清后退款**：A 的规矩是"已结账的单能退，记成结清后退的"；C 对团购券例外：已结账的要先反结账。现金、扫码照 A。
6. **`afterTotalChanged`**：A 在反结账中放开了"多收"的检查；C 加的代金券检查不放开（反结账中也查），不然普通部分会被减成负的，业绩会摊出负数。
7. **反结账中改优惠**：A 说收过钱也能改；C 加了一个限制：改完以后普通部分不能少于代金券抵掉的。
8. **结清后的退款摊到谁头上**：A 说按结清时那张单的样子摊；C 改成只摊普通酒那几行（3.0.7）。没有套餐的单一样。

除了第 1、2 条是改掉 A 的一个入口，其余都是在 A 的做法上加一层，不另起一套。

### 8.3 给 B、D、E 的

- **B 权限和员工**：
  - 团购项目的增删改，用 B 定下的"管酒单"那一道权限（C 写的时候照 B 的写法）。
  - 交班单上"每个人收了几张团购券"是用户定的交班内容（防把现金记成团购券），属于免费的交班，B 把"每人卖了多少"收进收费模块时不要把它一起藏掉。
  - B 做"平台进店只能看"时，`/bar/groupon/` 的增删改和 `/bar/pay/groupon` 也算写操作。
- **D 优惠、出品、业绩**：
  - 预设优惠一律不碰 kind 1、2 的行；"优惠能限定某一款酒"的选酒列表里没有套餐，算的时候只看 kind 0。
  - "退款勾退的是哪几杯"：套餐那一行和套餐里的杯都不能勾（套餐要退：反结账 → 退券 → 退单）。C 在 3.0.7 里写的"结清后的退款只摊普通酒"是过渡，D 换成按杯以后删掉。
  - "出品后退单列"：套餐的退单记录记在套餐那一行，份数是套餐的份数；出品统计里要换成杯数（每份几杯在下面几杯的 `set_qty` 里）。
  - D 改 `BarStatsService`、`BarPerfService` 的摊法（按分类打折只摊到打了折的几杯）时，保留"套餐那一行按团购价整份给"；"店主不算提成、提成表列全员"对套餐提成一样处理；酒单上删掉的酒在规则里自动去掉，交互照 C 给套餐做的那样。
  - D 改 `BarPayService` 里手动打折、抹零的几处漏洞时，基数照 C 用普通部分 N，并保留 `requireVouchersCovered`。
  - `BarOutputService` 跳过 kind 1 这一处，D 改"出品能翻以前"时要留着。
- **E 存酒、记账、小结**：
  - "结账时在单上直接点存酒"：从单上选酒时跳过 kind 1（套餐那一行没有酒款）；套餐里的杯（kind 2，比如套餐里的一瓶酒）可以存。
  - 记账：团购的收入口径 C 已经写好（3.0.6），E 改记账时保留那段注释。
  - 小结"补上让利"：团购优惠（结清记录的 `groupon_off`）算不算"让利"由 E 定。E 的方案（11-30 17:23）定为不算，C 这边没有要配合改的。

### 8.4 第 2 批

- 客人小程序的酒单从 `bar_product` 取，团购项目在另一张表，自然不会出现。
- 云打印机出酒单时，套餐打成一行"美团 · 双人特调"，下面列几杯。
- 接真支付不影响团购券：团购的钱平台直接结给店，不走何吉的通道（调研的推断）。

### 8.5 以后的自动核销（这一轮不做，要用户另外点头）

- 要做的话：给 `bar_groupon` 加"平台上的团购编号"一栏，做成单独的模块，每接一家平台加一个适配，关掉不影响收银（调研的建议）；扫码以后由平台告诉是哪家、哪个项目、券码，自动建一笔团购券收款；"手填"收起来或者单独标出。这一步建的团购项目表、收款上的平台和券码，那时候都接着用。

### 8.6 文档（C 做完时一起改）

- 05：C 的完成记录（规矩里标 Claude 定的那几条请用户过目）。
- 02：第 2.1 节第 6 步（团购券怎么记）、第 2.4 节交班单（按平台、按店员）、第 2.5 节（套餐的业绩和提成）、第 2.6 节（3.0.6 那段话）、第 3 节数据表（团购项目、订单明细、订单、收款、提成规则各加的栏）。
- CLAUDE.md"要记住的几件事"：订单明细的 `kind` 三种和"谁看哪几种"；应收的新算法（套餐不打折、团购优惠最后减）；团购券只走 `/bar/pay/groupon`；错误码号段。
- 规矩清单是底稿，不改；第二部分那条的新说法写进 05 的完成记录。

## 9. 工作包划分

**动手前**：A 做完、测试全过之后再开 C；`bash 代码/scripts/backup-db.sh` 备份数据库，代码整份拷一份到项目外的备份文件夹（跳过 `node_modules`、`target`、`dist`）。不存版本，除非用户说。

**顺序**：C0 先做完 → C1、C2、C3、C4、C5a、C6 可以同时写 → C5b 等 C5a 的 `api/bar.ts` 和 `utils/` 写好 → 联调 → 点一遍。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| C0 地基 | 建表脚本、数据对象、新查询类、错误码、测试帮手 | `backend/sql/bar/030_groupon.sql`、`031_groupon_order.sql`、`032_groupon_payment.sql`、`033_groupon_report.sql`；`dal/dataobject/` 下新的 `BarGrouponDO`，改 `BarOrderItemDO`、`BarOrderDO`、`BarPaymentDO`、`BarCommissionRuleDO`、`BarOrderSettleDO`、`BarShiftDO`；`dal/mysql/BarGrouponMapper.java`（新）；`service/BarCouponQuery.java`（新）；`enums/ErrorCodeConstants.java`；`tests/lib.mjs` | A 做完。交付标准：能编译；4 个脚本在副本库和本机库跑通；A 做完以后的全部测试照样全过 |
| C1 团购项目 | 增删改查、删酒时拦 | `service/BarGrouponService.java`（新）、`controller/admin/groupon/BarGrouponController.java`（新）、`service/BarCatalogService.java`；测试 `fix-c-groupon-item.test.mjs`（新）、`isolation.test.mjs` | C0 |
| C2 单上的套餐 | 点套餐、退套餐、并台、出品、预设优惠不碰套餐、明细多回几项 | `service/BarOrderService.java`、`service/BarAdjustService.java`、`service/BarOutputService.java`、`service/BarPromoService.java`、`controller/admin/order/BarOrderController.java`；测试 `fix-c-groupon-order.test.mjs`（新） | C0。退套餐时的"收了券的先退券"要等 C3 能收券才测得了，测试写在 C2、联调时跑 |
| C3 收券、退券、交班单 | 应收新算法、收券、退券、代金券检查、结清记录、交班单、记账注释 | `service/BarPayService.java`、`service/BarSettleService.java`、`service/BarShiftService.java`、`service/BarLedgerService.java`（只改注释）、`controller/admin/pay/BarPayController.java`；测试 `fix-c-groupon-pay.test.mjs`（新） | C0 |
| C4 业绩和提成 | 套餐的业绩、提成单设、提成表两栏 | `service/BarStatsService.java`、`service/BarPerfService.java`、`controller/admin/perf/BarPerfController.java`；测试 `fix-c-groupon-perf.test.mjs`（新）、`bar-perf.test.mjs` | C0 |
| C5a 商家端·共用、点单、桌台 | 接口类型、平台和扫码的小工具、共用样式、点单页团购、选杯面板、桌台详情、退单面板、待办 | `app/src/api/bar.ts`、`app/src/utils/groupon.ts`（新）、`app/src/utils/scan.ts`（新）、`app/src/App.vue`、`app/src/components/SetPicker.vue`（新）、`app/src/pages/order/index.vue`、`app/src/components/TableDetail.vue`、`app/src/components/ItemAdjust.vue`、`app/src/components/WorkStaff.vue` | 第 4 节的接口约定；真点要等 C1、C2 |
| C5b 商家端·结账、交班、今日订单 | 团购券面板、结账页、退券、交班页、今日订单 | `app/src/components/GrouponSheet.vue`（新）、`app/src/pages/pay/index.vue`、`app/src/pages/shift/index.vue`、`app/src/pages/orders/index.vue` | C5a 的 `api/bar.ts`、`utils/`；真点要等 C3 |
| C6 店铺后台 | 酒单页"团购"、提成页套餐 | `admin-web/src/api/bar/index.ts`、`admin-web/src/views/shop/menu/index.vue`、`admin-web/src/views/shop/menu/GrouponPanel.vue`（新）、`admin-web/src/views/shop/commission/index.vue` | 第 4 节的接口约定；真点要等 C1、C4 |

**联调**（C1–C4 都交了之后，一个人做）：删掉 `BarPayService.payable` 老的四个参数的转调，全量编译；`bash scripts/restart-backend.sh --build`；`node --test tests/` 连跑两遍；`scripts/seed-demo.mjs` 加三个演示团购项目（店里还没有团购项目时才建）：美团"双人特调"套餐 99 元（金汤力 1、莫吉托 1、盐烤坚果 1）、抖音"微醺两杯"套餐 108 元（招牌任选 2 杯）、美团"58 代 100"代金券；再接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **套餐不参加打折、减免、抹零、预设优惠**（Claude 定）：这是这一步改动最大的一条规矩，应收算法、权限、结清记录、预设优惠、业绩摊法五处都跟着改。理由是"券价已经是卖定的价"，但有的老板可能想"熟客连套餐一起打 9 折"。要是用户不同意，改回整单打折的话，套餐券的金额就要改成"套餐打折后的钱"，也能做，但团购收入就跟平台对不上了。开工前最好问一句。
2. **代金券的几条**（Claude 定）：只抵普通酒水；抵不满券面只抵到还差；还差比售价少不能用；用了代金券以后退普通酒要先退券。都是为了账不出负数，但都是 Claude 想的情形，没在真店里看过客人怎么用券。
3. **套餐那一行的商品编号是 0**：钱在套餐那一行、活在下面几杯，这样分是干净的，但所有读订单明细的地方都要分清三种行。这一步已知的地方都列在 3.2 和 8.3 里；以后谁新写一段读明细的代码忘了分，就会把套餐当成一款酒、或者把杯算进钱。靠 `BarOrderService` 开头那张表和测试兜着。
4. **"只能整张退"理解成"整笔退"**（Claude 定）：一笔记了两张、只退一张的，要整笔退了再记一张。用户说的"整张退"本意是不能退半张，整笔退比它更严，但店员多点两下。
5. **结清的单退券要先反结账**（Claude 定）：账最干净，但交了班的单只有店主能反结账，第二天平台那边撤了券，店员自己处理不了。
6. **按钮写"团购券"不写定稿的"团购核销"**（Claude 定）：定稿（用户看过的文字）结账页那一格写的是"团购核销"。系统并不替平台核销，写"核销"怕新店员以为点了就验过券、忘了去经营宝验，平台就不给店里结钱。接上自动核销以后再换成"团购核销"。这条跟定稿不一样，要请用户看。
7. **平台只有美团、抖音**：照用户的原话。店里卖快手、小红书的券现在只能记成"手填"并选一个不对的平台；要加"其他"，是一行代码加一个选项。
8. **券码**：扫出来是什么只查到抖音的（一个短链接），美团的二维码里是什么没查实；手记的码事后能不能跟平台记录一张张对上，调研里也写了没实测。所以券码只做选填，查重只查"同一个字一模一样"。扫码在小程序和 App 上没有真机试过（这台电脑没装微信开发者工具）。
9. **套餐里的酒按默认规格出**（Claude 定）：要换基酒这种加价的，套餐里做不了；老板想卖"升级版"就再建一个套餐。
10. **工作量**：比 05 里"每步两三个小时"的估计多：后端改 20 个左右的类，商家端 13 个文件，后台 4 个，测试约 30 条。时间没法准估，做完 C0 和 C1 以后按实际速度再报。
11. **A 还可能在改**：这份是照 A 16:47 那一版写的，A 的类名、方法名（`BarSettleService.off`、`hold(动作)`、`requestId`、`clearTable`、`lockOpenOrder` 的反结账判断）要是定稿时变了，C 照 A 的最终写法改名，做法不变。B 的方案写这份时还没有，团购项目的管理权限等 B 定了再填具体写法。

**最没把握的三处**：第 1 条套餐不参加任何打折，是 Claude 定的、影响面最大，用户可能有不同想法；第 2 条代金券的几条边界规矩，是凭推理定的，没有真店的用法做依据；第 3 条套餐那一行没有真的酒款编号，以后的代码只要有一处忘了分三种行就会算错钱或者数错杯。
