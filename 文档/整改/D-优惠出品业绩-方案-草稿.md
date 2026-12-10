# 整改 D：优惠、出品、业绩 · 实现方案

> 2026-11-30 Claude 起草。依据：`文档/05-开发文档.md` 第 5 节"过目规矩"第 8、9、11 题和"整改计划"D 那一行，第 3、4 节；`文档/规矩清单-2026-11-29.md` 第一部分第 8、9、11 题，第三、四、七部分里跟 D 有关的条目（编号见第 1 节），第八部分的原话；`文档/03-决策记录.md` 第 113、114、116、122、123、125 行；`文档/02-系统设计.md` 第 2.5、2.7、2.9 节；`文档/06-设计规范.md`（文字照第 1.7 节）。
> 代码读的是整改前的备份（`备份/整改前-2026-11-30/代码`）。方案写在 A 改完的基础上：A 的营业日（`BarBizDayService`）、结清记录（`bar_order_settle`、`BarSettleService`，结清正、反结账负的冲红）、`hold(动作)`、清台、反结账、交班单的新内容、今日订单的退送明细，都照 `文档/整改/A-收银和交班-方案.md` 用，不另起一套。
> D 的代码在 A、B、C 之后写。写这份方案时 B、C 的方案还没有，凡是要靠它们的地方，第 8 节写明了假设。
> 规矩清单的编号（比如 4b-12）指清单第八部分那一条。用户没定过、Claude 自己定的做法，都标了"（Claude 定）"。

## 0. 先说结论

- **单上的优惠拆成三个位置，各记是谁给的**：手动（打折、减免）、预设优惠（打折、满减）、抹零。手动和预设优惠二选一，换的时候先提示；抹零跟谁都不冲突，也不看权限。"抹零、手动改折扣把预设优惠变成死数"（1d-补1、4b-8、4b-9、1f-补2、4b-补2）和"优惠全记在最后改的人头上"（1d-5、1f-补6）一起解决。
- **预设优惠按每一样酒算**：不再往单上的"折扣、减免"里写，改成每样酒记"被预设优惠让掉多少"（`bar_order_item.promo_off`），单上记合计（`bar_order.promo_off`）。欢乐时光看每一轮的下单时间和营业日，只给时段里下单的那几轮打折；分类、某一款酒、满减的范围都走同一条路。单上的东西一变就重算，不再自动去掉；用的那一刻把这条优惠的样子存在单上，老板之后改了、删了都不影响这张单。
- **满减不够条件时不再一下子没了**：应收封顶在"门槛 − 减额"，退了酒应收不会反而变多，加回来自动恢复（Claude 定，是这一步最没把握的一处，见第 10 节）。
- **出品后退**：退单那一刻看这一轮出品了没有，记在退单记录和明细上。出品统计照算、单独标出；交班单、老板工作台单列。送了又退的那杯只算一次（算退单），冲掉原来那次赠送；赠送记在动手送的人头上。
- **业绩和提成用同一个摊法**：新加的核心类 `BarShareService` 从结清记录里算出每样酒、每个人分到多少应收（预设优惠只摊到打了折的那几杯），结清后的退款（勾了杯的只扣点这几杯的人）也在这里一笔一笔摊。`BarStatsService` 和 `BarPerfService` 只调它、不自己摊，所以加上 A 的营业日、反结账之后两边还是同一个数。
- 提成：店主只算业绩不算提成；提成表列出所有在职员工；第一次设规则能从本月 1 号算起；店员手机上能看规则；点单人是空（客人自助）不再报错。
- 出品页能翻以前的日、班、周、月；"扫码点单"那一栏改叫"客人自助"。
- 每条优惠用了几次、让了多少：交班单分开列预设和手动；老板工作台多一行，点开看每一条。
- 工作量：数据库 5 个脚本（040–044）；后端改 17 个类和 7 个数据对象，新加 3 个类、2 张表的数据对象和 Mapper；商家端改 12 个文件、新加 2 个组件；店铺后台 2 页；测试新加约 50 条。分 8 个工作包（第 9 节），地基包先做完，其余可以几个人同时写。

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
| 5f | 满减不够条件先提示；退了酒应收不会反而变多 | 4b-11、1e-补2、4b-补1 | 3.0.3、3.0.6（预览） |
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

不在这一步：优惠按岗位勾选（第 1 题）、有权限的员工能建优惠、赠送每班上限（第 10 题）、"看全店的数"拆成两个开关、"每人卖了多少"收进模块（都是 B）；团购项目（C）；小结怎么写（E）。D 只在第 8 节写清楚跟它们怎么接。

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，`bash 代码/scripts/migrate-db.sh` 按文件名顺序执行。照 A 的做法：**执行前先 `bash 代码/scripts/backup-db.sh`，先在恢复出来的副本库上试跑**（MySQL 的 `ADD COLUMN` 中途出错不能重跑）。新加的栏不写 `AFTER`（A、B、C 也会动这几张表，不依赖它们加的栏的位置）。

| 文件 | 管什么 |
| --- | --- |
| `040_promo_scope.sql` | 预设优惠能用的酒：分类加上某一款酒，带名字；满减也能用 |
| `041_order_discount.sql` | 单上三个优惠位置各记是谁；预设优惠让掉的钱（单上合计、每样酒各多少）；用的那一刻的优惠样子；结清记录跟着加；优惠改动记录表 |
| `042_adjust_made.sql` | 出品后退；退的是送的那几份、退的是哪一条赠送；按优惠送的记下优惠名；点单人可以是空 |
| `043_refund_item.sql` | 退款勾杯的明细表 |
| `044_commission_backdate.sql` | 提成规则记"这一版是从本月 1 号算起的" |

新表都带 `tenant_id`、`creator`、`create_time`、`updater`、`update_time`、`deleted`，`tests/schema.test.mjs` 会查。

### 2.2 每个脚本的内容

**040_promo_scope.sql**

`bar_promo` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `scope` | json NULL | 能用这条优惠的酒：`[{"kind":1,"id":3,"name":"招牌"},{"kind":2,"id":17,"name":"金汤力"}]`。kind 1 是分类，2 是某一款酒；name 是保存时的名字，酒单上删了也认得出。空着就是整单。打折、满减都能用；送酒不用（送哪款酒还是 `gift_product_id`） |

老数据：把 `category_ids` 搬进 `scope`，带上分类名（删掉的分类表里还在，名字取得到）：

```sql
UPDATE bar_promo p
JOIN (SELECT p2.id AS pid,
             JSON_ARRAYAGG(JSON_OBJECT('kind', 1, 'id', c.id, 'name', c.name)) AS s
      FROM bar_promo p2,
           JSON_TABLE(p2.category_ids, '$[*]' COLUMNS (cid BIGINT PATH '$')) j,
           bar_category c
      WHERE c.id = j.cid
      GROUP BY p2.id) x ON x.pid = p.id
SET p.scope = x.s;
```

`category_ids` 不删，以后不再读写（留着对照、回退）。"新建可先停用"用原来的 `enabled`，不改表。

**041_order_discount.sql**

`bar_order` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `promo_off` | int NOT NULL DEFAULT 0 | 预设优惠（打折、满减）让掉多少，单位：分。等于这张单每样酒的 `promo_off` 之和。用着手动折扣的单是 0 |
| `promo_by` | bigint NULL | 谁用的预设优惠 |
| `promo_rule` | json NULL | 用的那一刻这条优惠的样子：方式、几折、范围、满多少减多少、星期、钟点。之后老板改了、停了、删了，这张单照旧按它算 |
| `rate_by` | bigint NULL | 手动打折是谁打的 |
| `reduce_by` | bigint NULL | 手动减免是谁减的 |
| `wipe_by` | bigint NULL | 谁抹的零 |
| `manual_floor` | int NULL | 最后一次改手动折扣的人当时"最多优惠到几折"（百分数）。退单后减免自动降看它。10 是不限；空是老数据（不自动降） |

`discount_by` 不删，以后不再读写。

`bar_order_item` 加 `promo_off int NOT NULL DEFAULT 0`（这一样酒被预设优惠让掉多少；不在时段、不在范围的是 0）。

`bar_order_settle`（A 的结清记录）加 `promo_off int NOT NULL DEFAULT 0`、`promo_by bigint NULL`、`rate_by bigint NULL`、`reduce_by bigint NULL`、`wipe_by bigint NULL`。A 的 `discount_by` 不再写。`items` 这个 json 里每样酒多三项：`promoOff`、`specText`、`unitPrice`（不改表，代码里写）。

新表 `bar_order_discount_log`（每改一次优惠记一条，只增不改）：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `order_id` | bigint NOT NULL | 哪张单 |
| `action` | tinyint NOT NULL | 1 打折 2 减免 3 抹零 4 用预设优惠 5 取消预设优惠 6 手动和预设互相换掉 7 退单后减免自动降 8 删掉的优惠自动取消（只有老数据会有） |
| `before_text` | varchar(40) NULL | 改之前，给人看的：`无`、`8 折`、`减 ¥20`、`熟客 9 折` |
| `after_text` | varchar(40) NULL | 改之后 |
| `operated_by` | bigint NULL | 谁改的；系统自动的是空 |
| `operated_at` | datetime NOT NULL | 几点 |
| `shift_id` | bigint NULL | 当时进行中的那一班（不按住，不开班：改优惠不动钱） |
| `biz_date` | date NULL | 当时的营业日 |

索引：`idx_tenant_order (tenant_id, order_id)`。

老数据（先订单、后结清记录）：

```sql
-- 1. 用着预设优惠的单：原来预设优惠让的钱混在折扣、减免里，挪到 promo_off
UPDATE bar_order
SET promo_off = LEAST(total_amount, total_amount - FLOOR((total_amount * discount_rate + 50) / 100) + reduce_amount),
    promo_by = discount_by, discount_rate = 100, reduce_amount = 0
WHERE promo_id IS NOT NULL;
-- 2. 进行中、用着预设优惠的单：补上当时那条优惠的样子
UPDATE bar_order o JOIN bar_promo p ON p.id = o.promo_id
SET o.promo_rule = JSON_OBJECT('type', p.type, 'rate', p.rate, 'scope', p.scope, 'threshold', p.threshold,
                               'reduce', p.reduce, 'days', p.days, 'startTime', p.start_time, 'endTime', p.end_time)
WHERE o.status = 0;
-- 3. 手动的：老数据只知道最后动的人，三个位置都记给他
UPDATE bar_order SET rate_by = discount_by WHERE promo_id IS NULL AND discount_rate < 100;
UPDATE bar_order SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_amount > 0;
UPDATE bar_order SET wipe_by = discount_by WHERE wipe_zero = b'1';
-- 4. 结清记录同样拆开（A 的 015 补老数据时，预设优惠让的钱算进了 rate_off、reduce_off）
UPDATE bar_order_settle SET promo_off = rate_off + reduce_off, rate_off = 0, reduce_off = 0, promo_by = discount_by
WHERE promo_id IS NOT NULL;
UPDATE bar_order_settle SET rate_by = discount_by WHERE promo_id IS NULL AND rate_off > 0;
UPDATE bar_order_settle SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_off > 0;
UPDATE bar_order_settle SET wipe_by = discount_by WHERE wipe_off > 0;
```

老单每样酒的 `promo_off` 补不出来（SQL 做不了按比例分毫不差地摊），留 0：进行中的老单下一次加单、退单时会按存下的样子重算出来；没动过就结清的，结清时按"摊给每样收钱的酒"兜底（3.2 `BarSettleService`）。老的结清记录每样酒没有 `promoOff`，就照原来的摊法（预设优惠摊给全桌），以前的数一分不变。`manual_floor` 老数据留空：不自动降。

**042_adjust_made.sql**

`bar_order_item` 加 `void_made_quantity int NOT NULL DEFAULT 0`（退掉的里面，有几份是出品之后才退的）；`ordered_by` 改成可以是空（`MODIFY COLUMN ordered_by bigint NULL COMMENT '谁点的；客人自己扫码点的是空，算"客人自助"'`。第 2 批的扫码点单本来就要这样，现在改是为了能测"点单人是空不再报错"，Claude 定）。

`bar_order_adjust` 加：

| 栏 | 类型 | 说明 |
| --- | --- | --- |
| `after_made` | bit(1) NOT NULL DEFAULT b'0' | 退单那一刻这一轮已经出品了（出品后退）。赠送的这一栏不用 |
| `from_gift` | bit(1) NOT NULL DEFAULT b'0' | 退掉的是送出去的那几份 |
| `ref_id` | bigint NULL | 退的是送出去的：退的是哪一条赠送记录 |
| `promo_name` | varchar(12) NULL | 按预设优惠送的：当时那条优惠的名字（交班单、明细里显示，核心不用去查模块的表） |

