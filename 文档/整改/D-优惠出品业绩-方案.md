# 整改 D：优惠、出品、业绩 · 实现方案（定稿）

> 2026-11-30 Claude 起草，同一天按评审意见改成这一版定稿。草稿原样留在同一个文件夹的 `D-优惠出品业绩-方案-草稿.md`；评审一共 21 条（必须改 4 条、建议改 9 条、小问题 8 条），逐条怎么核实、怎么处理的见第 12 节。
> 依据：`文档/05-开发文档.md` 第 5 节"过目规矩"第 8、9、11 题和"整改计划"D 那一行，第 3、4 节；`文档/规矩清单-2026-11-29.md` 第一部分第 8、9、11 题，第三、四、七部分里跟 D 有关的条目（编号见第 1 节），第八部分的原话；`文档/03-决策记录.md` 第 113、114、116、122、123、125 行；`文档/02-系统设计.md` 第 2.5、2.7、2.9 节；`文档/06-设计规范.md`（文字照第 1.7 节，颜色照第 1.6 节）。
> 代码读的是整改前的备份（`备份/整改前-2026-11-30/代码`）。D 的代码在 A、B、C 之后写，方案写在它们改完的基础上，三份方案都逐条对过：A 用定稿（`A-收银和交班-方案.md`，17:40 那一版），B 用 `B-权限和员工-方案.md`，C 用 `C-团购项目-方案.md`。A 的营业日、结清记录（结清正、反结账负）、`hold(动作)` 的几种按法、清台、反结账（含"结清后退过款的单不能反结账"、补单 `backfill`）、`requestId` 防重复、交班单的新内容；B 的岗位勾选（`canUsePromo`）、"看营业数""看账和提成"两个开关、赠送每班上限；C 的套餐（明细分三种 `kind`）、应收新算法（套餐不参加打折，团购优惠最后减）、业绩里套餐整份给点它的人——都照用，不另起一套。跟它们对不上、或者要改它们写好的东西，写在第 8 节。
> 规矩清单的编号（比如 4b-12）指清单第八部分那一条。用户没定过、Claude 自己定的做法，都标了"（Claude 定）"，D 做完合在第 11 节那张表里请用户过目。标"待用户定"的一处，开工前先问（0.1）。

## 0. 先说结论

- **单上的优惠拆成三个位置，各记是谁给的**：手动（打折、减免）、预设优惠（打折、满减）、抹零。手动和预设优惠二选一，换的时候先确认；抹零跟谁都不冲突，也不看权限。"抹零、手动改折扣把预设优惠变成死数"（1d-补1、4b-8、4b-9、1f-补2、4b-补2）和"优惠全记在最后改的人头上"（1d-5、1f-补6）一起解决。
- **应收照 C 的算法再加一项**：应收 = 抹零(max(0, round(N × 折扣) − 减免 − 预设优惠让的)) + 套餐部分 − 团购优惠，N 是普通酒（合计 − 套餐部分）。打折、减免、预设优惠、折扣权限都只看普通酒，套餐不参加（C 定的）。
- **预设优惠按每一样酒算**：每样普通酒记"被预设优惠让掉多少"（`bar_order_item.promo_off`），单上记合计（`bar_order.promo_off`）。欢乐时光看每一轮的下单时间和营业日，只给时段里下单的那几轮打折；分类、某一款酒、满减的范围都走同一条路。单子一变就重算，不再自动去掉；用的那一刻把这条优惠的样子（含能用的岗位）存在单上，老板之后改了、删了都不影响这张单，"谁能取消它"也按存下的样子在核心里查，核心不用去读模块的表。
- **满减用上以后退到不满门槛怎么算：开工前问用户（0.1）**。推荐"封顶"（应收不超过"门槛 − 减额"），退了酒应收不会反而变多。答复之前那一句照现在写（不满就不减），退之前面板上先提示。
- **出品后退照数据走**：退单那一刻这一轮出品了，就算出品后退。反结账时，补单那一轮退掉自动算没出品；别的已出品的轮次默认算出品后退，店员可以改成"未出品"，系统记下是谁改的，交班单上看得到。出品统计照算、单独标出；交班单、老板工作台单列。送了又退的那杯只算一次（算退单）；赠送记在动手送的人头上。
- **业绩和提成用同一个摊法**：新的核心类 `BarShareService` 从结清记录算每样酒、每个人分到多少：套餐那一行整份给点它的人（C），剩下的按普通酒的折后底数摊（预设优惠只落在打了折的那几杯上）。结清后的退款要先选"按杯退"还是"按比例"：按杯的只扣点这几杯的人，按比例的只摊普通酒。`BarStatsService` 和 `BarPerfService` 只调它、不自己摊，所以加上营业日、反结账、套餐之后，两边每个人的业绩还是同一个数。
- 提成：店主只算业绩不算提成；提成表列出那个月在职的所有员工；第一次设规则能从本月 1 号算起；店员手机上能看规则；点单人是空（客人自助）不再报错。
- 出品页能翻以前的日、班、周、月；"扫码点单"改叫"客人自助"。
- 每条优惠用了几次、让了多少：交班单分开列预设和手动；老板工作台多一行，点开看每一条。
- 工作量：数据库 5 个改结构的脚本（040–044），加 1 个补老数据的脚本（045，联调时才放进去，照 A 的做法）；后端改 12 个服务类、6 个控制器、8 个数据对象，新加 2 个类、2 张表的数据对象和 Mapper；商家端改 12 个文件、新加 2 个组件；店铺后台 3 个文件；测试新加约 60 条。分 8 个工作包（第 9 节），地基包先做完，其余可以几个人同时写。

### 0.1 开工前先问用户的一件事（待用户定）

评审要求：这一条会改"客人付多少钱"，是 Claude 定的新算法，开工前先问。一次只问这一题。

**问：满减用上以后，客人又退了酒、不够门槛了，应收怎么算？**

- 你同意直接修的（清单第四部分第 3 条）："满减不够条件时都先提示店员，退了酒应收不会反而变多"。现在的毛病（4b-11）：满 300 减 30，合计 310、应收 280，客人退掉一杯 20 的，合计 290 不满 300，减的 30 一下子全没了，应收变成 290，退了一杯反而多付 10。
- **推荐：封顶**。不满门槛时，应收最多是"门槛 − 减额"（这个例子是 270）；退得再多就按实际合计付，不再减。退之前，退单面板上先写"退后应收 ¥270　原 ¥280"。退了酒应收只会变少；加回门槛以上，自动又减满 30。代价：合计在 270 到 300 之间时，客人付的固定是 270，满减还在"部分地减"。
- **另一种：不满就不减**，退之前面板上先写"满减不满 300　退后应收 ¥290　原 ¥280"，店员看了再退。这样"退了酒应收不会反而变多"那半句做不到，选它等于放弃这半句，要你明说。
- 两种都一样的：满减用上以后不再自动去掉，退到不满时挂着、让 0 元（或封顶的那部分），加回来自动恢复（4b-补1）；点"用"的那一刻仍然要够门槛。
- 答得不一样改哪：只改 `BarPromoService.thresholdOff` 一句，和 `fix-d-promo` ② 的期望。旧测试 `bar-promo` 里那一条（退到 252）两种答法结果一样。
- 答复之前怎么写：D3 先写别的，这一句放最后；写到这里还没答复，就先照"不满就不减"写（跟现在的算法一样，不加用户没定过的算法），退之前照样先提示；等答复了再补那一句和 ② 的期望，不挡这一步的其余部分。

## 1. 总览：每一条落到哪一节

| # | 要做的 | 规矩编号 | 主要在 |
| --- | --- | --- | --- |
| 1 | 欢乐时光按每一轮的下单时间：只给时段里下单的几轮打折，结账时随时能点、过了时段也能用；限了时段的满减、送酒只看时段里点的 | 第 8 题（4b-12） | 3.0.2、3.2 `BarPromoService`、4、5.2 |
| 2 | 出品后退：照样能退，单独记；出品统计照算、单独标；交班单、工作台单列谁退了几杯、多少钱 | 第 11 题（1e-14） | 3.0.6、3.2 `BarAdjustService` `BarOutputService` `BarStatsService` `BarShiftService`、5.3、5.6–5.8 |
| 3 | 优惠能限定到某一款酒（满减也能限定范围） | 4b-18 | 3.0.2、2（040）、6.1 |
| 4 | 每条优惠用了几次、让了多少，在交班单和老板手机上看得到；交班单分开列预设和手动 | 4b-15、4b-16、4b-6 | 3.0.12、3.2 `BarStatsService` `BarShiftService`、4、5.6、5.7 |
| 5a | 每改一次优惠都留记录 | 1d-5 | 3.0.4、2（041） |
| 5b | 抹零不顶掉原来给折扣的人 | 1f-补6、1d-5 | 3.0.1 |
| 5c | 别人给的折扣只有他本人、权限不低于他的人或店主能撤 | 1f-8、1d-补3 | 3.0.4 |
| 5d | 退单后减免超出给的人的权限就自动降下来 | 1d-17、1e-15、1f-17 | 3.0.4 |
| 5e | 预设优惠要替换手动折扣时先提示 | 4b-7 | 3.0.1 |
| 5f | 满减不够条件先提示；退了酒应收不会反而变多 | 4b-11、1e-补2、4b-补1 | 0.1、3.0.3、3.0.14（预览） |
| 5g | 按分类打折只摊到打了折的那几杯 | 4b-19、1e-补1、3b-补1 | 3.0.2、3.0.8 |
| 5h | "送一杯"送最便宜的那杯 | 4b-4、3c-补3 | 3.0.2 |
| 5i | 一样酒里有送有收钱时，退单让店员选退哪种 | 1e-3、3c-18、4b-补3 | 3.0.6 |
| 5j | 满减的减额不能等于门槛 | 4b-20 | 3.2 `BarPromoService.clean` |
| 5k | 新建优惠可选先停用 | 4b-23 | 4、6.1 |
| 5l | 优惠按钮写上几折、时段；送过的标"已送" | 4b-26、4b-27 | 4、5.2 |
| 5m | 并台挂两条的漏洞 | 4b-3 | 3.0.5 |
| 5n | 并台借折扣的口子 | 第七部分第 1 条（1d-18） | 3.0.5 |
| 6 | 抹零和手动改折扣不再把预设优惠变成死数 | 1d-补1、4b-8、4b-9、1f-补2、4b-补2 | 3.0.1 |
| 7 | 酒单上删掉的酒和分类，在提成规则和优惠里自动去掉并提示，不再卡住保存 | 3b-25、4b-补4 | 3.0.11 |
| 8 | 退款时勾退的是哪几杯，只扣点这几杯的人的业绩提成；出品数不跟着减 | 3b-10、1e-28 | 3.0.9 |
| 9 | 店主只算业绩不算提成；提成表列出所有在职员工；第一次设规则可从本月 1 号起算；店员手机能看规则 | 3b-14、3b-26、3b-3、3b-20 | 3.0.10 |
| 10 | 修好业绩报错（点单人是空的明细） | 3b-补3 | 3.0.8 |
| 11 | 出品能翻以前的日子、班次、月份；本班出品按下单班次；那一栏叫"客人自助" | 3c-6、3c-8、3c-23、3b-补2、3c-17 | 3.0.13 |
| 12 | 赠送记在动手送的人头上；送了又退只算一次 | 3c-14、1e-39、3c-补1、3c-补2、4c-补2 | 3.0.7 |
| 13 | 第 9 题：`BarPerfService` 开头说明补一句"打了折也给整份，只有整单免成 0 元才不给" | 3b-6 | 3.3 |
| 14 | 顺带（清单第四部分第 1、2 条里属于 D 这几个模块的细节）：删优惠要点两下；提成比例后端也限 0–50%、半个点一档；添加酒款不止前 200 款 | 4b-25、3b-22、3b-24 | 3.2、6 |

**跟着 C 改的**（不是新范围，是 D 的改动落在 C 改过的东西上）：应收、结清记录、业绩摊法、结清后的退款、退套餐时的出品后退，都照 C 的"套餐不参加优惠、套餐整份给点它的人"来（3.0.1、3.0.6、3.0.8、3.0.9，第 8.3 节）。

不在这一步：优惠按岗位勾选（第 1 题）、有权限的员工能建优惠、赠送每班上限（第 10 题）、"看全店的数"拆成两个开关、"每人卖了多少"收进模块（都是 B）；赠送上限"送了又退占不占额度"照 B 定的毛数算，要不要改请用户定（第 11 节第 21 条），D 不动 B 的算法；团购项目（C）；小结怎么写（E）。D 只在第 8 节写清楚跟它们怎么接。

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，`bash 代码/scripts/migrate-db.sh` 按文件名顺序执行，排在 A（013–018）、B（020–022）、C（030–033）之后。照 A 的做法：**执行前先 `bash 代码/scripts/backup-db.sh`，先在恢复出来的副本库上试跑**（MySQL 的 `ADD COLUMN` 中途出错不能重跑）。新加的栏不写 `AFTER`（A、B、C 也会动这几张表，不依赖它们加的栏的位置）。

**结构和补老数据分开**（照 A 第 2.3 节的教训，评审外 Claude 对照 A 定稿补的）：040–044 只改结构、不动数据，D0 就跑；补老数据的语句全写成"只补没补过的"，单独放 `backend/sql/bar-later/045_backfill_d.sql`（`migrate-db.sh` 只认 `sql/bar/*.sql`，放在这里不会被执行），D0 写好、在副本库上试过，联调时才挪进 `sql/bar/`。为什么：D0 跑完到 D1–D3 写完之间，本机还跑着 A–C 的老代码，有人点预设优惠时还会把让的钱写进折扣、减免，往 `category_ids` 里写；补老数据要是在 D0 就跑，这几个钟头里新写的行就漏了。

| 文件 | 管什么 | 什么时候放进 `sql/bar/` |
| --- | --- | --- |
| `040_promo_scope.sql` | 预设优惠能用的酒：分类加上某一款酒，带名字；满减也能用 | D0 |
| `041_order_discount.sql` | 单上三个优惠位置各记是谁；预设优惠让掉的钱（单上合计、每样酒各多少）；用的那一刻的优惠样子；结清记录跟着加；优惠改动记录表 | D0 |
| `042_adjust_made.sql` | 出品后退；退的是送的那几份、退的是哪一条赠送；一次退单拆成几条时怎么串起来；反结账里改成"未出品"的人；按优惠送的记下优惠名；点单人可以是空 | D0 |
| `043_refund_item.sql` | 退款勾杯的明细表；退款记下是按杯还是按比例 | D0 |
| `044_commission_backdate.sql` | 提成规则记"这一版是从本月 1 号算起的" | D0 |
| `045_backfill_d.sql` | 补老数据（只补没补过的，跑几遍结果都一样） | D0 写好放 `backend/sql/bar-later/`；联调时挪进 `sql/bar/` |

新表都带 `tenant_id`、`creator`、`create_time`、`updater`、`update_time`、`deleted`，`tests/schema.test.mjs` 会查。

### 2.2 每个脚本的内容

**040_promo_scope.sql**

`bar_promo` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `scope` | json NULL | 能用这条优惠的酒：`[{"kind":1,"id":3,"name":"招牌"},{"kind":2,"id":17,"name":"金汤力"}]`。kind 1 是分类，2 是某一款酒；name 是保存时的名字，酒单上删了也认得出。空着就是整单。打折、满减都能用；送酒不用（送哪款酒还是 `gift_product_id`） |

`category_ids` 不删；D3 写完以后不再读写（留着对照、回退）。老数据搬进 `scope` 在 045 里做。"新建可先停用"用原来的 `enabled`，不改表。

**041_order_discount.sql**

`bar_order` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `promo_off` | int NOT NULL DEFAULT 0 | 预设优惠（打折、满减）让掉多少，单位：分。等于这张单每样酒的 `promo_off` 之和。用着手动折扣的单是 0 |
| `promo_by` | bigint NULL | 谁用的预设优惠 |
| `promo_rule` | json NULL | 用的那一刻这条优惠的样子：方式、几折、范围、满多少减多少、星期、钟点、能用的岗位（B 的 `position_ids`）。之后老板改了、停了、删了，这张单照旧按它算；"谁能取消它"也按它查 |
| `rate_by` | bigint NULL | 手动打折是谁打的 |
| `reduce_by` | bigint NULL | 手动减免是谁减的 |
| `wipe_by` | bigint NULL | 谁抹的零 |
| `manual_floor` | int NULL | 最后一次把手动折扣改深（或深度不变）的人当时"最多优惠到几折"（百分数）。退单后减免自动降看它。10 是不限；空是老数据（不自动降） |

`discount_by` 不删，以后不再读写。

`bar_order_item` 加 `promo_off int NOT NULL DEFAULT 0`（这一样酒被预设优惠让掉多少；不在时段、不在范围、套餐那一行和套餐里的杯都是 0）。

`bar_order_settle`（A 的结清记录，C 加过 `groupon_amount`、`groupon_off`）加 `promo_off int NOT NULL DEFAULT 0`、`promo_by bigint NULL`、`rate_by bigint NULL`、`reduce_by bigint NULL`、`wipe_by bigint NULL`。A 的 `discount_by` 不再写。`items` 这个 json 里每样酒多三项：`promoOff`、`specText`、`unitPrice`（不改表，代码里写；C 加的 `kind`、`grouponId` 照留）。

新表 `bar_order_discount_log`（每改一次优惠记一条，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `order_id` | bigint NOT NULL | 哪张单 |
| `action` | tinyint NOT NULL | 1 打折 2 减免 3 抹零 4 用预设优惠 5 取消预设优惠 6 手动和预设互相换掉 7 退单后减免自动降 8 删掉的优惠自动取消（只有老数据会有） |
| `before_text` | varchar(40) NULL | 改之前，给人看的：`无`、`8 折`、`减 ¥20`、`熟客 9 折` |
| `after_text` | varchar(40) NULL | 改之后 |
| `operated_by` | bigint NULL | 谁改的；系统自动的是空 |
| `operated_at` | datetime NOT NULL | 几点 |
| `shift_id` | bigint NULL | 当时进行中的那一班（只读一下，不按住、不开班：改优惠不动钱，A 的表里"改优惠"不碰班次） |
| `biz_date` | date NULL | 当时的营业日 |

索引：`idx_tenant_order (tenant_id, order_id)`。

**042_adjust_made.sql**

`bar_order_item` 加 `void_made_quantity int NOT NULL DEFAULT 0`（退掉的里面，有几份是出品之后才退的；套餐那一行是 0，记在下面几杯上）；`ordered_by` 改成可以是空（`MODIFY COLUMN ordered_by bigint NULL COMMENT '谁点的；客人自己扫码点的是空，算"客人自助"'`。第 2 批的扫码点单本来就要这样，现在改是为了能测"点单人是空不再报错"，Claude 定。`bar_order_batch.ordered_by` 这一步不动，第 2 批再改）。

`bar_order_adjust` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `after_made` | bit(1) NOT NULL DEFAULT b'0' | 这条退单算出品后退。赠送的这一栏不用 |
| `made_set_by` | bigint NULL | 反结账中，这一轮已出品、却被店员改成"未出品"的人（3.0.6）；照数据走的是空 |
| `from_gift` | bit(1) NOT NULL DEFAULT b'0' | 退掉的是送出去的那几份 |
| `ref_id` | bigint NULL | 退的是送出去的：退的是哪一条赠送记录 |
| `split_of` | bigint NULL | 一次退单拆成了几条（3.0.6）：第二条起记第一条的编号；第一条和没拆的是空 |
| `promo_name` | varchar(12) NULL | 按预设优惠送的（和退掉这种送的）：当时那条优惠的名字（交班单、明细里显示，核心不用去查模块的表） |

索引：`idx_tenant_ref (tenant_id, ref_id)`、`idx_tenant_item (tenant_id, item_id)`、`idx_tenant_split (tenant_id, split_of)`。

**043_refund_item.sql**