索引：`idx_tenant_ref (tenant_id, ref_id)`、`idx_tenant_item (tenant_id, item_id)`。

老数据：`UPDATE bar_order_adjust a JOIN bar_promo p ON p.id = a.promo_id SET a.promo_name = p.name WHERE a.promo_id IS NOT NULL;`。老的退单都当"出品前退"、"退的是收钱的"（分不出来，Claude 定）。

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

**044_commission_backdate.sql**

`bar_commission_rule` 加 `backdated bit(1) NOT NULL DEFAULT b'0'`（这一版是第一次设规则时选了"从本月 1 号算起"的）。

### 2.3 老数据补完以后的样子

- 演示店二楼酒馆用过"欢乐时光""熟客 9 折"的单，折扣、减免变成 100、0，让的钱挪到 `promo_off`，应收不变。
- 以前的结清记录：预设优惠让的钱从"打折、减免"挪到"预设优惠"。所以 A 做完之后看到的老交班单（存死的）不变；现查的报表（工作台、业绩、提成表）里，以前那几张单的让利从"打折"挪到"优惠"，金额、业绩、提成一分不变。
- 老的退单都算"出品前退"，老的赠送没有"送了又退"的冲抵（分不出来）。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 单上的优惠：三个位置

| 位置 | 存在哪 | 记谁给的 | 规矩 |
| --- | --- | --- | --- |
| 手动 | `discount_rate`、`reduce_amount` | `rate_by`、`reduce_by`；`manual_floor` | 看岗位"最多优惠到几折"，打折加减免合起来算（1f-5 照现在） |
| 预设优惠 | `promo_id`、`promo_name`、`promo_rule`、`promo_off`、每样酒的 `promo_off` | `promo_by` | 看第 B 步的岗位勾选，不看"最多几折" |
| 抹零 | `wipe_zero` | `wipe_by` | 谁都能点，不看权限 |

应收（`BarPayService.payable`，全用"分"的整数）：

```
打折后 = 合计 × 折扣 ÷ 100，四舍五入到分
减完   = 打折后 − 减免 − 预设优惠让的，最少到 0
应收   = 抹零时把减完的角、分抹掉，否则就是减完
```

手动和预设优惠同一时间只有一个在起作用：用着预设优惠时折扣是 100、减免是 0；用着手动的时 `promo_off` 是 0。送酒类的预设优惠不占这三个位置（照旧是一条赠送记录），能跟手动折扣同时有（4b-28 照现在）。

- **点抹零**：新接口 `/bar/pay/wipe`，只改 `wipe_zero`、`wipe_by`，不碰另外两个位置，也不查折扣权限。所以没有折扣权限的服务员在用着优惠的单上也能抹零，优惠还在、加单退单照样重算（1d-补1、4b-9）。收过钱照旧不能点（1d-15），反结账中能点（A）。
- **手动改折扣**：`/bar/pay/discount` 只收折扣和减免，抹零不再跟着传。单上用着预设优惠 → 先报 `PAY_REPLACES_PROMO`"这桌用着「满 300 减 30」，改成手动折扣会取消它"，界面上这个按钮变"确认换"，再点一下带 `confirmReplace` 才做：预设优惠整个清掉（`promo_*` 清空、每样酒的 `promo_off` 清零），只留这次填的手动折扣。不会再出现"点 9 折变成 9 折再减 30""点无也回不到原价"（4b-8、1f-补2）。这个方向的提示是 Claude 定的，跟 4b-7 对称。
- **用预设优惠**：单上有手动折扣 → 先报 `PROMO_REPLACES_MANUAL`"这桌有店长给的 8 折，换成「熟客 9 折」后应收 ¥122.40（原 ¥108.80）"，确认后才换，换完手动的清掉（4b-7）。换掉的是别人给的手动折扣时，还要过 3.0.4 的"撤别人的折扣"那一关（Claude 定）。

#### 3.0.2 预设优惠按每一样酒算（欢乐时光、范围、送最便宜的）

**算法**（`BarPromoService.compute(order, rule)`，rule 是单上存的那份样子）：

1. 先挑"能用这条优惠的酒"：这样酒还在收钱（金额大于 0）；在范围里（范围空就是整单；否则酒款在选的酒款里，或者它现在的分类在选的分类里）；在时段里（这样酒那一轮的营业日 `bar_order_batch.biz_date` 是选的星期几，下单时间 `ordered_at` 的钟点在几点到几点之间：开始那一刻算、结束那一刻不算，可以跨过半夜，照 4b-17）。
2. 打折：这些酒一共 E 分，让掉 `E − round(E × 几折 ÷ 100)`，再按每样酒的金额摊到每样酒上（`BarShareService.allocate`：先各自取整，剩下的几分钱补给零头大的，零头一样给编号小的）。
3. 满减：门槛看这些酒的合计 E（"精酿满 200 减 20"只看精酿），让多少见 3.0.3，同样按金额摊到这些酒上。
4. 送一杯：挑这款酒里还在收钱、在时段里的那几行，送单价最低的一杯；一样便宜的送最后点的那杯（Claude 定，跟原来一致）（4b-4、3c-补3）。

**存**：每样酒的 `promo_off` 写进 `bar_order_item`（只更新变了的那几行），合计写进 `bar_order.promo_off`。核心算应收只看单上的合计，不用认识模块；结清时把每样酒的 `promo_off` 抄进结清记录，业绩和提成按它摊（3.0.8）。

**什么时候重算**：点"用"、取消、单上的合计变了（加单、退单、赠送、并台、反结账里的补单，都走 `totalNotifier.changed(order)`）。时段看的是每一轮的下单时间，下了单就不变，所以不用到点去重算。

**不再自动去掉**：用上以后，单子变了只重算，算出来是 0 就是 0，结账页写"暂无可优惠的酒"；单子再变回够条件，自动又有了（4b-补1）。只有老数据（没存样子的单）碰上优惠被删了才去掉，记一条改动记录（action 8）。

**存一份样子**：点"用"时把这条优惠的样子存进 `bar_order.promo_rule`，重算都按它。老板之后改、停、删这条优惠，正在用的单照旧按原样算，单上写的名字也是原来的（清单第二部分"删改一条优惠时，正在结账的桌照旧按原优惠算"照这个做到底）。

**点"用"的规矩**：

- 什么时候都能点，过了时段也能点（第 8 题）。这张单上一样"能用的酒"都没有 → 不让用，写原因："这张单没有 19:00–21:00 点的招牌"（Claude 定：先挂一条一分钱不让的优惠没有意思，还会挡住别的优惠）。
- 一张单只能用一条：单上挂着打折、满减，或者这张单上任何一样酒有按预设优惠送的记录（按明细查，不按单号查，所以并台带过来的也算，见 3.0.5）。
- 打折、满减收过钱、有扫码在等时不能用、换、取消（4b-10 照现在）；反结账中能（A）。

例子（招牌 8 折，每天 19:00–21:00）：A3 18:30 点了金汤力 1 杯（68）；19:30 点了金汤力 1 杯、尼格罗尼 1 杯（146）；19:45 点了薯条（38，小食）；21:30 又点了金汤力 1 杯（68）。合计 320。23:00 结账时点"欢乐时光"：只算 19:30 那一轮的两杯招牌，146 打 8 折少收 29.20，金汤力那杯摊 13.60、尼格罗尼那杯摊 15.60，应收 290.80。之后退掉 19:30 那杯金汤力：时段里的招牌只剩尼格罗尼，少收 15.60，应收 252 − 15.60 = 236.40。

#### 3.0.3 满减不够条件了：应收封顶（Claude 定）

用户要的是"满减不够条件时先提示店员，退了酒应收不会反而变多"（清单第四部分第 3 条）。做法：满减用上以后，单子变得不满门槛了，让的钱按"差多少"递减，而不是一下子全没了：

```
满减让多少 = 在 0 和减额之间夹住（能用的酒的合计 − (门槛 − 减额)）
```

也就是：够门槛减全额；差一点的，应收封顶在"门槛 − 减额"；差得多（合计不到"门槛 − 减额"）就不减。合计越少应收越少，合计越多应收越多，所以**退了酒应收只会变少，加了酒只会变多**，加回门槛以上自动减全额。点"用"的那一刻仍然要够门槛（"还差 ¥26 才满 300"）。

例子（满 300 减 30）：合计 310、应收 280。退掉一杯 20 的：合计 290 不满 300。原来满减没了，应收 290，退了一杯反而多付 10；现在应收 270（还减 20）。再退一杯 68 的：合计 222，不减，应收 222。又加两杯 68 的：合计 358，减 30，应收 328。

"先提示店员"落在退单面板的预览上（3.0.6）：退之前就写"退后应收 ¥270（原 ¥280）"。

#### 3.0.4 手动折扣：谁能改、退单后自动降、每次留记录

**谁能改、撤别人给的折扣**（1f-8、1d-补3）：改哪一样就看哪一样是谁给的（打折看 `rate_by`，减免看 `reduce_by`）。自己给的随便改；别人给的，要改它、撤掉它、或者用预设优惠把它换掉，得是店主，或者自己岗位的"最多优惠到几折"不高于给的人现在岗位的（`我的 discountFloor ≤ 他的 discountFloor`）。不然报 `PAY_DISCOUNT_NOT_YOURS`"这个折扣是店长给的，要他本人、店主或优惠权限不低于他的人才能改"。老数据没记给的人（极少），照原来谁都能改。

例子：店长（最多 7 折）给 A3 打了 8 折。服务员阿杰（不能优惠）、调酒师小周（最多 9 折）都撤不了、改不了；店长本人、店主，或者另一位最多 7 折以下的人能改。反过来小周给 A5 打的 9.5 折，店长能改。

**把优惠改浅不看"最多几折"**（Claude 定）：改完之后客人付的不比原来少（折扣改浅、减免改小、改回"无"），就不再查"最多优惠到几折"，只查上面那条"是不是别人的"。原来的写法会出现：店长在小周的 9.5 折上加了减免，小周想把自己的 9.5 折撤掉反而被拦。

**退单后自动降**（1d-17、1e-15、1f-17）：退单、赠送让合计变少以后（`BarPayService.afterTotalChanged`，在算"多收了没有"之前），看手动折扣还在不在 `manual_floor` 允许的范围里：打完折再减免不能低于"合计 × manual_floor ÷ 100"（往上取整到分）。超了就把减免降到正好够；`manual_floor` 是 10（不限）或空的不降。降了记一条改动记录（action 7，`operated_by` 空）。

例子：小周最多 9 折，在 136 元的单上减了 13.60（正好 9 折）。退掉一杯 68：合计 68，68 的 9 折是 61.20，减免自动降到 6.80，应收 61.20，记"减 ¥13.60 → 减 ¥6.80（小周最多 9 折）"。店主给的减免不降，最多减到 0（照现在）。

**每次留记录**（1d-5）：打折、减免、抹零、用、取消、互相换掉、自动降，每次一条 `bar_order_discount_log`，结账页能翻（5.2）。

**记在谁头上**：打折让的记 `rate_by`，减免让的记 `reduce_by`，抹零的记 `wipe_by`，预设优惠让的记 `promo_by`。店长打了 7 折、店主顺手点了抹零：交班单上 7 折还是店长给的，抹掉的几毛记店主（1f-补6）。`manual_floor` 记最后一次把手动折扣改深（或深度不变）的那个人当时的"最多几折"：他改的时候已经按他的权限查过整张单的折扣深度了，所以拿他的来比。改浅的那一次不查"最多几折"，也就不换 `manual_floor`（剩下的深度还是原来那个人批的）。

#### 3.0.5 并台的两个口子

`BarOrderService.mergeOrder`（锁单照旧按编号从小到大）之后，原来只查"被并走的那张打没打过折、收没收过钱"，加三道：

1. **被并走的那张用着打折、满减类的预设优惠**：照旧不能并，先取消（4b-29 照现在）。原来靠"折扣不是 100"拦住，现在预设优惠不写折扣了，要明着查 `promo_id`。
2. **两张单都用过预设优惠**（挂着打折满减，或者有按优惠送的酒）：不能并，报 `ORDER_MERGE_PROMO`"A3 和 A5 都用过优惠，一张单只能用一条，不能并"。只有一张用过的能并；并完之后，因为"用过没有"是按明细查的，送酒记录跟着那杯酒到了新单上，新单就算用过了，不能再用别的（4b-3）。送酒记录本身不改（只增不改）。
3. **并进打过折、或者用着预设优惠的单**（第七部分第 1 条）：并进来的酒会跟着打折，所以要求要并的人自己就能给这个折扣：手动折扣要并的人是店主、是给折扣的人本人，或者他岗位的"最多优惠到几折"够得着这张单现在的手动折扣深度（打完折再减免之后是合计的几成，往上取整）；预设优惠要并的人的岗位能用这一条（第 B 步的岗位勾选）。不够就报 `ORDER_MERGE_DISCOUNT`"A7 打了 8 折，并进来的酒也会跟着打折，要有这个折扣权限的人来并"或 `ORDER_MERGE_PROMO_DENIED`。清单第二部分"没打折的单可以并进打过折的单"照留，只是收紧成有权限的人才能这么并。

第 3 条里"岗位能不能用这条优惠"是模块的事，核心不认识：核心加一个口子 `BarMergeGuard`（照 `BarTotalChangedHook` 的写法，用到时才去找实现），预设优惠模块实现它。

并进来的轮次带着自己的下单时间和营业日，欢乐时光照样按它们自己的时间算。

#### 3.0.6 出品后退；有送有收钱时选退哪种

**出品后退**（第 11 题）：`BarAdjustService` 退单时，锁单之后读这一轮的 `made`。已出品 → 这条退单记录 `after_made = 1`，明细 `void_made_quantity` 加上这几份。没出品 → 照旧。不点"出品"的店，退单都当没出品（用户定的）。

- 出品统计：出品份数 = 点的 − 退的 + 出品后退的；"出品后退"单独数出来，像赠送那样标（3.0.13）。
- 钱：出品后退跟普通退单一样，不收钱。
- 交班单、老板工作台：退单照旧全算，下面单列"出品后 N 份、多少钱"，每个人那一行写他出品后退了多少（记在动手退的人头上）。
- 出品和退单同时点：出品（`markBatchMade`）改成先锁住这张单再改（任何状态的单都能锁，A 说已结清没清台的单照样能出品），这样退单读到的"出没出品"一定是对的（Claude 定）。

**跟 A 的反结账打架的地方**：A 定的"补单"那一轮直接记成已出品（补记账，不是新做的酒）；反结账里改错的酒（比如结完才发现多记了一杯），那一轮也早就点过出品。这两种退掉，都会被当成"出品后退"，出品数里多出一杯其实没做的酒。做法（Claude 定）：**单子在反结账中、这一轮已出品**，退单面板多一排"已出品 / 未出品"，默认"未出品"，以店员选的为准（接口多一个 `made`，只在反结账中看）。

**有送有收钱时选退哪种**（1e-3、3c-18、4b-补3）：退单接口多一个 `part`：`charged` 先退收钱的（不填就是这个，照旧：不够再退送的）；`gift` 只退送出去的那几份。面板上这样酒既有送的又有收钱的，才出现"收钱的 2 份 / 送的 1 份"两个选项，默认收钱的（Claude 定）。退送出去的那几份时，退单记录 `from_gift = 1`，`ref_id` 指向退的是哪一条赠送记录（同一样酒有几条赠送的，从最近的、还没被退完的那条往回找）；一次退单跨了收钱的和送的，就拆成几条记录。

**退之前先看结果**（Claude 定）：新接口 `/bar/order/adjust-preview`，在一个最后一定回滚的事务里把这次退单、赠送真做一遍（锁单、重算预设优惠、自动降减免、算多收），回出"退后应收 ¥X（原 ¥Y）"和几句说明（"「满 300 减 30」不满 300，应收按 ¥270 封顶""减免降到 ¥6.80""这一轮已出品，算出品后退"）；做不了的（比如要先退款、超了 B 的赠送上限）回原因。回滚之后数据库什么都没变，也不会开出新班。面板上显示在按钮上面（5.3）。

#### 3.0.7 送了又退只算一次；赠送记在动手送的人头上

**只算一次**（1e-39、3c-补1、3c-补2、4c-补2）：送出去的那杯后来又退掉了，这杯算退单，不再算赠送。凡是数"赠送多少"的地方（老板工作台、交班单、出品页的赠送份数），都用"赠送记录 − 退掉的送出去的那几份"。

- 同一班里送了又退：赠送 0、退单 1，跟实际一致。例子：2 杯古典（78 一杯），小周送了 1 杯，客人走时两杯都退：原来"赠送 78、退单 156"（一共算了 234），现在"赠送 0、退单 156"。
- 送在上一班（已经交了）、退在这一班：上一班存死的交班单不动（A 的规矩）；这一班赠送记 −1 份、退单记 +1 份。几班加起来只算一次（Claude 定，跟 A 反结账的冲红是一个思路；这一班的赠送可能出现负数，界面写"−1 份"）。
- 冲掉的赠送记回原来送的那个人头上（靠 `ref_id` 找到原来那条赠送），退单记在动手退的人头上。

**按优惠送的那杯又退了**：这张单照旧算用过优惠、不能再用别的（4b-5 照现在）；这条优惠的使用次数不减（用过就是用过），让利金额冲掉这杯的钱（Claude 定）。

**赠送记在动手送的人头上**（3c-14）：交班单、工作台本来就按动手的人记；改的是出品页"店员"那一栏：份数还按谁点的，"赠 N"改挂在动手送的人那一行，"出品后退 N"挂在动手退的人那一行。按优惠送的，动手的人就是点"用"的那个人。

**分开列预设和手动**（4b-6、4b-16）：凡是写"赠送"的地方只算手动送的；按预设优惠送的算在"优惠"里（3.0.12）。出品页的"其中赠送"是数酒，两种都算，下面小字写"含优惠送的 N 份"（3c-17）。

#### 3.0.8 业绩和提成：一个摊法（`BarShareService`）

A 把业绩、提成都改成从结清记录算（结清正、反结账负、结清后的退款挂在哪一次结清上）。D 在这上面再收一步：**"一次结清里每样酒、每个人分到多少"和"每笔退款从每样酒上扣多少"只在 `BarShareService` 里算**，`BarStatsService`（工作台、员工页、交班单、小结）和 `BarPerfService`（提成）都调它，自己不摊。所以不管加了营业日、反结账、勾杯退款，两边每个人的业绩一定一样。

**一次结清怎么摊**（`split(结清记录)`，只看这条记录里存下的样子，算多少次结果都一样）：

```
每样酒的折后底数 = 这样酒的金额 − 它被预设优惠让掉的（结清时抄下来的 promoOff）
每个人的权重     = 他点的每样酒的折后底数之和（点单人是空的，记在"客人自助"0 号名下）
每个人分到       = 把应收按每个人的权重摊开（allocate，分毫不差）
每样酒分到       = 把这个人分到的，再按他每样酒的折后底数摊开
```

手动打折、减免、抹零是整单的，按折后底数的比例摊到每个人、每样酒上（跟原来一样）；预设优惠是按酒算的，只落在打了折的那几杯上（4b-19、1e-补1、3b-补1）。例子：小周点了金汤力 68（招牌），阿杰点了一份 30 的坚果（小食），"招牌 8 折"：应收 84.40；业绩原来是小周 58.56、阿杰 25.84，现在是 54.40 和 30.00。老的结清记录每样酒没有 `promoOff`，就当 0，照原来的摊法。

**每笔结清后的退款怎么扣**（`replay(结清记录, 它的退款们)`，按退款先后一笔一笔算，每样酒记着已经被扣了多少）：

- 勾了杯的（3.0.9）：扣多少已经存在 `bar_refund_item` 里，直接用。
- 没勾杯的：先按每个人**还没被扣掉的**那部分摊到人，再按这个人每样酒还没被扣掉的摊到酒上。原来是按当初点的金额摊，先勾杯退了某人的酒、再不勾杯退款时，会把这个人扣过头（Claude 定；纯按比例连着退的情况，两种摊法算出来一样，个别情况可能差 1 分，见第 10 节）。

**报表怎么用**（A 的冲红照旧）：结清记录 S 按 `split` 加；结清后的退款 R 按 `replay` 里它那一笔扣，扣在退款那天那班；反结账记录 V 冲掉"S 给每个人的 − S 之后已经被扣掉的"，所以加上 V 一分不差。单数：S 里折后底数大于 0 的人 +1，V −1。

**提成（模块）在同一个摊法上算**：

- 每个人按比例的提成照旧整个人算一次再四舍五入（`roundDiv(他没设固定金额的那几样酒分到的 × 比例, 10000)`），再按分到的钱摊回到每样酒上（为了退款按杯扣回）；设了固定金额的酒：收了钱的份数 × 每份金额，打了折也给整份，只有分到 0 元（整单免单）才不给（第 9 题，照现在）。
- 退款扣回改成按杯算：每样酒"累计被扣掉的 ÷ 它分到的"是几成，就扣回这样酒提成的几成，四舍五入，扣完为止不多扣。勾杯退款只扣那几杯的提成；不勾杯的按上面的摊法落到每样酒上，再照这个扣。整张单退完正好全扣回。
- 店主只算业绩不算提成（3.0.10）。客人自助没有提成（照现在）。

**修好业绩报错**（3b-补3）：原来 `BarStatsService` 拿点单人直接当键，点单人是空的时候在摊钱那一步报空指针，工作台、员工页、交班单都会打不开。现在摊法只有 `BarShareService` 一份，空的统一记在 0 号"客人自助"名下；`BarStaffNameService.getNickname(0)` 回"客人自助"；工作台、交班单、业绩排行里这一行排最后。

#### 3.0.9 退款勾杯（3b-10、1e-28）

- 只对已经结清的单（结清后的退款才扣业绩，A：挂在最近一次结清 S 上）。没结清、反结账中的退款是"收错了改回来"，不扣业绩，不让勾（`REFUND_ITEMS_NOT_SETTLED`）。
- 退款接口多一个可选的 `lines: [{itemId, quantity}]`。每样酒能勾的杯数是结清时它收钱的份数（S 里的 `chargeQty`）。
- 勾的这几杯值多少：每样酒"S 里分到的 × 勾的杯数 ÷ 收钱的份数"（四舍五入），但不超过这样酒还没被退掉的那部分。退款金额不能超过勾的这几杯一共值的（`REFUND_ITEMS_TOO_MUCH`"选的这几杯一共能退 ¥61.20，退款不能比这个多"），也不能超过这一笔收款还能退的（照旧）。
- 存：把退款金额按勾的这几样酒各自的值摊开（分毫不差），每样酒一条 `bar_refund_item`，记下点单人。业绩就从这几个点单人头上扣，提成按杯扣回（3.0.8）。
- 一杯都不勾：照原来按比例摊给全桌（摊法见 3.0.8），勾不勾由店员（Claude 定：选填，免得说不清是哪杯时退不了款）。
- 出品数不变：退款只退钱，单上的酒不动（照现在）。

例子：阿杰卖了一瓶麦卡伦 1280、小周卖了一杯金汤力 68，全店 5%、麦卡伦每瓶提 30，整单结清 1348。客人嫌金汤力不好，退 68 并勾"金汤力 × 1"：只扣小周 68 的业绩、3.40 的提成，阿杰一分不扣。不勾：照原来，阿杰扣 64.57、小周扣 3.43。

#### 3.0.10 提成的四处

- **店主只算业绩不算提成**（3b-14）：算提成时，店主（`permService.isOwner`，含平台管理员）点的酒按比例、指定酒款都给 0，退款也不扣回；业绩照算。排行、提成表、导出里店主那一行提成几栏写"不计提成"，全店提成合计不含店主。
- **提成表列全员**（3b-26）：月度提成表除了有数的人，所有在职（没停用）的员工都列一行，没卖的全是 0，排在后面；停用了的员工这个月有数才列；店主有数才列。导出一样。
- **第一次设规则可从本月 1 号算起**（3b-3）：只在这家店从没存过规则、而且本月（营业日的本月）已经有结清的单时，保存规则多一个选项"本月已结的单也算"。选了：这一版的生效时间 = 本月营业日 1 号起最早开的那一班的开班时间（没有就照常往后推一两秒），记 `backdated = 1`。规则是按每张单第一次结清那一刻（A 的 `rule_at`）挑的，所以本月前面结的单一下子都有了提成，上个月的不受影响。存过规则以后再带这个选项报 `COMMISSION_BACKDATE_DENIED`。（选项出现的条件、生效时间这样取，是 Claude 定）
- **店员手机能看规则**（3b-20）：后端 `/bar/perf/rule` 本来人人能看（开通了模块）；商家端店员工作台加入口（5.7、5.10）。看不到全店卖了几份（照现在）。

#### 3.0.11 酒单上删掉的酒和分类（3b-25、4b-补4）