新表 `bar_refund_item`（结清后的退款勾了哪几杯，每样酒一条，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `refund_id` | bigint NOT NULL | 哪一笔退款 |
| `order_id` | bigint NOT NULL | 哪张单 |
| `settle_id` | bigint NOT NULL | 从哪一次结清里退（跟 `bar_refund.settle_id` 一样） |
| `item_id` | bigint NOT NULL | 哪样酒 |
| `product_id`、`product_name` | | 当时的酒 |
| `ordered_by` | bigint NULL | 谁点的（扣谁的业绩） |
| `quantity` | int NOT NULL | 勾了几杯 |
| `amount` | int NOT NULL | 这笔退款里摊到这样酒上的钱，单位：分。一笔退款的几条加起来正好等于退款金额 |

索引：`idx_tenant_refund (tenant_id, refund_id)`、`idx_tenant_settle (tenant_id, settle_id)`。

`bar_refund` 加 `share_mode tinyint NULL`：结清后的退款是怎么摊的，1 按杯、2 按比例（3.0.9）；结清前的退款和老数据是空。

**044_commission_backdate.sql**

`bar_commission_rule` 加 `backdated bit(1) NOT NULL DEFAULT b'0'`（这一版是第一次设规则时选了"从本月 1 号算起"的）。

**045_backfill_d.sql**（放 `backend/sql/bar-later/`，联调时才挪进 `sql/bar/`）

每一句都带"没补过"的条件，跑几遍结果都一样：

```sql
-- 1. 优惠的范围：category_ids 搬进 scope，带上分类名（删掉的分类表里还在，名字取得到）
UPDATE bar_promo p
JOIN (SELECT p2.id AS pid,
             JSON_ARRAYAGG(JSON_OBJECT('kind', 1, 'id', c.id, 'name', c.name)) AS s
      FROM bar_promo p2,
           JSON_TABLE(p2.category_ids, '$[*]' COLUMNS (cid BIGINT PATH '$')) j,
           bar_category c
      WHERE c.id = j.cid AND p2.scope IS NULL
      GROUP BY p2.id) x ON x.pid = p.id
SET p.scope = x.s
WHERE p.scope IS NULL;
-- 2. 按优惠送的赠送记录：记下当时的优惠名
UPDATE bar_order_adjust a JOIN bar_promo p ON p.id = a.promo_id
SET a.promo_name = p.name
WHERE a.promo_id IS NOT NULL AND a.promo_name IS NULL;
-- 3. 用着预设优惠的单（进行中、已结清都算）：原来让的钱混在折扣、减免里，挪到 promo_off。只算普通酒 N = 合计 − 套餐部分（C）。
--    promo_off 那一项必须写在最前面：MySQL 的 SET 从左往右算，后面的项看到的是前面改过的值
UPDATE bar_order
SET promo_off = LEAST(total_amount - groupon_amount,
                      (total_amount - groupon_amount)
                      - FLOOR(((total_amount - groupon_amount) * discount_rate + 50) / 100) + reduce_amount),
    promo_by = discount_by, discount_rate = 100, reduce_amount = 0
WHERE promo_id IS NOT NULL AND (discount_rate < 100 OR reduce_amount > 0);
-- 4. 进行中、用着预设优惠、还没存样子的单：补上那条优惠的样子（含能用的岗位；删掉的优惠表里还在，照样取得到）
UPDATE bar_order o JOIN bar_promo p ON p.id = o.promo_id
SET o.promo_rule = JSON_OBJECT('type', p.type, 'rate', p.rate, 'scope', p.scope, 'threshold', p.threshold,
                               'reduce', p.reduce, 'days', p.days, 'startTime', p.start_time, 'endTime', p.end_time,
                               'positionIds', p.position_ids)
WHERE o.status = 0 AND o.promo_id IS NOT NULL AND o.promo_rule IS NULL;
-- 5. 手动的：老数据只知道最后动的人，三个位置都记给他
UPDATE bar_order SET rate_by = discount_by WHERE promo_id IS NULL AND discount_rate < 100 AND rate_by IS NULL;
UPDATE bar_order SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_amount > 0 AND reduce_by IS NULL;
UPDATE bar_order SET wipe_by = discount_by WHERE wipe_zero = b'1' AND wipe_by IS NULL;
-- 6. 结清记录同样拆开（A 的 018 补出来的、A–C 的代码写的，预设优惠让的钱都算进了 rate_off、reduce_off）
UPDATE bar_order_settle
SET promo_off = rate_off + reduce_off, rate_off = 0, reduce_off = 0,
    discount_rate = 100, reduce_amount = 0, promo_by = discount_by
WHERE promo_id IS NOT NULL AND (rate_off > 0 OR reduce_off > 0);
UPDATE bar_order_settle SET rate_by = discount_by WHERE promo_id IS NULL AND rate_off > 0 AND rate_by IS NULL;
UPDATE bar_order_settle SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_off > 0 AND reduce_by IS NULL;
UPDATE bar_order_settle SET wipe_by = discount_by WHERE wipe_off > 0 AND wipe_by IS NULL;
```

老单每样酒的 `promo_off` 补不出来（SQL 做不了按比例分毫不差地摊），留 0：进行中的老单下一次加单、退单时按存下的样子重算出来；没动过就结清的，结清时按"摊给每样收钱的普通酒"兜底（3.2 `BarSettleService`）。老的结清记录每样酒没有 `promoOff`、没有 `kind`，就照原来的摊法（预设优惠摊给全桌），以前的数一分不变。`manual_floor` 老数据留空：不自动降。

D0 的核对：在副本库上跑 045，再跑一遍，各表行数和改到的行数不变；补完以后每张进行中的单，按新公式算的应收跟补之前按老公式算的一样（写一句 SQL 两边各算一遍比）。

### 2.3 老数据补完以后的样子

- 演示店二楼酒馆用过"欢乐时光""熟客 9 折"的单，折扣、减免变成 100、0，让的钱挪到 `promo_off`，应收不变。
- 以前的结清记录：预设优惠让的钱从"打折、减免"挪到"预设优惠"。A 做完之后存死的老交班单不变；现查的报表（工作台、业绩、提成表）里，以前那几张单的让利从"打折"挪到"优惠"，金额、业绩、提成一分不变。
- 老的退单都算"出品前退"、"退的是收钱的"，老的赠送没有"送了又退"的冲抵（分不出来，Claude 定）。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 单上的优惠：三个位置；应收

| 位置 | 存在哪 | 记谁给的 | 规矩 |
| --- | --- | --- | --- |
| 手动 | `discount_rate`、`reduce_amount` | `rate_by`、`reduce_by`；`manual_floor` | 看岗位"最多优惠到几折"，打折加减免合起来算（1f-5 照现在），按普通酒 N 算（C） |
| 预设优惠 | `promo_id`、`promo_name`、`promo_rule`、`promo_off`、每样酒的 `promo_off` | `promo_by` | 看 B 的岗位勾选（`canUsePromo`），不看"最多几折" |
| 抹零 | `wipe_zero` | `wipe_by` | 谁都能点，不看权限 |

应收（`BarPayService.payable`，全用"分"的整数）：

```
N        = 合计 − 套餐部分（groupon_amount，C）
打折后   = N × 折扣 ÷ 100，四舍五入到分
减完     = 打折后 − 减免 − 预设优惠让的，最少到 0
抹零后   = 抹零时把减完的角、分抹掉，否则就是减完
应收     = 抹零后 + 套餐部分 − 团购优惠（groupon_off，C）
```

手动和预设优惠同一时间只有一个在起作用：用着预设优惠时折扣是 100、减免是 0；用着手动的时 `promo_off` 是 0。送酒类的预设优惠不占这三个位置（照旧是一条赠送记录），能跟手动折扣同时有（4b-28 照现在）。套餐那一行不参加打折、减免、预设优惠、抹零（C）。

- **点抹零**：新接口 `/bar/pay/wipe`，只改 `wipe_zero`、`wipe_by`，不碰另外两个位置，也不查折扣权限。所以没有折扣权限的服务员在用着优惠的单上也能抹零，优惠还在、加单退单照样重算（1d-补1、4b-9）。收过钱照旧不能点（1d-15），反结账中能点（A）。改完调 C 的 `requireVouchersCovered`（反结账中抹零会让普通部分变少，不能少过代金券抵掉的）。
- **手动改折扣**：`/bar/pay/discount` 只收折扣和减免，抹零不再跟着传。单上用着预设优惠 → 先报 `PAY_REPLACES_PROMO`"替换「满 300 减 30」 · 应收 ¥290"，界面上这个按钮变"确认换"，再点一下带 `confirmReplace` 才做：预设优惠整个清掉（`promo_*` 清空、每样酒的 `promo_off` 清零），只留这次填的手动折扣。换掉的那条是别人用的，要过 3.0.5 那一关。照 C 按 N 查权限，最后调 `requireVouchersCovered`。不会再出现"点 9 折变成 9 折再减 30""点无也回不到原价"（4b-8、1f-补2）。这个方向的提示是 Claude 定的，跟 4b-7 对称。
- **用预设优惠**：单上有手动折扣 → 先报 `PROMO_REPLACES_MANUAL`"替换店长的 8 折 · 应收 ¥122.40"，确认后才换，换完手动的清掉（4b-7）。换掉的是别人给的手动折扣时，还要过 3.0.4 的"撤别人的折扣"那一关（Claude 定）。

#### 3.0.2 预设优惠按每一样酒算（欢乐时光、范围、送最便宜的）

**算法**（`BarPromoService.compute(order, rule)`，rule 是单上存的那份样子）：

1. 先挑"能用这条优惠的酒"：只看普通酒（kind 0，C：套餐那一行和套餐里的杯一律不碰）；这样酒还在收钱（金额大于 0）；在范围里（范围空就是整单；否则酒款在选的酒款里，或者它现在的分类在选的分类里）；在时段里（这样酒那一轮的营业日 `bar_order_batch.biz_date` 是选的星期几，下单时间 `ordered_at` 的钟点在几点到几点之间：开始那一刻算、结束那一刻不算，可以跨过半夜，照 4b-17）。
2. 打折：这些酒一共 E 分，让掉 `E − round(E × 几折 ÷ 100)`，再按每样酒的金额摊到每样酒上（`BarShareService.allocate`：先各自取整，剩下的几分钱补给零头大的，零头一样给编号小的）。
3. 满减：门槛看这些酒的合计 E（"精酿满 200 减 20"只看精酿），让多少见 3.0.3（`thresholdOff`），同样按金额摊到这些酒上。
4. 送一杯：挑这款酒里还在收钱、在时段里的那几行普通酒，送单价最低的一杯；一样便宜的送最后点的那杯（Claude 定，跟原来一致）（4b-4、3c-补3）。

**存**：每样酒的 `promo_off` 写进 `bar_order_item`（只更新变了的那几行），合计写进 `bar_order.promo_off`。核心算应收只看单上的合计，不用认识模块；结清时把每样酒的 `promo_off` 抄进结清记录，业绩和提成按它摊（3.0.8）。

**什么时候重算**：点"用"、取消、单上的合计变了（加单、退单、赠送、并台、反结账里的补单，都走 `totalNotifier.changed(order)`）。时段看的是每一轮的下单时间，下了单就不变，所以不用到点去重算。

**不再自动去掉**：用上以后，单子变了只重算，算出来是 0 就是 0，结账页写"暂无可优惠的酒"或"还差 ¥X 才满 300"；单子再变回够条件，自动又有了（4b-补1）。只有老数据（没存样子的单）碰上优惠被删了才去掉，记一条改动记录（action 8）。

**存一份样子**：点"用"时把这条优惠的样子（含 B 的能用的岗位 `positionIds`）存进 `bar_order.promo_rule`，重算都按它。老板之后改、停、删这条优惠，正在用的单照旧按原样算，单上写的名字也是原来的（清单第二部分"删改一条优惠时，正在结账的桌照旧按原优惠算"照这个做到底；原来的 4b-24"改过的下次加单退单按新规矩算"就不成立了，Claude 定，列进第 11 节）。

**点"用"的规矩**（评审改的，跟 4b-3 对齐）：

1. 什么时候都能点，过了时段也能点（第 8 题）。这张单上一样"能用的酒"都没有 → 不让用，写原因："没有 19:00–21:00 点的招牌"（Claude 定：先挂一条一分钱不让的优惠没有意思）。满减点"用"的那一刻仍然要够门槛（"还差 ¥26 才满 300"）。
2. **打折、满减之间直接换**：单上挂着一条打折或满减时，点另一条打折或满减就直接换成新的，不用先取消（4b-3 照现在）。换掉的那条是别人用的，要过 3.0.5"别人用的预设优惠谁能动"那一关。
3. **送酒和打折满减互斥**（4b-3 照现在）：这张单上任何一样酒有按预设优惠送的记录（按明细查，不按单号查，所以并台带过来的也算，见 3.0.5）→ 不能再用打折满减，也不能再送；单上挂着打折满减 → 不能用送酒。只有这两种情况叫"已经用了别的"（`usable` 的 `blocked`，提示"已用「熟客 9 折」"）。
4. 打折、满减收过钱、有扫码在等时不能用、换、取消（4b-10 照现在）；反结账中能（A）。送酒照旧只在等扫码时拦。
5. 单上有手动折扣 → 先确认替换（3.0.1）。
6. 岗位不在这条优惠里 → `PROMO_POSITION_DENIED`（B）。
7. 用、换、取消之后调 `payService.afterTotalChanged(order)`（C：代金券的检查在里面）。

例子（招牌 8 折，每天 19:00–21:00）：A3 18:30 点了金汤力 1 杯（68）；19:30 点了金汤力 1 杯、尼格罗尼 1 杯（146）；19:45 点了薯条（38，小食）；21:30 又点了金汤力 1 杯（68）。合计 320。23:00 结账时点"欢乐时光"：只算 19:30 那一轮的两杯招牌，146 打 8 折少收 29.20，金汤力那杯摊 13.60、尼格罗尼那杯摊 15.60，应收 290.80。之后退掉 19:30 那杯金汤力：时段里的招牌只剩尼格罗尼，少收 15.60，应收 252 − 15.60 = 236.40。

#### 3.0.3 满减不够门槛了（待用户定，0.1）

```
满减让多少：
  能用的酒的合计 E 够门槛：减额
  不够门槛：推荐（封顶）  在 0 和减额之间夹住（E − (门槛 − 减额)）
            另一种        0（不满就不减；答复之前先照这个写）
```

封顶时：够门槛减全额；差一点的，应收封顶在"门槛 − 减额"；差得多（E 不到"门槛 − 减额"）就不减。E 越少应收越少，E 越多应收越多，所以**退了酒应收只会变少，加了酒只会变多**，加回门槛以上自动减全额。

例子（满 300 减 30）：合计 310、应收 280。退掉一杯 20 的：合计 290 不满 300。原来满减没了，应收 290，退了一杯反而多付 10；封顶时应收 270（还减 20）。再退一杯 68 的：合计 222，不减，应收 222。又加两杯 68 的：合计 358，减 30，应收 328。

只写在 `BarPromoService.thresholdOff(E, 门槛, 减额)` 一处。"先提示店员"落在退单面板的预览上（3.0.14）：退之前就写"退后应收 ¥270　原 ¥280"（封顶时）或"满减不满 300　退后应收 ¥290　原 ¥280"（另一种）。

#### 3.0.4 手动折扣：谁能改、退单后自动降、每次留记录

**谁能改、撤别人给的折扣**（1f-8、1d-补3）：改哪一样就看哪一样是谁给的（打折看 `rate_by`，减免看 `reduce_by`）。自己给的随便改；别人给的，要改它、撤掉它、或者用预设优惠把它换掉，得是店主，或者自己岗位的"最多优惠到几折"不高于给的人现在岗位的（`我的 floor ≤ 他的 floor`，用新的 `permService.floorOf(他)`，店主算 10）。不然报 `PAY_DISCOUNT_NOT_YOURS`"店长给的折扣"。老数据没记给的人（极少），照原来谁都能改。

例子：店长（最多 7 折）给 A3 打了 8 折。服务员阿杰（不能优惠）、调酒师小周（最多 9 折）都撤不了、改不了；店长本人、店主，或者另一位最多 7 折以下的人能改。反过来小周给 A5 打的 9.5 折，店长能改。店主给的折扣只有店主能改（旧测试 `bar-staff` 第 125 行跟着改，7.3）。

**把优惠改浅不看"最多几折"**（Claude 定）：改完之后客人付的不比原来少（折扣改浅、减免改小、改回"无"），就不再查"最多优惠到几折"，只查上面那条"是不是别人的"。原来的写法会出现：店长在小周的 9.5 折上加了减免，小周想把自己的 9.5 折撤掉反而被拦。

**退单后自动降**（1d-17、1e-15、1f-17）：退单、赠送让合计变少以后（`BarPayService.afterTotalChanged`，在算"多收了没有"之前），看手动折扣还在不在 `manual_floor` 允许的范围里：打完折再减免不能低于"N × manual_floor ÷ 100"（往上取整到分，N 照 C）。超了就把减免降到正好够；`manual_floor` 是 10（不限）或空的不降。降了记一条改动记录（action 7，`operated_by` 空）。

例子：小周最多 9 折，在 136 元的单上减了 13.60（正好 9 折）。退掉一杯 68：合计 68，68 的 9 折是 61.20，减免自动降到 6.80，应收 61.20，记"减 ¥13.60 → 减 ¥6.80"。店主给的减免不降，最多减到 0（照现在）。

**每次留记录**（1d-5）：打折、减免、抹零、用、取消、互相换掉、自动降，每次一条 `bar_order_discount_log`，结账页能翻（5.2）。

**记在谁头上**：打折让的记 `rate_by`，减免让的记 `reduce_by`，抹零的记 `wipe_by`，预设优惠让的记 `promo_by`。店长打了 7 折、店主顺手点了抹零：交班单上 7 折还是店长给的，抹掉的几毛记店主（1f-补6）。`manual_floor` 记最后一次把手动折扣改深（或深度不变）的那个人当时的"最多几折"：他改的时候已经按他的权限查过整张单的折扣深度了，所以拿他的来比。改浅的那一次不查"最多几折"，也就不换 `manual_floor`（剩下的深度还是原来那个人批的）。

#### 3.0.5 别人用的预设优惠；并台的两个口子（都在核心里查）

**别人用的预设优惠谁能取消、替换**（Claude 定）：取消它（`/bar/promo/remove`）、点另一条打折满减把它换掉、用手动折扣把它换掉、并台并进用着它的单，都要过同一关 `BarPayService.requirePromoHolder(order)`：

```
能动 = 我是店主
    或者 我就是点"用"的那个人（promo_by）
    或者 我的岗位能用这一条：permService.canUsePromoPositions(我, 单上存的样子里的 positionIds)
```

不然报 `PROMO_REMOVE_DENIED`"小周用的优惠 · 需相应权限"。查的是单上存下的样子（041 的 `promo_rule.positionIds`），不碰预设优惠模块的表，所以模块关了、这条优惠删了照样按原样查（评审第 17 条：草稿里"手动折扣替换预设优惠"那处说要调模块的口子，并台又写了一个 `BarMergeGuard`，两种做法混着；现在统一成"在核心里照 B 的岗位规矩查"，`BarMergeGuard` 不要了）。没存样子的单（只有补老数据之前才会碰上）按"全部岗位"算。

**并台**（`BarOrderService.mergeOrder`，锁单照旧按编号从小到大）：原来只查"被并走的那张打没打过折、收没收过钱"，锁完两张单之后、挪轮次之前加三道：

1. **被并走的那张用着打折、满减类的预设优惠**：照旧不能并，先取消（4b-29 照现在）。原来靠"折扣不是 100"拦住，现在预设优惠不写折扣了，要明着查 `promo_id`。
2. **两张单都用过预设优惠**（挂着打折满减，或者有按优惠送的酒，后者按明细查 `hasPromoGift`）：不能并，报 `ORDER_MERGE_PROMO`"A3 和 A5 都用过优惠"（Claude 定）。只有一张用过的能并；并完之后，"用过没有"是按明细查的，送酒记录跟着那杯酒到了新单上，新单就算用过了，不能再用别的（4b-3）。送酒记录本身不改（只增不改）。
3. **并进打过折、或者用着预设优惠的单**（第七部分第 1 条，Claude 定）：并进来的酒会跟着打折，所以要求要并的人自己就能给这个折扣：
   - to 有手动折扣：我是店主；或者这份手动折扣里每一样都是我给的；或者照我的岗位查得过 `permService.requireDiscount(N_to, 折扣, 减免, 减完)`（我自己就能在这张单上给出这个折扣，N 照 C）。不然报 `ORDER_MERGE_DISCOUNT`"A7 有 8 折 · 需相应权限"。
   - to 用着预设优惠：过上面的 `requirePromoHolder(to)`。不然报 `ORDER_MERGE_PROMO_DENIED`"A7 用着「熟客 9 折」 · 需相应权限"。
   - 清单第二部分"没打折的单可以并进打过折的单"照留，只是收紧成有权限的人才能这么并。