不再在删酒的那一刻去改规则和优惠（那样核心要认识模块，提成规则还得替店主存一版新的），改成"读的时候标出来、存的时候自动去掉、说一声"（Claude 定）：

- **提成规则**：页面上已删的那一行照旧标"酒单上已删除"（原来就有）。保存时后端不再报错，把酒单上已经没有的酒自动去掉，回 `dropped: ["麦卡伦 12 年"]`，页面写"已去掉：麦卡伦 12 年"。没保存之前，正在用的那一版照旧按它算（已经点了这款酒、还没结的单不受影响）。
- **优惠的范围**：`scope` 里存着名字，删掉的分类、酒款在编辑面板上照样显示出来（划线、标"已删除"），列表上写"适用：招牌（小食已删除）"。保存时自动去掉；去掉以后一个都不剩、而原来是限定了范围的 → 报 `PROMO_SCOPE_EMPTY`"选的分类和酒款都已经从酒单删掉了，重新选一下"，不会悄悄变成整单打折。正在用的单按存下的样子算，删掉的酒反正也点不了了。
- **送酒的酒删了**：结账时用不了（"要送的酒已经从酒单删掉了"）；保存时报 `PROMO_GIFT_PRODUCT_GONE`，换一款再存。

#### 3.0.12 每条优惠用了几次、让了多少（4b-15、4b-16、4b-6）

核心就能数出来，不用找模块：结清记录里有 `promo_id`、`promo_name`、`promo_off`，赠送记录里有 `promo_id`、`promo_name`。所以放在 `BarStatsService.promoUsage(区间)`、`promoUsageOfShift(班)`：

- 打折、满减：结清记录里 `promo_off` 大于 0 的，正的 +1 次、+让的钱，反结账的 −1 次、−让的钱（A 的冲红）；挂着但让了 0 元的不算一次（Claude 定）。
- 送酒：按优惠送的赠送记录 +1 次、+这杯的原价；送了又退的冲掉钱、不减次数（3.0.7）。
- 结清后退款不改用量（4b-14 照现在）。

用在：交班单（"优惠"一格和每一条的明细）、老板工作台（今天几次、让了多少，点开看每一条，可切本周、本月）、店铺后台的优惠页（本月）。

#### 3.0.13 出品：翻以前、按下单班次、客人自助（3c-6、3c-8、3c-23、3b-补2、3c-17）

- A 已经让每一轮下单记下班次和营业日，`BarOutputService.board(区间)` 按营业日、`boardOfShift(班)` 按下单班次（3c-8 的数据部分 A 做了）。D 做接口参数和界面：按天（某一个营业日）、按班（某一班，带前一班、后一班的编号好翻）、按周（某一天所在的那一周，周一到周日）、按月（某个月）。不能翻到以后；往前最多 5 年（跟提成表一样）。
- 班：默认现在进行中的这一班；没有就写"现在没有进行中的班"，可以往前翻到上一班（3c-7 照现在，只是多了能翻）。
- 数法：出品份数 = 点的 − 退的 + 出品后退的；每款酒、每个人都多一个"出品后退"；店员那一栏的"赠""出品后退"按动手的人（3.0.7）；"其中赠送"下面写含优惠送的几份。
- 客人自己扫码点的那一行，名字从"扫码点单"改成"客人自助"，头像写"客"。业绩排行、提成表、导出同样改名。

### 3.1 新加的类

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarShareService` | service（核心） | 3.0.8 的摊法，只有这一份：`static allocate(int total, Map<Long,Integer> weights)`（从 `BarStatsService` 挪过来）；`Split split(BarOrderSettleDO s)` 回每样酒 `ItemShare(itemId, productId, productName, userId, chargeQty, amount, promoOff, share)` 和每个人 `Map<Long,Integer> byUser`；`Replay replay(BarOrderSettleDO s, List<BarRefundDO> refunds, Map<Long,List<BarRefundItemDO>> lines)` 回每笔退款从每样酒上扣多少、每样酒累计被扣多少；`Map<Long,Integer> lineValues(BarOrderSettleDO s, Replay r, List<Line> lines)` 算勾的杯值多少（退款接口和结账页都用）；常量 `SELF_ORDER = 0L` |
| `BarDiscountLogService` | service（核心） | `log(orderId, action, before, after, byUserId)`（`byUserId` 空就是系统自动的；营业日、班次取当时的，不按住班）；`list(orderId)`；几个把优惠写成人话的小方法（`rateText(90)` → "9 折"，`reduceText(2000)` → "减 ¥20"） |
| `BarMergeGuard` | service（核心，接口） | 并台前模块要查的东西：`void checkMerge(BarOrderDO from, BarOrderDO to)`。照 `BarTotalChangedHook` 的写法，用到时才找实现；现在只有预设优惠实现它（3.0.5 第 3 条） |
| `BarOrderDiscountLogDO`、`BarRefundItemDO` | dal/dataobject | 两张新表 |
| `BarOrderDiscountLogMapper`、`BarRefundItemMapper` | dal/mysql | 照现有的 `BaseMapperX` 写法 |

### 3.2 改的类（按类列）

**数据对象**

- `BarOrderDO`：加 `promoOff`、`promoBy`、`promoRule`（`PromoRule` 小类：type、rate、scope、threshold、reduce、days、startTime、endTime，用 `JacksonTypeHandler`，类上 `@TableName` 加 `autoResultMap = true`）、`rateBy`、`reduceBy`、`wipeBy`、`manualFloor`。`discountBy` 的说明改成"不再用"。
- `BarOrderItemDO`：加 `promoOff`、`voidMadeQuantity`；`orderedBy` 的说明加"客人自助是空"。
- `BarOrderAdjustDO`：加 `afterMade`、`fromGift`、`refId`、`promoName`。
- `BarPromoDO`：去掉 `categoryIds`，加 `scope`（`List<ScopeItem>`，`ScopeItem{kind, id, name}`，常量 `KIND_CATEGORY = 1`、`KIND_PRODUCT = 2`）。
- `BarOrderSettleDO`（A 的）：加 `promoOff`、`promoBy`、`rateBy`、`reduceBy`、`wipeBy`；`Item` 小类加 `promoOff`、`specText`、`unitPrice`。
- `BarCommissionRuleDO`：加 `backdated`。
- `BarShiftDO.Report`（交班单）：加 `promoCount`、`promoAmount`（预设优惠：用了几次、让了多少，含按优惠送的酒）；`promos`（`List<PromoLine{promoId, name, count, amount}>`，给初值空列表，老交班单读出来不报错）；`voidMadeCount`、`voidMadeAmount`（出品后退）。`giftCount`、`giftAmount` 的意思改成"手动送的、扣掉送了又退的"；`discountAmount` 是打折 + 减免 + 抹零 + 预设打折满减的合计（跟原来"整单优惠"同一个意思，老交班单不变）。`OperatorLine` 加 `promoAmount`、`voidMadeAmount`。A 加的 `adjusts` 明细每行多 `afterMade`、`fromGift`、`promoName`。

**BarPayService**（核心）

- `quote(order)`：`Quote` 多 `promoOff`；应收照 3.0.1 的公式（已结清的单照旧用存下的应收）。
- `static payable(int total, int rate, int reduce, int promoOff, boolean wipe)` 取代原来四个参数的那个。
- `setDiscount(orderId, rate, reduce, confirmReplace)`：锁单（第一件事）→ 照旧：没有扫码在等、没收过钱（反结账中除外，A）→ 填的对不对 → 单上用着预设优惠：没带 `confirmReplace` 报 `PAY_REPLACES_PROMO`；带了，要过"撤别人的"那一关（预设优惠这一边：店主、点"用"的人、或者岗位能用这一条，调模块的口子，见第 8 节 B）→ 原来的手动折扣是别人给的：照 3.0.4 查 → 改浅不查"最多几折"，改深照旧 `permService.requireDiscount` → 清掉预设优惠（`clearPromo`）→ 写折扣、减免，变了的那一样写 `rate_by` / `reduce_by` = 我；改深或深度不变时 `manual_floor` = 我的"最多几折"，改浅时不换；改成无折扣无减免时这三个清空 → 每改一样记一条改动记录。
- 新 `setWipe(orderId, wipe)`：锁单 → 没有扫码在等、没收过钱（反结账中除外）→ 写 `wipe_zero`、`wipe_by`（取消时清空）→ 记一条。不查折扣权限。
- 新 `clearPromo(order, byUserId)`、`clearManual(order, byUserId)`：清一个位置（库里和 order 对象里都清，每样酒的 `promo_off` 也清），记改动记录。给 `setDiscount` 和预设优惠模块用（模块用优惠替换手动折扣时调 `clearManual`）。
- `afterTotalChanged(order)`：先做 3.0.4 的"退单后自动降"，再照 A 的（多收了拦住、反结账中放开；正好收齐自动结清）。
- `refund(paymentId, amount, reason, requestId, lines)`：锁单之后、写退款之前，有 `lines` 就照 3.0.9 查、摊，写 `bar_refund_item`（这笔退款的编号有了再写）。
- 类开头注释重写（3.3）。

**BarAdjustService**（核心）

- `voidItem(itemId, quantity, reason, requestId, part, made)`：退单。锁单之后：读这一轮 `made`；单子在反结账中而且已出品时，`made` 以入参为准（没传当没出品）；按 `part` 算这次退几份收钱的、几份送的；送的那部分按 3.0.6 找 `ref_id`，拆成几条记录；明细的 `voidQuantity`、`giftQuantity`、`voidMadeQuantity`、`amount` 一起改；这一轮的份数、金额照旧改；合计照旧改 → `totalNotifier.changed(order)`（预设优惠重算）→ `payService.afterTotalChanged(order)`（自动降、多收、结清）。
- `giftItem(...)`：不动（B 会加每班上限）。`giftItemByPromo(itemId, promoId, promoName)`：记录里写上优惠名。
- 新 `preview(itemId, type, quantity, part, made)`：3.0.6 的预览，`transactionTemplate` 里做完 `setRollbackOnly()`，回 `Preview{ok, message, payableBefore, payableAfter, afterMade, notes}`。不带 `requestId`（不登记防重复）。

**BarOrderService**（核心）

- `mergeOrder(fromId, toId)`：加 3.0.5 的三道；锁完两张单之后、挪轮次之前调所有 `BarMergeGuard`。
- `markBatchMade(batchId)`：先在事务外查出这一轮是哪张单，进事务先锁这张单（不管状态），再改出品。
- 新 `hasPromoGift(orderId)`：这张单上（按明细）有没有按预设优惠送的记录。并台和预设优惠模块都用。

**BarSettleService**（核心，A 的）

- `record(order, held)`：多写 `promo_off`、`promo_by`、`rate_by`、`reduce_by`、`wipe_by`；`items` 里每样酒带 `promoOff`、`specText`、`unitPrice`。兜底：每样酒的 `promo_off` 加起来不等于单上的（老单没重算过），就把单上的 `promo_off` 按金额摊到每样收钱的酒上再抄。
- `static off(...)` 改成拆四样：打折让的 = 合计 − 打折后；减免让的 = 实际减掉的；预设优惠让的 = 实际减掉的；抹零的 = 减完 − 应收。四样加起来等于合计 − 应收。
- A 写的"结清记录只记最后改的人"不再适用（第 8 节）。

**BarStatsService**（核心）

- `performance(DateRange)`、`performanceOfShift(shiftId)`（A 改成按结清记录的）：摊钱一律调 `BarShareService.split` / `replay`，不再自己摊；`allocate` 挪走。
- 新 `losses(DateRange)`、`lossesOfShift(shiftId)` → `Losses`：手动赠送（份数、金额，扣掉送了又退的）、按优惠送的（同上）、退单（全部）、出品后退、退款，各自再按人拆（赠送和它的冲抵按原来送的人，退单、出品后退按动手的人）。老板工作台、交班单、小结（E）都用它。
- 新 `promoUsage(DateRange)`、`promoUsageOfShift(shiftId)` → `Map<Long, Usage{name, count, amount}>`（3.0.12）。
- 新 `discounts(DateRange)` → 打折、减免、抹零、预设优惠各让了多少、几单（从结清记录正负加），给 E 的小结"补上让利"用。
- `bossBoard(now)`：赠送改成手动的净数；多 `voidMadeCount/Amount`、`promoCount/Amount`、`voidMadeBy`（今天谁出品后退了几杯、多少钱）；员工业绩里 0 号排最后。
- 类开头注释改（3.3）。

**BarShiftService**（核心）

- `report(shift)`（A 重写过的）：赠送、退单、出品后退、按人拆的都从 `lossesOfShift` 来；预设优惠从 `promoUsageOfShift` 来，填 `promoCount/Amount`、`promos`；每个人那一行的打折、减免、抹零、预设优惠分别按结清记录的 `rate_by`、`reduce_by`、`wipe_by`、`promo_by` 记（正负冲红照 A），按优惠送的记在送的人的 `promoAmount` 里；`adjusts` 明细带 `afterMade`、`fromGift`、`promoName`。

**BarStaffNameService**（核心）：`getNickname(0L)` 回"客人自助"。

**BarBizDayService**（A 的）：加 `static DateRange weekOf(LocalDate day)`（那一天所在那周的周一到周日），出品页按周翻用。

**BarPerfService**（业绩和提成模块）

- `sheet(DateRange)`、`sheetOfShift(shiftId)`：按 3.0.8 改成在 `BarShareService` 的摊法上算（按人比例提成再摊回每样酒；退款按杯扣回；反结账冲回照 A）；店主不算提成；`Line` 多 `owner`。`products` 统计（规则页"本月售出"）照旧只按结清记录，反结账的减回去。
- `saveRule(rateBp, products, fromMonthStart)` → 回去掉了的酒名：比例只收 0 到 5000、50 的倍数（跟页面一样，0–50%、一次半个点，3b-22）；酒单上已经没有的酒自动去掉（3.0.11）；`fromMonthStart` 照 3.0.10。
- 新 `canBackdate()`：从没存过规则，而且本月已经有结清的单。
- 类开头注释补冲红、按杯扣回、店主不算提成，和第 9 题那一句（A 的方案里写了要补，D 核对还在不在）。

**BarOutputService**（出品模块）

- `board(DateRange)`、`boardOfShift(shiftId)`（A 改过的）：份数 = 点的 − 退的 + 出品后退的；每款酒、每个人多 `voidMadeQuantity`；店员那一栏的赠送、出品后退从赠送、退单记录按动手的人数（只数这段时间里那些轮次上的记录）；多 `promoGiftQuantity`（含优惠送的）。
- 新 `shiftNav(shiftId)`：这一班的开班、交班时间，前一班、后一班的编号。
- 类开头注释改（3.3）。

**BarPromoService**（预设优惠模块）

- `clean(in, selfId)`：范围收 `categoryIds`、`productIds`（打折、满减都能填）；去掉酒单上已经没有的，存成 `scope`（带名字）；去掉以后空了而原来有范围 → `PROMO_SCOPE_EMPTY`；送酒的酒不在酒单上 → `PROMO_GIFT_PRODUCT_GONE`；满减的减额必须小于门槛（4b-20）。
- `create(input, enabled)`：`enabled` 不填是启用（4b-23）。
- `compute(order, rule)` → `Deal{perItem, off, reason}`：3.0.2、3.0.3 的算法。
- `apply(orderId, promoId, confirmReplace)`：锁单 → 启用着 →（B 的岗位勾选）→ 一张单一条（打折满减挂着，或者 `orderService.hasPromoGift`）→ 送酒：挑最便宜的、在时段里的那一杯，`adjustService.giftItemByPromo` → 打折满减：没有扫码在等、没收过钱（反结账中除外）→ 有手动折扣：没确认报 `PROMO_REPLACES_MANUAL`（带两个应收），确认了照 3.0.4 查，调 `payService.clearManual` → `compute`，有原因就报 → 写 `promo_id`、`promo_name`、`promo_rule`、`promo_by`，每样酒的 `promo_off` 和合计 → 记一条。不再看"现在在不在时段"。
- `remove(orderId)`：店主、点"用"的人、或者岗位能用这一条的人才能取消（`PROMO_REMOVE_DENIED`），其余照旧；记一条。
- `onTotalChanged(order)`：有样子就按样子重算，只写变了的；没样子的老单按现在这条优惠算，被删了才去掉（记 action 8）。
- 新 `usableFor(orderId)`：每条启用着的优惠在这张单上的样子（4 节 `usable`）。
- `usage(DateRange)`：改成调 `statsService.promoUsage`。
- 实现 `BarMergeGuard.checkMerge`：并进去的那张单挂着预设优惠，要并的人的岗位得能用这一条（B 的勾选；这条优惠已经被删了，就只有店主和点"用"的人能并）。
- `inTime(promo/rule, bizDate, time)`（A 改的签名）：按每一轮传。`timeText`、`ruleText` 照旧；新 `scopeText`（"招牌、金汤力"，删掉的后面写"（已删除）"）。
- 类开头注释重写（3.3）。

**控制器**

| 类 | 改什么 |
| --- | --- |
| `BarPayController` | 新 `wipe`；`discount` 收 `confirmReplace`、不再看 `wipeZero`；`refund` 收 `lines`；`info` 多字段（4.2） |
| `BarOrderController` | `void-item` 收 `part`、`made`；新 `adjust-preview`（权限：退单要退单权限，赠送要赠送权限）；`get` 的明细多 `promoOff`、`voidMadeQuantity`，传给面板用的 `made`、`reopened` 照 A；`day-log` 的退送多字段 |
| `BarPromoController` | `create`、`update` 收 `productIds`，`create` 收 `enabled`；`list` 多 `productIds`、`removedText`；`usable` 收 `orderId`、回状态；`apply` 收 `confirmReplace`；新 `usage`（模块 + 看营业数）；`delete` 照旧（点两下在页面上做） |
| `BarPerfController` | `rule` 多 `canBackdate`、`backdated`；`rule-save` 收 `fromMonthStart`、回 `{dropped}`；`month` 列全员；每行多 `owner`；"扫码点单"改"客人自助"；导出多一列"备注" |
| `BarOutputController` | 收 `range`（`day/shift/week/month`，老的 `today` 当 `day`）、`date`、`shiftId`、`month`；回多字段（4.2）；"扫码点单"改"客人自助" |
| `BarWorkController` | `boss` 多 `voidMadeCount/Amount`、`voidMadeBy`、`promoCount/Amount`；员工业绩 0 号叫"客人自助"、排最后 |
| `BarShiftController` | 不用改（交班单是整块存的，新字段自然带出来） |

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarPayService` | 优惠的三个位置和应收公式；手动和预设二选一、换的时候先确认；抹零谁都能点、不看权限；谁给的折扣只有谁（或店主、权限不低于他的人）能改，改浅不看最多几折；退单后减免自动降到给的人的权限内；每改一次留一条；退款勾杯只扣那几杯的人 |
| `BarPromoService` | 整个重写：三种方式；范围（分类、某一款酒，打折满减都能限）；时段看每一轮的下单时间和营业日，结账时随时能点；按每样酒算让多少、只摊到这几杯；满减不够门槛时应收封顶；用上以后不自动去掉，单子变了就重算；用的那一刻存一份样子；一张单一条（按明细查，并台带过来的也算）；送最便宜的那杯；谁能取消；用了多少从结清记录和赠送记录数 |
| `BarAdjustService` | 出品后退（退单那一刻看这一轮出品了没有；不点出品的店都当没出品；反结账中由店员选）；退收钱的还是送的，退送的记下退的是哪一条赠送；送了又退只算一次；预览 |
| `BarShareService` | 一次结清怎么摊到人、摊到酒；退款怎么一笔一笔扣；"工作台的业绩和提成表的业绩必须是同一个数，所以只在这里摊" |
| `BarStatsService` | 赠送只算手动的、扣掉送了又退的；退单全算，出品后退单列；预设优惠单独数；业绩只调 `BarShareService`；点单人是空的记"客人自助" |
| `BarPerfService` | 在 `BarShareService` 的摊法上算；按比例的按人算再摊回每样酒；指定酒款打了折也给整份，只有整单免成 0 元才不给（第 9 题）；退款按杯扣回，全退正好全扣；店主不算提成；第一次设规则能从本月 1 号算起；酒单上删了的酒保存时自动去掉 |
| `BarOutputService` | 出品后退照算、单列；店员那一栏份数按谁点的，赠送、出品后退按动手的人；按天、按班、按周、按月都能翻 |
| `BarOrderService` | 并台多三道（两张都用过优惠不能并；并进打过折或用着优惠的单要有那个权限）；出品先锁单 |
| `BarMergeGuard`、`BarDiscountLogService` | 各自是干什么的 |

### 3.4 新错误码（`ErrorCodeConstants`）

D 用每一段尾号 040–049，跟 A、B、C 错开（Claude 定）。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_004_040 | `ORDER_MERGE_PROMO` | {} 和 {} 都用过优惠，一张单只能用一条，不能并 |
| 1_100_004_041 | `ORDER_MERGE_DISCOUNT` | {} 打了折，并进来的酒也会跟着打折，要有这个折扣权限的人来并 |
| 1_100_004_042 | `ORDER_MERGE_PROMO_DENIED` | {} 用着「{}」，并进来的酒也会跟着优惠，要能用这条优惠的人来并 |
| 1_100_005_040 | `PAY_REPLACES_PROMO` | 这桌用着「{}」，改成手动折扣会取消它 |
| 1_100_005_041 | `PAY_DISCOUNT_NOT_YOURS` | 这个折扣是{}给的，要他本人、店主或优惠权限不低于他的人才能改 |
| 1_100_006_040 | `ADJUST_GIFT_PART_INVALID` | 这样酒送出去的只有 {} 份 |
| 1_100_006_041 | `REFUND_ITEMS_INVALID` | 选的酒不在这张单上，或者杯数不对 |
| 1_100_006_042 | `REFUND_ITEMS_TOO_MUCH` | 选的这几杯一共能退 ¥{}，退款不能比这个多 |
| 1_100_006_043 | `REFUND_ITEMS_NOT_SETTLED` | 还没结清的单，退款不用选是哪几杯 |
| 1_100_012_040 | `COMMISSION_BACKDATE_DENIED` | 已经设过规则了，只有第一次设规则能从 1 号算起 |
| 1_100_013_040 | `OUTPUT_DATE_INVALID` | 日期不对 |
| 1_100_015_040 | `PROMO_REPLACES_MANUAL` | 这桌有{}给的{}，换成「{}」后应收 ¥{}（原 ¥{}） |
| 1_100_015_041 | `PROMO_REMOVE_DENIED` | 「{}」是{}用的，要他本人、店主或能用这条优惠的人才能取消 |
| 1_100_015_042 | `PROMO_SCOPE_EMPTY` | 选的分类和酒款都已经从酒单删掉了，重新选一下 |
| 1_100_015_043 | `PROMO_GIFT_PRODUCT_GONE` | 要送的酒已经从酒单删掉了，换一款 |

"这张单没有 19:00–21:00 点的招牌""还差 ¥26 才满 300"这类照旧用 `PROMO_NOT_QUALIFIED`（"{}"）。商家端认 `PAY_REPLACES_PROMO`、`PROMO_REPLACES_MANUAL` 这两个编号，把按钮变成"确认换"。

## 4. 接口改动