三道都在核心里查，用的是单上的栏和存下的样子。并进来的轮次带着自己的下单时间和营业日，欢乐时光照样按它们自己的时间算；`to` 的 `groupon_amount` 加上 `from` 的（C 做了）。

#### 3.0.6 出品后退；有送有收钱时选退哪种

**出品后退**（第 11 题）：`BarAdjustService` 退单时，锁单之后读这一轮：

```
算出品后退 = 这一轮已出品（made） 并且 不是补单（backfill，A）
```

是 → 这条退单记录 `after_made = 1`，明细 `void_made_quantity` 加上这几份。不是 → 照旧。不点"出品"的店，退单都当没出品（用户定的）。

- 出品统计：出品份数 = 点的 − 退的 + 出品后退的；"出品后退"单独数出来（3.0.13）。
- 钱：出品后退跟普通退单一样，不收钱。
- 交班单、老板工作台：退单照旧全算，下面单列"出品后 N 份、多少钱"，每个人那一行写他出品后退了多少（记在动手退的人头上）。
- **套餐**（C）：退套餐那一行（kind 1）时，这一轮算出品后退的话，退单记录 `after_made = 1`，下面每一杯的 `void_made_quantity` 加上"退的份数 × set_qty"（出品统计按杯数）；交班单、工作台的"出品后 N 份"数的是退单记录上的份数（套餐按份）。套餐里的杯不能单独退（C）。

**反结账中**（评审改的，默认照数据走，Claude 定）：

- 补单那一轮（A 的 `backfill = 1`，补记账用的）：退掉自动算没出品，不用选。补单本来就是补记一杯早就上过的酒，退掉它是改记错的账。
- 反结账之前就已出品的轮次：默认算出品后退（照数据）。退单面板上这一轮多一排"已出品 · 未出品"，默认"已出品"；店员改成"未出品"（比如结完才发现多记了一杯，那杯其实没做），这次退单就不算出品后退，退单记录上记下是谁改的（`made_set_by`），今日订单、交班单的退单明细里这一行带一个小标签"记为未出品"和人名。
- 接口多一个 `notMade`：只在单子反结账中、这一轮已出品、不是补单时认，别的时候传了也不管（照数据）。
- 这一条列进第 11 节请用户看：它让反结账的人能把一次出品后退记成没出品，但每次都留名、交班单上看得到。

**出品和退单同时点**（评审改的）：出品（`markBatchMade`）改成：先在事务外查出这一轮是哪张单 → 事务里先锁这张单（A 那种不限状态的锁法：A 说已结清没清台的单照样能出品）→ 锁住之后再读一遍这一轮：它的单号跟锁住的不一样（刚好被并到别的单上），报 `BATCH_MOVED`"刚并了台，刷新后再点"（Claude 定：比"换新单号再锁一次"简单，也不会跟并台互相卡住）→ 改出品。这样退单读到的"出没出品"一定是对的。

**有送有收钱时选退哪种**（1e-3、3c-18、4b-补3）：退单接口多一个 `part`：`charged` 先退收钱的（不填就是这个，照旧：不够再退送的）；`gift` 只退送出去的那几份。面板上这样酒既有送的又有收钱的，才出现"正价 2 · 赠送 1"两个选项，默认正价（Claude 定）。退送出去的那几份时，退单记录 `from_gift = 1`，`ref_id` 指向退的是哪一条赠送记录（同一样酒有几条赠送的，从最近的、还没被退完的那条往回找），按优惠送的那杯还抄上 `promo_name`（退单记录不写 `promo_id`，用量从赠送记录数，免得混）。一次退单跨了收钱的和送的、或者跨了几条赠送，就拆成几条记录。

**拆成几条时怎么防重复**（评审改的）：A 给退单赠送记录的 `request_id` 加了唯一索引。拆出来的几条里只有第一条带 `request_id`，后面几条留空、`split_of` 记第一条的编号。A 的"这个编号做过没有"照旧按 `request_id` 查（查到的是第一条），再把 `split_of` 指向它的几条一起取出来比：同一样酒、同是退单、同一个 `part`、份数加起来一样 → 原样返回；不一样 → `REQUEST_ID_REUSED`。最常见的"点 2 杯送 1 杯、退 2 杯"（1e-3）连点两下也只退一次。

#### 3.0.7 送了又退只算一次；赠送记在动手送的人头上

**只算一次**（1e-39、3c-补1、3c-补2、4c-补2；清单第四部分"送了又退的只算一次退单"）：送出去的那杯后来又退掉了，这杯算退单，不再算赠送。凡是数"赠送多少"的地方（老板工作台、交班单、出品页的赠送份数），都用"赠送记录 − 退掉的送出去的那几份"。

- 同一班里送了又退：赠送 0、退单 1，跟实际一致。例子：2 杯古典（78 一杯），小周送了 1 杯，客人走时两杯都退：原来"赠送 78、退单 156"（一共算了 234），现在"赠送 0、退单 156"。
- 送在上一班（已经交了）、退在这一班：上一班存死的交班单不动（A 的规矩）；这一班赠送记 −1 份、退单记 +1 份。几班加起来只算一次（Claude 定，跟 A 反结账的冲红是一个思路；这一班的赠送可能出现负数，界面写"−1 份"）。
- 冲掉的赠送记回原来送的那个人头上（靠 `ref_id` 找到原来那条赠送），退单记在动手退的人头上。

**按优惠送的那杯又退了**：这张单照旧算用过优惠、不能再用别的（4b-5 照现在）；这条优惠的使用次数不减（用过就是用过），让利金额冲掉这杯的钱（Claude 定）。

**赠送记在动手送的人头上**（3c-14）：交班单、工作台本来就按动手的人记；改的是出品页"店员"那一栏：份数还按谁点的，"赠 N"改挂在动手送的人那一行，"出品后退 N"挂在动手退的人那一行。按优惠送的，动手的人就是点"用"的那个人。

**分开列预设和手动**（4b-6、4b-16）：凡是写"赠送"的地方只算手动送的；按预设优惠送的算在"优惠"里（3.0.12）。出品页的"其中赠送"是数酒，两种都算，下面小字写"含优惠 1 份"（3c-17）。

B 的赠送每班上限照 B 定的按毛数算（送了又退的那杯照样占额度），D 不动 B 的算法；D 的 `lossesOfShift` 里有"按人的手动赠送净数"，用户要是定了改成按净数，只改 B 的那一个方法（第 8.2 节、第 11 节第 21 条）。

#### 3.0.8 业绩和提成：一个摊法（`BarShareService`，含 C 的套餐）

A 把业绩、提成都改成从结清记录算（结清正、反结账负、结清后的退款挂在哪一次结清上）；C 定了套餐那一行整份给点它的人（C 写的 `BarStatsService.allocateOrder`）。D 在这上面再收一步：**"一次结清里每样酒、每个人分到多少"和"每笔退款从每样酒上扣多少"只在 `BarShareService` 里算**，C 的 `allocateOrder` 合进来，`BarStatsService`（工作台、员工页、交班单、小结）和 `BarPerfService`（提成）都调它，自己不摊。所以不管加了营业日、反结账、套餐、勾杯退款，两边每个人的业绩一定一样。

**一次结清怎么摊**（`split(结清记录 S)`，只看 S 里存下的样子，算多少次结果都一样）：

```
套餐那几行（kind 1）     分到 = 它自己的金额（团购价 × 收钱的份数），整份给点它的人（C）
普通酒的应收             = S 的应收 − 套餐那几行的金额（C）
每样普通酒的折后底数     = 金额 − 它被预设优惠让掉的（结清时抄下来的 promoOff）
每个人的权重             = 他点的普通酒的折后底数之和（点单人是空的，记在 0 号"客人自助"名下）
每个人的普通酒那份       = 把普通酒的应收按权重摊开（allocate，分毫不差）
每样普通酒分到           = 把这个人的普通酒那份，再按他每样酒的折后底数摊开
每个人分到               = 他的套餐那几行 + 他的普通酒那份
```

- 手动打折、减免、抹零、团购优惠都是普通酒整体的，按折后底数的比例落到每个人、每样酒上；预设优惠按酒算，只落在打了折的那几杯上（4b-19、1e-补1、3b-补1）。例子：小周点了金汤力 68（招牌），阿杰点了一份 30 的坚果（小食），"招牌 8 折"：应收 84.40；业绩原来是小周 58.56、阿杰 25.84，现在是 54.40 和 30.00。
- 防御（照 C）：普通酒的应收算出来是负的（照规矩不会出现）→ 退回"整张单按金额比例摊"。
- 老的结清记录：`items` 没有 `kind` 当普通酒、没有 `promoOff` 当 0，算出来跟原来一分不差。
- 单数：S 里分到大于 0 的人 +1；V −1。

**每笔结清后的退款怎么扣**（`replay(S, 它之后的退款们)`，按退款先后一笔一笔算，每样酒记着还剩多少没被扣）：

- 按杯的（3.0.9）：每样酒扣多少已经存在 `bar_refund_item` 里，直接用。
- 按比例的：只从普通酒里摊（C）：先按每个人普通酒还剩的摊到人，再按这个人每样普通酒还剩的摊到酒上；普通酒还剩的不够扣（单上只有套餐、或者普通酒已经扣完了），差的再从套餐那几行照同样的办法扣。原来是按当初点的金额摊，先按杯退了某人的酒、再按比例退时，会把这个人扣过头（Claude 定；纯按比例连着退的情况，两种摊法算出来一样，个别情况可能差 1 分，见第 10 节）。

**报表怎么用**（A 的冲红照旧）：结清记录 S 按 `split` 加；结清后的退款 R 按 `replay` 里它那一笔扣，扣在退款那天那班；反结账记录 V 冲掉 S 给的全部（A 定了结清后退过款的单不能反结账，所以 V 那一刻 S 一分都没被退款扣过，不用再减"之后已经扣掉的"）。单数：S +1，V −1。

**提成（模块）在同一个摊法上算**：

- 每个人按比例的提成照旧整个人算一次再四舍五入：`roundDiv(他没设固定金额的那几行分到的 × 比例, 10000)`（套餐那一行在 C 的规则里没设每份多少的，算进这里）；再按分到的钱摊回到每一行上（为了退款按杯扣回）。
- 指定酒款：收了钱的份数 × 每份金额，打了折也给整份，只有分到 0 元（整单免单）才不给（第 9 题，照现在）。套餐里的杯不进结清记录，不算提成（C）。
- 套餐那一行设了每份多少（C）：份数 × 每份金额，分到 0 元不给。
- 退款扣回改成按每一行算：每一行"累计被扣掉的 ÷ 它分到的"是几成，就扣回这一行提成的几成，四舍五入，扣完为止不多扣。按杯退的只扣那几杯的提成；按比例的按上面的摊法落到每一行，再照这个扣。整张单退完正好全扣回。
- 店主只算业绩不算提成（3.0.10）。客人自助没有提成（照现在）。

**修好业绩报错**（3b-补3）：原来 `BarStatsService` 拿点单人直接当键，点单人是空的时候在摊钱那一步报空指针，工作台、员工页、交班单都会打不开。现在摊法只有 `BarShareService` 一份，空的统一记在 0 号"客人自助"名下；`BarStaffNameService.getNickname(0)` 回"客人自助"；工作台、交班单、业绩排行里这一行排最后。

#### 3.0.9 退款勾杯（3b-10、1e-28）

- 只对结清后的退款（A：挂在最近一次结清 S 上）。结清前（没结清、反结账中）的退款是"收错了改回来"，不扣业绩、不分杯（带了杯报 `REFUND_ITEMS_NOT_SETTLED`）。
- **要先选按杯还是按比例**（评审改的，Claude 定）：结清后的退款面板上，"按杯退"那一块默认展开；店员要么选几杯，要么点一下"按比例"，选了其中一样才能点确认。单上只有一样能勾的酒时自动选上它。理由：用户定的是"退款从原来那个店员的业绩和提成里扣回去"（02 第 2.5 节），选填的话店员图省事不选，大多数单还是摊给全桌，3b-10 的毛病照旧；就算单上只有一个人点单，不分杯也会按比例扣他指定酒款的固定提成。
- 后端：退款接口多 `lines?: [{itemId, quantity}]` 和 `prorate?`；结清后的退款记下 `share_mode`（1 按杯、2 按比例）；两样都不带的当按比例（老的调用和旧测试照旧能用，界面上不会出现这种情况）。
- 只能勾普通酒：套餐那一行和套餐里的杯不能勾（C：套餐要退，先反结账、退券、退单）。
- 每样酒能勾几杯：结清时它收钱的份数（S 里的 `chargeQty`）减去之前按杯退过的。
- 勾的这几杯值多少：每样酒"S 里分到的 × 勾的杯数 ÷ 收钱的份数"（四舍五入），不超过这样酒还剩的。退款金额不能超过勾的这几杯一共值的（`REFUND_ITEMS_TOO_MUCH`"这几杯最多退 ¥61.20"），也不能超过这一笔收款还能退的（照旧）。
- 存：把退款金额按勾的这几样酒各自的值摊开（分毫不差），每样酒一条 `bar_refund_item`，记下点单人。业绩就从这几个点单人头上扣，提成按杯扣回（3.0.8）。
- 出品数不变：退款只退钱，单上的酒不动（照现在）。

例子：阿杰卖了一瓶麦卡伦 1280、小周卖了一杯金汤力 68，全店 5%、麦卡伦每瓶提 30，整单结清 1348。客人嫌金汤力不好，退 68 并选"金汤力 × 1"：只扣小周 68 的业绩、3.40 的提成，阿杰一分不扣。选"按比例"：照原来，阿杰扣 64.57、小周扣 3.43。

#### 3.0.10 提成的四处

- **店主只算业绩不算提成**（3b-14）：店主（`permService.isOwner`，含平台管理员）点的酒：业绩照算；指定酒款、套餐的份数照算（是卖出去的份数）；提成一律 0，退款也不扣回。排行、提成表、导出里店主那一行提成几栏写"不计提成"；全店提成合计、规则页每款酒的"本月提成"都不含店主的，"本月售出"含。
- **提成表列全员**（3b-26，评审改的）：月度提成表列这些人：这个月有数的人（含停用了的、店主）；加上现在在职、而且账号是那个月月底以前建的员工（`bar_staff.create_time`，没卖的全是 0，排在后面，字淡一点）。翻到以前的月份，那个月以后才建的账号不列（`bar-perf` 第 197 行"上个月没开张，一行都没有"照旧成立）。导出一样。（Claude 定）
- **第一次设规则可从本月 1 号算起**（3b-3）：只在这家店从没存过规则、而且本月（营业日的本月）已经有结清的单时，保存规则多一个选项"本月已结的单也算"。选了：这一版的生效时间 = 本月营业日 1 号起最早开的那一班的开班时间（没有就照常往后推一两秒），记 `backdated = 1`。规则是按每张单第一次结清那一刻（A 的 `rule_at`）挑的，所以本月前面结的单一下子都有了提成，上个月的不受影响。存过规则以后再带这个选项报 `COMMISSION_BACKDATE_DENIED`。（选项出现的条件、生效时间这样取，是 Claude 定）
- **店员手机能看规则**（3b-20）：B 之后 `/bar/perf/rule` 人人能调（开通了模块），售出、提成两栏按权限回空；商家端店员工作台加入口（5.7、5.10）。

#### 3.0.11 酒单上删掉的酒和分类（3b-25、4b-补4，评审改的）

不在删酒的那一刻去改规则和优惠（那样核心要认识模块，提成规则还得替店主存一版新的），改成"读的时候标出来、存的时候自动去掉、说一声"（Claude 定）。**只自动去掉"原来就有、现在酒单上已经删掉"的那几项**；新传进来、本店查不到的编号照旧报错，乱填的、别家店的编号不会被悄悄去掉、返回成功：

- **怎么认"酒单上删掉了"**：本店的酒款、分类表里按编号查不到（底座的"删除"是打标记，查的时候自动带"没删的"条件，别家店的也查不到），而这个编号在"原来"那一份里。
- **提成规则**："原来" = 上一版规则。页面上已删的那一行照旧标"已删除"。保存时这种行自动去掉，名字从上一版里取，回 `dropped: ["麦卡伦 12 年"]`，页面写"已去掉：麦卡伦 12 年"；新加的、本店查不到的照旧报 `COMMISSION_PRODUCT_NOT_EXISTS`。没保存之前，正在用的那一版照旧按它算。C 给套餐做的"删掉的套餐自动去掉"同一个写法。
- **优惠的范围**："原来" = 这条优惠改之前的 `scope`（新建时没有"原来"，查不到的一律报 `PROMO_INVALID`，照旧）。`scope` 里存着名字，删掉的分类、酒款在编辑面板上照样显示出来（划线、标"已删除"），列表上写"适用：招牌（小食已删除）"。保存时自动去掉；去掉以后一个都不剩、而原来是限定了范围的 → 报 `PROMO_SCOPE_EMPTY`"选的分类和酒款都已删除"，不会悄悄变成整单打折。正在用的单按存下的样子算，删掉的酒反正也点不了了。
- **送酒的酒删了**：结账时用不了（"要送的酒已删除"）；保存时报 `PROMO_GIFT_PRODUCT_GONE`，换一款再存。
- `bar-perf` 第 72、73 行（酒单上没有的编号、别家店的编号存不进）、`bar-promo` 第 64 行（别家店的分类存不进）照旧成立，不用改。

#### 3.0.12 每条优惠用了几次、让了多少（4b-15、4b-16、4b-6）

核心就能数出来，不用找模块：结清记录里有 `promo_id`、`promo_name`、`promo_off`，赠送记录里有 `promo_id`、`promo_name`。所以放在 `BarStatsService.promoUsage(区间)`、`promoUsageOfShift(班)`：

- 打折、满减：结清记录里 `promo_off` 大于 0 的，正的 +1 次、+让的钱，反结账的 −1 次、−让的钱（A 的冲红；V 原样抄了 S 的 `promo_off`，见 3.2 `BarSettleService.reverse`，所以反结账再结清只算一次）；挂着但让了 0 元的不算一次（Claude 定）。
- 送酒：按优惠送的赠送记录 +1 次、+这杯的原价；送了又退的冲掉钱、不减次数（3.0.7）。
- 结清后退款不改用量（4b-14 照现在）。

用在：交班单（"优惠"一格和每一条的明细）、老板工作台（今天几次、让了多少，点开看每一条，可切本周、本月）、店铺后台的优惠页（本月）。

#### 3.0.13 出品：翻以前、按下单班次、客人自助（3c-6、3c-8、3c-23、3b-补2、3c-17）

- A 已经让每一轮下单记下班次和营业日，`BarOutputService.board(区间)` 按营业日、`boardOfShift(班)` 按下单班次（3c-8 的数据部分 A 做了）。D 做接口参数和界面：按天（某一个营业日）、按班（某一班，带前一班、后一班的编号好翻）、按周（某一天所在的那一周，周一到周日）、按月（某个月）。不能翻到以后；往前最多 5 年（跟提成表一样）。
- 班：默认现在进行中的这一班；没有就写"现在没有进行中的班"，可以往前翻到上一班（3c-7 照现在，只是多了能翻）。
- 数法：出品份数 = 点的 − 退的 + 出品后退的；每款酒、每个人都多一个"出品后退"；跳过套餐那一行，套餐里的杯照普通的数（C）；店员那一栏的"赠""出品后退"按动手的人（3.0.7；套餐的出品后退按"份数 × 每份几杯"折成杯）；"其中赠送"下面写含优惠的几份。
- 客人自己扫码点的那一行，名字从"扫码点单"改成"客人自助"，头像写"客"。业绩排行、提成表、导出同样改名。