约定照 A：金额是"分"的整数；营业日回字符串 `"2026-11-29"`；时间回毫秒。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/pay/wipe` | 登录了就能 | `{orderId, wipeZero}` | `true`。收过钱（反结账中除外）、有扫码在等时报原来的错 |
| `POST /bar/order/adjust-preview` | 退单要退单权限，赠送要赠送权限 | `{itemId, type(1 退单 2 赠送), quantity, part?('charged'/'gift'), made?}` | `{ok, message, payableBefore, payableAfter, afterMade, notes: string[]}`。不改任何东西 |
| `GET /bar/promo/usage` | 开通了预设优惠，并且能看营业数（B 拆好的开关；B 之前就是"看全店的数"） | `range`：`today`/`week`/`month` | `{count, amount, list: [{promoId, name, ruleText, count, amount}]}`，让得多的在前 |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `POST /bar/pay/discount` | 入参 `{orderId, discountRate, reduceAmount, confirmReplace?}`，`wipeZero` 不再看。新错 `PAY_REPLACES_PROMO`、`PAY_DISCOUNT_NOT_YOURS` |
| `GET /bar/pay/info` | `discountRate`、`reduceAmount` 只是手动的。多 `promoOff`；`promoByName`、`rateByName`、`reduceByName`、`wipeByName`（谁给的，是自己时也给，页面决定写不写）；`giftPromo: {promoId, name, productName}`（这张单用过送酒的优惠，没有是空）；`logs: [{action, text, operatorName, operatedAt}]`（晚的在前）；`settleItems`（已结清的单才有，退款勾杯用：`[{itemId, productName, specText, orderedByName, chargeQty, share, refundable}]`） |
| `POST /bar/pay/refund` | 入参多 `lines?: [{itemId, quantity}]`。新错 `REFUND_ITEMS_*` |
| `POST /bar/order/void-item` | 入参多 `part?`、`made?`（`made` 只在反结账中看）。新错 `ADJUST_GIFT_PART_INVALID` |
| `POST /bar/order/merge` | 入参不变；新错 `ORDER_MERGE_PROMO`、`ORDER_MERGE_DISCOUNT`、`ORDER_MERGE_PROMO_DENIED` |
| `GET /bar/order/get` | 明细多 `promoOff`、`voidMadeQuantity` |
| `GET /bar/order/day-log`（A） | 退送每行多 `afterMade`、`fromGift`、`promoName` |
| `POST /bar/promo/apply` | 入参多 `confirmReplace?`；不再因为"现在不在时段"拦。新错 `PROMO_REPLACES_MANUAL` |
| `POST /bar/promo/remove` | 新错 `PROMO_REMOVE_DENIED` |
| `GET /bar/promo/usable` | 入参多 `orderId`（结账页一定带）。每条多 `scopeText`；`state`：`on` 已用 / `gifted` 已送 / `ok` 能用 / `no` 不能用（`hint` 写原因）/ `blocked` 已经用了别的；`off`（`on` 是现在让的钱，`ok` 是用上会让多少）。去掉 `inTime` |
| `POST /bar/promo/create`、`/update` | 多 `productIds`（打折、满减都能填，`categoryIds` 满减也能填）；`create` 多 `enabled`（不填是启用）。新错 `PROMO_SCOPE_EMPTY`、`PROMO_GIFT_PRODUCT_GONE`；减额要小于门槛 |
| `GET /bar/promo/list` | 每条多 `productIds`、`removedText`；`scopeText` 满减也有；本月用量照 3.0.12 |
| `GET /bar/work/boss` | `giftCount/giftAmount` 改成手动送的净数；多 `voidMadeCount`、`voidMadeAmount`、`voidMadeBy: [{userId, name, count, amount}]`、`promoCount`、`promoAmount`；`staff` 里 0 号叫"客人自助"、排最后 |
| `GET /bar/shift/current`、`/get` | `report` 多 3.2 里 `BarShiftDO.Report` 新加的那些 |
| `GET /bar/output/board` | 入参 `range`：`day`/`shift`/`week`/`month`（老的 `today` 当 `day`），`date?`（按天、按周：哪一天，默认今天的营业日），`shiftId?`（按班：哪一班，默认进行中的），`month?`（按月：`2026-11`，默认本月）。回的多 `fromDate`、`toDate`、`shiftId`、`shiftText`（"11月28日 18:00–02:10"）、`prevShiftId`、`nextShiftId`、`voidMadeQuantity`、`promoGiftQuantity`；每行多 `voidMadeQuantity`；员工那一栏的赠送、出品后退按动手的人；`selfOrder` 那一行叫"客人自助"。新错 `OUTPUT_DATE_INVALID` |
| `GET /bar/perf/rule` | 多 `canBackdate`、`backdated` |
| `POST /bar/perf/rule-save` | 入参多 `fromMonthStart?`；出参从 `true` 改成 `{dropped: string[]}`；比例只收 0–5000、50 的倍数。新错 `COMMISSION_BACKDATE_DENIED` |
| `GET /bar/perf/board`、`/month`、`/month-export`、`/mine` | 每行多 `owner`（店主那一行提成都是 0）；`month` 和导出列出所有在职员工；"扫码点单"改"客人自助"；导出第一页多一列"备注"（"店主不计提成"） |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词、短语不写整句。颜色照 1.6 节：琥珀管赠送（出品页原来就这么用）、红管出品后退和提醒。不用内嵌 svg、`Transition`、`uni.showModal`；要确认的做成"点两下"（第一下变"确认换""确认删除"，3 秒不点自己恢复）；几个页面共用的类放 `App.vue`。三端一份代码，不用某一端才有的东西。

### 5.1 共用的

- `api/bar.ts`：照第 4 节改类型和函数：`setDiscount(orderId, rate, reduce, confirmReplace?)`、新 `setWipe`、`refund(..., lines?)`、`voidItem(..., part?, made?)`、新 `previewAdjust`、`applyPromo(orderId, promoId, confirmReplace?)`、`getUsablePromos(orderId)`、新 `getPromoUsage(range)`、`getOutputBoard({range, date?, shiftId?, month?})`、`PayInfo`/`OrderItem`/`BossBoard`/`ShiftReport`/`OutputBoard`/`PerfLine`/`Promo` 多的字段；两个"要确认"的错误编号常量 `PAY_REPLACES_PROMO = 1100005040`、`PROMO_REPLACES_MANUAL = 1100015040`。
- `App.vue`：小标签 `tg`（`tg-amber` 赠送、`tg-red` 出品后退、`tg-mute` 已删除）；chip 的第二行小字 `chip-sub`；chip 第二下确认的样子 `chip.is-confirm`（银色描边，字换成"确认换"）。

### 5.2 结账页（`pages/pay/index.vue`）

- **优惠那一排**：每条 chip 两行，上面名字，下面"8 折 · 19:00–21:00"（`ruleText` 和 `timeText`，不限时段只写方式；有范围的写"招牌 8 折"）。已用的亮着，下面换成"−¥29.20"；送过酒的写"已送"、点不动；不能用的灰，点一下在下面红字写原因（"还差 ¥26 才满 300""没有 19:00–21:00 点的招牌""已经用了熟客 9 折"）。不再因为过了时段变灰。每做完一件事重新取一次 `usable`（4b-26）。
- **替换要确认**：点预设优惠回 `PROMO_REPLACES_MANUAL`，这个 chip 变"确认换"，下面红字写后端那句话（带两个应收）；3 秒内再点才换。点手动折扣回 `PAY_REPLACES_PROMO` 同理。
- **手动那几行**：折扣（无、9 折、8 折、其他）和减免只传手动的数；用着预设优惠时都不亮。抹零单独调 `setWipe`，谁都能点（不再因为没有折扣权限变灰）。别人给的手动折扣，"折扣""减免"标签下面一行小字写给的人（"店长"），是自己给的不写；岗位改不动的那几个照旧变灰。
- **合计那一块**：优惠一行写"优惠 · 熟客 9 折"（预设）或"优惠"（手动）；用过送酒的预设优惠，多一行"生日赠饮 · 送金汤力 1 杯"（4b-27）。
- **账单**：有预设优惠让利的那一行，名字下面小字"欢乐时光 −¥13.60"（同一款酒时段里外合在一行时，写合起来让了多少）。
- **优惠记录**：优惠那一块最下面一行"优惠记录 3"，点开逐条"21:05 · 店长 · 打折 无 → 8 折""23:10 · 系统 · 减 ¥13.60 → 减 ¥6.80"；没有就不显示。
- **退款面板（已结清的单）**：退多少下面多一块"退哪几杯"，每样酒一行"金汤力 · 小周 · ¥61.20 / 杯"，右边加减号（0 到这样酒收钱的份数，已经退完的不列）。选了，"退多少"自动填这几杯一共的钱（不超过这一笔还能退的），可以往小改；一杯不选照原来按比例摊。没结清的单不显示这一块。

### 5.3 退单赠送面板（`components/ItemAdjust.vue`）

- 新 props：`made`（这一轮出品了没有）、`reopened`（单子在反结账中）。
- 退单时这样酒既有送的又有收钱的：数量上面一排"收钱的 2 份 · 送的 1 份"，默认收钱的；选哪种，数量上限跟着变。
- 这一轮已出品：名字旁边小标签"已出品"（红），按钮写"退掉 1 份 · 出品后退"。反结账中而且已出品：多一排"已出品 · 未出品"，默认"未出品"。
- 按钮上面一行"退后应收 ¥270　原 ¥280"（赠送时"送后应收"），选数量、种类时调一次 `previewAdjust`；预览有说明就接在后面（"满 300 减 30 封顶""减免降到 ¥6.80"）；预览说做不了，这一行写原因、按钮变灰。取不到就不显示，不挡操作。

### 5.4 桌台详情和桌台页（`components/TableDetail.vue`、`pages/home/index.vue`）

- `TableDetail` 点一样酒时，把这一轮的 `made` 一起带出去。
- `home/index.vue`：把 `made`、`reopened`（A 的 `order.reopened`）传给面板；提交时带上 `part`、`made`。

### 5.5 今日订单（`pages/orders/index.vue`，A 的退送那一页）

每行多小标签：出品后退（`tg-red`）、"退的是送的"（`tg-mute`）；按优惠送的，原因后面写优惠名。

### 5.6 交班页（`pages/shift/index.vue`）

- 格子：A 的那几格之外，有预设优惠时多一格"优惠"（金额，小字"N 次"）；"退单"格的小字写"3 份 · 出品后 1 份"；"赠送"只算手动送的。
- 明细里多一项"优惠 N"：每条"熟客 9 折 · 2 次 · ¥40.80"。退送明细每行带 5.5 那几个标签。
- 每个人那一行：A 拆好的打折、减免、抹零之外，多"优惠 ¥X"（预设优惠让的，记在点"用"的人头上）、"出品后退 ¥X"。

### 5.7 工作台（`components/WorkBoss.vue`、`components/WorkStaff.vue`）

- 老板版："退单"那一格小字写"3 份 · 出品后 1 份"，点一下进今日订单的退送；开通了预设优惠的，那张卡片下面多一行"优惠 · 5 次 · ¥96"（今天没用过就不显示），点开 `PromoUsageSheet`。
- 店员版：开通了业绩和提成的，"我的业绩"那一块标题右边多一个"提成规则"，点开 `RuleSheet`。

### 5.8 出品页（`pages/output/index.vue`）

- 上面一排改成"日 · 班 · 周 · 月"，下面一行"‹ 今天 ›"往前往后翻：日"今天 / 11月28日 周四"，班"本班 18:00 开班 / 11月28日 18:00–02:10"，周"本周 / 11月17日–23日"，月"本月 / 2026年10月"。到今天、本班、本月就不能再往后。班用后端给的前后班编号翻。
- 顶上两个数之外，有出品后退时多一张"出品后退 N 份"（红点）；"其中赠送"有优惠送的时，下面小字"含优惠 1 份"。
- 单品排行：送过的"赠 N"（琥珀，照旧），出品后退的"退 N"（红）。
- 店员那一栏：份数按谁点的，"赠""退"挂在动手的人那一行；客人自助的头像写"客"。
- 版式其余照现在（出品页的版式另请用户看，不在这一步）。

### 5.9 业绩页（`components/PerfPanel.vue`）

- 排行里店主那一行，提成写"不计提成"；客人自助的名字后端给（"客人自助"），头像写"客"。
- 规则摘要："酒水"那行写"按折后实收 5%"（清单第二部分 3b-4 说的改法）；多一行"店主 · 不计提成"。

### 5.10 新组件

- `components/PromoUsageSheet.vue`：手机从底部滑出、平板居中（复用 `sheet`、`mask`）。标题"优惠"；一个三段切换"今天 · 本周 · 本月"；一行一条"熟客 9 折　2 次　¥40.80"，让得多的在前；最下面"合计 ¥96"；没有就写"今天没有用过优惠"。
- `components/RuleSheet.vue`：同样滑出。标题"提成规则"；几行："酒水 · 按折后实收 5%"，指定酒款每款一行"麦卡伦 12 年 · 每份 ¥30"（填 0 的写"不计提成"），"退款 · 原店员扣回"，"店主 · 不计提成"；最下面小字"11月1日起"（这一版生效的日子）。数据来自 `/bar/perf/rule`。

### 5.11 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 结账页 | 确认换、已送、优惠记录、退哪几杯、−¥29.20、8 折 · 19:00–21:00、生日赠饮 · 送金汤力 1 杯 |
| 退单面板 | 收钱的、送的、已出品、未出品、出品后退、退后应收、送后应收 |
| 交班单、工作台 | 优惠、出品后 1 份、出品后退 |
| 出品页 | 日、班、周、月、本班、出品后退、含优惠 1 份、客人自助 |
| 业绩页、提成 | 不计提成、客人自助、提成规则、按折后实收 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

### 6.1 优惠页（`views/shop/promo/index.vue`，类名前缀 `pm-`）

- 编辑面板："适用"打折、满减都有：分类一排 chip（多选）；下面"酒款"：已选的酒款 chip 加一个"添加酒款"（跟提成页一样的搜酒名面板，能选多款）。都不选就是整单。酒单上已删的分类、酒款显示成划线的 chip、标"已删除"，面板一行小字"1 个已从酒单删除，保存时去掉"。
- 新增时多一个"启用"开关，默认开（4b-23）。
- 满减"减多少"要小于"满多少"（前端也拦，4b-20）。
- 删除点两下：第一下变"确认删除"，3 秒不点恢复（4b-25）。
- 列表和右边详情："适用"打折、满减都显示；有已删的写在后面（`removedText`）。
- 选酒款要一页一页把整个酒单取完（不只前 200 款）。

### 6.2 提成页（`views/shop/commission/index.vue`，类名前缀 `cm-`）

- 规则：酒单上已删的那一行标"已删除 · 保存时去掉"；保存后后端回了 `dropped`，在保存按钮旁写"已去掉：麦卡伦 12 年"。第一次设规则（`canBackdate`）时，比例下面多一个勾选"本月已结的单也算（从 11 月 1 日起）"。设过以后，顶上的说明多写"从 11 月 1 日起"（`backdated`）。
- 添加酒款：把整个酒单一页一页取完（3b-24）。
- 提成表：所有在职员工都有一行（没卖的那一行字淡一点）；店主那一行的提成几栏写"不计提成"；"扫码点单"改"客人自助"。

### 6.3 接口（`api/bar/index.ts`）

`Promo` 多 `productIds`、`removedText`、`enabled`（新增时）；`savePerfRule` 多 `fromMonthStart`、回 `{dropped}`；`PerfRule` 多 `canBackdate`、`backdated`；`PerfLine` 多 `owner`。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`，在 A 加的 `sql()` 上）