#### 3.0.14 退之前先看结果（Claude 定）

- 新接口 `/bar/order/adjust-preview`：在一个最后一定回滚的事务里，把这次退单、赠送照真的走一遍（锁单、重算预设优惠、自动降减免、算多收、B 的赠送上限、C 的代金券检查），回出"退后应收 ¥X（原 ¥Y）"和几句说明（"满减封顶""减免降到 ¥6.80""出品后退"）；做不了的（要先退款、超了赠送上限、要先退券）回原因。
- 预览走"不开班"的按法（评审改的）：班次用 A 的 `holdIfOpen()`（有班按住、没班不开），不登记 `request_id`。回滚之后数据库什么都没变，也不会开出新班、不会在班次那一行上占着唯一键。
- **退单、赠送的路径里不许有数据库以外的动作**（打印、推送、语音提示）：要加就放到事务提交之后（`TransactionSynchronization.afterCommit`），预览回滚了自然不会做。这一句写进 `BarAdjustService` 开头的注释（评审改的）；第 2 批接云打印、语音提示时照这个写。
- 商家端：选完数量、种类停 300 毫秒再预览，连点加减号时不会一下一下排队锁单。
- 预览会短暂锁住这张单（跟真退单一样），用掉几个自增编号，别的没有影响。

### 3.1 新加的类

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarShareService` | service（核心） | 3.0.8 的摊法，只有这一份：`static allocate(int total, Map<Long,Integer> weights)`（D0 照 `BarStatsService` 里那个原样写一份；老的那个 D2 改成转调这里，联调时删）；`Split split(BarOrderSettleDO s)` 回每一行 `ItemShare(itemId, kind, productId, productName, userId, chargeQty, amount, promoOff, share)` 和每个人 `Map<Long,Integer> byUser`；`Replay replay(BarOrderSettleDO s, List<BarRefundDO> refunds, Map<Long,List<BarRefundItemDO>> lines)` 回每笔退款从每一行上扣多少、每一行累计被扣多少；`Map<Long,Integer> lineValues(BarOrderSettleDO s, Replay r, List<Line> lines)` 算勾的杯值多少（退款接口和结账页都用）；常量 `SELF_ORDER = 0L`。C 写的 `BarStatsService.allocateOrder` 合进 `split` |
| `BarDiscountLogService` | service（核心） | `log(orderId, action, before, after, byUserId)`（`byUserId` 空就是系统自动的；营业日、班次取当时的，只读、不按住班）；`list(orderId)`；几个把优惠写成人话的小方法（`rateText(90)` → "9 折"，`reduceText(2000)` → "减 ¥20"） |
| `BarOrderDiscountLogDO`、`BarRefundItemDO` | dal/dataobject | 两张新表 |
| `BarOrderDiscountLogMapper`、`BarRefundItemMapper` | dal/mysql | 照现有的 `BaseMapperX` 写法 |

草稿里的 `BarMergeGuard` 不要了（3.0.5）。

### 3.2 改的类（按类列）

**数据对象**

- `BarOrderDO`：加 `promoOff`、`promoBy`、`promoRule`（`PromoRule` 小类：type、rate、scope、threshold、reduce、days、startTime、endTime、positionIds，用 `JacksonTypeHandler`，类上 `@TableName` 加 `autoResultMap = true`）、`rateBy`、`reduceBy`、`wipeBy`、`manualFloor`。`discountBy` 的说明改成"不再用"。
- **JSON 栏怎么写**（评审改的）：MyBatis-Plus 的 `LambdaUpdateWrapper.set(...)` 不走 `JacksonTypeHandler`（代码里踩过：`BarPromoService.update` 是手动把 `category_ids` 拼成 JSON 字符串的）。所以 `promo_rule`、`scope` 用 wrapper 写的时候，一律先用底座的 `JsonUtils.toJsonString` 转成字符串再 `set`；清空就 `set(null)`。`insert`、`updateById` 写整个对象时 typeHandler 会生效，不用转。`fix-d-promo` ③ 测"存进去、读回来、加单退单照原样算"。
- `BarOrderItemDO`：加 `promoOff`、`voidMadeQuantity`；`orderedBy` 的说明加"客人自助是空"。
- `BarOrderAdjustDO`：加 `afterMade`、`madeSetBy`、`fromGift`、`refId`、`splitOf`、`promoName`。
- `BarPromoDO`：加 `scope`（`List<ScopeItem>`，`ScopeItem{kind, id, name}`，常量 `KIND_CATEGORY = 1`、`KIND_PRODUCT = 2`）；`categoryIds` 先留着、标 `@Deprecated`（评审改的：D0 就去掉的话，B、C 改过的 `BarPromoService` 在 D3 换完之前编译不过），D3 写完不再读写，联调时删掉这个字段（表里的栏留着）。
- `BarOrderSettleDO`（A 的，C 加过）：加 `promoOff`、`promoBy`、`rateBy`、`reduceBy`、`wipeBy`；`Item` 小类加 `promoOff`、`specText`、`unitPrice`。
- `BarRefundDO`：加 `shareMode`。
- `BarCommissionRuleDO`：加 `backdated`。
- `BarShiftDO.Report`（交班单）：加 `promoCount`、`promoAmount`（预设优惠：用了几次、让了多少，含按优惠送的酒）；`promos`（`List<PromoLine{promoId, name, count, amount}>`，给初值空列表，老交班单读出来不报错）；`voidMadeCount`、`voidMadeAmount`（出品后退）。`giftCount`、`giftAmount` 的意思改成"手动送的、扣掉送了又退的"；`discountAmount` 是打折 + 减免 + 抹零 + 预设打折满减的合计（跟最早"整单优惠"同一个意思，老交班单不变；A 那时是三样合计，因为预设优惠混在打折减免里）。`OperatorLine` 加 `promoAmount`、`voidMadeAmount`。A 加的 `adjusts` 明细每行多 `afterMade`、`madeSetByName`、`fromGift`、`promoName`。

**BarPermService**（核心，B 改过）

- 新 `canUsePromoPositions(Long userId, List<Long> positionIds)`：B 的规矩不变（店主能；没分岗位的不能；空 = 全部岗位；包含我的岗位就能）。B 的 `canUsePromo(我, 优惠)` 改成转调它。核心按单上存下的样子查，不用读 `bar_promo`。
- 新 `floorOf(Long userId)`：这个人现在岗位的"最多优惠到几折"（店主 10，没分岗位的 100），3.0.4 比"权限不低于他"用。

**BarPayService**（核心）

- `quote(order)`：`Quote` 多 `promoOff`；应收照 3.0.1 的公式（已结清的单照旧用存下的应收）；`discount` = 打折 + 减免 + 预设优惠 + 抹零（团购优惠照 C 不算在里面）。
- `static payable(int total, int grouponAmount, int rate, int reduce, int promoOff, boolean wipe, int grouponOff)` 取代 C 的六个参数的那个；C 的老写法先留一个转调（`promoOff` 传 0），联调时删。
- `setDiscount(orderId, rate, reduce, confirmReplace)`：锁单（第一件事）→ 照旧：没有扫码在等、没收过钱（反结账中除外，A）→ 填的对不对（按 N；只有套餐的单 `GROUPON_NO_DISCOUNT`，C）→ 单上用着预设优惠：没带 `confirmReplace` 报 `PAY_REPLACES_PROMO`；带了，过 `requirePromoHolder(order)`（3.0.5）→ 原来的手动折扣是别人给的：照 3.0.4 查 → 改浅不查"最多几折"，改深照旧 `permService.requireDiscount(N, …)` → 清掉预设优惠（`clearPromo`）→ 写折扣、减免，变了的那一样写 `rate_by` / `reduce_by` = 我；改深或深度不变时 `manual_floor` = 我的"最多几折"，改浅时不换；改成无折扣无减免时这三个清空 → 每改一样记一条改动记录 → `requireVouchersCovered(order)`（C）。
- 新 `setWipe(orderId, wipe)`：锁单 → 没有扫码在等、没收过钱（反结账中除外）→ 写 `wipe_zero`、`wipe_by`（取消时清空）→ `requireVouchersCovered` → 记一条。不查折扣权限。
- 新 `requirePromoHolder(order)`：3.0.5 那一关。`setDiscount`、`BarPromoService.apply/remove`、`BarOrderService.mergeOrder` 都调它。
- 新 `clearPromo(order, byUserId)`、`clearManual(order, byUserId)`：清一个位置（库里和 order 对象里都清，每样酒的 `promo_off` 也清），记改动记录。给 `setDiscount` 和预设优惠模块用（模块用优惠替换手动折扣时调 `clearManual`）。
- `afterTotalChanged(order)`：先做 3.0.4 的"退单后自动降"，再照 A 的（多收了拦住、反结账中放开；正好收齐自动结清），再照 C 的 `requireVouchersCovered`。
- `refund(paymentId, amount, reason, requestId, lines, prorate)`：锁单之后、写退款之前：结清后的退款有 `lines` 就照 3.0.9 查、摊，写 `bar_refund_item`（这笔退款的编号有了再写），`share_mode = 1`；没有 `lines` 的 `share_mode = 2`；结清前带 `lines` 报 `REFUND_ITEMS_NOT_SETTLED`。C 加的团购券三条照留。
- 类开头注释重写（3.3）。

**BarAdjustService**（核心）

- `voidItem(itemId, quantity, reason, requestId, part, notMade)`：退单。锁单之后：A 的"这个编号做过没有"（按第一条 + `split_of` 那几条一起比，3.0.6）→ C 的几条（kind 2 不能单独动；kind 1 只能整份退、收了券的先退券）→ 读这一轮的 `made`、`backfill`，照 3.0.6 定出品后退，反结账中按 `notMade` 改并记 `made_set_by` → 按 `part` 算这次退几份收钱的、几份送的；送的那部分照 3.0.6 找 `ref_id` → 写记录（拆成几条时第一条带 `request_id`，后面的写 `split_of`）→ 明细的 `voidQuantity`、`giftQuantity`、`voidMadeQuantity`、`amount` 一起改（套餐那一行：下面每一杯的 `voidQuantity`、`voidMadeQuantity` 照 C 和 3.0.6 跟着改）→ 这一轮的份数、金额照旧改 → 合计照旧改 → `totalNotifier.changed(order)`（预设优惠重算）→ `payService.afterTotalChanged(order)`（自动降、多收、结清、代金券）。
- `giftItem(...)`：不动（B 加了每班上限，按毛数算，D 不改）。`giftItemByPromo(itemId, promoId, promoName)`：记录里写上优惠名。
- 新 `preview(itemId, type, quantity, part, notMade)`：3.0.14，`transactionTemplate` 里做完 `setRollbackOnly()`，回 `Preview{ok, message, payableBefore, payableAfter, afterMade, notes}`。不带 `requestId`，班次用 `holdIfOpen()`。
- 类开头注释（3.3），含"路径里不许有数据库以外的动作"。

**BarOrderService**（核心）

- `mergeOrder(fromId, toId)`：加 3.0.5 的三道，锁完两张单之后、挪轮次之前。
- `markBatchMade(batchId)`：照 3.0.6，事务里先锁单（不限状态）、再读一遍这一轮、单号变了报 `BATCH_MOVED`。
- 新 `hasPromoGift(orderId)`：这张单上（按明细）有没有按预设优惠送的记录。并台和预设优惠模块都用。

**BarSettleService**（核心，A 的，C 加过）

- `record(order, held)`：多写 `promo_off`、`promo_by`、`rate_by`、`reduce_by`、`wipe_by`；`items` 里每一行带 `promoOff`、`specText`、`unitPrice`（套餐行的 `promoOff` 是 0）。兜底：每样酒的 `promo_off` 加起来不等于单上的（老单没重算过），就把单上的 `promo_off` 按金额摊到每样收钱的普通酒上再抄。
- `static offs(total, grouponAmount, rate, reduce, promoOff, wipe, grouponOff)`（在 C 的写法上加一样）拆五样：打折让的 = N − 打折后；减免让的 = 实际减掉的；预设优惠让的 = 实际减掉的；抹零的 = 减完 − 抹零后；团购优惠 = grouponOff。五样加起来 = 合计 − 应收。
- `reverse(S, held)`（评审改的）：反结账记录 V 要把 S 的每一栏原样抄过去，包括 C 加的 `groupon_amount`、`groupon_off` 和 D 加的 `promo_off`、`promo_by`、`rate_by`、`reduce_by`、`wipe_by`，`items` 里的新项也原样带上，不然反结账再结清后优惠用量会多算一次、每个人的打折和预设优惠冲不掉。写法：整条记录对象拷一份（`BeanUtils.copyProperties`），再改 `id`（清空）、`type`、`ref_id`、`shift_id`、`biz_date`、`operated_by`、`operated_at`；以后谁再给结清记录加栏，反结账自动跟着抄。`fix-d-promo` ⑧、`fix-d-discount` ① 各有一条守着。
- A 写的"结清记录只记最后改的人"不再适用（`discount_by` 不再写，第 8 节）。

**BarStatsService**（核心）

- `performance(DateRange)`、`performanceOfShift(shiftId)`（A 改成按结清记录的，C 改成用 `allocateOrder`）：摊钱一律调 `BarShareService.split` / `replay`，不再自己摊；`allocate`、`allocateOrder` 在 D2 改成转调 `BarShareService`（D0 不碰这个文件，它归 D2），联调时删。
- 新 `losses(DateRange)`、`lossesOfShift(shiftId)` → `Losses`：手动赠送（份数、金额，扣掉送了又退的）、按优惠送的（同上，次数不减）、退单（全部）、出品后退、退款，各自再按人拆（赠送和它的冲抵按原来送的人，退单、出品后退按动手的人）。老板工作台、交班单、小结（E）都用它。
- 新 `promoUsage(DateRange)`、`promoUsageOfShift(shiftId)` → `Map<Long, Usage{name, count, amount}>`（3.0.12）。
- 新 `discounts(DateRange)` → 打折、减免、预设优惠、抹零各让了多少、几单（从结清记录正负加），给 E 的小结"补上让利"用（第 8.4 节）。
- `bossBoard(now)`：赠送改成手动的净数；多 `voidMadeCount/Amount`、`promoCount/Amount`、`voidMadeBy`（今天谁出品后退了几杯、多少钱）；员工业绩里 0 号排最后。
- 类开头注释改（3.3）。

**BarShiftService**（核心）

- `report(shift)`（A 重写过的，C 加了团购那一块）：赠送、退单、出品后退、按人拆的都从 `lossesOfShift` 来；预设优惠从 `promoUsageOfShift` 来，填 `promoCount/Amount`、`promos`；每个人那一行的打折、减免、抹零、预设优惠分别按结清记录的 `rate_by`、`reduce_by`、`wipe_by`、`promo_by` 记（正负冲红照 A；V 抄了 S 的这几个人，所以冲回到原来那几个人头上），按优惠送的记在送的人的 `promoAmount` 里；`adjusts` 明细带 `afterMade`、`madeSetByName`、`fromGift`、`promoName`。

**BarStaffNameService**（核心）：`getNickname(0L)` 回"客人自助"。

**BarBizDayService**（A 的）：加 `static DateRange weekOf(LocalDate day)`（那一天所在那周的周一到周日），出品页按周翻用。

**BarPerfService**（业绩和提成模块）

- `sheet(DateRange)`、`sheetOfShift(shiftId)`：按 3.0.8 改成在 `BarShareService` 的摊法上算（按人比例提成再摊回每一行；C 的套餐提成；退款按行扣回；反结账冲回照 A）；店主不算提成；`Line` 多 `owner`。`products` 统计（规则页"本月售出"）照旧只按结清记录，反结账的减回去；"本月提成"不含店主。
- `month` 那张表照 3.0.10 补全员（读 `bar_staff` 的在职名单和建账号时间；模块读核心的表，方向没错）。
- `saveRule(rateBp, products, groupons, fromMonthStart)` → 回 `dropped`：比例只收 0 到 5000、50 的倍数（跟页面一样，0–50%、一次半个点，3b-22）；酒单上删掉的照 3.0.11 去掉（只去掉上一版里就有的）；`fromMonthStart` 照 3.0.10；C 加的 `groupons` 照留。
- 新 `canBackdate()`：从没存过规则，而且本月已经有结清的单（只对店主回真）。
- 类开头注释补冲红、按行扣回、店主不算提成，和第 9 题那一句（A 的方案里写了要补，D 核对还在不在）。

**BarOutputService**（出品模块）

- `board(DateRange)`、`boardOfShift(shiftId)`（A 改过的，C 加了跳过套餐行）：份数 = 点的 − 退的 + 出品后退的；每款酒、每个人多 `voidMadeQuantity`；店员那一栏的赠送、出品后退从赠送、退单记录按动手的人数（只数这段时间里那些轮次上的记录；套餐的出品后退折成杯）；多 `promoGiftQuantity`（含优惠送的）。
- 新 `shiftNav(shiftId)`：这一班的开班、交班时间，前一班、后一班的编号。
- 类开头注释改（3.3）。

**BarPromoService**（预设优惠模块，B、C 改过）

- `clean(in, old, selfId)`：范围收 `categoryIds`、`productIds`（打折、满减都能填）；照 3.0.11 只去掉 `old` 里就有、酒单上已经删掉的，新的查不到报 `PROMO_INVALID`；存成 `scope`（带名字）；去掉以后空了而原来有范围 → `PROMO_SCOPE_EMPTY`；送酒的酒不在酒单上 → `PROMO_GIFT_PRODUCT_GONE`；满减的减额必须小于门槛（4b-20）。B 的 `promoWithin`（建优惠的人不能超过自己）照留：只对某一款酒打折跟分类打折一样比折扣深浅，限了范围的满减照 B 的满减算法。
- `create(input, enabled)`：`enabled` 不填是启用（4b-23）。
- `compute(order, rule)` → `Deal{perItem, off, reason}`：3.0.2 的算法，只看 kind 0。
- 新 `static thresholdOff(int e, int threshold, int reduce)`：3.0.3 那一句（0.1 定了再写）。
- `apply(orderId, promoId, confirmReplace)`：锁单 → 启用着 → `canUsePromo`（B）→ 3.0.2 的"一张单一条"：打折满减之间直接换（换掉的是别人用的，`requirePromoHolder`）；送酒和打折满减互斥 → 送酒：挑最便宜的、在时段里的那一杯普通酒，`adjustService.giftItemByPromo` → 打折满减：没有扫码在等、没收过钱（反结账中除外）→ 有手动折扣：没确认报 `PROMO_REPLACES_MANUAL`（带换后的应收），确认了照 3.0.4 查，调 `payService.clearManual` → `compute`，有原因就报 → 写 `promo_id`、`promo_name`、`promo_rule`、`promo_by`，每样酒的 `promo_off` 和合计 → 记一条 → `payService.afterTotalChanged(order)`（C）。不再看"现在在不在时段"。
- `remove(orderId)`：`requirePromoHolder`（`PROMO_REMOVE_DENIED`），其余照旧 → 记一条 → `afterTotalChanged`（C）。
- `onTotalChanged(order)`：有样子就按样子重算，只写变了的；没样子的老单按现在这条优惠算，被删了才去掉（记 action 8）。
- `usableFor(userId, orderId)`：B 的"我能用的、启用着的"，再加上单上正在用的那条打折满减（`on`）和这张单用过的送酒（`gifted`），不管我能不能用都列上（评审改的）；每条回状态（4 节 `usable`）。
- `usage(DateRange)`：改成调 `statsService.promoUsage`。
- `inTime(rule, bizDate, time)`（A 改的签名）：按每一轮传。`timeText`、`ruleText` 照旧；新 `scopeText`（"招牌、金汤力"，删掉的后面写"（已删除）"；不限范围的满减照旧不写，不限范围的打折照旧写"整单"）。
- 所有写 `promo_rule`、`scope` 的地方照上面"JSON 栏怎么写"。
- 类开头注释重写（3.3）。

**控制器**

| 类 | 改什么 |
| --- | --- |
| `BarPayController` | 新 `wipe`；`discount` 收 `confirmReplace`、不再看 `wipeZero`；`refund` 收 `lines`、`prorate`；`info` 多字段（4.2） |
| `BarOrderController` | `void-item` 收 `part`、`notMade`；新 `adjust-preview`（权限：退单要退单权限，赠送要赠送权限）；`get` 的明细多 `promoOff`、`voidMadeQuantity`（每一轮的 `made`、`backfill` 照 A）；`day-log` 的退送多字段 |
| `BarPromoController` | `create`、`update` 收 `productIds`，`create` 收 `enabled`；`list` 多 `productIds`、`removedText`；`usable` 收 `orderId`、回状态；`apply` 收 `confirmReplace`；新 `usage`（模块 + `requireSeeSales`，B）；`delete` 照旧（点两下在页面上做）；B 加的门（`requirePromo` 等）照留 |
| `BarPerfController` | B 的门照留（评审改的）：`board` 用 `requireSeeSales`，没有"看账和提成"的人提成几栏回空；`month`、`month-export` 用 `requireSeeBooks`。D 加：`rule` 多 `canBackdate`、`backdated`；`rule-save` 收 `fromMonthStart`、回 `{dropped}`；`month` 列全员；每行多 `owner`；"扫码点单"改"客人自助"；导出多一列"备注" |
| `BarOutputController` | 收 `range`（`day/shift/week/month`，老的 `today` 当 `day`）、`date`、`shiftId`、`month`；回多字段（4.2）；"扫码点单"改"客人自助"；门照 B（`requireSeeSales`） |
| `BarWorkController` | `boss` 多 `voidMadeCount/Amount`、`voidMadeBy`、`promoCount/Amount`；员工业绩 0 号叫"客人自助"、排最后 |
| `BarShiftController` | 不用改（交班单是整块存的，新字段自然带出来） |

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarPayService` | 优惠的三个位置和应收公式（含 C 的套餐和团购优惠）；手动和预设二选一、换的时候先确认；抹零谁都能点、不看权限；谁给的折扣只有谁（或店主、权限不低于他的人）能改，改浅不看最多几折；别人用的预设优惠谁能动（店主、本人、岗位能用这一条，按单上存的样子查）；退单后减免自动降到给的人的权限内；每改一次留一条；结清后的退款先选按杯还是按比例，按杯的只扣那几杯的人 |
| `BarPromoService` | 整个重写：三种方式；范围（分类、某一款酒，打折满减都能限）；只看普通酒，不碰套餐；时段看每一轮的下单时间和营业日，结账时随时能点；按每样酒算让多少、只摊到这几杯；满减不够门槛时怎么算（0.1 定的那一种）；用上以后不自动去掉，单子变了就重算；用的那一刻存一份样子（含岗位）；一张单一条（打折满减之间直接换，送酒和打折满减互斥，按明细查，并台带过来的也算）；送最便宜的那杯；谁能取消；用了多少从结清记录和赠送记录数 |
| `BarAdjustService` | 出品后退（退单那一刻看这一轮出品了没有；补单的不算；不点出品的店都当没出品；反结账中能改成未出品、留名）；退收钱的还是送的，退送的记下退的是哪一条赠送；一次退单拆成几条时只有第一条带操作编号；送了又退只算一次；预览；路径里不许有数据库以外的动作，要有就放到提交之后 |
| `BarShareService` | 一次结清怎么摊到人、摊到每一行（套餐整份给点它的人，普通酒按折后底数）；退款怎么一笔一笔扣（按杯的照存下的，按比例的只摊普通酒）；"工作台的业绩和提成表的业绩必须是同一个数，所以只在这里摊" |
| `BarStatsService` | 赠送只算手动的、扣掉送了又退的；退单全算，出品后退单列；预设优惠单独数；业绩只调 `BarShareService`；点单人是空的记"客人自助" |
| `BarPerfService` | 在 `BarShareService` 的摊法上算；按比例的按人算再摊回每一行；指定酒款打了折也给整份，只有整单免成 0 元才不给（第 9 题）；退款按行扣回，全退正好全扣；店主不算提成；提成表列哪些人；第一次设规则能从本月 1 号算起；酒单上删了的酒保存时自动去掉（只去掉上一版里就有的） |
| `BarOutputService` | 出品后退照算、单列；套餐按杯数；店员那一栏份数按谁点的，赠送、出品后退按动手的人；按天、按班、按周、按月都能翻 |
| `BarOrderService` | 并台多三道（两张都用过优惠不能并；并进打过折或用着优惠的单要有那个权限，都在核心里查）；出品先锁单、锁完再看这一轮还在不在这张单上 |
| `BarSettleService` | 结清记录多记四个人和预设优惠；反结账记录整条照抄，以后加栏不用改反结账 |
| `BarDiscountLogService` | 是干什么的 |