- `setBatchTime(shop, batchId, orderedAt, bizDate)`：把某一轮的下单时间、营业日改成指定的（欢乐时光、按天翻出品的测试用，不用等到那个钟点）。只改测试自己建的店。
- `setOrderedByNull(shop, itemId)`：把一样酒的点单人改成空（客人自助的测试用）。

测试里建优惠时，照 B 的写法把测试用到的岗位都勾上。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `fix-d-happy-hour.test.mjs`（D3） | ① 3.0.2 那个例子的每个数：只有 19:30 那一轮的两杯招牌打折，每样酒摊的钱对，应收 290.80；什么时候点"用"都行；之后改时间造一轮 20:30 的招牌，加单时自动打折，造一轮 22:00 的不打。② 星期几按那一轮的营业日：周五 22:00–02:00 的优惠，营业日周五、凌晨 1 点下的一轮算，营业日周六的不算。③ 限时段的满减只看时段里点的："还差 ¥20 才满 300"。④ 限时段的送酒只送时段里的那杯；几杯里送最便宜的。⑤ 并台：并进来的轮次按自己的下单时间算。⑥ 一样"能用的酒"都没有时用不了，写原因 |
| `fix-d-promo.test.mjs`（D3） | ① 限定某一款酒："只有金汤力 8 折"；满减限范围"精酿满 200 减 20"按范围里的合计。② 满减封顶：3.0.3 例子的每个数；收过一部分钱再退单也一样；加回来自动恢复（4b-补1）；退单从来不让应收变多。③ 用的时候存一份样子：老板改了比例、删了这条，正在用的单加单退单照旧按原样、名字是原来的。④ 删了的分类、酒款：保存时去掉；全删了存不进；送的酒删了存不进、用不了。⑤ 减额等于门槛存不进；新建时选停用，结账页不出来。⑥ `usable` 每单的状态：已用、已送、差多少、时段里没酒、已经用了别的。⑦ 取消别人用的优惠：本人、店主、能用这条的人能，别人不能。⑧ 用量：几条优惠各用了几次、让了多少（今天、本周、本月）；挂着让了 0 元的不算一次；送了又退的次数不减、钱冲掉；B 店看不到 |
| `fix-d-discount.test.mjs`（D1） | ① 三个位置各记是谁：店长打 8 折、小周抹零，交班单上打折记店长、抹零记小周。② 没有折扣权限的服务员能在用着优惠的单上抹零，优惠还在、接着重算。③ 手动改折扣要确认；确认后只剩手动的，没有残留的减免；预设优惠替换手动折扣要确认，确认时看"撤别人的"。④ 别人给的折扣：服务员、调酒师撤不了店长的 8 折；店长本人、店主能；改浅不看"最多几折"。⑤ 退单后减免自动降：3.0.4 例子的数，记了一条；店主给的不降。⑥ 每改一次都在 `logs` 里。⑦ 收过钱后打折、减免、抹零照旧改不了 |
| `fix-d-merge.test.mjs`（D1） | ① 两张都用过优惠不能并。② 用过送酒的桌并到干净的桌：能并，并完那张不能再用别的优惠（4b-3）。③ 并进店长打了 8 折的单：服务员不行，店长、店主能，并完并进来的酒也是 8 折。④ 并进用着预设优惠的单：岗位不能用这一条的人不行（B 的勾选）。⑤ 被并走的那张用着打折满减，照旧要先取消 |
| `fix-d-made-void.test.mjs`（D1、D2） | ① 没出品就退：不算出品，也不算出品后退。② 出品后退：出品照算、单列；交班单、老板工作台、今日订单的退送里都有，记在动手退的人头上。③ 有送有收钱：能选退送的那杯，不选照旧先退收钱的。④ 送了又退只算一次：老板工作台、交班单赠送 0、退单 1 次；出品页赠送也是 0；冲掉的记回原来送的人。⑤ 跨班：送在上一班（交了）、退在这一班，上一班的交班单不变，这一班赠送 −1、退单 +1。⑥ 反结账中退已出品那一轮：默认算未出品；选"已出品"才算出品后退；补单那一轮退掉不算出品后退。⑦ 预览：回出退后应收和说明，做完一查账一分没变、没开新班；要先退款的回原因。⑧ 出品和退单十个请求同时点，出品后退的份数跟实际一致 |
| `fix-d-refund-items.test.mjs`（D1、D2） | ① 3.0.9 例子：勾金汤力只扣小周的业绩 68、提成 3.40，阿杰不扣；出品数不变。② 不勾照比例摊。③ 先勾杯退、再不勾退：谁都不会被扣过头（每人扣的不超过他分到的）。④ 勾的杯值多少：退多了报错；没结清的单勾杯报错。⑤ 勾杯退过再反结账（A）：两次加起来一分不差。⑥ 每一步工作台、员工页、交班单、提成的每个人业绩都相等 |
| `fix-d-perf.test.mjs`（D2） | ① 按分类打折只摊到打了折的那几杯：3.0.8 例子 54.40 / 30.00；提成按摊到的算；时段优惠同理。② 店主只算业绩不算提成：排行、提成表、导出。③ 提成表列全员：没卖的店长有一行全是 0；停用了没卖的不列。④ 第一次设规则选"本月已结的单也算"：之前结的单有了提成；第二次不行；上个月的不受影响。⑤ 删了的酒：规则页标已删除，保存回 `dropped`，再取规则没有它。⑥ 客人自助：点单人是空，工作台、员工页、交班单、业绩排行、出品都不报错，那一行叫"客人自助"、排最后、没有提成。⑦ 一个算法两边一样：分类优惠、时段优惠、勾杯退款、不勾杯退款、反结账这几种情况下，`/bar/work/boss`、`/bar/staff/list`、交班单、`/bar/perf/*` 的每个人业绩都相等。⑧ 比例 5001、25（不是半个点）存不进 |
| `fix-d-output.test.mjs`（D2） | ① 能翻以前：把一轮的营业日改到昨天，按天看昨天有、今天没有；交班后按班看上一班，前后班编号对；按周、按月（改到上个月）。② 赠送记在动手送的人头上；优惠送的单独数出"含优惠"。③ 出品后退照算、单列，每款酒、每个人都有。④ 客人自助那一行。⑤ 翻到以后、5 年以前报错；拿 A 店的班号 B 店看不到数 |
| `fix-d-isolation.test.mjs`（D0） | B 店看不到 A 店单上的优惠记录；拿 A 店的明细勾杯退不了；调不了 A 店明细的预览；B 店的出品、提成表里没有 A 店的人和班；两张新表 `schema.test` 自动查带店铺编号 |

新加约 50 条，加上 A、B、C 做完以后的那些。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `bar-promo.test.mjs`（D3） | 用上之后自动重算 | `state()` 多取 `promoOff`：分类打折的让利不再在 `reduceAmount` 里（原来的 `[25200, 100, 4280, 20920]` 变成减免 0、预设优惠让 4280） |
| 同上 | 退到不满 300 满减自动没了 | 改成封顶：应收按 3.0.3 的算法 |
| 同上 | 店主手动改 9.5 折把预设优惠顶掉 | 先报要确认，带 `confirmReplace` 才换 |
| 同上 | 不在时段里的用不了 | 改成"这张单没有时段里点的酒"（照样用不了，原因变了）；`usable` 不再有 `inTime`，改查 `state` |
| 同上 | 用了多少次 | 数照旧（2 次 20.40；生日赠饮 2 次 136） |
| `bar-perf.test.mjs`（D2） | 月度提成表每个人一行 | 多一行店长（全是 0） |
| 同上 | 按比例扣回 | 例子里的数按杯扣回算出来一样（36.12 的一成 3.61、3.06 的一成 0.31），照理不用改；红了的逐个核对是不是 1 分的舍入差 |
| `bar-output.test.mjs`（D2） | 按人看 | 送的那杯"赠 1"从阿杰那一行挪到动手送的小周那一行 |
| 同上 | 按班看 | 照 A 改过的（按下单班次），`range` 改用 `shift` 照旧能用 |
| `bar-adjust.test.mjs`、`bar-pay.test.mjs`、`bar-ordering.test.mjs`、`bar-shift.test.mjs`，A 新加的 `bar-shift-report`、`bar-reopen` | — | 照理不用改（抹零不再跟着 `discount` 传的地方除外）；新规矩下跑一遍，红了的逐条看是规矩变了还是改错了，规矩变了的改掉并写进完成记录 |

### 7.4 跑法和怎么算过

- 先在数据库副本上跑通 040–044，再在本机库跑；`node --test tests/` 全过，连跑两遍都过（有并发的）。
- 测试全过以后，Claude 用店主（erlou）、调酒师（xiaozhou）、服务员（ajie）三个账号，在手机、平板、电脑三种尺寸点一遍：建一条只给金汤力打折的欢乐时光和一条限范围的满减（后台）→ 开台点几轮（造时段里外的轮次）→ 结账时点欢乐时光、看每一行让了多少 → 服务员抹零 → 店长打折、调酒师撤不了 → 用优惠替换店长的折扣要确认 → 满减的单退一杯看预览和封顶 → 出品后退一杯、退送出去的那杯 → 并台被拦 → 结清后勾杯退款 → 交班单看优惠、出品后退、每个人 → 老板工作台看优惠那一行 → 出品页翻到昨天、上一班、上个月 → 店员看提成规则 → 后台提成表看全员和店主那一行。截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的完成记录。

## 8. 跟 A 和别的步骤的衔接、要留的口子

### 8.1 沿用 A 的、跟 A 打架的

沿用：营业日和"今天、本周、本月"按营业日；每一轮下单记班次和营业日；结清记录正负冲红、`rule_at` 按第一次结清；`hold(动作)`；反结账中能改优惠、能退单赠送补单、退款算结清前的；今日订单的退送明细；交班单的打折、减免、抹零分开列；`BarPromoService.inTime(…, bizDate, time)` 的新签名。

跟 A 打架或要改 A 写好的：

1. **补单直接算已出品 vs 出品后退**：A 的补单（反结账中加的那一轮）直接记已出品，反结账里改掉的酒那一轮也早就出品过，退掉都会被当成出品后退。D 在反结账中加"已出品 / 未出品"，默认未出品（3.0.6）。
2. **结清记录只记最后改的人**（A 的 `discount_by`）：D 拆成四个人（`rate_by`、`reduce_by`、`wipe_by`、`promo_by`），A 的交班单每个人那一行改成按这四个记。A 在第 8 节里已经预告"D 改的时候结清记录要跟着拆"。
3. **`BarSettleService.off`**：A 只拆三样，预设优惠的钱混在打折、减免里；D 拆成四样，并在 041 里把 A 补出来的老结清记录挪一遍（2.2）。
4. **结清后退款的摊法**：A 写的是"从它挂的那次结清 S 的样子里摊"（按当初点的金额）；D 改成按"还没被扣掉的"摊、而且按杯记（3.0.8）。纯按比例连着退的，两种算出来一样；个别情况会有 1 分的差，A 的测试里要是有，照新的改。
5. **优惠用了几次**：A 写"结清记录 +1、反结账 −1"；D 加一句"让了 0 元的不算一次"；送酒的让利扣掉送了又退的。
6. **`usable` 的"现在能不能用"**：A 改成按今天的营业日；D 改成按这张单（每一轮的时间）。
7. **反结账中改折扣**：A 说"还是按岗位的最多几折"；D 再加"别人给的折扣只有本人、店主、权限不低于他的人能改"。有退款权限的人反结账去改一个店主给的折扣时会被拦，要店主来改。
8. **`BarStatsService.allocate`** 挪到 `BarShareService`，A 写的报表都改成调新的。