### 3.4 新错误码（`ErrorCodeConstants`）

D 用每一段尾号 040–049，跟 A（010–018）、B（只用 007 段）、C（030 段）、E（011、014 段往后排）错开（Claude 定）。文字照 06 第 1.7 节压成短语（评审改的）。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_004_040 | `ORDER_MERGE_PROMO` | {} 和 {} 都用过优惠 |
| 1_100_004_041 | `ORDER_MERGE_DISCOUNT` | {} 有{} · 需相应权限 |
| 1_100_004_042 | `ORDER_MERGE_PROMO_DENIED` | {} 用着「{}」 · 需相应权限 |
| 1_100_004_043 | `BATCH_MOVED` | 刚并了台，刷新后再点 |
| 1_100_005_040 | `PAY_REPLACES_PROMO` | 替换「{}」 · 应收 ¥{} |
| 1_100_005_041 | `PAY_DISCOUNT_NOT_YOURS` | {}给的折扣 |
| 1_100_006_040 | `ADJUST_GIFT_PART_INVALID` | 赠送的只有 {} 份 |
| 1_100_006_041 | `REFUND_ITEMS_INVALID` | 选的酒不对，刷新后再试 |
| 1_100_006_042 | `REFUND_ITEMS_TOO_MUCH` | 这几杯最多退 ¥{} |
| 1_100_006_043 | `REFUND_ITEMS_NOT_SETTLED` | 结清前退款不分杯 |
| 1_100_012_040 | `COMMISSION_BACKDATE_DENIED` | 已设过规则，不能从 1 号算起 |
| 1_100_013_040 | `OUTPUT_DATE_INVALID` | 日期不对 |
| 1_100_015_040 | `PROMO_REPLACES_MANUAL` | 替换{}的{} · 应收 ¥{} |
| 1_100_015_041 | `PROMO_REMOVE_DENIED` | {}用的优惠 · 需相应权限 |
| 1_100_015_042 | `PROMO_SCOPE_EMPTY` | 选的分类和酒款都已删除 |
| 1_100_015_043 | `PROMO_GIFT_PRODUCT_GONE` | 要送的酒已删除 |

"没有 19:00–21:00 点的招牌""还差 ¥26 才满 300"这类照旧用 `PROMO_NOT_QUALIFIED`（"{}"）。原来的 `PROMO_ONE_PER_ORDER` 文字压成"已用「{}」"（跟 `usable` 的提示一样）；`PROMO_OUT_OF_TIME` 不再用（留着不删）。商家端认 `PAY_REPLACES_PROMO`、`PROMO_REPLACES_MANUAL` 这两个编号，把按钮变成"确认换"。

## 4. 接口改动

约定照 A：金额是"分"的整数；营业日回字符串 `"2026-11-29"`；时间回毫秒。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/pay/wipe` | 登录了就能 | `{orderId, wipeZero}` | `true`。收过钱（反结账中除外）、有扫码在等时报原来的错；代金券不够抵报 C 的错 |
| `POST /bar/order/adjust-preview` | 退单要退单权限，赠送要赠送权限 | `{itemId, type(1 退单 2 赠送), quantity, part?('charged'/'gift'), notMade?}` | `{ok, message, payableBefore, payableAfter, afterMade, notes: string[]}`。不改任何东西 |
| `GET /bar/promo/usage` | 开通了预设优惠，并且能看营业数（B 的 `requireSeeSales`） | `range`：`today`/`week`/`month` | `{count, amount, list: [{promoId, name, ruleText, count, amount}]}`，让得多的在前 |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `POST /bar/pay/discount` | 入参 `{orderId, discountRate, reduceAmount, confirmReplace?}`，`wipeZero` 不再看。新错 `PAY_REPLACES_PROMO`、`PAY_DISCOUNT_NOT_YOURS`、`PROMO_REMOVE_DENIED` |
| `GET /bar/pay/info` | `discountRate`、`reduceAmount` 只是手动的。多 `promoOff`；`promoByName`、`rateByName`、`reduceByName`、`wipeByName`（谁给的，是自己时也给，页面决定写不写）；`giftPromo: {promoId, name, productName}`（这张单用过送酒的优惠，没有是空）；`logs: [{action, text, operatorName, operatedAt}]`（晚的在前）；`settleItems`（已结清的单才有，退款选杯用，只列普通酒：`[{itemId, productName, specText, orderedByName, chargeQty, share, refundableQty, refundable}]`） |
| `POST /bar/pay/refund` | 入参多 `lines?: [{itemId, quantity}]`、`prorate?`。新错 `REFUND_ITEMS_*` |
| `POST /bar/order/void-item` | 入参多 `part?`、`notMade?`（`notMade` 只在反结账中、这一轮已出品、不是补单时认）。新错 `ADJUST_GIFT_PART_INVALID` |
| `POST /bar/order/batch-made` | 入参不变；新错 `BATCH_MOVED` |
| `POST /bar/order/merge` | 入参不变；新错 `ORDER_MERGE_PROMO`、`ORDER_MERGE_DISCOUNT`、`ORDER_MERGE_PROMO_DENIED` |
| `GET /bar/order/get` | 明细多 `promoOff`、`voidMadeQuantity` |
| `GET /bar/order/day-log`（A） | 退送每行多 `afterMade`、`madeSetByName`、`fromGift`、`promoName` |
| `POST /bar/promo/apply` | 入参多 `confirmReplace?`；不再因为"现在不在时段"拦。新错 `PROMO_REPLACES_MANUAL`、`PROMO_REMOVE_DENIED`（换掉别人用的那条时） |
| `POST /bar/promo/remove` | 新错 `PROMO_REMOVE_DENIED` |
| `GET /bar/promo/usable` | 入参多 `orderId?`（结账页一定带；不带就只回列表、没有状态）。回 B 的"我能用的"，再加上这张单正在用的、用过的那条（不管我能不能用）。每条多 `scopeText`；`state`：`on` 已用 / `gifted` 已送 / `ok` 能用 / `no` 不能用（`hint` 写原因）/ `blocked` 已经用了别的（只在送酒和打折满减互斥时）；`off`（`on` 是现在让的钱，`ok` 是用上会让多少）；`canTouch`（`on` 的那条我能不能取消、换掉）。去掉 `inTime` |
| `POST /bar/promo/create`、`/update` | 多 `productIds`（打折、满减都能填，`categoryIds` 满减也能填）；`create` 多 `enabled`（不填是启用）。新错 `PROMO_SCOPE_EMPTY`、`PROMO_GIFT_PRODUCT_GONE`；减额要小于门槛 |
| `GET /bar/promo/list` | 每条多 `productIds`、`removedText`；限了范围的满减也有 `scopeText`；本月用量照 3.0.12 |
| `GET /bar/work/boss` | `giftCount/giftAmount` 改成手动送的净数；多 `voidMadeCount`、`voidMadeAmount`、`voidMadeBy: [{userId, name, count, amount}]`、`promoCount`、`promoAmount`；`staff` 里 0 号叫"客人自助"、排最后 |
| `GET /bar/shift/current`、`/get` | `report` 多 3.2 里 `BarShiftDO.Report` 新加的那些 |
| `GET /bar/output/board` | 入参 `range`：`day`/`shift`/`week`/`month`（老的 `today` 当 `day`），`date?`（按天、按周：哪一天，默认今天的营业日），`shiftId?`（按班：哪一班，默认进行中的），`month?`（按月：`2026-11`，默认本月）。回的多 `fromDate`、`toDate`、`shiftId`、`shiftText`（"11月28日 18:00–02:10"）、`prevShiftId`、`nextShiftId`、`voidMadeQuantity`、`promoGiftQuantity`；每行多 `voidMadeQuantity`；员工那一栏的赠送、出品后退按动手的人；`selfOrder` 那一行叫"客人自助"。新错 `OUTPUT_DATE_INVALID` |
| `GET /bar/perf/rule` | 多 `canBackdate`、`backdated` |
| `POST /bar/perf/rule-save` | 入参多 `fromMonthStart?`；出参从 `true` 改成 `{dropped: string[]}`；比例只收 0–5000、50 的倍数。新错 `COMMISSION_BACKDATE_DENIED` |
| `GET /bar/perf/board`、`/month`、`/month-export`、`/mine` | 门照 B；每行多 `owner`（店主那一行提成都是 0）；`month` 和导出照 3.0.10 列全员；"扫码点单"改"客人自助"；导出第一页多一列"备注"（"店主不计提成"） |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词、短语不写整句。颜色照 1.6 节，一种颜色只表示一个意思：琥珀管"在座、现金、现在"，所以新的"赠送"小标签用中性色（照结账页现在的"赠"）；红管提醒，出品后退用红。出品页原来那一处琥珀"赠 N"照旧不动，请用户看出品页版式时一起说（评审改的）。不用内嵌 svg、`Transition`、`uni.showModal`；要确认的做成"点两下"（第一下变"确认换""确认删除"，3 秒不点自己恢复）；几个页面共用的类放 `App.vue`。三端一份代码，不用某一端才有的东西。

### 5.1 共用的

- `api/bar.ts`：照第 4 节改类型和函数：`setDiscount(orderId, rate, reduce, confirmReplace?)`、新 `setWipe`、`refund(..., lines?, prorate?)`、`voidItem(..., part?, notMade?)`、新 `previewAdjust`、`applyPromo(orderId, promoId, confirmReplace?)`、`getUsablePromos(orderId?)`、新 `getPromoUsage(range)`、`getOutputBoard({range, date?, shiftId?, month?})`、`PayInfo`/`OrderItem`/`BossBoard`/`ShiftReport`/`OutputBoard`/`PerfLine`/`Promo`/`DayLog` 多的字段；两个"要确认"的错误编号常量 `PAY_REPLACES_PROMO = 1100005040`、`PROMO_REPLACES_MANUAL = 1100015040`。
- `App.vue`：小标签 `tg`（中性：赠送、记为未出品、已删除）、`tg-red`（出品后退）；chip 的第二行小字 `chip-sub`；chip 第二下确认的样子 `chip.is-confirm`（银色描边，字换成"确认换"）。

### 5.2 结账页（`pages/pay/index.vue`）

- **优惠那一排**：每条 chip 两行，上面名字，下面"8 折 · 19:00–21:00"（`ruleText` 和 `timeText`，不限时段只写方式；有范围的写"招牌 8 折"）。已用的亮着，下面换成"−¥29.20"；送过酒的写"已送"、点不动；不能用的灰，点一下在下面写原因（"还差 ¥26 才满 300""没有 19:00–21:00 点的招牌"；送酒和打折满减互斥时写"已用「熟客 9 折」"）。打折满减之间点另一条就直接换（4b-3）。单上正在用的那条哪怕我的岗位不能用也列着（评审改的），我不能动它时点了写"小周用的优惠 · 需相应权限"。不再因为过了时段变灰。每做完一件事重新取一次 `usable`（4b-26）。
- **替换要确认**：点预设优惠回 `PROMO_REPLACES_MANUAL`，这个 chip 变"确认换"，下面红字写后端那句话（"替换店长的 8 折 · 应收 ¥122.40"）；3 秒内再点才换。点手动折扣回 `PAY_REPLACES_PROMO` 同理。
- **手动那几行**：折扣（无、9 折、8 折、其他）和减免只传手动的数。用着预设优惠时（评审改的）：折扣那几个 chip 不亮，点一下走上面的"确认换"；减免框不让输入，点框本身第一下变成一个"确认换"chip，再点一下清掉预设优惠（带 `confirmReplace`、折扣和减免都是"无"），框才能输入。抹零单独调 `setWipe`，谁都能点（不再因为没有折扣权限变灰）。别人给的手动折扣，"折扣""减免"标签下面一行小字写给的人（"店长"），是自己给的不写；岗位改不动的那几个照旧变灰。
- **合计那一块**：优惠一行写"优惠 · 熟客 9 折"（预设）或"优惠"（手动）；用过送酒的预设优惠，多一行"生日赠饮 · 送金汤力 1 杯"（4b-27）。
- **账单**：有预设优惠让利的那一行，名字下面小字"欢乐时光 −¥13.60"（同一款酒时段里外合在一行时，写合起来让了多少）。
- **优惠记录**：优惠那一块最下面一行"优惠记录 3"，点开逐条"21:05 · 店长 · 打折 无 → 8 折""23:10 · 系统 · 减 ¥13.60 → 减 ¥6.80"；没有就不显示。
- **退款面板（已结清的单）**（评审改的）：退多少上面一块"按杯退"默认展开，每样普通酒一行"金汤力 · 小周 · ¥61.20 / 杯"，右边加减号（0 到还能退的杯数，退完的不列）；右上角一个"按比例"chip。选了杯，"退多少"自动填这几杯一共的钱（不超过这一笔还能退的），可以往小改；点了"按比例"，杯数清零、"退多少"自己填。两样都没选时确认按钮是灰的。单上只有一样能勾的酒时自动选上一杯。没结清的单不显示这一块。
- **反结账中**（A 的样子，评审改的）：账单逐样点开退单赠送面板时，把这一样酒那一轮的 `made`、`backfill` 和单子的 `reopened` 一起传给 `ItemAdjust`；提交带 `part`、`notMade`；退之前同样调 `previewAdjust`。反结账时这是最常用的入口（已经清台、不占桌的单只能从这里改）。

### 5.3 退单赠送面板（`components/ItemAdjust.vue`）

- 新 props：`made`（这一轮出品了没有）、`backfill`（是不是补单那一轮）、`reopened`（单子在反结账中）。
- 退单时这样酒既有送的又有收钱的：数量上面一排"正价 2 · 赠送 1"，默认正价；选哪种，数量上限跟着变。
- 这一轮已出品、不是补单：名字旁边小标签"已出品"（`tg-red`），按钮写"退掉 1 份 · 出品后退"。反结账中再多一排"已出品 · 未出品"，默认"已出品"；选了"未出品"，按钮上不写"出品后退"。补单那一轮不显示这些。
- 按钮上面一行"退后应收 ¥270　原 ¥280"（赠送时"送后应收"），选完数量、种类停 300 毫秒调一次 `previewAdjust`；预览有说明就接在后面（"满减封顶""减免降到 ¥6.80"）；预览说做不了，这一行写原因、按钮变灰。取不到就不显示，不挡操作。
- B 加的"本班还能送多少"、C 加的套餐那几条照留。

### 5.4 桌台详情和桌台页（`components/TableDetail.vue`、`pages/home/index.vue`）

- `TableDetail` 点一样酒时，把这一轮的 `made`、`backfill` 一起带出去。
- `home/index.vue`：把 `made`、`backfill`、`reopened`（A 的 `order.reopened`）传给面板；提交时带上 `part`、`notMade`。

### 5.5 今日订单（`pages/orders/index.vue`，A 的"退单"那一段）

每行多小标签：出品后退（`tg-red`）；"赠送"（`tg`，退掉的是送出去的那杯）；"记为未出品 · 小周"（`tg`）；按优惠送的，原因后面写优惠名。

### 5.6 交班页（`pages/shift/index.vue`）

- 格子：A 的那几格之外，有预设优惠时多一格"优惠"（金额，小字"N 次"）；"退单"格的小字写"3 份 · 出品后 1 份"；"赠送"只算手动送的。
- 明细里多一项"优惠 N"：每条"熟客 9 折 · 2 次 · ¥40.80"。退单明细每行带 5.5 那几个标签。
- 每个人那一行：A 拆好的打折、减免、抹零之外，多"优惠 ¥X"（预设优惠让的，记在点"用"的人头上）、"出品后退 ¥X"。

### 5.7 工作台（`components/WorkBoss.vue`、`components/WorkStaff.vue`）

- 老板版（B 的 `view.sales`）："退单"那一格小字写"3 份 · 出品后 1 份"，点一下进今日订单的退单；开通了预设优惠的，那张卡片下面多一行"优惠 · 5 次 · ¥96"（今天没用过就不显示），点开 `PromoUsageSheet`。
- 店员版：开通了业绩和提成的（B：没开通的店本来就没有"我的业绩"），"我的业绩"那一块标题右边多一个"提成规则"，点开 `RuleSheet`。
- 两处都照 B 在 `home/index.vue` 里的写法：各取各的，取不到不挡别的；模块没开就不显示。

### 5.8 出品页（`pages/output/index.vue`）

- 上面一排改成"日 · 班 · 周 · 月"，下面一行"‹ 今天 ›"往前往后翻：日"今天 / 11月28日 周四"，班"本班 18:00 开班 / 11月28日 18:00–02:10"，周"本周 / 11月17日–23日"，月"本月 / 2026年10月"。到今天、本班、本月就不能再往后。班用后端给的前后班编号翻。
- 顶上两个数之外，有出品后退时多一张"出品后退 N 份"（红点）；"其中赠送"有优惠送的时，下面小字"含优惠 1 份"。
- 单品排行：送过的"赠 N"（琥珀，照旧），出品后退的"退 N"（红）。
- 店员那一栏：份数按谁点的，"赠""退"挂在动手的人那一行；客人自助的头像写"客"。
- 版式其余照现在（出品页的版式另请用户看，不在这一步）。

### 5.9 业绩页（`components/PerfPanel.vue`）

- 哪几栏显示照 B（`view.sales` 看排行，`view.books` 才看提成的数）。
- 排行里店主那一行，提成写"不计提成"（只在看得到提成时）；客人自助的名字后端给（"客人自助"），头像写"客"。
- 规则摘要："酒水"那行写"按折后实收 5%"（清单第二部分 3b-4 说的改法）；多一行"店主 · 不计提成"。

### 5.10 新组件

- `components/PromoUsageSheet.vue`：手机从底部滑出、平板居中（复用 `sheet`、`mask`）。标题"优惠"；一个三段切换"今天 · 本周 · 本月"（复用 A 的 `seg`）；一行一条"熟客 9 折　2 次　¥40.80"，让得多的在前；最下面"合计 ¥96"；没有就写"暂无"。
- `components/RuleSheet.vue`：同样滑出。标题"提成规则"；几行："酒水 · 按折后实收 5%"，指定酒款每款一行"麦卡伦 12 年 · 每份 ¥30"（填 0 的写"不计提成"），C 的套餐每个一行，"退款 · 按杯扣回"，"店主 · 不计提成"；最下面小字"11月1日起"（这一版生效的日子）。数据来自 `/bar/perf/rule`。

### 5.11 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 结账页 | 确认换、已送、已用「熟客 9 折」、优惠记录、按杯退、按比例、−¥29.20、8 折 · 19:00–21:00、生日赠饮 · 送金汤力 1 杯 |
| 退单面板 | 正价、赠送、已出品、未出品、出品后退、退后应收、送后应收 |
| 今日订单、交班单、工作台 | 优惠、出品后 1 份、出品后退、记为未出品 |
| 出品页 | 日、班、周、月、本班、出品后退、含优惠 1 份、客人自助 |
| 业绩页、提成 | 不计提成、客人自助、提成规则、按折后实收、按杯扣回 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

### 6.1 优惠页（`views/shop/promo/index.vue`，类名前缀 `pm-`）

- 编辑面板："适用"打折、满减都有：分类一排 chip（多选）；下面"酒款"：已选的酒款 chip 加一个"添加酒款"（跟提成页一样的搜酒名面板，能选多款）。都不选就是整单。酒单上已删的分类、酒款显示成划线的 chip、标"已删除"，面板一行小字"1 个已删除，保存时去掉"。
- 新增时多一个"启用"开关，默认开（4b-23）。
- 满减"减多少"要小于"满多少"（前端也拦，4b-20）。
- 删除点两下：第一下变"确认删除"，3 秒不点恢复（4b-25）。
- 列表和右边详情："适用"打折、满减都显示；有已删的写在后面（`removedText`）。
- 选酒款要一页一页把整个酒单取完（不只前 200 款）。
- B 加的岗位勾选、`editable` 照留。

### 6.2 提成页（`views/shop/commission/index.vue`，类名前缀 `cm-`）

- 规则：酒单上已删的那一行标"已删除 · 保存时去掉"；保存后后端回了 `dropped`，在保存按钮旁写"已去掉：麦卡伦 12 年"。第一次设规则（`canBackdate`）时，比例下面多一个勾选"本月已结的单也算（从 11 月 1 日起）"。设过以后，顶上的说明多写"从 11 月 1 日起"（`backdated`）。
- "计算依据"那一排（`BASIS`，评审改的）：`'扫码点单不计个人业绩'` 改成 `'客人自助不计个人业绩'`；`'退款由原店员扣回'` 改成 `'退款按杯扣回'`；加一项 `'店主不计提成'`。
- 添加酒款：把整个酒单一页一页取完（3b-24）。
- 提成表：照 3.0.10 列全员（没卖的那一行字淡一点）；店主那一行的提成几栏写"不计提成"；"扫码点单"改"客人自助"。

### 6.3 接口（`api/bar/index.ts`）

`Promo` 多 `productIds`、`removedText`、`enabled`（新增时）；`savePerfRule` 多 `fromMonthStart`、回 `{dropped}`；`PerfRule` 多 `canBackdate`、`backdated`；`PerfLine` 多 `owner`。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`，在 A 加的 `sql()` 上）