### 8.2 B 权限和员工（D 在 B 之后写）

- **预设优惠按岗位勾选（第 1 题）**：假设 B 在 `bar_promo` 上存了能用的岗位、在 `apply` 里查、在 `usable` 里滤掉不能用的。D 把这个检查再用在三处：取消别人用的优惠（3.0.2）、手动折扣替换预设优惠时（3.0.1）、并进用着预设优惠的单（3.0.5，`BarMergeGuard`）。D 改 `usable` 时保留 B 的过滤（不能用的直接不列，Claude 建议；B 要是做成灰的，D 照 B）。
- **有权限的员工能建优惠**：B 查"建的优惠不能低于他自己的最多几折"。D 加的 `productIds`、满减范围、`enabled` 都要走 B 这一关；满减折算深度的算法照 B。
- **"看全店的数"拆成"看营业数""看账和提成"**：D 新加、改的接口：出品（含翻以前）、`/bar/promo/usage`、老板工作台的优惠那一行用"看营业数"；提成表、业绩排行用"看账和提成"。写的时候照 B 起的方法名。
- **赠送每班上限（第 10 题）**：按优惠送的不算在里面（用户定的），跟 D 把它算进"优惠"一致。D 加了"送了又退"的冲抵，建议 D 写的时候把 B 的上限改成按净数算（送了又退的那杯不占额度，用 `lossesOfShift` 里按人的手动赠送净数），Claude 定，B 要是写成别的样子，以 B 为准并在完成记录里说明。
- **"每人卖了多少"收进业绩和提成模块**：D 不改显示与否，只保证"客人自助"的名字和排序、店主那一行的样子。
- **关掉模块后工作台不再停住**：D 在工作台新加的两处（优惠那一行、提成规则）照 B 的写法：模块没开不显示，取不到不挡别的。
- B 会改的 `home/index.vue`、`WorkBoss.vue`、`WorkStaff.vue`、`BarWorkController` 等，D 在 B 的基础上改。

### 8.3 C 团购项目（D 在 C 之后写）

- 团购套餐、代金券是不是普通商品、要不要参加预设优惠和手动打折：照 C。D 的建议（Claude 定）：C 给明细打了"团购项目"的记号的，预设优惠的"能用的酒"把它排除，不然券价已经是优惠价还会再打折。
- C 说"券面和售价的差记成优惠"：要是 C 把它摊到了每样酒上，D 的 `BarShareService` 里每样酒的"折后底数"再减掉它；要是 C 做成整单的一项（像抹零），就跟手动优惠一样按比例摊。写的时候看 C 落在哪，结清记录、交班单的"优惠"那几格照 C 加的栏一起列。
- C 的"团购券只能整张退"跟 D 的勾杯退款不冲突：一个管退多少钱，一个管这钱是哪几杯的。

### 8.4 E 存酒、记账、小结（E 在 D 之后写）

- 小结"赠送多少元，退单多少元"改用 `BarStatsService.losses`（送了又退只算一次，4c-补2 的数据那一半 D 做了，句子 E 改）；"补上让利"用 `discounts(区间)` 加 `promoUsage(区间)`；"谁卖得最多"要跳过 0 号"客人自助"；"其中送了几份写明全店"用出品的 `giftQuantity`（含优惠送的）。
- E 的"记一笔"、存酒不碰 D 的东西。

### 8.5 第 2 批（真收款、扫码点单）

- 客人扫码点的明细点单人是空，D 已经让它记在"客人自助"、不报错。
- 系统设计 2.9 第 3 条"限时段的优惠，客人在小程序里下单时自动生效"：D 的算法已经是按每一轮算的，到时候扫码下的那一轮用同一个 `compute`；"一张单一条"碰上自动生效怎么办，到时候再定。

### 8.6 文档（收尾那一步统一改）

02 第 2.5 节（业绩按折后金额摊到打了折的那几杯；退款勾杯只扣那几杯的人；店主不算提成）、第 2.7 节第 3 条（出品后退照算、单独标；用户定时说过要回写）、第 2.9 节（时段按下单时间；范围能到某一款酒、满减也能限；预设优惠和手动折扣二选一、换的时候先提示；用了多少在交班单和老板手机上）；05 的 D 完成记录；CLAUDE.md"要记住的几件事"加三句：业绩提成的摊法只在 `BarShareService`；单上优惠三个位置、预设优惠按每样酒记 `promo_off`；会改合计的操作照旧调 `totalNotifier.changed(order)`，并台前模块的检查走 `BarMergeGuard`。

## 9. 工作包划分

**动手前**：照 A 的做法备份数据库和代码；不存版本（不 `git commit`），除非用户说。

**顺序**：D0 先做完 → D1、D2、D3 可以同时写（照第 3、4 节约定好的方法和字段）→ D4-0 → D4a、D4b、D5 同时写 → 联调 → 点一遍。D2、D3 的测试要等 D1 写完才跑得通。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| D0 地基 | 数据库脚本、数据对象、新的几个核心类、错误码、测试帮手、隔离测试 | `backend/sql/bar/040_promo_scope.sql`、`041_order_discount.sql`、`042_adjust_made.sql`、`043_refund_item.sql`、`044_commission_backdate.sql`；`dal/dataobject/` 下 `BarOrderDO`、`BarOrderItemDO`、`BarOrderAdjustDO`、`BarPromoDO`、`BarOrderSettleDO`、`BarCommissionRuleDO`、`BarShiftDO`，新的 `BarOrderDiscountLogDO`、`BarRefundItemDO`；`dal/mysql/` 下新的 `BarOrderDiscountLogMapper`、`BarRefundItemMapper`；`enums/ErrorCodeConstants.java`；`service/` 下新的 `BarShareService`、`BarDiscountLogService`、`BarMergeGuard`，改 `BarBizDayService`（只加 `weekOf`）；`tests/lib.mjs`；新的 `tests/fix-d-isolation.test.mjs` | A、B、C 都做完。交付标准：能编译；5 个脚本在副本库和本机库都跑通；原来的测试照样全过 |
| D1 收银 | 三个位置、抹零、谁给的、撤别人的、自动降、改动记录、出品后退、退送的选、预览、并台、退款勾杯、结清记录写新栏 | `service/BarPayService.java`、`BarAdjustService.java`、`BarOrderService.java`、`BarSettleService.java`；`controller/admin/pay/BarPayController.java`、`order/BarOrderController.java`；测试 `fix-d-discount`、`fix-d-merge`、`fix-d-made-void`、`fix-d-refund-items`（新），`bar-pay`、`bar-adjust`、`bar-ordering`（看需要改） | D0 |
| D2 报表 | 业绩、提成、出品、交班单、工作台；客人自助 | `service/BarStatsService.java`、`BarPerfService.java`、`BarOutputService.java`、`BarShiftService.java`、`BarStaffNameService.java`；`controller/admin/perf/BarPerfController.java`、`output/BarOutputController.java`、`work/BarWorkController.java`；测试 `fix-d-perf`、`fix-d-output`（新），`bar-perf`、`bar-output`（改） | D0；测试要等 D1 |
| D3 预设优惠 | 按每样酒算、时段按每一轮、范围、封顶、样子、一张单一条、替换确认、谁能取消、`usable`、用量、并台口子、删掉的自动去掉 | `service/BarPromoService.java`；`controller/admin/promo/BarPromoController.java`；测试 `fix-d-happy-hour`、`fix-d-promo`（新），`bar-promo`（改） | D0；测试要等 D1、D2 |
| D4-0 商家端共用 | 接口类型和函数、共用样式 | `app/src/api/bar.ts`、`app/src/App.vue` | 第 4 节的接口约定 |
| D4a 结账和退送 | 结账页、退单赠送面板、桌台详情、桌台页、今日订单 | `app/src/pages/pay/index.vue`、`components/ItemAdjust.vue`、`components/TableDetail.vue`、`pages/home/index.vue`、`pages/orders/index.vue` | D4-0；真点要等 D1、D3 |
| D4b 报表页 | 出品页、交班页、两版工作台、业绩页、两个新面板 | `app/src/pages/output/index.vue`、`pages/shift/index.vue`、`components/WorkBoss.vue`、`components/WorkStaff.vue`、`components/PerfPanel.vue`，新的 `components/PromoUsageSheet.vue`、`components/RuleSheet.vue` | D4-0；真点要等 D2、D3 |
| D5 店铺后台 | 优惠页、提成页 | `admin-web/src/views/shop/promo/index.vue`、`admin-web/src/views/shop/commission/index.vue`、`admin-web/src/api/bar/index.ts` | 第 4 节的接口约定；真点要等 D2、D3 |

**联调**（D1–D3 都交了之后，一个人做）：全量编译；`bash scripts/restart-backend.sh --build`；`node --test tests/` 连跑两遍；`node scripts/seed-demo.mjs`（演示店的优惠照新的写法建：欢乐时光限 19:00–21:00 的招牌，再加一条只给金汤力的；看 `seed-demo.mjs` 里建优惠的那几行要不要跟着改）；接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **满减"封顶"是 Claude 对"退了酒应收不会反而变多"的做法**（3.0.3）。它的副作用：合计在"门槛 − 减额"到门槛之间时，客人付的固定是"门槛 − 减额"，也就是退了酒以后满减还在部分地减。另一种做法是退单时满减不够了照旧取消，但先在面板上提示"满减会取消，应收从 ¥280 变成 ¥290"，店员确认才退（应收会变多）。两种都能做，改起来只差 `compute` 里一句，开工前最好请用户在这两个里挑一个。
2. **反结账里退已出品那一轮默认算"未出品"**（3.0.6）：为了不让补单、改错的酒被当成出品后退。代价是反结账里真的出品后退的，要店员自己选"已出品"。
3. **送了又退跨班时，后一班的赠送会是负数**（3.0.7）：保证几班加起来只算一次、交了的班不变；交班单上出现"赠送 −1 份"可能看着怪，但很少见。
4. **按杯扣回提成、按"还没被扣掉的"摊退款**（3.0.8）：跟原来的算法在纯按比例退款时一样，个别情况可能差 1 分。A 刚改完的测试数要是红了，逐个核对是不是舍入差。
5. **用的时候存一份优惠的样子**（3.0.2）：让清单第二部分"删改一条优惠时，正在结账的桌照旧按原优惠算"彻底成立。原来"改过的下次加单退单按新规矩算"（4b-24）就不成立了。
6. **老数据**：041 把用着预设优惠的老单挪到 `promo_off`；进行中的老单下一次加单、退单时按"每一轮的时间"重算，比原来"整单都打"的结果可能更少让利，应收会变多一点（只有升级那一刻挂着的单会碰上，演示店才有）。老的退单都当出品前退、老的赠送没有冲抵。
7. **预览是在一个回滚的事务里真做一遍**：会短暂锁住这张单（跟真退单一样），用掉几个自增编号，别的没有影响。要是联调时发现跟 A 的防重复、自动开班有冲突，退回来做成"不预览，只在退完以后写结果"。
8. **B、C 的方案还没有**：第 8 节的假设（岗位勾选存在哪、权限开关叫什么、团购差额落在哪）要等 B、C 的方案出来再对一遍，D 写代码时以 B、C 实际做成的为准。
9. **界面变重了**：结账页多了"确认换"、谁给的、优惠记录、退哪几杯；交班单多一格"优惠"。照 06 的减法：优惠记录收起来，谁给的只在不是自己时写，退哪几杯只在已结清的单上出现，出品后退做成"退单"格里的小字。手机上要看实际效果再收。
10. **错误码尾号 040–049** 是 Claude 定的错开办法，A 用的是 010–016，B、C 要是也挑了 040 段，联调时改编号。

**最没把握的三处**：第 1 条满减封顶是 Claude 对一句话的理解，用户可能更想要"先提示再取消"；第 2 条反结账里出品后退默认"未出品"，是为了接住 A 的补单定的，用户没聊过；第 4 条退款按杯扣回、按"还没被扣掉的"摊，加上 A 的冲红，`BarStatsService` 和 `BarPerfService` 只有都只调 `BarShareService` 才能一分不差，任何一处自己摊都会让工作台和提成表对不上，靠 `fix-d-perf` 第 7 条兜着。