- `setBatchTime(shop, batchId, orderedAt, bizDate)`：把某一轮的下单时间、营业日改成指定的（欢乐时光、按天翻出品的测试用，不用等到那个钟点）。只改测试自己建的店。
- `setOrderedByNull(shop, itemId)`：把一样酒的点单人改成空（客人自助的测试用）。
- `wipe(who, orderId, wipeZero)`：调 `/bar/pay/wipe`。

测试里建优惠时不用特意勾岗位（B：不勾就是全部岗位）。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `fix-d-happy-hour.test.mjs`（D3） | ① 3.0.2 那个例子的每个数：只有 19:30 那一轮的两杯招牌打折，每样酒摊的钱对，应收 290.80；什么时候点"用"都行；之后改时间造一轮 20:30 的招牌，加单时自动打折，造一轮 22:00 的不打。② 星期几按那一轮的营业日：周五 22:00–02:00 的优惠，营业日周五、凌晨 1 点下的一轮算，营业日周六的不算。③ 限时段的满减只看时段里点的："还差 ¥20 才满 300"。④ 限时段的送酒只送时段里的那杯；几杯里送最便宜的。⑤ 并台：并进来的轮次按自己的下单时间算。⑥ 一样"能用的酒"都没有时用不了，写原因 |
| `fix-d-promo.test.mjs`（D3） | ① 限定某一款酒："只有金汤力 8 折"；满减限范围"精酿满 200 减 20"按范围里的合计；有套餐的单，预设优惠不碰套餐那一行（C）。② 满减不够门槛：照 0.1 的答复写期望（封顶：3.0.3 例子的每个数、收过一部分钱再退单也一样、退单从来不让应收变多；答复之前：不满就让 0 元、优惠还挂着）；两种都测：加回来自动恢复（4b-补1）。③ 存样子：老板改了比例、删了这条，正在用的单加单退单照旧按原样、名字是原来的；`promo_rule`、`scope` 存进去读回来一个字不差（JSON 写法）。④ 删了的分类、酒款：改优惠保存时去掉、回提示；全删了存不进；新传一个别家店的分类照旧存不进；送的酒删了存不进、用不了。⑤ 减额等于门槛存不进；新建时选停用，结账页不出来。⑥ `usable` 每单的状态：已用、已送、差多少、时段里没酒、送酒和打折互斥；打折满减之间点另一条直接换；单上用着一条我的岗位不能用的，也列着、`canTouch` 是假。⑦ 取消、替换别人用的优惠：本人、店主、岗位能用这条的人能，别人不能；把这条优惠删了、把模块关了，照样按存下的岗位查。⑧ 用量：几条优惠各用了几次、让了多少（今天、本周、本月）；挂着让了 0 元的不算一次；送了又退的次数不减、钱冲掉；反结账再结清后用量只算一次（`reverse` 抄了 `promo_off`）。⑨ B 店看不到 A 店的用量、优惠记录 |
| `fix-d-discount.test.mjs`（D1） | ① 三个位置各记是谁：店长打 8 折、小周抹零，交班单上打折记店长、抹零记小周；反结账再结清后，交班单每个人的打折、抹零正负冲平（`reverse` 抄了四个人）。② 没有折扣权限的服务员能在用着优惠的单上抹零，优惠还在、接着重算。③ 手动改折扣要确认；确认后只剩手动的，没有残留的减免；预设优惠替换手动折扣要确认，确认时看"撤别人的"。④ 别人给的折扣：服务员、调酒师撤不了店长的 8 折；店长本人、店主能；改浅不看"最多几折"。⑤ 退单后减免自动降：3.0.4 例子的数，记了一条；店主给的不降。⑥ 每改一次都在 `logs` 里。⑦ 收过钱后打折、减免、抹零照旧改不了。⑧ 有套餐的单：手动 8 折只打普通酒，抹零只抹普通部分；权限按普通部分查（C） |
| `fix-d-merge.test.mjs`（D1） | ① 两张都用过优惠不能并。② 用过送酒的桌并到干净的桌：能并，并完那张不能再用别的优惠（4b-3）。③ 并进店长打了 8 折的单：服务员不行，店长、店主能，并完并进来的酒也是 8 折。④ 并进用着预设优惠的单：岗位不能用这一条的人不行（B 的勾选），优惠删了、模块关了照样拦。⑤ 被并走的那张用着打折满减，照旧要先取消 |
| `fix-d-made-void.test.mjs`（D1、D2） | ① 没出品就退：不算出品，也不算出品后退。② 出品后退：出品照算、单列；交班单、老板工作台、今日订单的退单里都有，记在动手退的人头上。③ 有送有收钱：能选退赠送的那杯，不选照旧先退正价的。④ 送了又退只算一次：老板工作台、交班单赠送 0、退单 1 次；出品页赠送也是 0；冲掉的记回原来送的人。⑤ 跨班：送在上一班（交了）、退在这一班，上一班的交班单不变，这一班赠送 −1、退单 +1。⑥ 反结账中：退已出品的那一轮默认算出品后退；改成"未出品"就不算，记下是谁改的、今日订单和交班单明细里有；补单那一轮退掉自动不算出品后退。⑦ 预览：回出退后应收和说明，做完一查账一分没变；没班时预览不开班；要先退款的回原因。⑧ 出品和退单十个请求同时点，出品后退的份数跟实际一致；出品时这一轮刚被并走报 `BATCH_MOVED`。⑨ 同一个 `requestId` 连发两次"跨正价和赠送"的退单，只退一次；换了份数报 `REQUEST_ID_REUSED`。⑩ 套餐（C）：出品后退一份套餐，下面每杯记出品后退，出品页按杯数、交班单按份数 |
| `fix-d-refund-items.test.mjs`（D1、D2） | ① 3.0.9 例子：选金汤力只扣小周的业绩 68、提成 3.40，阿杰不扣；出品数不变；`share_mode` 是按杯。② 按比例：照比例摊，`share_mode` 是按比例；两样都不带当按比例。③ 先按杯退、再按比例退：谁都不会被扣过头（每人扣的不超过他分到的）。④ 勾的杯值多少：退多了报错；结清前的退款带杯报错。⑤ 有套餐的单（C）：套餐那一行和杯不在 `settleItems` 里、带上报错；按比例只摊普通酒。⑥ 按杯退过的单反结账被拦（A 的 `REOPEN_HAS_REFUND`；草稿里"勾杯退过再反结账"那条跟 A 定稿对不上，改成这样）。⑦ 每一步工作台、员工页、交班单、提成的每个人业绩都相等 |
| `fix-d-perf.test.mjs`（D2） | ① 按分类打折只摊到打了折的那几杯：3.0.8 例子 54.40 / 30.00；提成按摊到的算；时段优惠同理。② 店主只算业绩不算提成：排行、提成表、导出；份数照算；规则页本月提成不含店主。③ 提成表列全员：没卖的店长有一行全是 0；上个月那张表里没有这个月才建的账号；停用了、这个月没数的不列。④ 第一次设规则选"本月已结的单也算"：之前结的单有了提成；第二次不行；上个月的不受影响。⑤ 删了的酒：规则页标已删除，保存回 `dropped`，再取规则没有它；新传一个别家店的酒照旧存不进。⑥ 客人自助：点单人是空，工作台、员工页、交班单、业绩排行、出品都不报错，那一行叫"客人自助"、排最后、没有提成。⑦ 一个算法两边一样：分类优惠、时段优惠、按杯退款、按比例退款、反结账，再加一种"有套餐 + 分类优惠 + 代金券"的单，这几种情况下 `/bar/work/boss`、`/bar/staff/list`、交班单、`/bar/perf/*` 的每个人业绩都相等。⑧ 比例 5001、25（不是半个点）存不进 |
| `fix-d-output.test.mjs`（D2） | ① 能翻以前：把一轮的营业日改到昨天，按天看昨天有、今天没有；交班后按班看上一班，前后班编号对；按周、按月（改到上个月）。② 赠送记在动手送的人头上；优惠送的单独数出"含优惠"。③ 出品后退照算、单列，每款酒、每个人都有。④ 客人自助那一行。⑤ 翻到以后、5 年以前报错；拿 A 店的班号 B 店看不到数 |
| `fix-d-isolation.test.mjs`（D0 写好，联调时跑） | B 店看不到 A 店单上的优惠记录；拿 A 店的明细选杯退不了；调不了 A 店明细的预览；B 店的出品、提成表里没有 A 店的人和班；两张新表 `schema.test` 自动查带店铺编号 |

新加约 60 条，加上 A、B、C 做完以后的那些。

### 7.3 规矩变了、要改的旧测试（评审改的：逐行列出）

| 文件（归哪个包） | 哪几行 | 怎么改 |
| --- | --- | --- |
| `bar-promo.test.mjs`（D3） | `state()`（第 17 行） | 改成取 `[合计, 手动折扣, 手动减免, promoOff, 应收, 名字]` |
| 同上 | 第 116、118 行 | `[17400, 100, 0, 1740, 15660, '熟客 9 折']`（9 折不再写进折扣） |
| 同上 | 第 121 行 | `[17400, 100, 0, 2720, 14680, '欢乐时光']`（分类打折不再写进减免） |
| 同上 | 第 123、128 行 | `[17400, 100, 0, 0, 17400, null]` |
| 同上 | 第 135 行 | `[25200, 100, 0, 4280, 20920, '欢乐时光']` |
| 同上 | 第 139 行 | `[18400, 100, 0, 2920, 15480, '欢乐时光']` |
| 同上 | 第 144 行 | `[32000, 100, 0, 3000, 29000, '满 300 减 30']` |
| 同上 | 第 145–148 行"退到不满 300：满减自动没了" | 说明改成"退到不满 300：满减还挂着、让 0 元"，期望 `[25200, 100, 0, 0, 25200, '满 300 减 30']`（合计 252 不到 270，0.1 两种答法这一条都一样）；测试标题里"不够条件了自动去掉"跟着改 |
| 同上 | 第 152 行 | `[29000, 100, 0, 2900, 26100, '熟客 9 折']` |
| 同上 | 第 154–155 行"店主手动改 9.5 折" | 先不带 `confirmReplace` 调一次，期望报 `PAY_REPLACES_PROMO`；再带 `confirmReplace: true` 调，期望 `[29000, 95, 0, 0, 27550, null]`；`wipeZero` 不再传 |
| 同上 | 第 165 行 | `[14600, 100, 0, 0, 14600, null]` |
| 同上 | 第 172 行 | `[6800, 100, 0, 680, 6120, '熟客 9 折']` |
| 同上 | 第 186 行 | `[13600, 100, 0, 1360, 12240, '熟客 9 折']` |
| 同上 | 第 216 行 | `[29000, 95, 0, 0, 27550, null]` |
| 同上 | 第 103–104 行 `usable` 带 `inTime` | 改成只比名字（不带 `orderId` 时没有状态）：六条都在 |
| 同上 | 第 125 行"不在时段里的用不了" | 照样用不了，原因变成"没有 HH:MM–HH:MM 点的酒" |
| 同上 | 第 64、89、120、197–198 行 | 不用改：别家店的分类照旧存不进；不限范围的满减照旧不写 `scopeText`；打折之间照旧直接换；用量照旧（2 次 20.40；生日赠饮 2 次 136） |
| `bar-staff.test.mjs`（D1） | 第 88 行"抹零不管权限" | 改调 `/bar/pay/wipe`：`ok(await wipe(s, orderId, true))` |
| 同上 | 第 89 行"把优惠去掉谁都可以" | 改成 `ok(await wipe(s, orderId, false), '抹零谁都能取消')`（这时单上没有别的折扣） |
| 同上 | 第 123 行"9.5 折再减 6.8 元，再抹零也可以" | 拆成两步：`discount(s, orderId, 95, 680)` 和 `wipe(s, orderId, true)` |
| 同上 | 第 125 行"员工可以把店主给的优惠去掉" | 改成 `fail(await discount(s, orderId, 100), '服务员撤不了店主给的折扣')`，再 `ok(await discount(A, orderId, 100), '店主本人能撤')` |
| `bar-pay.test.mjs`（D1） | 第 66 行"8.5 折再抹零" | 改成 `ok(await wipe(staff, id, true))`（8.5 折第 64 行已经打上） |
| 同上 | 第 68 行"8.5 折减 3 元再抹零" | `discount(staff, id, 85, 300)`（抹零还开着），应收 5500、优惠 1350 照旧 |
| 同上 | 第 73 行"取消优惠" | 再加一句 `wipe(staff, id, false)`，应收回到 6850 |
| `bar-perf.test.mjs`（D2） | 第 60、213 行整块比较 `/bar/perf/rule` | 期望值再加 `canBackdate: false, backdated: false`（C 已经加了 `groupons: []`） |
| 同上 | 第 179–182 行"月度提成表每个人一行" | 多一行店长：`['店长', 0, 0, 0, 0, 0, 0, 0]`，排在最后（看提成表的人照 B 改过的那一版） |
| 同上 | 第 136–147 行"按比例扣回" | 照理不用改：两笔都是不分杯的退款，按行扣回算出来一样（36.12 的一成 3.61、3.06 的一成 0.31，已按新算法逐项核过）；红了的逐个核对是不是 1 分的舍入差 |
| 同上 | 第 72、73、197 行 | 不用改（3.0.11、3.0.10） |
| `bar-output.test.mjs`（D2） | 第 66 行"按人看" | 送的那杯"赠 1"从阿杰那一行挪到动手送的小周那一行：`[['阿杰', 5, 0], ['小周', 2, 1]]` |
| 同上 | 第 43、69 行 | 不用改：`year` 照旧报错；`week`、`month`、`shift` 照旧能用 |
| A 的 `bar-shift-report.test.mjs` | ① 打折、减免、抹零分开列 | 用了预设优惠的那几单，让的钱从打折、减免挪到新的"优惠"一格；`discountAmount` 的意思从三样合计变成四样合计（A 那时预设优惠混在打折减免里，总数不变） |
| `bar-adjust.test.mjs`、`bar-ordering.test.mjs`、`bar-shift.test.mjs`，A 新加的 `bar-reopen`、`bar-dedupe`，C 的 `fix-c-*` | — | 照理不用改；新规矩下跑一遍，红了的逐条看是规矩变了还是改错了，规矩变了的改掉并写进完成记录 |

### 7.4 跑法和怎么算过

- 先在数据库副本上跑通 040–044 和 045（045 跑两遍行数不变），再在本机库跑；`node --test tests/` 全过，连跑两遍都过（有并发的）。
- 测试全过以后，Claude 用店主（erlou）、调酒师（xiaozhou）、服务员（ajie）三个账号，在手机、平板、电脑三种尺寸点一遍：建一条只给金汤力打折的欢乐时光和一条限范围的满减（后台）→ 开台点几轮（造时段里外的轮次）→ 结账时点欢乐时光、看每一行让了多少 → 服务员抹零 → 店长打折、调酒师撤不了 → 用优惠替换店长的折扣要确认 → 满减的单退一杯看预览 → 出品后退一杯、退赠送的那杯 → 并台被拦 → 结清后按杯退款、按比例退款 → 反结账一张：退已出品的一杯改成"未出品"、退补单那一轮 → 交班单看优惠、出品后退、每个人 → 老板工作台看优惠那一行 → 出品页翻到昨天、上一班、上个月 → 店员看提成规则 → 后台提成表看全员和店主那一行。截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的完成记录。

## 8. 跟 A 和别的步骤的衔接、要留的口子

### 8.1 沿用 A 的、跟 A 打架的

沿用：营业日和"今天、本周、本月"按营业日；每一轮下单记班次和营业日；结清记录正负冲红、`rule_at` 按第一次结清；`hold(动作)`、`holdIfOpen()` 这几种按法；反结账中能改优惠、能退单赠送补单、退款算结清前的；结清后退过款的单不能反结账；补单 `backfill`；今日订单的退送明细；交班单的打折、减免、抹零分开列；`BarPromoService.inTime(…, bizDate, time)` 的新签名；`requestId` 防重复。

跟 A 打架或要改 A 写好的（第 1–3、9、11 条是评审指出的，第 10、12 条是对照 A 定稿自己查出来的）：

1. **操作编号的唯一索引 vs 退单拆成几条**：A 给 `bar_order_adjust.request_id` 加了唯一索引。D 拆出来的几条只有第一条带编号，后面几条记 `split_of`，A 的查重按第一条 + 它那一组比（3.0.6）。
2. **反结账记录要抄 D 的新栏**：A 的 `BarSettleService.reverse` 写的是"把 S 原样抄一份"，D 改成整条对象拷贝，`promo_off` 和四个人、`items` 的新项一起抄（3.2）。
3. **反结账中退已出品那一轮**：A 的补单那一轮直接记已出品（补记账）。D 照数据走：补单那一轮退掉自动不算出品后退；别的已出品轮次默认算，店员能改成"未出品"并留名（3.0.6）。A 的结账页反结账时复用 `ItemAdjust`，D 让它把 `made`、`backfill`、`reopened` 传进去（5.2）。
4. **结清记录只记最后改的人**（A 的 `discount_by`）：D 拆成四个人（`rate_by`、`reduce_by`、`wipe_by`、`promo_by`），A 的交班单每个人那一行改成按这四个记。A 在它的第 8 节里已经预告"D 改的时候结清记录要跟着拆"。
5. **`BarSettleService.offs`**：A 拆三样，预设优惠的钱混在打折、减免里；C 加了团购优惠；D 再加预设优惠，拆成五样，并在 045 里把老结清记录挪一遍（2.2）。
6. **结清后退款的摊法**：A 写的是"从它挂的那次结清 S 的样子里摊"（按当初点的金额）；C 改成只摊普通酒；D 改成按"还没被扣掉的"摊、而且先选按杯还是按比例（3.0.8、3.0.9）。纯按比例连着退的，算出来一样；个别情况会有 1 分的差，A 的测试里要是有，照新的改。
7. **优惠用了几次**：A 写"结清记录 +1、反结账 −1"；D 加一句"让了 0 元的不算一次"；送酒的让利扣掉送了又退的。
8. **`usable` 的"现在能不能用"**：A 改成按今天的营业日；D 改成按这张单（每一轮的时间）。
9. **反结账中改折扣**：A 说"还是按岗位的最多几折"；D 再加"别人给的折扣只有本人、店主、权限不低于他的人能改"。有退款权限的人反结账去改一个店主给的折扣时会被拦，要店主来改。
10. **结清后退过款的单不能反结账**（A 定稿）：D 草稿里的冲红公式"V 冲掉 S 给的 − S 之后已经扣掉的"在 A 里恒等于"S 给的全部"，D 照 A 简化；草稿里的测试"勾杯退过再反结账两次加起来一分不差"改成"按杯退过的单反结账被拦"（7.2 `fix-d-refund-items` ⑥）。
11. **出品先锁单**：A 说已结清没清台的单照样能出品，D 的 `markBatchMade` 用 A 那种不限状态的锁法，锁完再核对这一轮还在不在这张单上（3.0.6）。
12. **预览和按住班次**：A 的退单、赠送用 `hold(动作)`，没班会开班。D 的预览改用 `holdIfOpen()`，不会开出班来，也不会在班次的唯一键上卡住别人（3.0.14）。
13. **`BarStatsService.allocate`**（A 写的报表在用）和 C 的 `allocateOrder` 挪到 `BarShareService`：D0 在 `BarShareService` 里先写一份，D2 把调用都换过去、老的两个改成转调，联调时删。

### 8.2 B 权限和员工（D 在 B 之后写）

- **预设优惠按岗位勾选（第 1 题）**：B 在 `bar_promo.position_ids` 存能用的岗位，`apply` 里查 `canUsePromo`，`usable` 只回我能用的。D 把这一条规矩再用在三处（取消别人用的、手动折扣替换预设优惠、并进用着预设优惠的单），照 B 第 8 节的要求直接调 `BarPermService`，只是查的是单上存下的岗位（`canUsePromoPositions`，B 的 `canUsePromo` 转调它），所以模块关了、优惠删了照样查得对（3.0.5）。`usable` 保留 B 的"不能用的不列"，只多带上单上正在用、用过的那条（评审改的）。
- **有权限的员工能建优惠**：B 的 `promoWithin` 照留。D 加的"限定某一款酒"跟分类打折一样比折扣深浅；限了范围的满减照 B 的满减算法；`enabled` 先停用不影响。
- **"看营业数""看账和提成"**（评审改的，照 B）：业绩排行 `board` 用 `requireSeeSales`，排行里的提成数和月度提成表、导出用 `requireSeeBooks`；D 新加的出品（含翻以前）、`/bar/promo/usage`、老板工作台的优惠那一行用 `requireSeeSales`，商家端看 `view.sales`；`PerfPanel` 按 `view.sales`、`view.books` 决定显示哪几栏。草稿里"业绩排行用看账和提成"那句作废。
- **赠送每班上限（第 10 题）**：按优惠送的不算在里面（用户定的），跟 D 把它算进"优惠"一致。"送了又退的那杯占不占额度"，B 定的是不退回（毛数）、写了测试 `fix-b-gift-cap` ⑥，并说明要请用户定。D 不改 B 的算法（评审改的：草稿打算 D 写的时候自己改成净数，越过了用户），只提供 `lossesOfShift` 里按人的手动赠送净数；第 11 节第 21 条把两边的理由都写上请用户定，定了改净数的话，只改 `BarAdjustService` 里算"这一班已经送了多少"那一个方法和 `fix-b-gift-cap` ⑥。
- **"每人卖了多少"收进业绩和提成模块**：D 不改显示与否，只保证"客人自助"的名字和排序、店主那一行的样子。
- **关掉模块后工作台不再停住**：D 在工作台新加的两处（优惠那一行、提成规则）照 B 的写法：模块没开不显示，取不到不挡别的。
- B 会改的 `home/index.vue`、`WorkBoss.vue`、`WorkStaff.vue`、`ItemAdjust.vue`、`PerfPanel.vue`、`BarWorkController`、`BarPerfController`、`BarPromoService` 等，D 在 B 的基础上改，B 加的门和字段照留。

### 8.3 C 团购项目（D 在 C 之后写；评审改的：草稿写时 C 还没出，这一节照 C 的方案重写）

- **应收**：照 C 的算法再加"预设优惠让的"一项（3.0.1）：`payable(total, grouponAmount, rate, reduce, promoOff, wipe, grouponOff)`；打折、减免、预设优惠、抹零、权限、自动降减免、并台的折扣深度、"撤别人的"的比较，基数一律是普通酒 N。
- **结清记录**：C 加的 `groupon_amount`、`groupon_off` 照留；D 再加 `promo_off` 和四个人；拆五样（打折、减免、预设、抹零、团购优惠），五样加起来 = 合计 − 应收；`items` 只有普通酒和套餐那一行（C），每一行多 `promoOff`（套餐行是 0）。
- **预设优惠**：只看普通酒（kind 0），满减门槛、整单打折都只算普通酒；送一杯只挑普通酒；选酒款的列表里没有套餐；`apply`、`remove` 之后照 C 调 `afterTotalChanged`（代金券检查在里面）。
- **业绩摊法**：`BarShareService.split` 先把套餐那一行整份给点它的人，剩下的按普通酒的折后底数摊（3.0.8）；C 的 `allocateOrder` 合进来。C 的套餐提成（规则里的 `groupons`）、"套餐里的杯不算提成"照留；"店主不算提成、提成表列全员"对套餐提成一样。
- **结清后的退款**：按比例的只摊普通酒，普通酒不够扣才动套餐（C 的过渡做法 D 接着用）；按杯的只能选普通酒，套餐那一行和杯不能选（C：套餐要退，反结账 → 退券 → 退单）。
- **退套餐**：C 退的是套餐那一行、改下面几杯的 `void_quantity`；D 再按这一轮出没出品给下面几杯记 `void_made_quantity`、给退单记录记 `after_made`（3.0.6）。
- **出品**：照 C 跳过套餐那一行，杯照普通的数；D 的"出品后退""能翻以前"都保留这一条。
- **手动打折、抹零**：照 C 按 N 算、只有套餐的单 `GROUPON_NO_DISCOUNT`；`setDiscount`、`setWipe` 最后都调 C 的 `requireVouchersCovered`。
- 跟 C 没有打架的地方。C 的 `BarSettleService.off` 的名字以 A 定稿的 `offs` 为准（A 定稿 3.1 写的是 `offs`）。

### 8.4 E 存酒、记账、小结（E 在 D 之后写）

- E 方案里要的 `BarStatsService.adjustTotals(DateRange)`（赠送、退单各多少，送了又退只算一次的口径）就是 D 的 `losses(DateRange)`，E 直接用，不用另加。
- **跟 E 对不上的一处**：E 方案第 3.0.11 节写"预设优惠让的钱本来就在打折、减免里"，所以小结的让利只加打折、减免、抹零。D 做完以后预设优惠让的钱从打折、减免里挪出来了（结清记录的 `promo_off`，交班单上单独一格"优惠"）。E 写小结"补上让利"时要用 D 的 `discounts(区间)`，把预设优惠一起算进去（"打折、减免、抹零、优惠共 X 元"），不然小结的让利会比交班单少；E 的测试 ④"Y 等于交班单三格之和"跟着改成四格。按优惠送的酒算不算进让利、团购优惠算不算，由 E 定（E 已经定了团购优惠不算）。
- 小结"谁卖得最多"要跳过 0 号"客人自助"；"其中送了几份写明全店"用出品的 `giftQuantity`（含优惠送的）；"赠送多少元"用 `losses` 的手动赠送净数，按优惠送的在优惠里。
- E 的"记一笔"、存酒不碰 D 的东西。E 在结账页加的"存酒"小按钮跟 D 改的结账页同一个文件，E 在 D 改完的版本上加。

### 8.5 第 2 批（真收款、扫码点单）

- 客人扫码点的明细点单人是空，D 已经让它记在"客人自助"、不报错；`bar_order_batch.ordered_by` 到时候再改成可以是空。
- 系统设计 2.9 第 3 条"限时段的优惠，客人在小程序里下单时自动生效"：D 的算法已经是按每一轮算的，到时候扫码下的那一轮用同一个 `compute`；"一张单一条"碰上自动生效怎么办，到时候再定。
- 云打印、语音提示接到退单赠送上时，照 3.0.14 放到事务提交之后。

### 8.6 文档（收尾那一步统一改）

02 第 2.5 节（业绩按折后金额摊到打了折的那几杯；退款先选按杯还是按比例，按杯的只扣那几杯的人；店主不算提成）、第 2.7 节第 3 条（出品后退照算、单独标；用户定时说过要回写）、第 2.9 节（时段按下单时间；范围能到某一款酒、满减也能限；预设优惠和手动折扣二选一、换的时候先提示；用了多少在交班单和老板手机上）；05 的 D 完成记录（第 11 节那张表请用户过目）；CLAUDE.md"要记住的几件事"加几句：业绩提成的摊法只在 `BarShareService`；单上优惠三个位置、预设优惠按每样酒记 `promo_off`；会改合计的操作照旧调 `totalNotifier.changed(order)`；别人用的预设优惠谁能动按单上存的样子在核心里查（`requirePromoHolder`）；结清记录加栏不用改反结账；退单赠送的路径里不许有数据库以外的动作。

## 9. 工作包划分

**动手前**：照 A 的做法备份数据库和代码；不存版本（不 `git commit`），除非用户说。0.1 那一问要在 D3 写到 `thresholdOff` 之前问完（不挡 D0–D2 和 D3 的其余部分）。

**顺序**：D0 先做完 → D1、D2、D3 可以同时写（照第 3、4 节约定好的方法和字段）→ D4-0 → D4a、D4b、D5 同时写 → 联调 → 点一遍。D2、D3 的测试要等 D1 写完才跑得通，各包写完先保证能编译。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| D0 地基 | 数据库脚本、数据对象、新的几个核心类、权限的两个新方法、错误码、测试帮手、隔离测试 | `backend/sql/bar/040_promo_scope.sql`、`041_order_discount.sql`、`042_adjust_made.sql`、`043_refund_item.sql`、`044_commission_backdate.sql`；`backend/sql/bar-later/045_backfill_d.sql`；`dal/dataobject/` 下 `BarOrderDO`、`BarOrderItemDO`、`BarOrderAdjustDO`、`BarPromoDO`（`categoryIds` 先留着标 `@Deprecated`）、`BarOrderSettleDO`、`BarRefundDO`、`BarCommissionRuleDO`、`BarShiftDO`，新的 `BarOrderDiscountLogDO`、`BarRefundItemDO`；`dal/mysql/` 下新的 `BarOrderDiscountLogMapper`、`BarRefundItemMapper`；`enums/ErrorCodeConstants.java`；`service/` 下新的 `BarShareService`、`BarDiscountLogService`，改 `BarPermService`（只加 `canUsePromoPositions`、`floorOf`，B 的 `canUsePromo` 转调）、`BarBizDayService`（只加 `weekOf`）；`tests/lib.mjs`；新的 `tests/fix-d-isolation.test.mjs` | A、B、C 都做完。交付标准：能编译（`BarStatsService.allocate`、`allocateOrder` 这一步还在，D0 不动它，`BarShareService.allocate` 先是一份新的）；040–044 在副本库和本机库都跑通；045 在副本库上跑两遍、按 2.2 核对过；原来的测试照样全过；`fix-d-isolation` 写好，联调时跑（评审改的） |
| D1 收银 | 三个位置、抹零、谁给的、撤别人的、别人用的预设优惠、自动降、改动记录、出品后退、退赠送的、拆条防重复、出品先锁单、预览、并台、退款选杯、结清记录写新栏、反结账整条抄 | `service/BarPayService.java`、`BarAdjustService.java`、`BarOrderService.java`、`BarSettleService.java`；`controller/admin/pay/BarPayController.java`、`order/BarOrderController.java`；测试 `fix-d-discount`、`fix-d-merge`、`fix-d-made-void`、`fix-d-refund-items`（新），`bar-pay`、`bar-staff`（改，7.3），`bar-adjust`、`bar-ordering`（看需要） | D0 |
| D2 报表 | 业绩、提成、出品、交班单、工作台；客人自助；把 `allocate`、`allocateOrder` 的调用都换成 `BarShareService` | `service/BarStatsService.java`、`BarPerfService.java`、`BarOutputService.java`、`BarShiftService.java`、`BarStaffNameService.java`；`controller/admin/perf/BarPerfController.java`、`output/BarOutputController.java`、`work/BarWorkController.java`；测试 `fix-d-perf`、`fix-d-output`（新），`bar-perf`、`bar-output`（改） | D0；测试要等 D1 |
| D3 预设优惠 | 按每样酒算、时段按每一轮、范围、满减不够门槛（0.1）、样子、一张单一条、替换确认、谁能取消、`usable`、用量、删掉的自动去掉 | `service/BarPromoService.java`；`controller/admin/promo/BarPromoController.java`；测试 `fix-d-happy-hour`、`fix-d-promo`（新），`bar-promo`（改） | D0；测试要等 D1、D2；`thresholdOff` 那一句等 0.1 的答复 |
| D4-0 商家端共用 | 接口类型和函数、共用样式 | `app/src/api/bar.ts`、`app/src/App.vue` | 第 4 节的接口约定 |
| D4a 结账和退送 | 结账页（含反结账时的退单面板、退款选杯）、退单赠送面板、桌台详情、桌台页、今日订单 | `app/src/pages/pay/index.vue`、`components/ItemAdjust.vue`、`components/TableDetail.vue`、`pages/home/index.vue`、`pages/orders/index.vue` | D4-0；真点要等 D1、D3 |
| D4b 报表页 | 出品页、交班页、两版工作台、业绩页、两个新面板 | `app/src/pages/output/index.vue`、`pages/shift/index.vue`、`components/WorkBoss.vue`、`components/WorkStaff.vue`、`components/PerfPanel.vue`，新的 `components/PromoUsageSheet.vue`、`components/RuleSheet.vue` | D4-0；真点要等 D2、D3 |
| D5 店铺后台 | 优惠页、提成页（含计算依据那一排） | `admin-web/src/views/shop/promo/index.vue`、`admin-web/src/views/shop/commission/index.vue`、`admin-web/src/api/bar/index.ts` | 第 4 节的接口约定；真点要等 D2、D3 |

**联调**（D1–D3 都交了之后，一个人做）：把 `backend/sql/bar-later/045_backfill_d.sql` 挪进 `backend/sql/bar/`；删掉 `BarPromoDO.categoryIds` 字段、`BarStatsService` 里的 `allocate`/`allocateOrder` 转调、`BarPayService.payable` 的老写法，全量编译，编译报错的地方就是还没换的；`bash scripts/restart-backend.sh --build`（会先跑 045）；`node --test tests/` 连跑两遍（含 `fix-d-isolation`）；`node scripts/seed-demo.mjs`（演示店的优惠照新的写法建：欢乐时光限 19:00–21:00 的招牌，再加一条只给金汤力的；看 `seed-demo.mjs` 里建优惠的那几行要不要跟着改）；接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **满减不够门槛怎么算**（3.0.3）开工前问用户（0.1）。推荐的"封顶"是 Claude 对"退了酒应收不会反而变多"的做法，副作用是合计在"门槛 − 减额"到门槛之间时满减还在部分地减。答复之前那一句照现在写，D3 不会因为它停下。
2. **反结账里退已出品那一轮**（3.0.6）：默认照数据算出品后退，补单那一轮自动不算；店员能改成"未出品"，每次留名。用户没聊过反结账和出品后退怎么叠在一起，列进第 11 节。
3. **送了又退跨班时，后一班的赠送会是负数**（3.0.7）：保证几班加起来只算一次、交了的班不变；交班单上出现"赠送 −1 份"可能看着怪，但很少见。
4. **按行扣回提成、按"还没被扣掉的"摊退款**（3.0.8）：跟原来的算法在纯按比例退款时一样（`bar-perf` 的两笔退款已逐项核过），个别情况可能差 1 分。A、C 刚改完的测试数要是红了，逐个核对是不是舍入差。
5. **用的时候存一份优惠的样子**（3.0.2）：让清单第二部分"删改一条优惠时，正在结账的桌照旧按原优惠算"彻底成立。原来"改过的下次加单退单按新规矩算"（4b-24）就不成立了。谁能取消也按存下的岗位查：老板事后把一条优惠的岗位收窄了，正在用它的单还按原来的岗位查（Claude 定，列进第 11 节）。
6. **老数据**：045 把用着预设优惠的老单挪到 `promo_off`；进行中的老单下一次加单、退单时按"每一轮的时间"重算，比原来"整单都打"的结果可能更少让利，应收会变多一点（只有升级那一刻挂着的单会碰上，演示店才有）。老的退单都当出品前退、老的赠送没有冲抵。
7. **预览是在一个回滚的事务里真做一遍**：会短暂锁住这张单（跟真退单一样），用掉几个自增编号；没班时不开班。要是联调时发现跟 A 的防重复、B 的赠送上限（会锁自己的员工行）有冲突，退回来做成"不预览，只在退完以后写结果"。
8. **退款先选按杯还是按比例**（3.0.9）：多了一步，结清后的退款本来就少；后端两样都不带时仍当按比例，界面上不会出现这种情况。
9. **界面变重了**：结账页多了"确认换"、谁给的、优惠记录、按杯退；交班单多一格"优惠"。照 06 的减法：优惠记录收起来，谁给的只在不是自己时写，按杯退只在已结清的单上出现，出品后退做成"退单"格里的小字。手机上要看实际效果再收。
10. **错误码尾号 040–049** 是 Claude 定的错开办法，A 用 010–018，B 只用 007 段，C 用 030 段，E 在 011、014 段往后排，都撞不上；联调时要是大家统一按 C 的建议各开一段，照改就行，只是挪编号。

**最没把握的三处**：第 1 条满减不够门槛，会改客人付多少钱，等用户定；第 2 条反结账里出品后退能改成"未出品"，是为了接住"结完才发现多记了一杯"定的，用户没聊过；第 4 条退款按行扣回、按"还没被扣掉的"摊，加上 A 的冲红和 C 的套餐，`BarStatsService` 和 `BarPerfService` 只有都只调 `BarShareService` 才能一分不差，任何一处自己摊都会让工作台和提成表对不上，靠 `fix-d-perf` ⑦ 兜着。

## 11. Claude 定的、D 做完请用户过目的

照 1d 到 4c 的办法，D 做完后把这张表拿给用户一条一条看（写进 05 的 D 完成记录"要请用户过目"那一段）。

| # | 做法 | 为什么 |
| --- | --- | --- |
| 1 | 手动折扣和预设优惠二选一，两个方向换的时候都先确认（"确认换"） | 4b-7 定了预设换手动要提示，反过来对称 |
| 2 | 抹零谁都能点，不看折扣权限 | 抹掉的只是角和分；也是"抹零不顶掉原来给折扣的人"的前提 |
| 3 | 别人给的折扣，只有本人、店主、优惠权限不低于他的人能改、撤、替换；把优惠改浅不查"最多几折" | 1f-8 的补法；改浅不查是为了自己撤自己的折扣不被拦 |
| 4 | 退单后减免超出给的人的权限，自动降到正好够，记一条改动 | 1d-17、1f-17 的补法 |
| 5 | 别人用的预设优惠，只有店主、点"用"的人、岗位能用这一条的人能取消或换掉 | 不然没权限的人能借"取消"让客人多付；按单上存的样子查 |
| 6 | 并台：两张单都用过优惠不能并；并进打过折或用着预设优惠的单，要有那个折扣权限（或能用那条优惠）的人来并 | 堵 4b-3 和"借并台把别人的 8 折扩到另一桌"两个口子；服务员不能再随手这样并台 |
| 7 | 这张单上一样"能用的酒"都没有时，预设优惠不让用，写原因 | 先挂一条一分钱不让的优惠没有意思 |
| 8 | 用优惠的那一刻存一份它的样子（含能用的岗位），老板之后改了、删了都不影响这张单 | 让"删改一条优惠，正在结账的桌照旧按原优惠算"彻底成立；4b-24 的"改了按新的算"不再成立 |
| 9 | 满减不够门槛时应收封顶（开工前已问，0.1） | 退了酒应收不会反而变多 |
| 10 | 反结账里退已出品的酒默认算出品后退；补单那一轮退掉自动不算；店员能改成"未出品"，记下是谁 | 结完才发现多记了一杯时不被当成出品后退，又不会悄悄藏掉 |
| 11 | 送了又退跨班：后一班赠送记 −1；按优惠送的又退了，用量次数不减、让利冲掉 | 几班加起来只算一次，交了的班不动 |
| 12 | "送一杯"一样便宜时送最后点的那杯 | 跟原来一致 |
| 13 | 有送有收钱时退单默认退正价的；一次退单跨了两种就拆成几条记录 | 照原来先退收钱的；拆开才分得清是谁送的那杯 |
| 14 | 结清后的退款要先选"按杯退"还是"按比例"；单上只有一样能勾的酒时自动选上 | 你定的"退款从原来那个店员扣回"，选填的话店员多半不选 |
| 15 | 不分杯的退款按"还没被扣掉的"摊；提成按每一行扣回 | 先按杯退过再按比例退时不会把一个人扣过头 |
| 16 | 店主那一行份数照算、提成是 0；规则页的本月提成不含店主 | 3b-14 的补法 |
| 17 | 提成表列：那个月有数的人，加上现在在职、那个月月底以前建的账号 | 翻去年的表不会出现今年才来的人 |
| 18 | 第一次设规则的"本月已结的单也算"：只在从没存过规则、本月有结清的单时出现；从本月第一班的开班时间算起 | 3b-3 的补法 |
| 19 | 酒单上删掉的酒、分类，保存规则和优惠时自动去掉并说一声；只去掉原来就有的，新填的查不到照旧报错；优惠的范围全删光了存不进 | 3b-25、4b-补4 的补法；不会悄悄变成整单打折 |
| 20 | 出品页按周是周一到周日，最多往前 5 年；点单人是空的明细现在就能存（为了测"客人自助"） | 跟提成表一样；第 2 批本来就要这样 |
| 21 | **要你定**：赠送每班上限里，送了又退的那杯占不占额度。B 定的是占（毛数）：一样酒可能几个人都送过，以前分不清退掉的是谁送的那杯，"先送再退再送"少见，额度宁可紧一点。D 做完以后能改成不占（净数）：退单记录记下了退的是哪一条赠送，分得清；送错了马上退掉的那杯不再占额度，对店员更公平；代价是"送了退、退了再送"能多送，但每次都有记录 | B 第 8 节写了要请你定，Claude 倾向改成不占；改的话只改一个方法和一条测试 |
| 22 | 挂着但让了 0 元的预设优惠不算一次用量 | 不然满减退到不满时也算一次 |
| 23 | 预览退单结果：退之前按钮上方写退后应收 | "先提示店员"的落地办法 |
| 24 | 新出现的词：正价、赠送、按杯退、按比例、出品后退、记为未出品、优惠记录、确认换、不计提成、客人自助 | 照 06 第 1.7 节 |

## 12. 评审意见的处理

评审一共 21 条。每一条都去代码（备份）、A 定稿、B 方案、C 方案、规矩清单、决策记录里核过。结论：21 条都对，全部照改；其中第 4 条"答复之前 D3 不写那一句"做法稍有不同，第 17 条选了评审给的两种做法里的第二种并多走一步（见各行）。

| # | 意见 | 核实 | 处理 |
| --- | --- | --- | --- |
| 1 | 必须改：D 写的时候 C 还没出，应收公式、拆四样、摊法、按杯退款、041 补老数据都按"合计"写，跟 C 的"套餐不打折、团购优惠最后减、套餐整份给点它的人"对不上 | 对。C 方案第 3.0.3 节（应收）、3.0.7 节（业绩、退款）、3.2 `BarAdjustService`（退套餐改杯）、`BarOutputService`（跳过套餐行）、`BarPromoService`（只看普通酒、用完调 `afterTotalChanged`）、8.3 节"给 D"都写定了 | 照改：应收公式加 N 和团购优惠（3.0.1）；结清记录拆五样（3.2 `BarSettleService.offs`）；`split` 先给套餐整份、再按普通酒的折后底数摊，C 的 `allocateOrder` 合进来（3.0.8）；按比例的退款只摊普通酒、按杯的不能选套餐（3.0.9）；自动降减免、并台深度、"撤别人的"都按 N；045 第 3 步用 `total_amount − groupon_amount`；退套餐给下面的杯记 `void_made_quantity`（3.0.6）；保留 C 在 `apply/remove` 之后调 `afterTotalChanged` 和 `setDiscount/setWipe` 里的 `requireVouchersCovered`；出品跳过套餐行；`fix-d-perf` ⑦ 加"有套餐 + 分类优惠 + 代金券"的单；第 8.3 节照 C 重写 |
| 2 | 必须改：一次退单拆成几条记录，同一个操作编号会撞上 A 加的唯一索引；不写编号又会连点退两次 | 对。A 定稿 017 给 `bar_order_adjust.request_id` 加了 `uk_tenant_request`；现在的 `BarAdjustService.adjust` 一次只写一条；最常见的"点 2 杯送 1 杯、退 2 杯"（`bar-adjust` 第 98 行就是）会拆成两条 | 照改：只有第一条带 `request_id`，后面几条记 `split_of`（042 加栏和索引）；查重按第一条找到、连同那一组一起比参数（3.0.6）；`fix-d-made-void` ⑨ 测连发两次只退一次、换参数报 `REQUEST_ID_REUSED` |
| 3 | 必须改：D 打算自己把赠送上限改成按净数算，跟 B 打架，也越过了用户 | 对。B 方案第 3.0.7 节写的是"送了又退，额度不退回（Claude 定）"，`fix-b-gift-cap` ⑥ 测它，第 8 节明说"改不改请用户定" | 照改：从 D 的待办里拿掉，照 B 的毛数；D 只提供 `lossesOfShift` 的按人净数；第 11 节第 21 条把两边的理由写上请用户定，定了再改 B 的那一个方法和测试 ⑥（3.0.7、8.2） |
| 4 | 必须改：满减封顶会改钱怎么算，是新规矩；方案说"最好请用户挑"，测试却按封顶写死了；另一个选项会放弃第四部分第 3 条的半句，要讲清楚 | 对。清单第四部分第 3 条原话"预设优惠要替换手动折扣、满减不够条件时都先提示店员，退了酒应收不会反而变多"；草稿第 10 节和 7.2、7.3 前后不一致 | 照改：列成开工前唯一要问的一题（0.1），推荐封顶，写明另一种会放弃"退了酒应收不会反而变多"那半句、选它要用户明说；测试按答复写（`fix-d-promo` ②）；`bar-promo` 那一条两种答法结果一样。做法稍有不同：评审说"答复之前 D3 不写那一句"，用户这一轮让 Claude 自动做完再汇报，为了不让 D3 卡在一句上，答复之前那一句照现在的算法写（不满就不减，不加用户没定过的算法），答复了再补；意思跟评审一样：没定之前不上封顶 |
| 5 | 建议改：反结账中退已出品的那一轮默认"未出品"，等于把出品后退藏起来，也没记是谁选的 | 对。用户定的第 11 题和 03 第 125 行都是"照数据分得出来就单列"；A 定稿有 `backfill` 标记，能认出补单那一轮 | 照改：默认照数据；补单那一轮（用 A 的 `backfill`，比评审说的"下单时间晚于反结账时间"更准）自动算没出品；店员改成"未出品"记 `made_set_by`，今日订单、交班单明细里带出来；接口参数改名 `notMade`；列进第 11 节第 10 条（3.0.6、5.3） |
| 6 | 建议改：退款勾杯是选填，不勾还是摊给全桌，"从原来那个店员扣回"大多数单上做不到 | 对。02 第 2.5 节"退单、退款：从原来那个店员的业绩和提成里扣回去"；清单第三部分 3b-10 | 照改：结清后的退款面板"按杯退"默认展开，要么选杯、要么点"按比例"才能确认；后端记 `share_mode`（043 加栏）；两样都不带当按比例，旧调用照旧能用；标"Claude 定"，列进第 11 节第 14 条（3.0.9、5.2） |
| 7 | 建议改：保存时"酒单上没有的自动去掉"分不清是删掉的还是从来不是本店的，`bar-perf` 第 72、73 行会红；`bar-promo` 第 64 行只是碰巧过 | 对。现在的 `BarPerfService.saveRule` 第 86 行查不到就报 `COMMISSION_PRODUCT_NOT_EXISTS`，这两行测试正测这个；`BarPromoService.clean` 第 143–146 行同理 | 照改：只去掉"原来就有（上一版规则 / 这条优惠改之前的范围）、现在酒单上删掉"的；新传进来、本店查不到的照旧报错；写明这几行旧测试不用改（3.0.11） |
| 8 | 建议改：7.3 漏列了好几处会红或者测不到东西的旧测试 | 对。逐行核过：`bar-staff` 第 125 行（会红）、第 88、123 行（`wipeZero` 不再看，测不到抹零）；`bar-perf` 第 60、213 行（整块比较会红）；`bar-promo` 的 `state()` 断言（9 折那几条折扣从 90 变 100，分类和满减那几条减免变 0）；`bar-pay` 第 66–70 行（会红）。另外查出两处评审没列的：`bar-pay` 第 73 行"取消优惠"（抹零不再跟着清，应收会是 6800，会红）、`bar-staff` 第 89 行（意思变了） | 照改：7.3 逐行写出新期望（`bar-promo` 每一条的新数都按新算法算过），连同上面两处 |
| 9 | 建议改：D 写"业绩排行用看账和提成"，跟 B 定的对不上 | 对。B 方案第 3.0.2 节和第 8 节"跟 D 方案对不上的一处" | 照改：`board` 用 `requireSeeSales`，提成几栏和 `/month`、导出用 `requireSeeBooks`；`PerfPanel` 按 `view.sales`、`view.books`（3.2 控制器表、5.9、8.2） |
| 10 | 建议改："点'用'的规矩"读起来像单上挂着打折满减时别的都不能点，会改掉"可以直接换"，`bar-promo` 第 120 行会红 | 对。4b-3"打折、满减可以换成另一条或者取消"；现在的 `apply` 也是直接换 | 照改：写明打折满减之间直接换；`blocked` 只用在送酒和打折满减互斥的两种情况；"已用「X」"只在这两种情况出现（3.0.2、4.2、5.2） |
| 11 | 建议改：没写 `reverse` 要抄 D 的新栏，反结账再结清后优惠用量会多算一次、每人的打折冲不掉 | 对。A 定稿 3.0.4 第 6 步只说"原样抄一份"，抄法由写代码的人定；用量和交班单每人的数都靠 V 带上这几栏 | 照改：`reverse` 整条对象拷贝再改几栏，以后加栏自动抄；`fix-d-promo` ⑧ 和 `fix-d-discount` ① 各加一条（3.2 `BarSettleService`） |
| 12 | 建议改：反结账时最常用的入口是结账页，D 只给桌台页传了 `made`、`reopened` | 对。A 定稿 5.4"反结账中……账单逐样列出来，点一样弹退单赠送的面板（复用 `ItemAdjust`）"；现在只有 `home/index.vue` 用它 | 照改：结账页反结账时传这一轮的 `made`、`backfill` 和 `reopened`，提交带 `part`、`notMade`，退之前同样预览（5.2） |
| 13 | 建议改："提成表列全员"没说以前的月份列不列后来才建的人；"计算依据"那一排、店主那一行的份数、规则页本月提成都没说 | 对。`bar-perf` 第 197 行测"上个月没开张，一行都没有"；后台 `commission/index.vue` 第 39 行 `BASIS` 写着"退款由原店员扣回""扫码点单不计个人业绩" | 照改：只列那个月月底以前建的在职账号（加上有数的人）；`BASIS` 改"客人自助不计个人业绩""退款按杯扣回"，加"店主不计提成"；店主份数照算、提成 0；规则页本月提成不含店主（3.0.10、6.2） |
| 14 | 小问题：并台的两条新限制、取消别人用的优惠会改店员日常操作，具体怎么拦是 Claude 定的，没标 | 对 | 照改：3.0.5 三处都标"Claude 定"，列进第 11 节第 5、6 条 |
| 15 | 小问题：预览在回滚的事务里真做一遍，以后路径上加了打印推送会真打出去；每点一次都锁单，没班时还会插一行班再回滚 | 对 | 照改：`BarAdjustService` 开头注释写死"路径里不许有数据库以外的动作，要有放到提交之后"；商家端停 300 毫秒再预览。另外多走一步：预览改用 A 的 `holdIfOpen()`，没班时根本不开班（3.0.14） |
| 16 | 小问题：出品先在事务外查单号再锁，中间被并台的话锁的是旧单 | 对。`BarAdjustService.adjust` 第 88–91 行已经有"锁完再看这样酒还在不在这张单上"，`markBatchMade` 没有 | 照改：锁单之后再读一遍这一轮，单号变了报 `BATCH_MOVED`"刚并了台，刷新后再点"（选了评审给的第二种，简单、不会互相卡），`fix-d-made-void` ⑧ 测（3.0.6） |
| 17 | 小问题："岗位能不能用这一条"在手动替换、取消处没定义口子，并台又用 `BarMergeGuard`，两种做法混着；模块关掉时怎么查没写 | 对。B 第 8 节要求三处直接调 `BarPermService.canUsePromo` | 照改，选评审给的第二种（照 B 直接调权限），并多走一步：用优惠时把岗位也存进单上的样子（`promo_rule.positionIds`），三处都在核心里用 `canUsePromoPositions` 按存下的查，核心不读模块的表，模块关了、优惠删了照样查得对；`BarMergeGuard` 不要了（3.0.5、3.2 `BarPermService`） |
| 18 | 小问题：几个标签是自己造的大白话、几句错误文字是带解释的整句；琥珀做成共用的"赠送"标签跟"一种颜色一个意思"冲突 | 对。06 第 1.6、1.7 节；结账页现在的"赠"是中性色（`pp-gift`），只有出品页用琥珀 | 照改：标签改"正价 2 · 赠送 1""按杯退"；错误文字压成短语（3.4）；赠送标签用中性色，琥珀只留在出品页原来那一处、请用户看出品页版式时一起说（5 节开头、5.1） |
| 19 | 小问题：`promo_rule`、`scope` 用 wrapper 写不会走 `JacksonTypeHandler`，会存不进或存乱 | 对。`BarPromoService.update` 第 89 行就是手动 `toJson(...)` 的 | 照改：写明用 wrapper 写 JSON 栏时先 `JsonUtils.toJsonString`，清空 `set(null)`，整个对象写才走 typeHandler；`fix-d-promo` ③ 测存进去读回来（3.2 数据对象） |
| 20 | 小问题：D0"能编译、原来的测试全过"做不到：去掉了 `categoryIds`、挪走了 `allocate`；隔离测试测的东西 D1–D3 才有 | 对 | 照改：`categoryIds` 先留着标 `@Deprecated`；`BarStatsService` 的 `allocate`、`allocateOrder` D0 不动（文件归 D2），`BarShareService` 里先写一份，D2 改成转调，联调时删；`fix-d-isolation` D0 写好、联调时跑（第 9 节） |
| 21 | 小问题：B 让 `usable` 只列我能用的，单上挂着别人用的、我不能用的那条就看不到；用着预设优惠时改减免框，"确认换"放哪没写 | 对。B 方案第 3.0.8 节 | 照改：`usable` 总是带上单上正在用、用过的那条，多回 `canTouch`；用着预设优惠时减免框不让输入，点框第一下变"确认换"、第二下清掉预设优惠再输入（4.2、5.2） |

**评审外，对照 A 定稿和 E 方案自己查出来、一起改了的**：

1. A 定稿改成"结清后退过款的单不能反结账"，草稿第 7.2 节"勾杯退过再反结账，两次加起来一分不差"做不到了，改成"按杯退过的单反结账被拦"；冲红公式照 A 简化（8.1 第 10 条）。
2. 补老数据照 A 第 2.3 节的教训单独放 `bar-later/045_backfill_d.sql`、写成只补没补过的、联调时才放进去，免得 D0 到联调之间老代码写的行漏补（2.1）；045 第 3、6 步注明 MySQL 的 SET 从左往右算，`promo_off` 必须写在最前面。
3. E 方案第 3.0.11 节以为"预设优惠让的钱本来就在打折、减免里"，D 做完就不是了：写进第 8.4 节，请 E 用 `discounts(区间)` 把预设优惠一起算进让利；E 要的 `adjustTotals` 就是 D 的 `losses`。
4. 按 C 的过渡做法，结清后"按比例"的退款只摊普通酒；普通酒不够扣时才动套餐（3.0.8），草稿没有这一条。
