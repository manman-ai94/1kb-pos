# 整改 B：权限和员工 · 实现方案

> 2026-11-30 Claude 起草，同一天按评审意见改成定稿：16 条意见逐条对过代码和本机库（只读），处理结果见第 11 节；改之前的草稿另存为同目录的 `B-权限和员工-方案-草稿.md`。依据：`文档/05-开发文档.md` 第 3、4 节和第 5 节"过目规矩"那张表（第 1、5、10 条）、"整改计划"B 那一行；`文档/规矩清单-2026-11-29.md` 第一部分第 1、5、10 题，第三、四、七部分里跟 B 有关的条目，第八部分的原话；`文档/03-决策记录.md` 第 102、113、116、120、124 行；`文档/02-系统设计.md` 第 2.2、2.5、2.6、2.9 节和第 3 节"岗位、员工、交班"；`文档/06-设计规范.md`（界面文字照第 1.7 节）；`文档/整改/A-收银和交班-方案.md`（17:40 那一版）；`D-优惠出品业绩-方案.md`（18:17 那一版）、`C-团购项目-方案.md`（18:20）、`E-存酒记账小结-方案.md`（18:12）里跟 B 有关的几处。
> 读代码读的是改动前的备份 `备份/整改前-2026-11-30/代码`（自动测试 123 条那一版）。下面说"现在"指备份里的样子，说"A 之后"指 A 方案做完的样子。B 的代码在 A 做完之后写：B 改的类里凡是 A 也改过的，B 的改动叠在 A 的结果上；A 定下的做法（营业日跟着班走、`hold(动作)`、岗位只补一次、反结账、清台、今日订单按营业日、`/bar/work/mine` 改成本班、操作编号防重复……）一律沿用。
> 这份只写怎么做，不改代码。规矩清单的编号（比如 1f-13）指清单第八部分那一条。凡是 Claude 自己定、用户没定过的做法，标"（Claude 定）"。

## 0. 先说结论

- 岗位上能设的从 6 样变成 10 样：原来的退单、赠送、最多优惠到、退款、交班，加上**每班赠送上限、看营业数、看账和提成、建优惠、后台管理**；原来的"看全店的数"拆掉。老数据：开着"看全店的数"的岗位改成只开"看营业数"，"看账和提成"一律先关（房租工资和全员提成默认只给店主）；名字叫"店长"的岗位顺手开上"后台管理"和"建优惠"（Claude 定）。
- "谁能做什么"仍然只在 `BarPermService` 一处算。凡是问"现在登录的这个人"的，一律从 `current()` 取，平台进店时 `current()` 第一件事就认出来。新加一个"不超过自己"的检查，店长给别人开权限、员工建优惠都用它。
- **赠送上限的数记在员工自己那一行上**：锁住这一行读、当场判断、当场加。不能拿普通查询去加总赠送记录：MySQL 默认的"可重复读"下，事务里第一次普通查询那一刻看到的数就定住了，几张单同时送会一起超（3.0.7）。按净数算：送了又退，额度回来（第四部分"送了又退的只算一次退单"）；为此"退掉的是哪一条赠送""一次退单拆成几条时怎么串起来"这两样记录（D 方案 042 里的 `from_gift`、`ref_id`、`split_of` 三栏）挪到 B 先做，写法照 D 的。D 方案 18:17 那一版写的是"B 按毛数、要不要改请用户定"，B 这里定了净数，D 的 042 要删掉这三栏和三个索引（第 8 节）。
- 底座的事不动底座的代码，在酒吧模块里加三样"外挂"：一个切面（账号名全平台不重名；停用的不占名额，底座的"启用"也查名额）；一个拦截器（平台进店只能看）；一个小拦截器（关掉底座的"导入账号"，它绕开了上面两条规矩）。
- 两个最容易漏的坑：一，店长管员工时要绕开底座的"数据范围"（3.0.4），不然改名、改密码、停用会悄悄不生效；二，员工表的"岗位"那一栏是"总是写"，改员工表别的栏（改密码标记、赠送计数）不能用 `updateById`，不然会把他的岗位清空（3.2 `BarStaffDO`）。
- 平板认法改成看屏幕短边（短边 ≥ 600 算平板，手机横过来不算）；平板上默认店员版，"这台是我自己的"记在这台设备上、按账号分开记。这一条只管界面怎么显示，后端不认设备。
- 首次登录改密码：商家端登录完先进改密码页；店铺后台登录页当场换成"设置新密码"，中途刷新或关掉再开的，由门禁送到单独的 `/shop/password`（不能送回 `/login`：底座模板的守卫会把已登录的人从 `/login` 送回首页，跟我们的门禁来回跳成死循环）。
- 工作量：数据库 4 个脚本；后端改 28 个类、新加 4 个；商家端 18 个文件（新加 2 页、1 个工具）；店铺后台 13 个文件（新加 2 页）；测试新加 6 个文件约 50 条、改 11 个旧文件（其中 2 个照理不用改，跑一遍确认）。按第 9 节拆成 9 个包，地基包先做，其余几包可以同时写。

## 1. 总览：每一条落到哪一节

| # | 要做的 | 规矩编号 | 主要在 |
| --- | --- | --- | --- |
| 1 | 预设优惠按条勾岗位：新建时默认勾上当时所有的岗位；以后新加的岗位不自动加进去；一个都不勾就只有店主能用；没分岗位的人不能用；店主都能用 | 第 1 题（4b-1、1f-补1） | 2（022）、3.0.8、3.2（BarPromoService、BarPromoController）、4、6.3 |
| 2 | 平板默认店员版；认平板改看屏幕短边；老板自己的平板在"我的"里点"这台是我自己的" | 第 5 题（1f-19）；第七部分"吧台公用平板" | 5.1、5.2、5.3 |
| 3 | 赠送每班上限：每人每班各算各的，按原价，不填就是不限；超了送不了；预设送酒不算；店主不受限；送了又退额度回来；赠送面板上显示还能送多少 | 第 10 题（1f-16）；第四部分"送了又退的只算一次退单"（1e-39） | 2（020、023）、3.0.7、3.2（BarAdjustService、BarOrderController）、4、5.4、6.2 |
| 4 | 店长能在后台管酒单、桌台、员工：岗位加"后台管理"开关，只能给别人开不超过自己的权限；后台侧栏写真实的岗位名 | 第三部分（1f-13）；1f-3 | 2（020）、3.0.3、3.0.4、3.2（BarStaffService 等）、6 |
| 5 | 有权限的员工能建优惠：岗位加"建优惠"开关，他建的优惠不能低于他自己的"最多几折" | 第三部分（4b-2）；第七部分"谁能建预设优惠" | 2（020）、3.0.8、6.3 |
| 6 | 店员一键沽清 | 第三部分（1f-14） | 3.0.10、4、5.5 |
| 7 | "看全店的数"拆成"看营业数"和"看账和提成"；房租工资、全员提成默认只给店主；今日订单顶上的合计只给能看营业数的人 | 第四部分（1f-18、4a-11、3b-19、4c-24、1e-40） | 2（020）、3.0.1、3.0.2、3.2（各控制器）、5.3、5.7、6 |
| 8 | "每人卖了多少"收进"业绩和提成"模块：没开通的店，老板工作台、员工页不显示每个人的业绩，店员工作台不显示"我的业绩"，小结不写谁卖得最多；交班单上每个人卖了多少照旧 | 第三部分（1e-41、3b-16） | 3.0.11、3.2（BarWorkController、BarStaffController、BarDigestService）、5.3、6.2 |
| 9 | 员工页"最多优惠到"补 7.5 折、6 折 | 1f-4 | 6.2 |
| 10 | 首次登录改密码（顺带：员工能在"我的"里自己改密码，Claude 定） | 1f-21 | 2（021）、3.0.9、4、5.6、6.5 |
| 11 | 停用前问一句；添加员工默认选权限最少的岗位 | 1f-24、1f-30 | 6.2 |
| 12 | 停用的账号不占名额（底座的启用接口也查） | 1f-补7 | 3.0.5、3.2（BarStaffService） |
| 13 | 平台建店时店主账号名全平台不重名；底座的"导入账号"关掉 | 第三部分（1f-22） | 3.0.5 |
| 14 | 平台进店：先实测现在能做什么，再改成只能看；进店时不对平台账号查角色、不顺手写库 | 1f-20 | 3.0.6、6.1、7.2 |
| 15 | 关掉模块后工作台不再停住；回到工作台重新取权限和开通情况；店主改了权限，员工手机上的按钮也跟着变 | 3a-4、3a-补3、1f-15 | 5.1、5.3 |

不在 B 的（避免两步都做或都不做，这里点名）：别人给的折扣谁能撤（1f-8，D）；删优惠点两下（4b-25，D）；退单时让店员选退收钱的还是送的（1e-3，D：B 只按现在的规矩"先退收钱的，不够再退送的"，把退到的是哪一条赠送记下来）；记账里谁能删别人记的（4a-13，E）；存酒延期、作废谁能做（3a-10，E）。

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，用 B 的号段，按文件名顺序排在 A 的 013–018 之后，`bash 代码/scripts/migrate-db.sh` 执行。没有新表。跟 A 一样：MySQL 的 `ADD COLUMN` 不能重跑，**执行前先 `bash 代码/scripts/backup-db.sh`，先在恢复出来的副本库上试跑**。

| 文件 | 管什么 |
| --- | --- |
| `020_position_perms.sql` | 岗位加五栏；"看全店的数"迁到"看营业数"；叫"店长"的岗位开上后台管理和建优惠 |
| `021_staff_password.sql` | 员工加"下次登录先改密码" |
| `022_promo_positions.sql` | 预设优惠加"哪些岗位能用"；已有的优惠补成当时所有的岗位 |
| `023_gift_quota.sql` | 员工加"这一班送了多少"；退单记录加"退的是哪一条赠送""拆成几条时串到第一条"（D 方案 042 的三栏和三个索引挪到这里）；进行中那一班补数 |

### 2.2 每个脚本的内容

**020_position_perms.sql**

```sql
-- 整改 B：岗位上能设的从 6 样变成 10 样。"看全店的数"拆成"看营业数"和"看账和提成"。
ALTER TABLE `bar_position`
  ADD COLUMN `gift_cap` int NULL COMMENT '每班最多送多少，单位：分。空着是不限（接口上用 giftLimited 表示限不限）。按原价算，每人各算各的，预设优惠送的不算' AFTER `can_gift`,
  ADD COLUMN `can_see_sales` bit(1) NOT NULL DEFAULT b'0' COMMENT '看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单' AFTER `can_shift`,
  ADD COLUMN `can_see_books` bit(1) NOT NULL DEFAULT b'0' COMMENT '看账和提成：记账、房租工资、全员的提成' AFTER `can_see_sales`,
  ADD COLUMN `can_promo` bit(1) NOT NULL DEFAULT b'0' COMMENT '建优惠：建、改、停用、删预设优惠，不能超过自己的权限' AFTER `can_see_books`,
  ADD COLUMN `can_admin` bit(1) NOT NULL DEFAULT b'0' COMMENT '后台管理：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限' AFTER `can_promo`,
  MODIFY COLUMN `can_see_shop` bit(1) NOT NULL DEFAULT b'0' COMMENT '已拆成 can_see_sales 和 can_see_books（2026-11-30），代码不再读写，收尾时删掉';

-- 原来开着"看全店的数"的，只开"看营业数"；"看账和提成"一律先关（房租工资和全员提成默认只给店主）
UPDATE `bar_position` SET `can_see_sales` = `can_see_shop`;
-- 叫"店长"的岗位，照新店自带的样子开上"后台管理"和"建优惠"（Claude 定）
UPDATE `bar_position` SET `can_admin` = b'1', `can_promo` = b'1' WHERE `name` = '店长' AND `deleted` = b'0';
```

`can_see_shop` 这一栏先留着不删：万一要退回去还有原来的数；代码里 `BarPositionDO` 不再映射它（新建的岗位它就是默认 0）。收尾时删。

**021_staff_password.sql**

```sql
ALTER TABLE `bar_staff`
  ADD COLUMN `must_change_pwd` bit(1) NOT NULL DEFAULT b'0' COMMENT '下次登录先改密码：店主或店长建账号、重设密码后是 1，员工自己改过之后是 0' AFTER `position_id`;
```

已经有的员工补 0，不逼着改（Claude 定，理由见 3.0.9）。

**022_promo_positions.sql**

```sql
ALTER TABLE `bar_promo`
  ADD COLUMN `position_ids` json NULL COMMENT '哪些岗位能用：存岗位编号。空着或 [] 是只有店主能用；没分岗位的人一律不能用；店主都能用。新加的岗位不会自动加进来' AFTER `enabled`;

-- 已经有的优惠：补成这家店当时所有的岗位（用户定的"新建时默认全部岗位都勾上"，老优惠照这个补）
UPDATE `bar_promo` p
SET p.`position_ids` = (
  SELECT COALESCE(JSON_ARRAYAGG(pos.`id`), JSON_ARRAY())
  FROM `bar_position` pos
  WHERE pos.`tenant_id` = p.`tenant_id` AND pos.`deleted` = b'0'
)
WHERE p.`deleted` = b'0';
```

为什么存具体的岗位、不存"空着 = 全部（含以后新加的）"：新加的岗位按 1f-29 默认什么都没开；要是"全部"包括以后新加的，店主新建一个什么都没开的"实习生"岗位，这个人马上就能点所有"全部岗位"的优惠，包括"员工价 5 折"这种大折扣（Claude 定，评审提的）。

**023_gift_quota.sql**

```sql
-- 整改 B：赠送每班上限的计数，和"退掉的是哪一条赠送"。
-- 每个人这一班手动送出去、还没被退掉的（按原价），记在他自己那一行上。算额度时锁住这一行读（FOR UPDATE），
-- 读到的一定是最新提交的数。不能拿普通查询去加总赠送记录：MySQL 默认"可重复读"，事务里第一次普通查询之后看到的数就定住了。
ALTER TABLE `bar_staff`
  ADD COLUMN `gift_shift_id` bigint NULL COMMENT '下面这个数是哪一班的；跟进行中的班对不上，就当这一班还没送过' AFTER `must_change_pwd`,
  ADD COLUMN `gift_used` int NOT NULL DEFAULT 0 COMMENT '这一班手动送出去、还没被退掉的，按原价，单位：分。预设优惠送的不算，店主不记' AFTER `gift_shift_id`;

-- 退单退到送出去的那几份时，记下退的是哪一条赠送；一次退单拆成几条时，第二条起串到第一条
-- （D 方案 042 原来要加的这三栏、三个索引，挪到 B 先加，名字和意思照 D 的）
ALTER TABLE `bar_order_adjust`
  ADD COLUMN `from_gift` bit(1) NOT NULL DEFAULT b'0' COMMENT '退单退掉的是送出去的那几份' AFTER `promo_id`,
  ADD COLUMN `ref_id` bigint NULL COMMENT '退掉的是送出去的：退的是哪一条赠送记录' AFTER `from_gift`,
  ADD COLUMN `split_of` bigint NULL COMMENT '一次退单拆成了几条：第二条起记第一条的编号；第一条和没拆的是空' AFTER `ref_id`,
  ADD KEY `idx_tenant_ref` (`tenant_id`, `ref_id`),
  ADD KEY `idx_tenant_item` (`tenant_id`, `item_id`),
  ADD KEY `idx_tenant_split` (`tenant_id`, `split_of`);

-- 进行中的那一班：每个人已经手动送出去的补进计数。老的"送了又退"分不出退的是哪一条，照送出去的算（Claude 定）
UPDATE `bar_staff` s
JOIN (
  SELECT a.`tenant_id`, a.`operated_by`, a.`shift_id`, SUM(a.`amount`) AS used
  FROM `bar_order_adjust` a
  JOIN `bar_shift` sh ON sh.`id` = a.`shift_id` AND sh.`status` = 0 AND sh.`deleted` = b'0'
  WHERE a.`type` = 2 AND a.`promo_id` IS NULL AND a.`deleted` = b'0'
  GROUP BY a.`tenant_id`, a.`operated_by`, a.`shift_id`
) g ON g.`tenant_id` = s.`tenant_id` AND g.`operated_by` = s.`user_id`
SET s.`gift_shift_id` = g.`shift_id`, s.`gift_used` = g.used
WHERE s.`deleted` = b'0';
```

老的退单都当"退的是收钱的"（`from_gift = 0`），跟 D 方案对老数据的说法一致。店主一般没有 `bar_staff` 那一行，补不到他头上（店主本来就不记）。

### 2.3 老数据补完以后的样子

- 演示店二楼酒馆：店长岗位（现在没人在上面）是 退单、赠送、7 折、退款、交班、看营业数、建优惠、后台管理 开，看账和提成 关，每班赠送不限；调酒师（小周）、服务员（阿杰）原来就没开"看全店的数"，两个新开关都是关。五条演示优惠都补成店长、调酒师、服务员三个岗位能用。
- 演示店开着的那一班（A 补成 11-29 的那一班）：小周、阿杰这一班手动送出去的补进了计数；交掉之后新的一班从 0 算。
- 小周、阿杰下次登录不会被要求改密码，`代码/本机测试账号.md` 里的密码照样能用。
- 顺手查一遍有没有已经重名的账号（只看，不改）：`SELECT username, COUNT(*) c FROM system_users WHERE deleted = 0 GROUP BY username HAVING c > 1;`。以前跑测试留下的"same……"那种（bar-login 测试故意建的同名账号，在已经删掉的测试店里）会列出来，不影响什么；真店的重名要报给用户。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 岗位的十样、新店自带的三个岗位

| 能设的（界面上的名字） | 栏 | 管什么 | 新店自带的店长 | 调酒师、服务员 |
| --- | --- | --- | --- | --- |
| 退单 | `can_void` | 同现在 | 开 | 关 |
| 赠送 | `can_gift` | 同现在 | 开 | 关 |
| 每班赠送 | `gift_cap` | 每班最多送多少，空着不限（3.0.7） | 不限 | 不限（赠送没开，用不上） |
| 最多优惠到 | `discount_floor` | 同现在；员工页下拉补 7.5 折、6 折 | 7 折 | 不能优惠 |
| 退款 | `can_refund` | 同现在；A 之后反结账也看它 | 开 | 关 |
| 交班 | `can_shift` | A 之后：看这一班的账、交班、按编号取进行中的班；开班和现金支出人人能做 | 开 | 关 |
| 看营业数 | `can_see_sales` | 见 3.0.2 | 开 | 关 |
| 看账和提成 | `can_see_books` | 见 3.0.2 | 关 | 关 |
| 建优惠 | `can_promo` | 见 3.0.8 | 开 | 关 |
| 后台管理 | `can_admin` | 见 3.0.3 | 开 | 关 |

- 下文说"管后台的人"，就是岗位开了"后台管理"的人。界面上一律写"后台管理"（06 第 1.7 节：用现成的词，Claude 定）。
- 店主不属于任何岗位，十样全开、不限、不受上限（同现在）。
- 新店自带的三个岗位在 A 之后由 `BarShopSettingService.seedPositionsOnce` 只补一次；B 只改补进去的样子（上表）。店长默认关"看账和提成"、开"后台管理"和"建优惠"是 Claude 定的：照用户定的"房租工资只给店主"和"店铺后台给老板、店长用"（05 第 3 节）推出来的。
- 店主自己新加的岗位照旧全关（1f-29 照现在）；新加的岗位也不在任何预设优惠里（3.0.8）。

#### 3.0.2 "看营业数""看账和提成"各管什么

| 东西 | 现在 | 改成 |
| --- | --- | --- |
| 老板版工作台：实收、走势、收款方式、单数、送退款那一行 | 看全店的数 | 看营业数 |
| 老板版工作台：店员业绩 | 看全店的数 | 看营业数，而且店里开通了业绩和提成 |
| 老板版工作台：今日支出、今日结余 | 看全店的数 + 开通记账 | 看账和提成 + 开通记账 |
| 出品统计 | 看全店的数 | 看营业数 |
| 每日小结 | 看全店的数 | 看营业数；其中"花了多少、净剩还是亏""哪一类开销比平时高"两句只给看账和提成的人；"谁卖得最多"要开通业绩和提成 |
| 记账（三个数、每一笔开销） | 看全店的数 | 看账和提成 |
| 记账里删别人记的 | 看全店的数 | 看账和提成（E 再改成只有店主） |
| 业绩排行（今天、本周、本月） | 看全店的数 | 看营业数；排行里的提成数只给看账和提成的人（没有就回空）（Claude 定） |
| 月度提成表、导出 | 看全店的数 | 看账和提成 |
| 提成规则页每款酒的"本月售出""本月提成" | 看全店的数 | 售出：看营业数；提成：看账和提成 |
| 员工页（后台）的本月业绩、本月提成 | 店主 | 本月业绩：看营业数 + 开通；本月提成：看账和提成 + 开通 |
| 优惠页（后台）每条优惠"本月用了几次、让了多少" | 店主 | 店主或看营业数；只开了建优惠的人回空（评审提的） |
| 以前的交班单、交班记录 | 交班或看全店的数 | 交班或看营业数 |
| 今日订单顶上的合计 | 人人 | 看营业数（商家端不显示，见 5.7） |
| 今日订单里的退送、退款明细（A 新加的 `day-log`） | A：人人 | 交班或看营业数（A 方案第 4.1 节留给 B 收紧的，Claude 定成跟交班记录同一个门） |
| 店员工作台的"我的业绩"、提成 | 人人（提成要开通） | 开通了业绩和提成才有（3.0.11） |

- **今日订单的合计只是界面上不显示**（Claude 定，写进完成记录）：每一行的金额照旧给所有人（收银找单、退款、反结账、回答客人"刚才付了多少"都要用，单子详情里本来也看得到），把行加起来还是算得出合计。这一条防的是"一眼看到全店今天收了多少"，不是防有心人去一行行加。真要拦，得连单子详情、结账页一起改，牵动收银，不值得。
- 平板上默认店员版（5.2）只决定界面上显示哪一版，后端照样按人给数；所以上表都是"这个人能不能看"，跟在哪台设备上无关。

#### 3.0.3 管后台，和"只能给别人开不超过自己的"

**管后台能做的**：酒单（分类增改删、商品增改删和改价、在售/沽清/下架）、桌台（区域、桌台、批量加、启用停用）、员工和岗位。**不包括**：门店设置（A，只有店主）、改备用金（A，只有店主）、提成规则、房租工资（只有店主）、模块开关（平台）。

**"不超过自己"怎么算**（`BarPermService.within(我, 岗位)`，只有一处）：

1. 我是店主：一律不超过。
2. 八个开关（退单、赠送、退款、交班、看营业数、看账和提成、建优惠、后台管理）：岗位开着的，我也得开着。
3. 最多优惠到：岗位的数不能比我小（数小就是优惠深）。我是"不限"就不管。
4. 每班赠送：岗位开了赠送时，我不限额就不管；我限额的话，岗位也必须限额，而且额度不比我的大。

**用在哪**：

| 操作 | 店主 | 管后台的人 |
| --- | --- | --- |
| 看员工名单、岗位表 | 能 | 能 |
| 新加岗位 | 能 | 新岗位不超过自己 |
| 改岗位（名字、开关） | 能 | 这个岗位现在不超过自己、改完也不超过自己，而且不是自己所在的岗位（1f 定的"店长也改不了自己的权限"） |
| 删岗位 | 能（没人的） | 不超过自己、不是自己的岗位、没人 |
| 加员工 | 能 | 分到的岗位不超过自己（可以跟自己同一个岗位） |
| 改员工（名字、手机号、岗位、重设密码） | 能 | 对方不是店主、不是自己；对方现在的岗位不超过自己；换去的岗位也不超过自己 |
| 停用、启用 | 能（店主自己不行，同现在） | 同上一行 |

- 管后台的人在员工页改不了自己（名字、手机号、密码都不行，自己的密码在"我的"里改）（Claude 定）。同岗位的人互相能改（"不超过"包括一样大）（Claude 定）。
- 没分岗位的员工（用底座接口直接建出来的）当成什么都没开，管后台的人能给他分岗位。
- 岗位表、员工名单每一行回两个标记给界面用：岗位 `editable`（能改开关、改名、删）和 `assignable`（能把人分进来）；员工 `editable`。平台进店（只读）时这几个标记一律是假。界面按它变灰，后端照样拦。

#### 3.0.4 底座的"数据范围"：店长改员工要绕开

- 底座给每个账号算"能看到哪些人"：没有任何底座角色的账号只能看到、改到自己（`PermissionServiceImpl.getDeptDataPermission`：角色为空就 `self = true`；`system_users` 表按这个过滤）。店主有底座的 `tenant_admin` 角色，范围是全部，所以现在没出问题。
- 我们在员工页建的员工都没有底座角色。店长调底座的用户接口时：查别人查不到（底座的 `updateUserPassword`、`updateUserStatus` 会先按编号查人，查不到就报"用户不存在"），改别人改不到（`updateById` 被加上"只能改自己"的条件，0 行，**不报错**），查手机号重复只查得到自己（重复的号会悄悄存进去），连底座建账号时的名额计数也只数到他自己（名额检查形同虚设）。
- 所以 `BarStaffService` 里调底座的地方一律包在 `DataPermissionUtils.executeIgnore(...)` 里：`userMapper.updateById`、`userMapper.selectByMobile`、`userService.createUser`、`userService.updateUserPassword(id, 密码)`、`userService.updateUserStatus`、在职账号计数；`getUserList`、`requireStaff` 现在已经包了。谁能改谁，由 3.0.3 的检查管。只看本店的那道条件（店铺编号）是另一套，不受影响，别家店照样碰不到。
- 测试里每个"店长改员工"的动作，都要回头查一遍数据真的变了（7.2 的 `fix-b-manager`），不能只看接口回了成功；手机号重复要专门测一条（`fix-b-manager` ⑩）。

#### 3.0.5 账号名全平台不重名、停用的不占名额：在酒吧模块里加一个切面，再关掉底座的"导入账号"

为什么用切面：店主账号是平台建店时底座的 `TenantServiceImpl.createTenant` 里顺手建的，员工页之外还有底座的 `/system/user/create`、`/system/user/update-status`（测试在用；11-30 只读查过本机库，店铺用的"普通套餐"111 里有 `system:user:create`、`system:user:update`，`update-status` 用的就是 `update` 这一项），这些都不经过我们的代码。按规矩不改底座业务代码，就在酒吧模块里用 Spring 的切面（`@Aspect`，底座本身也在用，比如 `TenantIgnoreAspect`）在底座的方法前后加检查。底座的服务都是从别的类注入进来调用的（`TenantServiceImpl` 调 `userService.createUser`、`AdminUserServiceImpl` 调 `tenantService.handleTenantInfo`、我们的 `BarStaffService` 调 `userService`），所以都会经过切面。

新类 `framework/BarAccountRules`（`@Aspect @Component`），六处：

| 切在哪 | 做什么 |
| --- | --- |
| `TenantService.createTenant(TenantSaveReqVO)` 之前 | 查 `username` 在所有店里有没有人用；有就报 `STAFF_USERNAME_TAKEN`。在建店之前就拦，店、角色都还没建 |
| `AdminUserService.createUser(UserSaveReqVO)` 之前 | 同上。管住员工页、底座的建用户接口、建店时建店主这三条路 |
| `AdminUserService.updateUser(UserSaveReqVO)` 之前 | 账号名改成别人在用的（不算他自己）就报错。底座的用户管理能改账号名，员工页不能 |
| `AdminUserService.registerUser(AuthRegisterReqVO)` 之前 | 同 `createUser`（底座的自助注册默认关着，顺手兜住） |
| `AdminUserService.updateUserStatus(Long, Integer)` 之前 | 要启用（状态 0）的这个人现在是停用的：按这家店的在职账号数查名额，已经到了上限就报 `STAFF_QUOTA_FULL`。底座原来启用时不查名额，因为以前停用的也占名额、启用不改变总数；B 让停用的不占名额以后，启用就会多占一个。员工页的启用、底座的 `/system/user/update-status` 都走这里 |
| `TenantService.handleTenantInfo(TenantInfoHandler)` 外面包一层 | 把交给底座名额检查的那家店抄一份，`accountCount` 加上这家店已停用的账号数，再交给底座原来的检查。效果就是建账号时停用的不占名额 |

再加一个小拦截器 `framework/BarBaseApiGuard`（挂在 `/admin-api/system/user/import` 上，谁调都报 `ACCOUNT_IMPORT_OFF`"不支持批量导入账号"，平台也一样，Claude 定）：底座的"导入用户"（`importUserList`）不走 `createUser`，直接插表，既不查全平台重名，也不查名额；开了"允许更新"还能把停用的人改回启用。我们的界面用不到它，店铺套餐里却有这一项权限（11-30 查过：普通套餐里有 `system:user:import`）。放在拦截器上而不切服务，是因为它在解析上传的表格之前就拦下，测试也不用造一个表格文件。

- "有没有人用"：`TenantUtils.executeIgnore` + `DataPermissionUtils.executeIgnore` 里 `userMapper.selectCount(username = ?, id != 自己)`。底座的"删除"是打标记，删掉的账号不算；停用的、已删掉的店里的账号照样算（删掉的店里的账号名也不能再用，Claude 定，宁可严）。数据库的排序规则不分大小写，`XiaoZhou` 和 `xiaozhou` 算重名，跟底座登录时的查法一致。
- 在职账号数、停用账号数都在 `DataPermissionUtils.executeIgnore` 里数（不然店长只数得到自己），按这次请求的店铺。
- `BarStaffService.createStaff` 里现在那段"账号名全平台唯一"的检查删掉，统一交给切面（一处）。错误码沿用 `STAFF_USERNAME_TAKEN`（1_100_007_007，"这个账号名已经有人用了，换一个"）。
- 名额那一处为什么能这样包：底座里 `handleTenantInfo` 只在两处用，`createUser` 和 `registerUser`，都是"账号数到了上限就不让建"（查过 `AdminUserServiceImpl` 第 108、140 行，全底座只有这两处）。以后换底座版本要再查一遍（第 10 节）。
- `BarStaffService.createStaff` 自己先查一遍在职账号数（停用的不算），满了报 `STAFF_QUOTA_FULL`"在职账号已满 20 个"，免得店主看到底座的原话"超过租户最大租户配额"。启用时不用自己再查，切面那一处会报同一个错。
- 名额是先查后建，没加锁：同一家店两个人在同一瞬间加人，可能多出一个。不加锁，测试也不写并发的断言（Claude 定；评审提的）。
- 同时建同名账号（两家店在同一瞬间建同一个名字）理论上能都建成：先查后建，中间没锁。不加全平台的唯一索引，因为那要改底座的表，而且删掉的账号会一直占着名字（Claude 定）。真碰上了，登录时会提示填店铺名（现在就有这条路），不会登错店。

#### 3.0.6 平台进店只能看

**现在能做什么**（查代码得出的，**还没实测**，动手前先实测，见下面第 6 步）：

- 底座有"平台切换进某家店"的功能：平台账号请求时带 `visit-tenant-id` 头，`TenantVisitContextInterceptor` 先按平台那家查一次有没有"租户切换"权限，再把这次请求的店铺换成那家店，并在登录信息上记 `visitTenantId`。这时底座的 `SecurityFrameworkUtils.skipPermissionCheck()` 为真，`@ss.hasAnyRoles`、`@ss.hasPermission` 一律放行。
- 所以凡是只靠 `@PreAuthorize(BarRoles.CAN_MANAGE)` 拦的都能做：改酒单改价、桌台、加员工改密码停用、改岗位权限、预设优惠、提成规则、房租工资、存酒延期作废；底座的接口也一样（比如 `/system/user/create` 能直接在店里建账号，绕开我们的岗位和账号规矩）。
- 不看权限的也都能做：开台、点单、出品、换桌、并台、收现金和团购券、出码、存酒取酒、记一笔。
- 走 `BarPermService` 的做不了：对平台账号查角色时，"这个人有哪些角色"这一项缓存是全平台共用的，查得到；但角色本身按那家店去查（角色的缓存按店分开，查的时候也按那家店过滤），查不到，所以他在那家店既不是店主，也没有岗位，退单、赠送、打折、退款、交班、看全店的数都被拦。
- `/bar/shop/me` 会报错：按那家店去查平台账号查不到，`user.getNickname()` 空指针。

**改成**：

1. 新类 `framework/BarVisitGuard`（`HandlerInterceptor`）+ `framework/BarWebConfig`（`WebMvcConfigurer`，把它挂在所有 `/admin-api/**` 上，跳过 `yudao.tenant.ignore-visit-urls` 里那几条，也就是登录和个人资料；`BarBaseApiGuard` 也在这里挂）。请求有登录人、带了 `visit-tenant-id` 而且跟登录人自己的店不一样、方法不是 GET/HEAD/OPTIONS，就抛 `PLATFORM_VIEW_ONLY`"平台进店只能看，不能改"。酒吧的接口和底座的接口一起管住（PUT、DELETE 也算改）。直接读请求头，不依赖它跟底座拦截器谁先谁后。
   - 顺带兜一道防串店（Claude 定）：带了别家店的 `visit-tenant-id`、而登录人不是平台那家的账号（登录人的店铺编号不是平台的 1，跟 `BarAuthController.PLATFORM_TENANT_ID` 同一个数），不管看还是改一律拒绝（同一个错误码）。现在底座已经会拒绝（要有"租户切换"这一项权限，2026-11-30 查过本机库，店铺用的"普通套餐"里没有这一项），这一道是防以后有人把它加进套餐。
2. `BarPermService.visiting()`：登录信息上的 `visitTenantId` 不为空、跟登录人自己的店不一样（底座的进店拦截器在进到控制器之前就设好了）。**`current()` 第一件事就是判断 `visiting()`，是就直接回 `Perms.platformView()`，不再对登录人调 `isOwner`、`of`、`hasAnyRoles`**：进店时这几样对平台账号查的是那家店，答案是错的。`platformView()` = `all()` 加 `readOnly`、岗位名"平台"：只给店主看的也看得到。
   - 凡是问"现在登录的这个人"的方法（`requireVoid`…`requireSeeBooks`、`requireDiscount`、`canAdmin`、`canUsePromo`、A 加的 `requireOwner`、`requireReopen`）都从 `current()` 取，不拿登录人的编号去调 `isOwner`。A 写的 `requireOwner` 要是按 `isOwner(登录人)` 查的，B 在地基包里改成读 `current().isOwner()`，这样 A、E 用 `requireOwner` 拦的查看接口，平台进店照样能看。`isOwner(某人)` 以后只用来问"店里的某个员工是不是店主"。
   - 改的接口反正在第 1 步就被拦了，这里放开只是为了"能看"。
3. `/bar/shop/me`：一进来先判断 `visiting()`。是：`platform = true`、`owner = false`、`readOnly = true`，名字用 `TenantUtils.executeIgnore` + `DataPermissionUtils.executeIgnore` 去查（不按那家店过滤），`perms` 用 `platformView()`，`modules` 是这家店开的；整个过程不调 `hasAnyRoles`。不是：照现在（A 加的 `bizDate` 照留）。
4. **进店时不顺手写库**：A 之后 `BarStaffService.getPositionList()` 里的 `seedPositionsOnce`（GET 岗位表、GET 优惠的岗位选项都会走到）在 `visiting()` 时跳过，只读现有的；新店还没补过岗位的，平台看到的岗位表是空的（Claude 定）。A 定稿里门店设置的 `get()`、`fixedFloat()` 已经是只读、不插行（A 方案 3.0.6），不用管。别的查看接口查过，没有顺手写库的。
5. 店铺后台碰上 `readOnly`：每一页都能进、所有改的按钮都不显示，侧栏写"平台 · 只读"（6.1）。
6. **先实测**：写 `代码/scripts/probe-visit.mjs`（建一家测试店，用平台账号带 `visit-tenant-id` 挨个调一遍下面这些接口，打印每一个回的代码和字，最后删店），在写第 1 步之前对着 A 做完的后端跑一次，结果原样写进 05 的 B 完成记录。要是跟上面查代码的结论不一样，先停下来看为什么，再定拦法。要调的：GET `/bar/shop/me`、`/bar/category/list`、`/bar/staff/list`、`/bar/staff/position-list`、`/bar/work/boss`；写 `/bar/category/create`、`/bar/product/create`、`/bar/table/create`、`/bar/staff/position-create`、`/bar/staff/create`、`/system/user/create`、`/bar/order/open`、`/bar/order/place`、`/bar/pay/pay`（现金）、`/bar/pay/discount`、`/bar/order/gift-item`、`/bar/promo/create`、`/bar/perf/rule-save`、`/bar/ledger/fixed-save`、`/bar/shift/open`、`/bar/wine/store`。
- 平台在底座的页面里选了"访问某家店"以后，平台自己的写操作（建店、开模块）也会被拦，要先退出访问。这正是"进店只能看"的意思；平台后台（第 5 批）做"进店看看"时照这个来。
- 角色缓存（评审提的）：担心进店时对平台账号查角色，会把"没有角色"按用户编号缓存下来，平台账号回到自己的页面也没权限。照本机底座的代码看，现在不会发生：底座的进店拦截器在切到那家店之前，先按平台那家查一次"能不能切换"，把"这个人有哪些角色"缓存成对的；角色本身的缓存按店分开，查不到的不存（`unless = "#result == null"`）。第 2、3 步照样要做，理由是进店时查出来的答案不对；`fix-b-visit` ⑥ 留一条守门的测试，防以后底座或我们的代码改了顺序。

#### 3.0.7 赠送每班上限

- **存在哪**：上限在岗位上，`bar_position.gift_cap`，单位分，空着是不限；岗位开了赠送才有用。接口上用 `giftLimited`（限不限）加 `giftCap`（限的话多少）两个字段，都必填（3.2 `PositionVO`）。员工页按元填，0 不收，最多 10 万元（Claude 定）。
- **管谁**：手动赠送（`/bar/order/gift-item`），包括反结账中的单上送的。**不管**：预设优惠送的（`giftItemByPromo`，用户定的"另有第 1 条的岗位勾选管着"）、店主。
- **怎么数（按净数）**：这一班里我手动送出去、到现在还没被退掉的，按原价（赠送记录上记的金额，用户定的"按送出去的酒的价钱算"）。送了又退，额度回来（第四部分"送了又退的只算一次退单"：那杯不再算赠送，也就不占额度）。送在上一班、退在这一班：这一班的额度不变（上一班的事，Claude 定）。新的一班从 0 算。
- **数存在员工自己那一行上**（`bar_staff.gift_shift_id`、`gift_used`，023）。为什么不现场去加总赠送记录：MySQL 默认"可重复读"，一个事务里第一次普通查询那一刻看到的数就定住了。`adjust` 里锁单之后马上就有普通查询（`requireNoPending`、读明细、A 的 `hold()` 第一步那句普通读），之后再去排队锁员工行，拿到锁以后用普通查询加总，看不到排在前面的那个人刚提交的赠送：5 张单同时各送一杯 68、上限 200，5 次都会成功。锁住员工行读（`FOR UPDATE`）读到的是最新提交的数，当场判断、当场加，就不会超。这跟 1e 测出来的"先读再锁，六个人同时退款成功四次"是同一类坑。也不用"加锁读去加总赠送记录"（`FOR SHARE`）那个办法：它要借 `idx_tenant_shift` 把这一班的退送记录连同后面的间隙一起锁住，两个人同时各送一杯，会各自拿着间隙锁再各自插记录，互相等，被数据库判死锁（Claude 定，评审给的两个办法里选了第一个）。
- **送的时候**（`BarAdjustService.adjust`，赠送、`promoId` 为空、做的人不是店主）：锁单 → A 的操作编号 → 读明细 → `held = hold("赠送")` → `takeGiftQuota(我, held, 这次的原价)`：按（店铺, 账号）唯一索引 `FOR UPDATE` 锁住自己那一行 → `used = (gift_shift_id == held.id) ? gift_used : 0` → 岗位有上限而且 `used + 这次 > 上限` 就报 `GIFT_CAP_EXCEEDED`，整个事务回滚 → 用 `LambdaUpdateWrapper` 只改这两栏：`gift_shift_id = held.id`、`gift_used = used + 这次` → 写赠送记录。岗位不限额的也照样记（店主中途给他设了上限，这一班已经送的照算）。
- **退单退到送出去的那几份时**（现在的规矩：先退收钱的，不够再退送的，1e-3；D 以后加"让店员选"）：
  - 找是哪一条赠送：这样酒的赠送记录（按 `item_id` 查，用 `idx_tenant_item`），从最近的往前，每条扣掉已经被退过的（退单记录里 `ref_id` 指向它的份数），还剩几份就从它退几份。跟 D 方案 3.0.6 是同一个规则，B 先写成 `reverseGifts(明细, 份数)`，D 复用。
  - 记录：退收钱的那部分一条（`from_gift = 0`）；退送出去的，每碰到一条赠送拆一条（`from_gift = 1`、`ref_id` = 那条赠送、份数、金额 = 单价 × 份数）。份数、金额加起来跟原来一样，工作台、交班单的合计不变。同一次操作用同一个 `operated_at`。
  - 操作编号（照 D 方案 3.0.6"拆成几条时怎么防重复"）：A 的唯一索引不许两条记录同号，所以拆开时 A 的 `request_id` 只写在第一条，后面几条留空、`split_of` 记第一条的编号。A 的"这个编号做过没有"照旧按 `request_id` 查（查到的是第一条），再把 `split_of` 指向它的几条一起取出来比：同一样酒、同是退单、份数加起来一样 → 原样返回；不一样 → `REQUEST_ID_REUSED`（B 改 A 写的那一段；D 再加"同一个 `part`"）。最常见的"点 2 杯送 1 杯、退 2 杯"连点两下也只退一次。
  - 冲回额度：退掉的那条赠送是手动的（`promo_id` 空）、送的人不是店主、而且送在这一班（赠送记录的 `shift_id == held.id`）→ `releaseGiftQuota(送的人, held, 金额)`：锁住送的人那一行，`gift_shift_id` 还是这一班的话 `gift_used` 减掉（不小于 0）。一次退单冲回好几个人的，按账号编号从小到大锁。
  - 为什么这里读这样酒的赠送记录用普通查询没问题：动同一样酒都要先锁它所在的那张单（并台以后酒在新单上，也是先锁新单），锁到之后才有第一次普通查询，所以这样酒以前的退送都看得到。只有"同一个人在好几张单上送了多少"要靠锁员工行。
- **上锁顺序**：订单 → 班次（共享锁）→ 员工行（按账号编号从小到大）。`BarStaffService` 改员工行（换岗位、改密码标记）只锁员工行，不碰订单和班次，不会互相卡死。
- **改员工行的写法**：`BarStaffDO.positionId` 是 `FieldStrategy.ALWAYS`（总是写），拿一个只填了编号和计数的新对象去 `updateById`，会把他的岗位清成空。所以计数一律用 `LambdaUpdateWrapper` 只 `set` 这两栏。
- **赠送面板上的"本班可赠"**：新接口 `GET /bar/order/gift-quota`（`BarAdjustService.giftQuota(userId)`），回 `{cap, used, left, bizDate, overdue}`：普通读进行中的班（不用锁，只是给人看）；没有进行中的班时 `used = 0`、`bizDate` 空；`used` 是计数（班对得上才算）；店主 `cap`、`left` 都是空；不限的 `cap`、`left` 空、`used` 照回；`bizDate` 是这一班的营业日，`overdue` 用 A 的 `BarBizDayService.overdue`（过了第二天早上 6 点还没交班）。
- **忘了交班**：A 只提醒、不自动交班，一班可能跨好几晚，额度也是这几晚合用。赠送面板那行字在 `overdue` 时带上 A 的"11月29日 未交班"（5.4），提醒的是去交班（第 10 节）。

#### 3.0.8 预设优惠按条勾岗位，有权限的员工建优惠

**用**（结账页点一条优惠）：

- `canUsePromo(我, 优惠)` = 我是店主；或者我有岗位，而且优惠的 `position_ids` 里有我的岗位。`position_ids` 空着或者是 `[]` 就只有店主能用。没分岗位的人一律不能用。
- `/bar/promo/usable` 只回这个人能用的（看不到的就不显示，不是变灰，Claude 定：做减法）。
- `/bar/promo/apply` 锁单之后、查优惠之后再查一遍，不能用报 `PROMO_POSITION_DENIED`。
- 用的时候照旧不看他的"最多几折"和"赠送"开关（这就是预设优惠的意思），改成由岗位勾选管。
- 取消优惠（`remove`）谁能做，这一步不动（D 的"别人给的折扣谁能撤"）。

**建、改、停用、删**：

- 谁能做：店主，或者岗位开了"建优惠"的人（还要店里开通了预设优惠）。
- 建优惠的人建的、改出来的优惠不能超过他自己（`promoWithin(我, 优惠)`，店主不管）：
  - 打折（整单或者只对几个分类）：我是"不限"就行；我"不能优惠"就不行；不然折扣不能比我的"最多几折"深（`rate ≥ 我的 discountFloor`）。
  - 满减：同样的门槛，按刚好满额那一刻算：`(满 − 减) × 100 ≥ 满 × 我的 discountFloor`。比如最多 9 折的人能建"满 300 减 30"，不能建"满 100 减 20"。
  - 送一杯：我的岗位能赠送，而且每班赠送不限额（Claude 定）。原因：预设送酒不算在赠送上限里，有上限的人要是能建送酒优惠，就等于给自己开了一条不限额的赠送。
- 改、停用、删一条已有的优惠（包括店主建的）：这条优惠本来就不超过我（不然报 `PROMO_ABOVE_ME`"这条优惠超出了你的权限，只有店主能改"）；改完也不能超过。比如店主建的"老板朋友 5 折"，最多 9 折的人只能看，不能改、不能停、不能删；店主建的"熟客 9 折"，最多 7 折的店长能改、能停、能改勾哪些岗位（Claude 定：跟"后台管理只能给别人开不超过自己的"同一个道理，列进第 10 节请用户过目）。
- **勾岗位**：存具体的岗位编号（022）。
  - 新建时默认勾上当时所有的岗位（用户定的"新建时默认全部岗位都勾上"）：界面上默认选"全部"；接口不传 `positionIds` 也按当时所有的岗位存（老测试、D 的测试不用改）。
  - 以后新加的岗位不会自动加进已有的优惠，要在优惠里勾上（跟 1f-29"新加的岗位默认全关"一致，Claude 定）。
  - 一个都不勾 = 只有店主能用，后台写"仅店主"（Claude 定：店主要一条只有自己能点的优惠，这就是做法）。
  - 改优惠时不传 `positionIds`：原来勾的不变；传 `[]` 才是"仅店主"。
  - 勾的岗位必须是本店现有的（别家店的、删掉的报 `PROMO_POSITION_INVALID`"有的岗位已经不在了，刷新后再试"），去重。岗位后来删了：这条优惠里它的编号不再算；一个都不剩时只有店主能用（Claude 定）。
- 列表（`/bar/promo/list`）每条多回 `positionIds`、`positionText`（勾了本店现有的每一个岗位写"全部岗位"，一个都没有写"仅店主"，不然写"店长、调酒师"）、`editable`。**"本月用了几次、让了多少"（`monthCount`、`monthAmount`）只给店主和能看营业数的人，别人回空**（那是全店的营业数，评审提的）。
- 建优惠的人拿不到员工页的岗位表（那要管后台），所以新加 `GET /bar/promo/position-options`，只回岗位的编号和名字（调 `BarStaffService.getPositionList()`，新店第一次会补出三个岗位；平台进店不补）。

#### 3.0.9 首次登录改密码

- 存在 `bar_staff.must_change_pwd`。店主或管后台的人建账号（`/bar/staff/create`）、给别人重设密码（`/bar/staff/update` 带了新密码）之后是 1；员工自己改过（`/bar/auth/password`）之后是 0。店主在员工页改自己的密码不算重设，不置 1。
- 写法：建账号时 `setPosition` 插那一行就带上 1；重设密码、自己改密码时用 `LambdaUpdateWrapper` 只改这一栏（同 3.0.7"改员工行的写法"那一条：拿新对象 `updateById` 会把岗位清空）。
- 登录（`/bar/auth/login`）和"我是谁"（`/bar/shop/me`）都回 `mustChangePassword`。商家端、店铺后台登录完先进改密码那一步，改完才往下走；商家端每次回到主页、后台每次换页也看一眼"我是谁"，中途关掉应用再打开照样会被带回去（后台带去的是 `/shop/password`，见 6.1）。
- 只在我们自己的两个界面上管，后端的其他接口不拦（Claude 定）。为的是员工的密码只有他自己知道，防的不是攻击；每个请求都查一次数据库不值得。
- 已经有的账号不逼着改（迁移补 0）；平台建店时建的店主账号这一次也不逼（平台知道这个密码，等第 5 批做平台后台建店时一起定）（Claude 定）。
- 自己改密码：`POST /bar/auth/password {oldPassword, newPassword}`。原密码只要求不为空，对不对交给底座去核对（底座建店、建账号允许 4 到 16 位的密码，平台建店时给店主设的 4、5 位密码也得能改）；新密码 6 到 16 位、不能跟原来一样。原密码交给底座的 `updateUserPassword(id, UserProfileUpdatePasswordReqVO)` 去验（它会先核对原密码），底座报原密码不对时换成我们的 `PASSWORD_OLD_WRONG`"原密码不对"。改完不踢掉他别的已登录的设备（Claude 定：都是他自己的）。人人能用，店主也能用。
- 演示数据：`seed-demo.mjs` 新建的员工账号（全新库时的阿杰、新加的店长老王，见 7.4）建完马上用这个人的身份调一次自己改密码，换成一个新的随机密码，写进 `本机测试账号.md`，所以演示账号不会被要求改密码。

#### 3.0.10 店员一键沽清

- 新接口 `POST /bar/product/sold-out {id, soldOut}`：登录了就能做（平台进店时被拦），只在"在售"和"沽清"之间切。`BarCatalogService.setSoldOut`。
- 写法：一句带条件的更新 `UPDATE bar_product SET status = ? WHERE id = ? AND status IN (0, 1)`（店铺条件由底座加）。改到 0 行时再查一次：不存在（含别家店的）报 `PRODUCT_NOT_EXISTS`，已下架报 `PRODUCT_OFF_SHELF`"已下架的酒不能沽清"。不先查再改：店员点沽清的同一刻店长点了下架，先查再改会把"下架"盖回"沽清"，下架的酒又回到点单页（评审提的）。
- 原来的 `PUT /bar/product/update-status`（能下架）改成管后台才能做。
- 不记是谁点的沽清（照现在，Claude 定）。
- 商家端两个入口进同一页（5.5）：店员工作台的快捷按钮"沽清"；点单页右上角的"沽清"。

#### 3.0.11 "每人卖了多少"收进业绩和提成模块

- `/bar/work/mine`（A 之后是"我这一班的业绩"）第一行 `moduleService.require(BarModules.PERF)`：没开通就用不了。
- `/bar/work/boss`：没开通时 `staff` 回空列表。
- `/bar/staff/list`：没开通，或者看的人没有"看营业数"时，`monthAmount` 回空（不算）。
- 小结的"某某卖得最多"：开通了才写。
- 交班单上每个人卖了多少：照旧（用户确认的交班流程）。
- 这几处读的是"开没开通"这个开关（`moduleService.isOn`），没有去调业绩模块的代码（`BarPerfService`），核心照样不依赖模块；`BarDigestService` 现在就是这样读记账、出品的开关的。

### 3.1 新加的类

都在 `代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/` 下。

| 类 | 放哪 | 干什么 |
| --- | --- | --- |
| `BarAccountRules` | `framework/`（新包） | 切面：账号名全平台不重名（建店、建账号、改账号名、注册）；停用的不占名额（建账号、启用）（3.0.5） |
| `BarVisitGuard` | `framework/` | 拦截器：平台进店时除了查看一律拦下（3.0.6） |
| `BarBaseApiGuard` | `framework/` | 拦截器：关掉底座里绕开账号规矩的接口，现在只有"导入用户"（3.0.5） |
| `BarWebConfig` | `framework/` | 把 `BarVisitGuard` 挂到 `/admin-api/**`（跳过底座的 `ignore-visit-urls`），把 `BarBaseApiGuard` 挂到 `/admin-api/system/user/import` |

没有新表，所以没有新的数据对象和 Mapper。

### 3.2 改的类（按类列）

**BarPositionDO**：加 `giftCap`（`@TableField(updateStrategy = FieldStrategy.ALWAYS)`，改成"不限"时要能写回空）、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`；去掉 `canSeeShop`。

**BarStaffDO**：加 `mustChangePwd`、`giftShiftId`、`giftUsed`。类上写明：`positionId` 是总是写的，改别的栏一律用 `LambdaUpdateWrapper` 只 `set` 那几栏，不能拿新对象 `updateById`（会把岗位清空）。

**BarOrderAdjustDO**：加 `fromGift`、`refId`、`splitOf`（023；A 加的 `bizDate`、`requestId` 照留，D 以后再加 `afterMade`、`madeSetBy`、`promoName`）。

**BarPromoDO**：加 `positionIds`（`List<Long>`，`JacksonTypeHandler`，空 = 只有店主）。

**BarRoles**：

- `OWNER = "@ss.hasAnyRoles('tenant_admin', 'super_admin')"`：只有店主。
- `ADMIN = "@barPermService.canAdmin()"`：店主或者管后台的人。
- `CAN_MANAGE`：标 `@Deprecated`，等于 `OWNER`，B 改到的文件都换成 `OWNER`（包括 A 新加的 `/bar/shop/setting-save`）；没改到的（`BarWineController`）先留着，收尾时删。名字容易让人以为是"后台管理"，所以换掉。

**ErrorCodeConstants**：见 3.4。

**BarPermService**

- `Perms` 多 `positionId`、`giftCap`（空 = 不限）、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`readOnly`，去掉 `canSeeShop`；`all()`、`none()`、`of(position)` 跟着改；新 `platformView()`（= `all()` 加 `readOnly`，岗位名"平台"，3.0.6 第 2 步）。
- 新 `visiting()`。`current()`：第一件事判断 `visiting()`，是就回 `platformView()`；不是才 `of(登录人)`。`of(userId)`：同现在，多带岗位编号。
- 新 `requireSeeSales()`（文字"看营业数"）、`requireSeeBooks()`（"看账和提成"）、`requireAdmin()`（"后台管理"）、`requirePromo()`（"建优惠"）、`requireShiftOrSales()`（交班或看营业数，文字"看交班记录"），都抛 `PERM_DENIED`。
- 新 `canAdmin()`：给 `BarRoles.ADMIN` 的 `@PreAuthorize` 用，读 `current()`。
- 新 `within(我, 岗位)`、`requireWithin(我, 岗位)`：3.0.3 的四条，`requireWithin` 按哪一条不满足抛 `PERM_GRANT_SWITCH`、`PERM_GRANT_FLOOR`、`PERM_GRANT_GIFT_CAP`。
- 新 `promoWithin(我, 优惠)`、`requirePromoWithin(我, 优惠, 新建还是改)`：3.0.8 的几条，新建或改出来的超了抛 `PROMO_BEYOND_FLOOR` 或 `PROMO_GIFT_DENIED`，改已有的、而原来那条就超了抛 `PROMO_ABOVE_ME`。
- 新 `canUsePromo(我, 优惠)`。
- A 加的 `requireOwner`、`requireReopen`：意思不动，确认（必要时改成）读 `current()`，不拿登录人编号调 `isOwner`（3.0.6 第 2 步）。
- 地基包里先留一个 `@Deprecated` 的 `requireSeeShop()`（转调 `requireSeeSales`）和 `Perms.isCanSeeShop()`（回 `canSeeSales`），让别的包没改完之前也能编译；联调时删掉，编译报错的地方就是漏改的。

**BarStaffService**

- 新店自带的三个岗位改成 3.0.1 的样子（A 的 `seedPositionsOnce` 里那段）。`getPositionList()`：`visiting()` 时不调 `seedPositionsOnce`，只读（3.0.6 第 4 步）。
- `createPosition`、`updatePosition`、`deletePosition`：加 3.0.3 的检查（`POSITION_IS_MINE`、`POSITION_ABOVE_ME`、`requireWithin`）；`validatePosition` 加赠送额度：限额时 1 分到 10 万元，不限时存空（`GIFT_CAP_INVALID`）。`updatePosition` 照旧 `updateById`，因为控制器保证每个字段都带了（整条覆盖）。
- `createStaff`：查岗位存在 → 不是店主就看分到的岗位是不是不超过自己（`within`），超过报 `POSITION_ABOVE_ME` → 在职账号数（停用的不算，`DataPermissionUtils.executeIgnore`）满了报 `STAFF_QUOTA_FULL` → 删掉账号名全平台唯一那段（交给切面）→ `DataPermissionUtils.executeIgnore` 里调 `userService.createUser` → 分岗位，插那一行时 `must_change_pwd = 1`。
- `updateStaff`：不是店主时对方是店主报 `STAFF_IS_OWNER`、是自己报 `STAFF_SELF_EDIT`、对方现在的岗位超过自己报 `STAFF_ABOVE_ME`、换去的岗位超过自己报 `POSITION_ABOVE_ME`；查手机号重复、改名字手机、改密码都包 `DataPermissionUtils.executeIgnore`；带了新密码而且改的不是自己 → `must_change_pwd = 1`（只改这一栏的写法），并照旧踢下线。
- `updateStaffStatus`：现有的两条（店主停不了、不能停自己）+ 不是店主时对方岗位不超过自己；调底座包 `DataPermissionUtils.executeIgnore`；启用时的名额由切面查（3.0.5），这里不再查一遍。
- 新 `changeOwnPassword(old, new)`、`mustChangePassword(userId)`、`enabledCount()`。
- 新 `positionFlags(我, 岗位)`、`staffEditable(我, 账号, 岗位)`，给控制器拼 `editable`、`assignable` 用；只读时一律假。
- 类开头的注释改（3.3）。

**BarStaffController**

- 类上的 `@PreAuthorize(BarRoles.CAN_MANAGE)` 换成 `BarRoles.ADMIN`。
- `PositionVO`（新建、改都用它）**整条覆盖、所有字段必填**：`name`、`canVoid`、`canGift`、`giftLimited`、`discountFloor`、`canRefund`、`canShift`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin` 都是 `@NotNull`（少一个报"请选……"）；`giftCap`（分）在 `giftLimited` 为真时必填、为假时不管（存空）；去掉 `canSeeShop`（老页面传了也不管）。返回时多 `editable`、`assignable`、`staffCount`。为什么不再"不填当关"：改岗位走 `updateById`，没带的布尔值是"不变"、没带的 `giftCap` 却会被写成空（不限），同一个接口两种意思，写错一次权限就变大（评审提的）。
- `StaffVO`：`monthAmount` 改成可空（3.0.11）；加 `editable`。
- `list`：A 之后按营业日的本月；只在开通了业绩和提成、而且看的人有看营业数时才算业绩。
- `CreateVO` 的密码说明不变（6 到 16 位）。

**BarAuthController**：`login` 回的 `LoginRespVO` 加 `mustChangePassword`（登录成功后在那家店里查 `bar_staff`，店主和平台都是假）；新 `POST /bar/auth/password`（`PasswordVO`：`oldPassword` 不为空、`newPassword` 6 到 16 位）。

**BarShopController**：`me` 多回 `mustChangePassword`、`readOnly`；一进来先判断 `visiting()`，照 3.0.6 第 3 步，不再直接调 `permissionService.hasAnyRoles`；A 加的 `bizDate` 照留；A 加的 `setting-save` 的 `CAN_MANAGE` 换 `OWNER`。

**BarCatalogService**：新 `setSoldOut(id, soldOut)`（带条件的一句更新，3.0.10）。

**BarProductController**：增改删和 `update-status` 换成 `BarRoles.ADMIN`；新 `POST /bar/product/sold-out`。

**BarCategoryController、BarAreaController、BarTableController**：所有写的接口换成 `BarRoles.ADMIN`；查的接口不变（人人能看）。

**BarWorkController**：`mine` 第一行 `moduleService.require(BarModules.PERF)`；`boss` 改 `requireSeeSales()`，没开通业绩和提成时 `staff` 回空列表。

**BarPerfController**：

- `rule`：`monthQuantity` 只在看营业数时回，`monthCommission` 只在看账和提成时回（都是现在"看全店的数"那一处拆开）。
- `rule-save`：`CAN_MANAGE` 换 `OWNER`。
- `board`：`requireSeeSales()`；看的人没有看账和提成时，每一行和合计的 `rateCommission`、`fixedCommission`、`fixedQuantity`、`clawback`、`commission` 回空（`LineVO` 这几栏改成 `Integer` 可空）。
- `month`、`month-export`：`requireSeeBooks()`。
- `mine`：不变（自己的，开通了就能看）。

**BarLedgerController**：`summary`、`entries` 改 `requireSeeBooks()`；`fixed`、`fixed-save` 的 `CAN_MANAGE` 换 `OWNER`。

**BarLedgerService**：`deleteExpense` 里 `isCanSeeShop()` 换 `isCanSeeBooks()`（E 会再改成"别人记的只有店主能删"）。

**BarOutputController**：`requireSeeShop()` 换 `requireSeeSales()`。

**BarDigestController**：同上。

**BarDigestService**：第 2、3 句（花了多少、哪一类开销高）只在开通了记账、**而且看的人有看账和提成**时写；`expense`、`balance` 也只在这时回；第 5 句"谁卖得最多"只在开通了业绩和提成时写。类开头注释跟着改。

**BarShiftController**：`requireView()` 换成 `permService.requireShiftOrSales()`（A 之后它是"交班或看全店的数"）。

**BarOrderController**：A 新加的 `day-log` 加 `permService.requireShiftOrSales()`；新 `GET /bar/order/gift-quota`。

**BarAdjustService**（3.0.7）：

- `adjust` 里手动赠送：`takeGiftQuota(我, held, 原价)`，锁自己那一行、查上限、加计数。
- `adjust` 里退单退到送出去的：`reverseGifts(明细, 份数)` 找到退的是哪几条赠送，拆成几条退单记录（`from_gift`、`ref_id`，第二条起 `split_of`），手动的、这一班送的调 `releaseGiftQuota(送的人, held, 金额)`。
- A 写的"这个操作编号做过没有"：退单查到第一条以后，把 `split_of` 指向它的几条一起取出来，份数加起来再比（3.0.7）。
- 新 `giftQuota(userId)`。注入 `BarStaffMapper`、`BarPositionMapper`、`BarPermService`、A 的 `BarBizDayService`。
- 类开头的注释改（3.3）。

**BarPromoService**：

- `create/update/setEnabled/delete` 里加 3.0.8 的"建优惠的人不能超过自己"（服务自己取 `permService.current()`）；`clean` 多校验 `positionIds`（本店现有的、去重；新建没传就填当时所有的岗位）；`update` 的整条覆盖在传了 `positionIds` 时多写 `position_ids`，没传就不动这一栏。
- `apply`：锁单 → 查优惠 → 停用、时段（A、D 的写法）→ `canUsePromo`，不能用报 `PROMO_POSITION_DENIED`。
- 新 `usableFor(我)`（启用的、我能用的）、`positionText(优惠, 现有的岗位)`。
- 类开头那句"店员用它不看岗位的折扣权限、赠送权限；建和改只有店主能做"改掉（3.3）。

**BarPromoController**：`list/create/update/enable/delete` 的 `@PreAuthorize(CAN_MANAGE)` 去掉，改成第一行 `moduleService.require(PROMO)`、第二行 `permService.requirePromo()`；`list` 的 `monthCount`、`monthAmount` 只在店主或能看营业数时填；`usable` 只回能用的；`PromoVO` 加 `positionIds`、`positionText`、`editable`；`SaveVO` 加 `positionIds`（可以不传）；新 `GET /bar/promo/position-options`。

**配置和脚本**：`scripts/seed-demo.mjs`（3.0.9 和 7.4：新加店长老王、新建的账号自己改一次密码）；新 `scripts/probe-visit.mjs`（3.0.6 第 6 步）。

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarPermService` | 十样能设的各管什么（3.0.1、3.0.2 的两张表压成几句）；"不超过自己"的四条；预设优惠谁能用、建优惠的人不能超过自己；问"现在这个人"一律走 `current()`，平台进店时它第一个认出来、只读；平板默认店员版只是界面，后端按人给数 |
| `BarRoles` | `OWNER` 和 `ADMIN` 各是谁；`CAN_MANAGE` 已作废 |
| `BarStaffService` | 店主和管后台的人分别能管谁（3.0.3 的表）；为什么调底座要绕开数据范围（3.0.4）；账号名和名额交给切面；首次登录改密码什么时候置 1、什么时候清；改员工行不能用 `updateById`（岗位那一栏总是写）；平台进店时不补岗位 |
| `BarAccountRules` | 为什么用切面不改底座；切了哪六处；`handleTenantInfo` 只在两处用、换底座版本要再查；启用为什么也要查名额 |
| `BarVisitGuard` | 平台进店（带 `visit-tenant-id`）只能看；为什么连底座的接口一起拦；平台自己的写操作要先退出访问 |
| `BarBaseApiGuard` | 关了哪个底座接口、为什么（导入用户不查全平台重名、不查名额，我们的界面用不到）；以后发现别的绕开规矩的底座接口，加在这里 |
| `BarAdjustService` | 赠送上限：按人按班、按原价、按净数（送了又退额度回来；上一班送、这一班退不加回）、预设送酒和店主不算；为什么数记在员工行上、锁住读，不能用普通查询加总（可重复读）；退到送出去的那几份时怎么找是哪一条、怎么拆记录、操作编号只写第一条、后面几条用 `split_of` 串起来；上锁顺序 |
| `BarPromoService` | 每条优惠勾哪些岗位能用（存具体岗位，新岗位不自动加入，不勾就是仅店主）；建优惠的人不能超过自己、能改别人建的不超过自己的；送酒优惠要不限额才能建 |
| `BarWorkController`、`BarDigestService` | "每人卖了多少"要开通业绩和提成；小结里账的那两句只给看账和提成的人 |
| `BarCatalogService` | 沽清人人能点（只在在售和沽清之间切，带条件更新），下架要管后台 |

### 3.4 新错误码（`ErrorCodeConstants`）

B 只用 1_100_007_011 到 1_100_007_049（"岗位、权限、员工"那一段），免得跟 A（1_100_004_010 起、1_100_005_010、1_100_008_004 起、1_100_017_000 起）和 C、D、E 撞。跟优惠、商品有关的也放这一段，就是为了不撞。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_007_011 | `PERM_GRANT_SWITCH` | 你自己没有「{}」，不能给别人开 |
| 1_100_007_012 | `PERM_GRANT_FLOOR` | 你自己最多优惠到 {} 折，给别人的不能更低 |
| 1_100_007_013 | `PERM_GRANT_GIFT_CAP` | 你自己每班最多送 {} 元，给别人的不能更多 |
| 1_100_007_014 | `POSITION_IS_MINE` | 不能改自己所在岗位的权限 |
| 1_100_007_015 | `POSITION_ABOVE_ME` | 这个岗位的权限比你大，只有店主能改 |
| 1_100_007_016 | `STAFF_ABOVE_ME` | 这个员工所在岗位的权限比你大，只有店主能改 |
| 1_100_007_017 | `STAFF_SELF_EDIT` | 自己的资料请店主改，密码在"我的"里改 |
| 1_100_007_018 | `STAFF_QUOTA_FULL` | 在职账号已满 {} 个 |
| 1_100_007_019 | `GIFT_CAP_INVALID` | 每班赠送额度 0.01 到 100000 元 |
| 1_100_007_020 | `GIFT_CAP_EXCEEDED` | 超出本班赠送额度，可赠 {} 元 |
| 1_100_007_021 | `PROMO_BEYOND_FLOOR` | 你最多优惠到 {} 折，建的优惠不能更低 |
| 1_100_007_022 | `PROMO_GIFT_DENIED` | 送酒的优惠，要岗位能赠送而且每班不限额才能建 |
| 1_100_007_023 | `PROMO_ABOVE_ME` | 这条优惠超出了你的权限，只有店主能改 |
| 1_100_007_024 | `PROMO_POSITION_DENIED` | 你的岗位不能用这条优惠 |
| 1_100_007_025 | `PROMO_POSITION_INVALID` | 有的岗位已经不在了，刷新后再试 |
| 1_100_007_026 | `PLATFORM_VIEW_ONLY` | 平台进店只能看，不能改 |
| 1_100_007_027 | `PRODUCT_OFF_SHELF` | 已下架的酒不能沽清 |
| 1_100_007_028 | `PASSWORD_OLD_WRONG` | 原密码不对 |
| 1_100_007_029 | `PASSWORD_SAME` | 新密码不能跟原来的一样 |
| 1_100_007_030 | `ACCOUNT_IMPORT_OFF` | 不支持批量导入账号 |

## 4. 接口改动

约定同 A：金额一律是"分"的整数；可空的数回 `null`。"登录了就能"都不包括平台进店（进店时一切写的接口被 `BarVisitGuard` 拦下）。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/product/sold-out` | 登录了就能 | `{id, soldOut}` | `true`。下架的报 `PRODUCT_OFF_SHELF`；别家店的、不存在的报 `PRODUCT_NOT_EXISTS` |
| `GET /bar/order/gift-quota` | 登录了就能 | 无 | `{cap, used, left, bizDate, overdue}`：`cap` 是岗位的每班上限（空 = 不限，店主也是空）；`used` 是这一班我手动送出去、还没被退掉的原价合计；`left = cap − used`（不小于 0；不限时空）；`bizDate` 是进行中那一班的营业日（没班时空）；`overdue` 是那一班过了第二天早上 6 点还没交 |
| `GET /bar/promo/position-options` | 开通了预设优惠，店主或建优惠的人 | 无 | `[{id, name}]`，本店的岗位，按排序 |
| `POST /bar/auth/password` | 登录了就能 | `{oldPassword（不为空）, newPassword（6 到 16 位）}` | `true`；`PASSWORD_OLD_WRONG`、`PASSWORD_SAME` |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `POST /bar/auth/login` | 回的多 `mustChangePassword` |
| `GET /bar/shop/me` | 多 `mustChangePassword`、`readOnly`；`perms` 去掉 `canSeeShop`，多 `positionId`、`giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`readOnly`；平台进店时照 3.0.6 第 3 步 |
| `/bar/staff/*` 全部 | 店主 → 店主或管后台（`BarRoles.ADMIN`），加 3.0.3 的检查 |
| `GET /bar/staff/position-list` | 每个岗位多 `giftLimited`、`giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`editable`、`assignable`；去掉 `canSeeShop`；平台进店时不补岗位 |
| `POST /bar/staff/position-create`、`/position-update` | **所有字段必填、整条覆盖**：`name`、`canVoid`、`canGift`、`giftLimited`、`giftCap`（`giftLimited` 为真时必填，分）、`discountFloor`、`canRefund`、`canShift`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`；少一个报错、什么都不改；`canSeeShop` 不再认（传了也不管） |
| `GET /bar/staff/list` | `monthAmount` 可空（3.0.11）；多 `editable` |
| `POST /bar/staff/create`、`/update`、`/status` | 3.0.3 的检查；名额（停用的不算，启用也查）；建账号和重设密码后要求首次登录改密码；账号名重名由切面报 |
| `POST /bar/category/*`、`/bar/product/*`、`/bar/area/*`、`/bar/table/*` 写的接口（含 PUT、DELETE） | 店主 → 店主或管后台；查的不变 |
| `GET /bar/promo/list` | 店主 → 店主或建优惠的人；多 `positionIds`、`positionText`、`editable`；`monthCount`、`monthAmount` 只给店主和能看营业数的人，别人是空 |
| `POST /bar/promo/create`、`/update`、`/enable`、`/delete` | 店主 → 店主或建优惠的人，加 3.0.8 的检查；入参多 `positionIds`（新建不传 = 当时所有的岗位；改的时候不传 = 不变；`[]` = 仅店主） |
| `GET /bar/promo/usable` | 只回这个人能用的 |
| `POST /bar/promo/apply` | 岗位不在这条优惠里报 `PROMO_POSITION_DENIED` |
| `GET /bar/work/mine` | 要开通业绩和提成 |
| `GET /bar/work/boss` | 看全店的数 → 看营业数；没开通业绩和提成时 `staff` 是空列表 |
| `GET /bar/perf/board` | 看全店的数 → 看营业数；没有看账和提成的人，提成那几栏是空 |
| `GET /bar/perf/month`、`/month-export` | 看全店的数 → 看账和提成 |
| `GET /bar/perf/rule` | `monthQuantity` 要看营业数、`monthCommission` 要看账和提成，没有就是空 |
| `GET /bar/ledger/summary`、`/entries` | 看全店的数 → 看账和提成 |
| `POST /bar/ledger/expense-delete` | "能看全店的数的人谁记的都能删"→"能看账和提成的人"（E 再改） |
| `GET /bar/output/board`、`/bar/digest/get` | 看全店的数 → 看营业数；小结里账的两句、谁卖得最多照 3.0.2 |
| `GET /bar/shift/list`、`/bar/shift/get`（交了的班） | 交班或看全店的数 → 交班或看营业数 |
| `GET /bar/order/day-log` | 登录了就能 → 交班或看营业数 |
| `POST /bar/order/gift-item` | 超了每班上限报 `GIFT_CAP_EXCEEDED` |
| `POST /bar/order/void-item` | 出参不变；退到送出去的那几份时，退单记录拆成几条（份数、金额加起来不变），送的人这一班的额度回来 |
| `POST /bar/shop/setting-save`（A） | `CAN_MANAGE` → `OWNER`，意思不变 |
| 平台进店时所有不是 GET 的 `/admin-api/**` | 报 `PLATFORM_VIEW_ONLY` |
| 底座的 `/system/tenant/create`、`/system/user/create`、`/system/user/update` | 账号名在所有店里重名的报 `STAFF_USERNAME_TAKEN` |
| 底座的 `/system/user/update-status` | 启用时在职账号满了报 `STAFF_QUOTA_FULL` |
| 底座的 `/system/user/import` | 一律报 `ACCOUNT_IMPORT_OFF` |
| 底座建账号时的名额检查 | 停用的账号不算 |

## 5. 商家端改动（`代码/app/src/`）

文字照 06 第 1.7 节：行业现成的词、短语，不写解释性的整句。不用内嵌 svg、不用 Transition、不用 `uni.showModal`；要确认的做"点两下"。三端一份代码：认平板只用 `uni.getSystemInfoSync()` 里三端都有的 `screenWidth`、`screenHeight`、`windowWidth`、`windowHeight`，不用某一端才有的设备类型字段。

### 5.1 共用的

- **新 `utils/device.ts`**：
  - `device`（响应式）：`pad`（是不是平板）、`wide`（排成平板的样子）、`top`（状态栏留的高度）。
  - `measure()`：`pad = 屏幕短边（screenWidth 和 screenHeight 里小的那个）≥ 600`；`wide = pad 而且 窗口是横的 而且 窗口宽 ≥ 900`；`top` 同现在。各页现在各写一份的 `measure()` 都换成调它。
  - `isOwnDevice(shopId, userId)`、`setOwnDevice(shopId, userId, on)`：存在这台设备的本地存储里，键 `barpos-own-device`，值是 `{"店铺编号:账号编号": true}`。退出登录不清（它是这台设备的事）；换一个人登录不沿用（按账号记）。
- **`utils/session.ts`**：
  - `Perms` 跟着 4.2 改（去掉 `canSeeShop`）。`me` 多 `mustChangePassword`、`readOnly`、`ownDevice`。
  - 分开两件事：`setSession`（新登录：照旧把 `me.loaded` 置假，免得看到上一个人的版面）和新的 `setTokens`（凭证续期：只换存着的凭证，不动 `me`）。修 3a-4 里"凭证续上那一刻工作台整块变空"。
  - 新 `view`（计算出来的）：`ownOrPhone = !device.pad 或 me.ownDevice`；`view.sales = ownOrPhone 而且 能看营业数`；`view.books = ownOrPhone 而且 能看账和提成`。界面上所有"老板版"的东西都看 `view`，不直接看 `perms`。
  - 新 `markStale()`：过 300 毫秒重取一次"我是谁"（几个请求同时报也只取一次），两次重取之间至少隔 5 秒（Claude 定）；由 `api/bar.ts` 注册具体怎么取（避免 `request.ts` 和 `api/bar.ts` 互相引用）。
  - 新 `pendingPassword`：刚登录时填的密码，只放内存，首次改密码那一页用，改完就清。
- **`utils/request.ts`**：续期改调 `setTokens`；回的是业务错误（`code` 不是 0、也不是 401）时一律调 `markStale()`，请求的是 `/bar/shop/me` 自己的除外（免得取"我是谁"出错又去取）。不再只认 `PERM_DENIED`、`MODULE_OFF` 两个码：折扣深度被调了（`PERM_DISCOUNT_FLOOR`）、A 的 `OWNER_ONLY`、`REOPEN_DENIED`、`REOPEN_OWNER_ONLY`、B 的 `PROMO_POSITION_DENIED`、`GIFT_CAP_EXCEEDED` 这些也说明权限变了，一个个列会漏（评审提的）。店主刚关掉某人的权限、平台刚关掉某个模块时，界面在下一次碰壁后自己更新（1f-15、3a-4）。
- **`api/bar.ts`**：类型跟着第 4 节改；新 `soldOut(id, soldOut)`、`getGiftQuota()`、`changePassword(old, new)`、常量 `MODULE_OFF`、`PERM_DENIED`；`loadMe()` 取完顺手 `me.ownDevice = isOwnDevice(...)`；`login()` 回 `mustChangePassword`。

### 5.2 认平板、"这台是我自己的"

- 平板（屏幕短边 ≥ 600）上一律先进店员版：工作台是店员版；导航没有"记账""业绩"；今日订单不显示合计；出品页没有入口（入口在老板版工作台上）。照样能按岗位退款、交班、反结账、看交班单（这些看 `perms`，不看 `view`）。
- 手机横过来：短边还是手机的宽度，不算平板，界面照手机排。
- "我的"里，平板上、而且这个人能看营业数或者看账和提成时，多一行"这台是我自己的"和一个开关。打开就换成老板版（导航、工作台跟着变），关掉换回去。手机上没有这一行。
- 店主也一样：在吧台平板上默认是店员版（用户定的"平板一律先进店员版"）。
- 电脑浏览器打开网页版也算平板（屏幕大）。本机测试时用浏览器的手机尺寸模拟，或者在"我的"里打开这个开关。

### 5.3 主页面和工作台（`pages/home/index.vue`、`components/WorkStaff.vue`、`components/WorkBoss.vue`）

- 导航：记账 = 开通了记账而且 `view.books`；业绩 = 开通了业绩和提成而且 `view.sales`；存酒同现在。当前选中的那一项从导航里消失了（模块被关、权限被关、关掉了"这台是我自己的"），自动回到工作台。
- 工作台：`view.sales` 是老板版，不然是店员版（现在看的是 `perms.canSeeShop`）。
- **工作台不再停住**（3a-补3）：
  - 回到工作台（点导航回来、页面重新显示）时先重取一次"我是谁"，再取工作台的数；每 15 秒的轮询不重取。
  - 工作台的每一样数各取各的（存酒到期、老板看板、出品、记账、待出品、我的业绩、提成），一样出错不影响别的样；出错的那一样留着上一次的数。
  - 哪一样报"还没开通"，就把这个模块从本地的开通名单里拿掉、马上 `markStale()`，入口当场消失，不用退出重进。
  - 点"出品"之后照样刷新，前面哪样出错都不会让"出品"那一行留着不走。
- 店员版（`WorkStaff`）：
  - 快捷按钮多一个"沽清"（排在最后），点了进沽清页（5.5）。手机上四个按钮也放得下。定稿里只有三个快捷入口，这一个是新加的，截图请用户看（第 10 节）。
  - 没开通业绩和提成：不显示"我的业绩"那一块；原来挂在它标题上的"今日订单"改成单独一行（跟"本班"那一行一个样子："今日订单 ›"）。开通了照 A 之后的样子（本班业绩、本班提成）。
- 老板版（`WorkBoss`）：
  - 没开通业绩和提成：不显示"店员业绩"那一块；"今日订单"挪到"收款方式"标题的右边。
  - 今日支出、今日结余：`view.books` 而且开通了记账才取、才显示（现在只看开通）。
  - "本班"那一块：A 之后"没有交班权限但能看全店数的人，按钮是'交班记录'"，B 换成"能看营业数"。
- "我的"：
  - 姓名下面一行照旧"店名 · 岗位名"。
  - 平板上多一行"这台是我自己的"（5.2），开关样式写在这一页里（`mine-sw`：关着空、开着银色，跟后台员工页的开关一个样子）。
  - 新一行"修改密码 ›"，进改密码页（5.6）。
  - "退出登录"照旧。
- 首次登录：取完"我是谁"发现 `mustChangePassword`，直接 `reLaunch` 到改密码页。

### 5.4 赠送面板（`components/ItemAdjust.vue`）

- 新 prop `giftLeft`（数字，分；空 = 不限或不知道）、`giftNote`（字，比如"11月29日 未交班"；空就不显示）。
- 切到"赠送"时，数量那一行下面一行小字"本班可赠 ¥32"（`giftLeft` 是空就不显示这一行）；`giftNote` 不空时后面接" · 11月29日 未交班"，这一截是红的。这一次（单价 × 份数）超了，"本班可赠"那几个字变红、按钮变灰。后端照样拦。
- 主页面（`home`）和结账页（A 之后反结账时也用这个面板）打开面板前：这个人能赠送、不是店主、岗位有上限时，先调 `getGiftQuota()`，把 `left` 传进来；`overdue` 为真时 `giftNote` 用 A 的写法"11月29日 未交班"（日期取 `bizDate`）。送完下次打开重新取。

### 5.5 沽清页（新 `pages/soldout/index.vue`）

- 入口：店员工作台的"沽清"；点单页右上角的"沽清"。
- 标题"沽清"，标题下一行小字"沽清 3 款"。上面一排分类（跟点单页一样），下面一行一款：酒名、价格，右边一个小胶囊"在售"（绿点）或"沽清"（红点）。点胶囊就切换，不用确认（随时能切回来）；切换中那一行变灰，失败就切回去并在顶上显示原因。下架的不列出来。
- 平板上两列。
- 从点单页进来的，回到点单页时重新取一遍酒单（点单页加 `onShow` 重取）。
- 定稿里没有这一页，截图请用户看（第 10 节）。

### 5.6 改密码（新 `pages/password/index.vue`；`pages/login/index.vue`）

- 登录页：登录成功后 `mustChangePassword` 为真 → 把刚填的密码放进 `pendingPassword`，`reLaunch` 到改密码页（带 `first=1`）；否则照旧进主页。
- 改密码页：标题"修改密码"（首次登录时标题"设置新密码"，下面一行小字"首次登录"）。三栏：原密码（有 `pendingPassword` 就不显示这一栏）、新密码、确认新密码；一个银色按钮"确认"。
- 样式：照登录页胶囊输入框的样子，在这一页里自己写一份，类名 `pw-` 开头。登录页的 `lg-cap`、`lg-input` 写在登录页里，小程序里页面样式只对本页有效；不挪进 `App.vue`，少动共用文件（Claude 定，评审提的）。
- 页面上自己先查：两次不一样"两次密码不一致"；长度"密码 6 到 16 位"。后端的错照显示。
- 改好：`me.mustChangePassword = false`，清掉 `pendingPassword`；首次登录的 `reLaunch` 到主页，从"我的"进来的返回。
- 首次登录时这一页没有返回按钮。
- 定稿里没有这一页，截图请用户看（第 10 节）。

### 5.7 其他几页

| 页 | 改什么 |
| --- | --- |
| `pages/order/index.vue` | `measure()` 换 `device.ts`；右上角加"沽清"文字按钮进沽清页；加 `onShow` 重取酒单 |
| `pages/pay/index.vue` | `measure()` 换 `device.ts`；取"能用的优惠"出错（模块刚关）不显示错误，当成没有；反结账时打开赠送面板前取赠送额度（5.4） |
| `pages/shift/index.vue` | `measure()` 换 `device.ts`；交班记录：A 之后"有交班权限或者能看全店的数"，换成"有交班权限或者 `view.sales`" |
| `pages/output/index.vue` | `measure()` 换 `device.ts` |
| `pages/orders/index.vue` | 顶上的合计（A 之后"12 单 · ¥3,860"）只在 `view.sales` 时显示；"退送""退款"两段只在有交班权限或者 `view.sales` 时有，没有的话不显示切换、只列订单 |
| `components/PerfPanel.vue` | 提成的数只在 `view.books` 时显示：上面两个数只剩"业绩"一个；每一行下面那行"提成 ¥…"不显示 |
| `pages.json` | 加 `pages/soldout/index`、`pages/password/index`（自定义导航，跟别的页一样） |

### 5.8 文字对照（这一步新出现的词）

| 地方 | 用的字 |
| --- | --- |
| 工作台 | 沽清、今日订单 |
| 沽清页 | 沽清、在售、沽清 3 款 |
| 赠送面板 | 本班可赠 ¥32、11月29日 未交班 |
| 我的 | 这台是我自己的、修改密码、退出登录 |
| 改密码页 | 设置新密码、首次登录、修改密码、原密码、新密码、确认新密码、确认、两次密码不一致、密码 6 到 16 位 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

页面自己的新类名一律加前缀：员工页 `sf-`，优惠页沿用 `pm-`，没有权限页 `nx-`，改密码页 `pw-`。

### 6.1 谁能进哪一页（`views/shop/guard.ts`、`views/shop/ShopLayout.vue`、`router/modules/remaining.ts`、新 `views/shop/none/index.vue`、新 `views/shop/password/index.vue`）

- 路由的 `meta` 加 `need`（类型上已经允许自定义字段，`types/router.d.ts` 不用改）：

| 页 | need | 能进的人 |
| --- | --- | --- |
| 酒单、桌台、员工 | `admin` | 店主、管后台 |
| 优惠 | `promo` | 开通了预设优惠，店主或建优惠 |
| 提成 | `books` | 开通了业绩和提成，店主或看账和提成 |
| 门店设置（A） | `owner` | 店主 |
| 新的"没有权限"页 `/shop/none` | 无 | 人人 |
| 新的改密码页 `/shop/password` | 无 | 登录了的店铺账号 |

- `/shop/password` 是一条单独的静态路由（`remaining.ts` 里跟 `/shop` 平级，**不套 `ShopLayout`**，名字 `ShopPassword`，不跟动态路由重名）。为什么不送回 `/login?change=1`：底座模板的守卫（`permission.ts`，`main.ts` 里先引入、先执行）只要本地有登录凭证，去 `/login` 一律送回 `/`；我们的门禁再把他送去店铺页，发现要改密码又送去 `/login`……来回跳成死循环，页面打不开（评审提的）。`/shop/password` 两个守卫都放行：底座的守卫只拦已登录去 `/login`，我们的门禁对它单独放行。
- `guard.ts`：店铺账号每次进 `/shop` 下的页面都重取一次"我是谁"（后台换页不频繁，换来的是权限、开通一变下一次点就对）；存在一个共用的 `shopMe` 里，`ShopLayout` 直接用（不用再等）。顺序：
  1. 去的是 `/shop/password`：放行。
  2. 要求改密码的（`mustChangePassword`）：送到 `/shop/password`。
  3. `readOnly`（平台进店）：一律放行。
  4. 进不了的页送到第一个能进的（顺序：酒单、桌台、员工、优惠、提成、门店设置），一个都进不了的送到 `/shop/none`。原来"店铺账号点到别的地方一律送回 `/shop/menu`"改成送回第一个能进的页。
  导出 `allows(me, need)`、`firstAllowed(me)` 给 `ShopLayout` 和各页用。
- `ShopLayout.vue`：导航按 `allows` 显示；左下角那个人下面原来写死的"店主/店员"改成岗位名（店主写"店主"），平台进店写"平台 · 只读"（修 1f-13 里"侧栏还显示成店员"）。
- `none/index.vue`：正中一行"没有店铺后台的权限"，下面一个"退出"按钮。定稿里没有这一页，截图请用户看。
- 登录后（`Login.vue`）店铺账号跳 `/shop`，由 `guard.ts` 决定落到哪一页（原来写死 `/shop/menu`）。

### 6.2 员工页（`views/shop/staff/index.vue`）

- 能进的人：店主、管后台（原来只有店主）。各处"能不能改"不再看 `me.owner`，看后端回的 `editable`、`assignable`，再加 `!me.readOnly`。
- **员工名单**：列为 员工、岗位、本月业绩（开通了业绩和提成而且能看营业数才有这一列）、本月提成（开通了而且能看账和提成才有）、最近登录、状态、操作；"编辑"只在这一行 `editable` 时有。
- **岗位权限表**：仍然一行一个岗位；表头分两组，"收银"：退单、赠送、每班赠送、最多优惠到、退款、交班；"管理"：看营业数、看账和提成、建优惠、后台管理；最后一列删除。原来的"看全店的数"一列去掉。在 1440 宽的屏幕上放得下；窄了这张表自己横着滚。表头上那句"每个岗位能做什么，点一下开，再点一下关，马上生效"删掉，不留小字（1.5、1.7）。
  - 店主那一行：全开、"不限"、"不限"，灰着改不了（同现在）。
  - 每班赠送：一个小胶囊输入框，按元填，空着显示"不限"；赠送没开时这一格是"—"。离开输入框或按回车就存，存不进去恢复原样。
  - 每次存（拨开关、改下拉、改额度、改名）都把这一行的全部字段一起发（接口是整条覆盖，4.2）：额度框空着发 `giftLimited: false`，有数发 `giftLimited: true` 和 `giftCap`（元 × 100）。
  - 最多优惠到的下拉：不能优惠、9.5 折、9 折、8.5 折、8 折、**7.5 折**、7 折、**6 折**、5 折、不限（1f-4）。管后台的人比自己深的那几档是灰的。
  - 不能改的行（`editable` 为假：自己所在的岗位、比自己大的岗位）：开关灰着、下拉和输入框不能点、名字不能点着改。
  - 删除：点两下，第一下变"确认删除"（红），3 秒不点自己恢复（Claude 定：照"删除都要点两下"）。
- **添加员工**：岗位下拉只列 `assignable` 的；默认选权限最少的那个（1f-30）：开着的开关最少的；一样多的，最多优惠到的折扣浅的；再一样，排在前面的。一个岗位都没有（A 之后店主删光了不再自动补）时，岗位那一栏写"先添加岗位"。密码那一栏的提示改成"6 到 16 位 · 首次登录需改"。
- **编辑员工**：只在 `editable` 时能打开；岗位下拉同上；"停用"点两下：第一下变"确认停用"（红），3 秒不点自己恢复（1f-24）；"启用"不用确认。名额满了，后端的错显示在面板里。
- 现有的类名 `sw`、`pos-select`、`pos-input`、`pos-count` 顺手改成 `sf-` 开头（Claude 定，防撞底座全局样式）。

### 6.3 优惠页（`views/shop/promo/index.vue`）

- 能进的人：开通了预设优惠，店主或建优惠（原来只有店主）。
- 列表不加列（做减法）；"本月用了几次""让了多少"两列只在后端回了数时显示（只开建优惠、没开看营业数的人看不到这两列）。右边详情多一行"适用岗位"（`positionText`）。`editable` 为假的那条：开关灰着；详情底下没有"停用""编辑"。
- 新增、编辑面板加一栏"适用岗位"：一排胶囊"全部"和每个岗位（从 `position-options` 取）。点"全部"就把现有的岗位都勾上；点具体岗位就单独加减；一个都没勾时这一栏写"仅店主"。新建默认"全部"（勾上当时所有的岗位）。以后新加的岗位不会自己勾上，编辑时看得到它没勾。
- 建优惠的人（不是店主）：打几折的输入框提示写"最低 9 折"（照他自己的"最多优惠到"）；他不能建送酒优惠时，"送酒"那个胶囊是灰的。页面上先查一遍，后端照样拦。
- 删除按钮这一步不动（点两下是 D 的，见第 8 节）。

### 6.4 酒单、桌台、提成、门店设置

| 页 | 改什么 |
| --- | --- |
| `views/shop/menu/index.vue` | 所有 `me.owner` 换成 `canEdit = !readOnly 而且（店主或管后台）`：新增商品、加分类、编辑、在售和沽清切换 |
| `views/shop/tables/index.vue` | 同上（三处 `me.owner`） |
| `views/shop/commission/index.vue` | 能进的人改成看账和提成；改规则仍然只有店主，`me.owner` 换成 `me.owner 而且 !readOnly` |
| `views/shop/settings/index.vue`（A 新加的） | 保存按钮加 `!readOnly` |
| `api/bar/index.ts` | `Me`、`Position`、`Staff`、`Promo` 跟着第 4 节改；新 `getPromoPositionOptions`、`changePassword` |

### 6.5 首次登录改密码（`views/shop/Login.vue`、新 `views/shop/password/index.vue`）

- **登录页只管"刚登录这一下"**：登录成功、回的 `mustChangePassword` 为真：不跳走，同一页换成"设置新密码"：新密码、确认新密码两栏（原密码就是刚填的，留在这一页的内存里），银色按钮"确认"。用刚存下的凭证调 `/bar/auth/password`，成功再跳 `/shop`。版式照现在的登录页：标志、胶囊输入框、银色按钮。
- **刷新了、关掉再开、中途换页的**：门禁送到 `/shop/password`（6.1）。这一页版式照登录页（不套店铺后台的外框）：标题"设置新密码"（要求改密码时）或"修改密码"；三栏：原密码、新密码、确认新密码；银色按钮"确认"；最下面一行小字按钮"退出登录"（不想改的人能走）。改好重取"我是谁"，跳 `/shop`。不清登录状态。类名 `pw-` 开头。
- 页面上自己先查：两次不一样"两次密码不一致"；长度"密码 6 到 16 位"。
- 定稿里没有这一页，截图请用户看。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`，叠在 A 加的 `sql()`、`rid()` 等上面）

- `call(method, path, { token, tenantId, body, query, headers })`：多一个 `headers`。
- `addPosition`：默认请求体换成新字段：`canVoid、canGift、canRefund、canShift、canSeeSales、canSeeBooks、canPromo、canAdmin` 全是 `false`，`giftLimited` 跟着传进来的 `giftCap` 走（传了数就是真），`giftCap: null`，`discountFloor: 100`。接口改成所有字段必填以后，测试里建岗位都经过它，不会漏字段。
- 新 `visit(root, shop)`：回 `{ token: root.token, tenantId: root.tenantId, headers: { 'visit-tenant-id': String(shop.tenantId) } }`。
- 新 `pwd(who, oldPassword, newPassword)`：调 `/bar/auth/password`。
- 新 `quota(who)`：调 `/bar/order/gift-quota`。
- 新 `clearRoleCache(userId)`：用 `redis-cli` 删掉这个账号"有哪些角色"那一项缓存（键先用 `redis-cli --scan --pattern 'user_role_ids*'` 看清格式；本机 Redis 没设密码）。只给 `fix-b-visit` ⑥ 用。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `fix-b-manager.test.mjs`（WP-B1） | ① 新店自带的三个岗位是 3.0.1 那样。② 店主建一个"合伙人"（开看账和提成）。店长（新店自带的店长岗位）能看员工名单和岗位表，`editable`：自己的店长岗位假、合伙人假、调酒师和服务员真。③ 店长加员工：分到服务员行、分到店长行；分到合伙人报 `POSITION_ABOVE_ME`；把一个服务员换到合伙人报 `POSITION_ABOVE_ME`；改合伙人岗位上的人报 `STAFF_ABOVE_ME`。④ 店长建岗位：开看账和提成报 `PERM_GRANT_SWITCH`、6 折报 `PERM_GRANT_FLOOR`、7.5 折行；改自己的店长岗位报 `POSITION_IS_MINE`；改、删合伙人报 `POSITION_ABOVE_ME`。⑤ 店长改服务员的名字、手机号，用店主的名单核对**真的改了**；给他重设密码，他原来的登录掉线、新密码能登；停用他，他马上掉线、名单上是停用；店长改不了店主、改不了自己。⑥ 赠送上限的授权：店长不限时能给别人设任意上限；把店长改成每班 200 元后，他设 300 元或"不限"报 `PERM_GRANT_GIFT_CAP`，设 100 元行。⑦ 额度填 0、填带小数的、超过 10 万元都存不进；不限行。⑧ 店长能建分类、商品、改价、建桌台；调酒师（没开后台管理）不能。⑨ B 店的店长碰不到 A 店的员工和岗位。⑩ 店长把服务员的手机号改成店主的号，报 `STAFF_MOBILE_TAKEN`，用店主的名单核对号码没变。⑪ 店长做不了只给店主的事：保存提成规则、保存房租工资、保存门店设置（A）、营业中改备用金（A）都被拒。⑫ 店主只改名字、只拨"退单"开关（带全字段）之后，每班赠送上限不变；少带 `giftLimited` 的请求报错、什么都没改；`giftLimited` 为真不带 `giftCap` 报 `GIFT_CAP_INVALID` |
| `fix-b-account.test.mjs`（WP-B1） | ① 平台建店时店主账号名跟别家店已有的账号（店主或员工）重名：报 `STAFF_USERNAME_TAKEN`，而且这家店没建出来（按店名查不到）。② 底座的 `/system/user/create` 在 B 店建一个 A 店已有的账号名：报同一个错；`/system/user/update` 把 B 店的人改成 A 店已有的名字：报错。③ 名额：把一家店的账号上限改成 3（店主 + 2），加两个员工行、第三个报 `STAFF_QUOTA_FULL`；停用一个之后能加第三个；再启用那个停用的报 `STAFF_QUOTA_FULL`；用底座的接口建账号时停用的也不算（不写并发的断言）。④ 首次登录：员工页建的账号登录回 `mustChangePassword: true`，`/bar/shop/me` 也是；原密码错报 `PASSWORD_OLD_WRONG`、新旧一样报 `PASSWORD_SAME`、新密码太短被拒；改成功后变假，新密码能登、旧的不能；店主给他重设密码后又变真；店主改自己的密码不会变真；店主也能用 `/bar/auth/password` 改自己的；重设密码、改密码之后他的岗位还在（防 `updateById` 把岗位清空）。⑤ 店主调底座的 `/system/user/import`：报 `ACCOUNT_IMPORT_OFF`，账号数没变。⑥ 名额满的时候，店主用底座的 `/system/user/update-status` 启用一个停用的员工：报 `STAFF_QUOTA_FULL`，他还是停用；停掉另一个之后能启用 |
| `fix-b-visit.test.mjs`（WP-B1） | 平台账号带 `visit-tenant-id` 进一家测试店（开通全部模块）：① `/bar/shop/me` 回 `readOnly: true`、`platform: true`、`owner: false`；酒单、员工名单、老板工作台、记账、今日订单都能看。② 3.0.6 第 6 步那一串写的接口都回 `PLATFORM_VIEW_ONLY`（1100007026），店里的数一条没多（分类数、员工数、单数不变）。③ 不带 `visit-tenant-id` 时平台自己的写操作照常（给这家店开关模块）。④ 店主带一个别家店的 `visit-tenant-id`，看和改都被拒绝。⑤ 进店能看只给店主的 `/bar/ledger/fixed`、要看账和提成的 `/bar/perf/month`；进一家还没补过岗位的新店看岗位表，回空，用 A 的 `sql()` 查这家店的岗位还是 0 个。⑥ 守门：`clearRoleCache(平台账号)` 之后，第一个请求就带进店头取 `/bar/shop/me`，再不带头调平台自己的接口（取套餐列表、给这家店开关模块）照常 |
| `fix-b-split.test.mjs`（WP-B2） | 开通全部模块，三个人：只开看营业数的、只开看账和提成的、都没开的。① 只开营业数：老板工作台、出品、小结行，小结里没有"花了"那句；记账两接口不行；业绩排行行但提成那几栏是空；月度提成表和导出不行；规则里有售出没有提成；交班记录、`day-log` 行。② 只开账：记账、月度提成表行；老板工作台、出品、小结、业绩排行、交班记录、`day-log` 都不行。③ 都没开：上面全不行。④ 店主全行。⑤ 关掉业绩和提成：`/bar/work/mine` 回 `MODULE_OFF`；老板工作台 `staff` 是空；员工名单 `monthAmount` 是空；小结没有"卖得最多"；交班单每个人的业绩照有。⑥ 沽清：没任何权限的服务员能沽清、能恢复；`update-status` 下架不行；下架的再点沽清报 `PRODUCT_OFF_SHELF`，状态还是下架；B 店沽清不了 A 店的酒 |
| `fix-b-gift-cap.test.mjs`（WP-B3） | ① 调酒师岗位能赠送、每班 100 元：送一杯 68 行；`gift-quota` 是 `{cap: 10000, used: 6800, left: 3200}`；再送一杯 68 报 `GIFT_CAP_EXCEEDED`，账没动。② 同岗位的另一个人从 0 算起。③ 预设优惠"生日赠饮"照样能送，不算进额度；店主随便送。④ 交班后新的一班从 0 算起。⑤ 不限额就是不限，连送三杯都行，`used` 照记；店主这时给他设成每班 100 元，下一杯报 `GIFT_CAP_EXCEEDED`（这一班已经送的照算）。⑥ 送了又退：点 2 杯古典、送 1 杯、两杯都退，额度回来（`used` 回到送之前）；退单记录拆成两条（一条退收钱的，一条 `from_gift` 指向那条赠送、`split_of` 指向第一条），份数、金额加起来跟原来一样；带同一个操作编号再发一次，原样返回、不多退，换个份数报 `REQUEST_ID_REUSED`。⑦ 同一个人在 5 张单上同时各送一杯 68、上限 200：正好成功 2 次。⑧ B 店的人额度不受 A 店影响。⑨ 送在上一班（交了）、退在这一班：这一班的额度不变。⑩ 两个不同的人同时在不同的单上各送一杯：都成功，互不卡住。⑪ 小周送、店长退：冲回的是小周的额度，店长的不变。⑫ 一样酒先后两个人各送一杯，退掉一杯送的：冲回的是后送的那个人。⑬ 用 A 的 `setShiftBizDate` 把这一班的营业日改到前一天：`gift-quota` 回 `overdue: true` |
| `fix-b-promo.test.mjs`（WP-B3） | ① 店主建"老板朋友 5 折"只勾店长：服务员 `usable` 里没有、`apply` 报 `PROMO_POSITION_DENIED`；店长、店主能用。② 不传 `positionIds` 就勾上当时所有的岗位：有岗位的都能用；之后新加的岗位用不了（`usable` 里没有、`apply` 报错），在这条优惠里勾上以后能用；传 `[]` 就只有店主能用，`positionText` 是"仅店主"；用底座接口建的没岗位的人谁都用不了。③ 勾 B 店的岗位存不进。④ 建优惠的人（最多 9 折、不能赠送）：9 折行、8 折报 `PROMO_BEYOND_FLOOR`、满 300 减 30 行、满 100 减 20 不行、送酒报 `PROMO_GIFT_DENIED`；改、停用、删店主的 5 折报 `PROMO_ABOVE_ME`；把自己建的改成 8.5 折不行；列表里 `editable` 对得上。⑤ 能赠送但每班有上限的建不了送酒优惠，不限的能建。⑥ `position-options` 只回本店的岗位；没开建优惠的人调不了。⑦ 模块没开通时这些都不行。⑧ 只开建优惠、没开看营业数的人取 `list`，`monthCount`、`monthAmount` 是空；店主、能看营业数的有数。⑨ 改优惠时不传 `positionIds`，原来勾的不变 |

`isolation.test.mjs`（WP-B2）补一条：B 店沽清不了 A 店的酒。B 没有新表，赠送额度、优惠勾岗位这几样跨店的检查放在 `fix-b-gift-cap` ⑧、`fix-b-promo` ③⑥ 里，不再放进 `isolation`，免得两个包改同一个文件。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `lib.mjs`（WP-B0） | `addPosition` 等 | 见 7.1 |
| `bar-staff.test.mjs`（WP-B1） | 常量 `NONE` | 换成新字段（全字段） |
| 同上 | 新店自带三个岗位 | 服务员那一行查新字段；店长查 3.0.1 那样 |
| 同上 | 直接调 `position-create`、`position-update` 的地方 | 请求体补齐全部字段（接口改成必填） |
| 同上 | 没给权限的事一样都做不了 | "自己的业绩人人能看"改成：没开通业绩和提成时 `/bar/work/mine` 不行 |
| 同上 | 店长默认什么都能做，但改不了员工和岗位 | 改成：店长能看员工页、能在自己的岗位上加人；改不了自己的岗位；"店长不能加员工"那句删掉（细的放 `fix-b-manager`） |
| 同上 | 员工不能看员工页 | 不变（服务员没开后台管理） |
| `bar-login.test.mjs`（WP-B1） | 同一个账号名在两家店都有 | 底座的接口已经建不出同名账号了：先断言建不出来；要测"同名要填店铺名"这条老路，就在 B 店建一个别的名字，再用 A 加的 `sql()` 把它的账号名改成跟 A 店的一样（模拟以前留下来的同名账号） |
| `bar-adjust.test.mjs`（WP-B2） | 工作台业绩那几条 | C 店先开通业绩和提成（`setModules(ctx.root, C, ['perf'])`），数不变。"送出去的也能再退掉"那条照旧（看的是明细上的份数、金额，拆记录不影响） |
| `bar-digest.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }` |
| 同上 | 只开通了小结 | 期望的句子里去掉"阿杰卖得最多"；开通记账和出品那一条一起开通业绩和提成，句子照旧 |
| `bar-ledger.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }`；"能看全店的数的人谁记的都能删"的说明改成"能看账和提成的人" |
| `bar-output.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true }` |
| `bar-perf.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }` |
| 同上 | 关掉模块后核心的业绩照常 | 改成：关掉后 `/bar/work/mine` 不行；交班单上每个人的业绩照常 |
| `bar-promo.test.mjs`（WP-B3） | — | 照理不用改（小周、阿杰的岗位在建优惠之前就建好了，不传 `positionIds` 的优惠他们都在里面；小周没开建优惠，照样建不了；他们没开看营业数，本来就取不了 `list`）；跑一遍确认 |
| `bar-catalog.test.mjs`（WP-B2） | — | 照理不用改（没岗位的店员照样改不了酒单）；跑一遍确认 |

A 的测试里要是有"送了又退、数退单记录有几条"的断言（A 之后的 `bar-shift`、`day-log` 那几条），B 把它改成"份数、金额加起来对"（拆记录以后条数会多），归 WP-B3。

### 7.4 跑法、点一遍

- 先在数据库副本上跑通 4 个脚本，再在本机库跑；`node --test tests/` 全过，连跑两遍都过（赠送上限有并发的条）。
- `fix-b-visit` 和 `probe-visit.mjs`：先跑 `probe-visit.mjs` 记下现状（3.0.6 第 6 步），再写拦截器，再跑测试。
- 演示数据：`seed-demo.mjs` 在二楼酒馆加一个店长账号"老王"（店长岗位），建完自己改一次密码，账号和密码写进 `本机测试账号.md`（不写进对话和别的文件）。
- 测试全过后，Claude 用店主（erlou）、店长（新加的老王）、调酒师（xiaozhou）、服务员（ajie）四个账号，在手机、平板、电脑三种尺寸点一遍：
  1. 平板尺寸用店主登录 → 店员版；"我的"打开"这台是我自己的" → 老板版；关掉换回去。手机尺寸用店主登录 → 老板版。手机横过来 → 还是手机的排法。
  2. 店长老王在后台：改酒单、加桌台、加一个服务员（岗位下拉没有比他大的、默认是权限最少的）、店长那一行灰着、给调酒师设每班赠送 100 元；看不到"提成""门店设置"；建一条 8 折的优惠行、7 折以下的不行。
  3. 店主建"老板朋友 5 折"只给店长：阿杰的结账页没有这条，老王有。店主新加一个岗位，"熟客 9 折"的适用岗位里它没勾上。
  4. 小周连送两杯：面板显示"本班可赠 ¥32"，第二杯送不出去；"生日赠饮"照样能用；把送的那杯退掉，面板回到"本班可赠 ¥100"。
  5. 阿杰在工作台点"沽清"把金汤力沽清 → 点单页金汤力点不了 → 恢复。
  6. 阿杰看今日订单：没有顶上的合计，没有退送、退款两段。
  7. 店主在后台加一个员工 → 用新账号登录商家端和后台，都先被要求设新密码；后台停在"设置新密码"那一屏时按刷新 → 落到 `/shop/password`，页面正常、不来回跳；改好进店铺后台。
  8. 停用一个员工 → 启用；停用时第一下是"确认停用"。
  9. 平台账号在底座页面选"访问二楼酒馆"，打开 `/shop/menu`：能看、没有改的按钮、侧栏写"平台 · 只读"。
  10. 工作台开着时，平台关掉二楼酒馆的存酒 → 工作台照常刷新、"存酒"从导航里消失；再开回来。
- 截图放 `界面稿/开发截图/`。定稿里没有的五样（沽清页、商家端改密码页、后台改密码页、后台"没有权限"页、店员工作台第四个快捷按钮"沽清"和点单页右上角的"沽清"）单独截图，列进 05 的 B 完成记录"请用户看"。有问题先修，结果照实写进 05 的 B 完成记录。

## 8. 跟 A 和别的步骤的衔接、要留的口子

**跟 A**（A 做完 B 才写代码。下面是 B 要接着 A 的地方；跟 A 定的规矩没有正面打架的；改了 A 的三处写法，都列在这里）：

- A 的 `BarShiftController.requireView`（交班或看全店的数）、商家端交班记录的显示条件、老板工作台"本班"那一块的"交班记录"按钮：B 把"看全店的数"换成"看营业数"。
- A 新加的 `/bar/order/day-log` 写的是"第 B 步再按'看营业数'收紧"：B 定成"交班或看营业数"，今日订单里"退送""退款"两段跟着只给这些人。这改了 A 第 5.5 节"三段切换人人都有"（A 自己留给 B 的）。
- A 把 `/bar/work/mine` 改成本班并写明"还没按模块藏，B 照收费表收"：B 让它要开通业绩和提成，店员工作台没开通时不显示"我的业绩"。
- A 的"岗位只补一次"（`seedPositionsOnce`）：B 只改补进去的样子；平台进店时不补（3.0.6 第 4 步）；A 之后店主删光岗位不再补，B 的添加员工在没有岗位时提示"先添加岗位"。
- A 的 `BarPermService.requireOwner`、`requireReopen`、`OWNER_ONLY`（1_100_017_000）照留，B 确认（必要时改成）它们读 `current()`（改了 A 的写法之一）；B 的 `BarRoles.OWNER` 是给 `@PreAuthorize` 用的同一个意思；A 的 `/bar/shop/setting-save` 从 `CAN_MANAGE` 换成 `OWNER`。
- A 的 `BarShiftLock.hold(动作)` 回 `Held(id, bizDate)`：赠送上限用 `id`。B 在赠送、退单的事务里多锁员工行，顺序排在 A 定的"先订单、后班次"之后。
- A 的操作编号（`request_id`，唯一索引）：B 把跨了收钱和送的退单拆成几条记录，编号只写第一条，后面几条 `split_of` 指向第一条；A 的"做过没有"对退单要把这几条一起取出来、份数加起来再比（改了 A 的写法之二，照 D 方案的写法，3.0.7）。
- A 的 `BarBizDayService.overdue`：赠送额度接口用它回"未交班"。
- A 的门店设置页只给店主：B 的后台门禁里它是 `owner`。A 定稿里门店设置的 `get()` 已经是只读，平台进店看它不会写库。
- A 给 `lib.mjs` 加的 `sql()`、`setShiftBizDate`：B 改 `bar-login`、`fix-b-visit` ⑤、`fix-b-gift-cap` ⑬ 时用。
- A 给商家端加的 `bizDate`、`rid.ts`、`App.vue` 的共用样式：B 不动（改密码页自己写样式）。
- A 的测试里如果数了"送了又退"的退单记录条数，B 改成数份数和金额（7.3 最后一段，改了 A 的写法之三）。

C、D、E 的方案先是跟 B 同时写的（17:24–17:26），后来各自照 B 的草稿（17:29）改过一遍（E 18:12、D 18:17、C 18:20）。这里按它们的最新版逐条对过；B 定稿改了草稿的地方，它们还照草稿写的，下面点名；对不上的以 B 为准，在各自的完成记录里说明。

**给 C（团购项目）**：

- C 写的"团购项目的增删改用 B 定下的'管酒单'那一道"：就是 `@PreAuthorize(BarRoles.ADMIN)`（店主或管后台）；页面上能不能改跟酒单页一样看 `canEdit`（6.4）。
- C 写的"平台进店时 `/bar/groupon/` 的增删改、`/bar/pay/groupon` 也算写操作"：`BarVisitGuard` 拦的是所有不是 GET 的请求，C 的新接口不用另外登记。
- C 用的错误码段（1_100_030_xxx）跟 B 不撞。
- 开关在界面上叫"后台管理"（C 方案里写的"管后台"是同一个开关，`can_admin`、`BarRoles.ADMIN` 不变），C 的界面文字照这个。

**给 D（优惠、出品、业绩）**：

- **"退的是哪一条赠送""拆成几条时串起来"B 已经做了**：`bar_order_adjust` 的 `from_gift`、`ref_id`、`split_of` 三栏和 `idx_tenant_ref`、`idx_tenant_item`、`idx_tenant_split` 三个索引在 B 的 023 里加了（名字、意思照 D 方案 18:17 那一版的 042），D 的 042 要把这六样删掉，只加 `after_made`、`made_set_by`、`promo_name` 和明细表那几处（不删的话执行时报"重复的栏"，一跑就知道）。按现在的规矩（先退收钱的、不够再退送的）找哪一条、拆记录、`split_of` 串起来、操作编号按几条加起来比，B 写成 `BarAdjustService.reverseGifts` 和那一段核对；D 加 `part = gift`（只退送的）、按优惠送的那杯抄 `promo_name`、核对时多比 `part`，都在 B 写好的这几段上加，不另写一套。
- **赠送上限 B 定成按净数算，跟 D 方案 18:17 那一版对不上**：D 那一版写的是"B 按毛数算（送了又退照样占额度）、D 不动 B 的算法、要不要改净数列进 D 第 11 节第 21 条请用户定"，依据是 B 草稿。B 的评审指出：第四部分"送了又退的只算一次退单"是用户已经同意直接改的，这一轮 A 到 E 自动连着做、没人拍板，留成"待定"就会按毛数上线，赠送面板说"可赠 ¥0"、交班单上他送的却没这么多。所以 B（额度的主人）照第四部分定成净数，D 的"不动 B 的算法"照样成立，D 第 11 节第 21 条那一问不用再问，改成"B 已按第四部分定为净数"写进决策记录（Claude 定，待用户过目）。另外两条要守：**额度不能用 `lossesOfShift` 去算**（那是普通查询，同一个人同时在几张单上送会超，3.0.7），额度只看员工行上的计数；D 新加的会退掉送出去的那几份的路（`part = gift`、反结账里的退单）都走 `reverseGifts` + `releaseGiftQuota`。D 的报表口径（送在上一班、退在这一班，这一班赠送记 −1）跟额度口径（这一班的额度不加回）不一样，是有意的：报表管"几班加起来只算一次"，额度只管"这一班还能送多少"。
- D 的 `adjust-preview` 在回滚的事务里真做一遍，会短暂锁住员工行（赠送时锁自己、退送出去的时锁送的人），跟 D 方案第 10 节第 7 条估计的一样，不另处理；它不带操作编号，不受拆记录影响。
- `BarPromoService` B 先改（岗位勾选、建优惠的人不能超过自己）；D 加"限定某一款酒"、欢乐时光按下单时间、用量那些时，`promoWithin` 的折扣深度检查要把"只对某一款打折"也算进去（同打折）。
- "别人给的折扣谁能撤"（1f-8）、"删优惠点两下"（4b-25）都是 D 的，B 改优惠页时不碰删除按钮。
- "每条优惠用了几次、让了多少在老板手机上看得到"：老板手机上那一块是营业数，要看营业数（商家端看 `view.sales`）；后台优惠列表的本月用量 B 已经按"店主或看营业数"收了，D 的 `/bar/promo/usage` 同一个门。
- "店员手机能看提成规则"：`/bar/perf/rule` B 之后人人能调（开通了就行），售出和提成两栏会按权限回空，D 直接用。
- D 方案里"取消别人用的优惠、手动折扣替换预设优惠、并进用着预设优惠的单"三处要用 B 的岗位勾选：D 最新版的做法是用优惠时把 `positionIds` 存进单上的样子，三处在核心里用 `canUsePromoPositions` 按存下的查，B 的 `canUsePromo` 转调它，可以。**但 D 那一版写的"空 = 全部岗位"跟 B 定稿对不上**：B 定稿里 `position_ids` 空或 `[]` 是"只有店主能用"，"全部"存的是具体的岗位编号（3.0.8、022）。D 的 `canUsePromoPositions` 要照 B：店主能；没分岗位的不能；列表里有我的岗位才能；空或 `[]` 只有店主。D 给"没存样子的老单"定的兜底（按全部岗位算）是另一回事，可以留，但要跟"存了样子、列表是空的"分开判断，不能混成一个"空"。D 改 `usable` 时保留 B 的"不能用的不列"。
- D 的测试建优惠：D 最新版第 7 节写的"测试里建优惠时不用特意勾岗位（B：不勾就是全部岗位）"要改一句：不传 `positionIds` 就是建的那一刻所有的岗位，之后才建的岗位（比如测试里后来 `addStaff` 建的）不在里面，要用这条优惠的人得在建优惠之前建好，或者建完用 `update` 勾上。
- D 加的"限定某一款酒""满减范围""先停用"都要走 B 的 `promoWithin`：限定某一款酒的打折跟分类打折同样比折扣深浅；满减照 3.0.8 的算法。
- 业绩排行的门：D 草稿写的是"提成表、业绩排行用'看账和提成'"，D 最新版已经照 B 改了（`board` 用 `requireSeeSales`，提成几栏和月度提成表、导出用 `requireSeeBooks`），对上了。要是用户觉得排行整页都该归"看账和提成"，改 `BarPerfController.board` 的门和 `PerfPanel` 的导航条件两处，很小。D 写的出品（含翻以前）、`/bar/promo/usage`、老板工作台的优惠那一行用"看营业数"，跟 B 一致，方法是 `requireSeeSales()`，商家端看 `view.sales`。
- `BarPerfController` B 先改了权限，D 改"店主不算提成、提成表列全员"时保留这些门。
- D 在工作台新加的两处（优惠那一行、提成规则）照 B 在 `home/index.vue` 里的写法：每一样各取各的，取不到不挡别的；模块没开就不显示。

**给 E（存酒、记账、小结）**：

- 记账"删别人记的"：B 把"看全店的数"换成"看账和提成"，E 再照用户定的改成"别人记的只有店主能删"。
- `BarDigestService`：B 先加了"账的两句只给看账和提成的人""谁卖得最多要开通业绩和提成"，E 加本月累计等时保留。以后接大模型、要把生成的文字存下来时注意：同一天的小结对能看账和不能看账的人不一样，要么存两份，要么账那两句单独存。
- 存酒延期、作废现在是 `CAN_MANAGE`（B 没碰 `BarWineController`，它在 B 之后仍然等于"只有店主"），E 方案写的是换成 A 的 `permService.requireOwner(...)`，可以；记账的 `fixed`、`fixed-save` B 先把 `CAN_MANAGE` 换成 `OWNER`，E 再换成 `requireOwner` 也行，意思一样。B 之后 `requireOwner` 读的是 `current()`，平台进店时它拦的查看接口能看（3.0.6 第 2 步）。
- E 方案里写的 `requireSeeAccounts()` 就是 B 的 `requireSeeBooks()`；"看营业数"是 `requireSeeSales()`。
- E 方案写的"小结给看营业数的人看，支出那两句只给能看账的人""谁卖得最多要开通业绩和提成"，跟 B 一致，B 已经做了，E 叠在上面加本月累计。
- E 新加的店主改动（编辑存酒、撤回取酒、设默认天数、拍照上传）都是 POST，平台进店时被 `BarVisitGuard` 一起拦下，不用另外登记；按手机号查历史是 GET，平台进店能看（只能看）。E 新加的查看接口不要顺手写库（平台进店拦不住 GET 里的写）。
- E 方案里"存酒模块关了照样能查能取"：B 的商家端碰到"还没开通"会把模块从本地的开通名单里拿掉（5.3）；存酒关着时接口不再报"还没开通"（E 改成关着也能用），所以不会被误拿掉。商家端"有没有存酒入口"那里 E 照自己的 `readonly` 改。

**给第 2 批（真收款、扫码点单）**：客人小程序走 `/app-api/**`，支付通道的回调没有登录人，都不受 `BarVisitGuard` 影响。

**给第 5 批（平台后台、模块收费）**：平台后台的"进店看看"就是带 `visit-tenant-id` 打开店铺后台，B 已经让它只能看；平台建店时建的店主账号要不要首次登录改密码，到时候定；平台要批量导入账号的话，先把 `BarBaseApiGuard` 那一条改掉并补上重名和名额检查；底座以后升级，`BarAccountRules` 切的那几处要再查一遍。

**文档**：B 做完以后回写 05 的 B 完成记录（含 `probe-visit.mjs` 的实测结果、"请用户看"的五样截图）；CLAUDE.md 里"岗位按五样开关"那几句改成十样，写上 `BarRoles.OWNER/ADMIN`、`BarPermService.within`、"问现在这个人一律走 `current()`"、认平板看短边和"这台是我自己的"、首次登录改密码（后台在 `/shop/password`）、平台进店只读、账号名全平台唯一和停用不占名额靠 `BarAccountRules`、底座导入账号关掉、店长管员工要绕开底座的数据范围、改员工行不能 `updateById`、赠送额度记在员工行上；02 第 3 节"岗位"那一行的内容；03 决策记录记下这一步 Claude 定的几条（第 10 节末尾那张清单），标"待用户过目"。

## 9. 工作包划分

**动手前**：A 全部做完、测试全过；`bash 代码/scripts/backup-db.sh` 备份数据库；代码整份拷一份到项目外的备份文件夹（跳过 `node_modules`、`target`、`dist`）。按用户的规矩不存版本（不 `git commit`），除非用户说。

**顺序**：WP-B0 先做完 → WP-B1、WP-B2、WP-B3、WP-B4、WP-B6a 可以同时写 → WP-B5a、WP-B5b 在 WP-B4 之后同时写；WP-B6b 在 WP-B6a 之后 → 联调 → 点一遍。

后端路径省略前缀 `backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`；商家端省略 `app/src/`；后台省略 `admin-web/src/`。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| WP-B0 地基 | 数据库脚本、四个数据对象、权限服务、三个外挂和挂载、错误码、测试帮手 | `backend/sql/bar/020_position_perms.sql`、`021_staff_password.sql`、`022_promo_positions.sql`、`023_gift_quota.sql`；`dal/dataobject/BarPositionDO.java`、`BarStaffDO.java`、`BarPromoDO.java`、`BarOrderAdjustDO.java`；`enums/BarRoles.java`、`enums/ErrorCodeConstants.java`；`service/BarPermService.java`；新 `framework/BarAccountRules.java`、`framework/BarVisitGuard.java`、`framework/BarBaseApiGuard.java`、`framework/BarWebConfig.java`；`tests/lib.mjs` | A 做完。交付标准：能编译（留着 `@Deprecated` 的 `requireSeeShop`、`isCanSeeShop`）；4 个脚本在副本库和本机库都跑通；A 之后的测试除了下面这几处照样全过：`bar-staff` 里查 `canSeeShop` 和直接建、改岗位的那几句、`bar-login` 的同名账号那一条（归 WP-B1 改），`bar-digest`、`bar-ledger`、`bar-output`、`bar-perf` 里给店长传 `canSeeShop` 的那些（归 WP-B2 改） |
| WP-B1 员工、账号、平台 | 管后台和"不超过自己"、数据范围、名额、首次登录改密码、"我是谁"、平台进店 | `service/BarStaffService.java`；`controller/admin/staff/BarStaffController.java`、`auth/BarAuthController.java`、`shop/BarShopController.java`；`scripts/seed-demo.mjs`、新 `scripts/probe-visit.mjs`；测试 `fix-b-manager`、`fix-b-account`、`fix-b-visit`（新），`bar-staff`、`bar-login`（改） | WP-B0 |
| WP-B2 各处的门 | 拆看全店的数、管后台管酒单桌台、沽清、每人卖了多少收进模块 | `service/BarCatalogService.java`、`BarLedgerService.java`、`BarDigestService.java`；`controller/admin/catalog/BarProductController.java`、`BarCategoryController.java`、`floor/BarAreaController.java`、`BarTableController.java`、`work/BarWorkController.java`、`perf/BarPerfController.java`、`ledger/BarLedgerController.java`、`output/BarOutputController.java`、`digest/BarDigestController.java`、`shift/BarShiftController.java`；测试 `fix-b-split`（新），`bar-adjust`、`bar-digest`、`bar-ledger`、`bar-output`、`bar-perf`、`bar-catalog`、`isolation`（改） | WP-B0 |
| WP-B3 赠送上限、预设优惠 | 每班赠送上限（计数、冲回、拆记录）、额度接口、`day-log` 的门、优惠按岗位、建优惠的人 | `service/BarAdjustService.java`、`BarPromoService.java`；`controller/admin/order/BarOrderController.java`、`promo/BarPromoController.java`；测试 `fix-b-gift-cap`、`fix-b-promo`（新），`bar-promo`（改，照理不用），A 的测试里数退单记录条数的那几句（如果有） | WP-B0 |
| WP-B4 商家端共用 | 认平板、"我是谁"、续期不清版面、碰壁重取、接口 | 新 `utils/device.ts`；`utils/session.ts`、`utils/request.ts`、`api/bar.ts` | 第 4 节的接口约定（不用等后端写完） |
| WP-B5a 商家端主页面 | 导航、两版工作台、工作台不停住、"我的"、赠送面板、业绩页、登录和改密码 | `pages/home/index.vue`、`components/WorkStaff.vue`、`components/WorkBoss.vue`、`components/ItemAdjust.vue`、`components/PerfPanel.vue`、`pages/login/index.vue`、新 `pages/password/index.vue`、`pages.json` | WP-B4；真点要等 WP-B1、B2、B3 |
| WP-B5b 商家端其他页 | 沽清页、点单、结账、交班、出品、今日订单 | 新 `pages/soldout/index.vue`；`pages/order/index.vue`、`pages/pay/index.vue`、`pages/shift/index.vue`、`pages/output/index.vue`、`pages/orders/index.vue` | WP-B4（沽清页的路由登记在 WP-B5a 的 `pages.json` 里）；真点要等后端 |
| WP-B6a 后台框架 | 门禁、外框、路由、没有权限页、改密码页、登录改密码、接口类型 | `views/shop/guard.ts`、`views/shop/ShopLayout.vue`、`router/modules/remaining.ts`、新 `views/shop/none/index.vue`、新 `views/shop/password/index.vue`、`views/shop/Login.vue`、`api/bar/index.ts` | 第 4 节的接口约定 |
| WP-B6b 后台各页 | 员工页、优惠页、酒单、桌台、提成、门店设置 | `views/shop/staff/index.vue`、`views/shop/promo/index.vue`、`views/shop/menu/index.vue`、`views/shop/tables/index.vue`、`views/shop/commission/index.vue`、`views/shop/settings/index.vue` | WP-B6a |

**联调**（WP-B1 到 B3 都交了以后，一个人做）：删掉 `BarPermService` 里留着的 `requireSeeShop`、`Perms.isCanSeeShop`，全量编译，编译报错的地方就是漏改的；`grep -rn "canSeeShop" backend app admin-web tests` 应该一条都没有（02、05 这些文档里的除外）；`grep -rn "staffMapper.updateById" backend` 逐条看有没有只填了编号和别的栏的新对象（有就是会清岗位的坑）；`bash scripts/restart-backend.sh --build`；`node --test tests/` 连跑两遍；`node scripts/seed-demo.mjs`；再接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **切面切在底座的方法上**（`BarAccountRules`）：不改底座的代码，但依赖底座内部的样子：建店时用 `userService.createUser` 建店主、名额检查只在 `handleTenantInfo` 的两处用、启用走 `updateUserStatus`。现在查过是这样；以后换底座版本，这几处要再查，`fix-b-account` 是守门的测试。名额那一处是"把交给底座检查的上限加上停用的个数"，看着绕，类开头的注释要写清楚。底座还有没有别的绕开规矩的接口，这次只查了用户那一组（导入已关）；以后发现了加在 `BarBaseApiGuard` 里。
2. **平台进店的现状是查代码推出来的，没实测**：底座跨店访问那一套（权限跳过、角色缓存一半全平台共用一半按店分开）有好几层，要等 `probe-visit.mjs` 实测才算数。评审担心的"把平台的角色缓存成空"，照代码看现在不会发生（3.0.6 最后一条），留了守门测试。
3. **店长管员工要绕开底座的数据范围**（3.0.4）：漏包一处，店长改员工就会"接口回成功、其实没改"，或者重复的手机号悄悄存进去。`fix-b-manager` 逐个核对数据真的变了。
4. **赠送额度记在员工行上**：要守两条：一，改员工行别的栏不能用 `updateById`（岗位那一栏总是写，会被清空）；二，以后谁加新的"送"或"退送出去的"路，都要走 `BarAdjustService` 里同一对加减方法，不然额度会对不上。拆记录以后，A 的操作编号只写在第一条，核对退单要把 `split_of` 串着的几条一起比，漏了这一步，"点 2 杯送 1 杯、退 2 杯"重试一次会报"操作编号重复"。老的"送了又退"分不出退的是哪一条，迁移那一班的计数照毛数补。
5. **从 D 挪过来的三栏、跟 D 对不上的口径**：`from_gift`、`ref_id`、`split_of` 和三个索引 B 先加了，D 的 042 必须删掉这六样；忘了删，执行时报错，一跑就发现，不会悄悄出错。赠送额度按净数是 B 定的，D 方案 18:17 那一版还写着"B 按毛数、请用户定"；优惠的岗位列表"空"在 B 定稿里是"只有店主"，D 那一版写成"全部岗位"。D 动手前要照 B 改掉这几句（第 8 节）；后一条要是漏改，"仅店主"的优惠会被谁都能取消、并台时也拦不住，`fix-b-promo` ② 测的是 B 这一头，D 那一头要 D 的测试补。
6. **忘了交班时额度跨几晚**：A 只提醒、不自动交班，一班可能跨好几晚，赠送额度也是这几晚合用，第二晚员工可能一开门就看到"本班可赠 ¥0"。赠送面板上同时显示"11月29日 未交班"，提醒去交班。
7. **认平板的门槛 600 是行业惯例**（安卓把短边 600 以上的算平板），不是查证过的"标准"：折叠屏手机展开后会被当成平板（老板点一下"这台是我自己的"就行）；电脑浏览器打开网页版也算平板。
8. **"这台是我自己的"存在本地**：清掉应用数据、微信清缓存之后要重新点一次。
9. **老数据迁移的取舍是 Claude 定的**：原来开着"看全店的数"的岗位（新店自带的店长）迁过去以后看不到记账和提成表了，演示店店长岗位上现在没人，不影响；叫"店长"的岗位自动开上后台管理、建优惠；老优惠补成当时所有的岗位。真店还没有，影响只在演示店。
10. **首次登录改密码只在我们的两个界面里管**，后端别的接口不拦；已有账号、平台建的店主账号不逼着改。
11. **今日订单的合计只是界面上不显示**，每一行的金额照旧给，加起来还是算得出（3.0.2）。
12. **业绩排行放在"看营业数"下、排行里的提成数放在"看账和提成"下**，是 Claude 照两个开关的名字分的，用户没细说过。
13. **`/bar/work/mine` 改成要开通业绩和提成**：没开通的店，店员工作台上没有"我的业绩"了（照收费表，用户定过），用户看到时可能会问。
14. **员工页的岗位表从 6 列变 10 列**：1440 宽放得下，窄屏要横着滚；表头分"收银""管理"两组是 Claude 定的，界面要请用户看。
15. **账号名全平台唯一没有数据库兜底**：先查后建，同一瞬间两家店建同一个名字理论上能都建成（概率极小，登录时有"填店铺名"的老路兜着）；名额也是先查后建，同一瞬间加两个人可能多一个。
16. **新页面、新按钮定稿里没有**：沽清页、两个改密码页、"没有权限"页、店员工作台第四个快捷按钮和点单页的"沽清"，都是照现有版式排的，要截图请用户看。

Claude 定、要请用户过目的：店长默认开后台管理和建优惠、默认关看账和提成；叫"店长"的老岗位自动开这两样；开关的名字叫"后台管理"；管后台的人在员工页改不了自己、同岗位能互相改；删掉的店里的账号名也不能再用；底座的"导入账号"一律关掉（平台也关）；平台进店时平台自己的写操作要先退出访问、进店时不补岗位；赠送额度按净数（送了又退额度回来），送在上一班、退在这一班不加回本班，迁移那一班照毛数；赠送上限最多 10 万元；送酒优惠要"能赠送而且不限额"才能建；优惠存具体的岗位、以后新加的岗位不自动加进去、一个都不勾就是"仅店主"；建优惠的人能改、停用、删别人建的不超过自己的优惠；用不了的优惠在结账页直接不显示；岗位删光后优惠只剩店主能用；今日订单的合计只是界面上不显示；首次登录改密码只在界面上管、已有账号不逼；自己改密码不踢别的设备；后台改密码放在单独的 `/shop/password`；沽清不记是谁点的；平板门槛 600；"这台是我自己的"按账号分开记；业绩排行和提成数分属两个开关；`day-log` 跟交班记录同一个门；岗位删除点两下；员工页表头分两组、类名改 `sf-`；碰到任何业务错误都重取"我是谁"、两次至少隔 5 秒；改密码页的样式在页里自己写一份；上面第 16 条那几样新页面、新按钮的样子。

**最没把握的三处**：第一，账号名和名额靠切面切在底座的方法上，能做成，但是"看不见的规矩"，以后换底座版本或别人改代码时最容易被忽略；第二，平台进店现在到底能做什么，是读代码推的，要等 `probe-visit.mjs` 实测才算数；第三，赠送额度的数记在员工行上、按净数加减，要靠"改员工行不用 `updateById`"和"所有送、退送的路都走同一对方法"两条纪律守着，D 接着改退单时最容易碰到。

## 11. 评审意见的处理

评审一共 16 条（必须改 2 条、建议改 6 条、小问题 8 条）。每一条都回到备份的代码、A 和 D 的方案、本机库（只读，账号密码从 `代码/.env.local` 读，没打印）核对过，结果如下。

| # | 评审说的（级别） | 核实 | 怎么处理 |
| --- | --- | --- | --- |
| 1 | 赠送上限"锁住自己那一行再加总"在"可重复读"下不成立，几张单同时送会一起超（必须改） | 对。备份里 `adjust` 锁单之后就有 `requireNoPending`、读明细两句普通查询；A 定稿的 `hold()` 第一步也是普通读。快照在排队锁员工行之前就定了 | 照评审的第 (1) 种改：员工行上加 `gift_shift_id`、`gift_used`（023），锁住这一行读、当场判断、当场加（3.0.7）。没选第 (2) 种（`FOR SHARE` 去加总）：它借 `idx_tenant_shift` 锁住这一班的记录和后面的间隙，两个人同时各送一杯会各自拿着间隙锁再各自插记录，被判死锁。类开头注释写明为什么不能用普通查询（3.3）。⑦ 保留、连跑两遍，加 ⑩（两个人同时送不互相卡）。核对时另外查到：`BarStaffDO.positionId` 是"总是写"，计数要用只改这两栏的写法，不然岗位会被清空（3.0.7、3.2） |
| 2 | 后台把要改密码的人送去 `/login?change=1`，会被底座的守卫送回首页，来回跳成死循环（必须改） | 对。`main.ts` 先引 `./permission` 再引 `views/shop/guard`；`permission.ts` 第 133–135 行：有凭证去 `/login` 一律 `next({ path: '/' })`。停在"设置新密码"那一屏刷新也会掉进去 | 照改：新静态路由 `/shop/password`（不套 `ShopLayout`，两个守卫都放行），门禁把要改密码的人送到这里；登录页只管"刚登录这一下"，当场换成两栏（6.1、6.5）。7.4 第 7 步加"在设置新密码那一屏按刷新" |
| 3 | 改岗位时没带每班赠送上限，会悄悄变成不限；四个新开关"不填当关"实际是"不填不变"（建议改） | 对。`updatePosition` 是 `updateById`（备份 `BarStaffService` 第 93–100 行），后台页面逐个字段拼请求（`staff/index.vue` 第 118 行） | 照改：`position-create/update` 整条覆盖、所有字段必填；"不限"用单独的 `giftLimited` 表示，限额时 `giftCap` 必填（3.2 `PositionVO`、4.2、6.2）；`fix-b-manager` ⑫ |
| 4 | 底座的"导入用户"不走 `createUser`，绕开全平台重名和名额（建议改） | 对。`importUserList` 直接 `userMapper.insert`，重名只查本店，不查名额。本机库只读查过：普通套餐 111 里有 `system:user:import`、`create`、`update`（评审说的 `update-password`，本机库里没有这个菜单，不影响结论）。核对时另外查到同类的口子：底座的 `/system/user/update-status` 用的是 `system:user:update`，店铺套餐里有，启用时不查名额；B 让停用的不占名额以后，用它启用会超名额 | 两处都补：新拦截器 `BarBaseApiGuard` 对 `/admin-api/system/user/import` 一律报 `ACCOUNT_IMPORT_OFF`（在解析表格之前拦，平台也关，Claude 定）；切面多切 `updateUserStatus`，启用时按在职账号数查名额（3.0.5、3.4）。`fix-b-account` ⑤⑥ |
| 5 | "送了又退"占不占额度，跟第四部分"只算一次退单"不一致，不能留成"待定"（建议改） | 对。第四部分是用户同意直接改的；这一轮自动连着做，没人拍板 | 照第四部分按净数做：送了又退，额度回来。"退的是哪一条赠送"B 先记（D 方案 042 的 `from_gift`、`ref_id`、`split_of` 和三个索引挪进 B 的 023，找法、拆法、操作编号的核对法都照 D 方案 18:17 那一版的 3.0.6，B 写、D 复用），冲回时锁送的人那一行减掉（3.0.7）。送在上一班、退在这一班不加回本班（Claude 定）。⑥ 改成"额度回来"，加 ⑨⑪⑫。D 方案 18:17 那一版照 B 草稿写成"B 按毛数、请用户定"，跟这里对不上，第 8 节"给 D"写明以 B 为准、D 的 042 删掉那六样 |
| 6 | "全部岗位存成空、以后新加的也算"和"建优惠的人能改店主的优惠"两条没标 Claude 定（建议改） | 对。用户定的是"新建时默认全部岗位都勾上"（03 第 116 行）；1f-29 是"新加的岗位默认全关" | ① 改成存具体的岗位编号：新建默认勾上当时所有的岗位、老优惠迁移时补成当时所有的岗位、以后新加的岗位不在任何优惠里；一个都不勾 = 仅店主（Claude 定）（022、3.0.8、6.3）。D 方案 18:17 那一版照草稿写了"空 = 全部岗位"，第 8 节"给 D"写明要照 B 改。② 保留做法，标 Claude 定。两条都进第 10 节的过目清单。`fix-b-promo` ②⑨ |
| 7 | 平台进店三处细节：`requireOwner` 要读 `current()`；进店时别对登录人查角色，不然会把平台的角色缓存成空；A 有两处 GET 顺手写库（建议改） | ① 对，A 方案没写 `requireOwner` 怎么判断。② 做法对，理由不全对：照本机底座的代码，底座的进店拦截器在切店之前先按平台那家查过一次"能不能切换"，"这个人有哪些角色"已经缓存成对的；角色本身按店缓存、查不到的不存，所以现在不会缓存成空。但进店时对平台账号查角色，答案确实是错的（`me` 会回 `owner`、`platform` 都是假）。③ 对一半：A 定稿（17:40）里门店设置的 `get()` 已经改成只读、不插行；剩下的是 GET 岗位表时补岗位 | ① 所有"问现在这个人"的都走 `current()`，A 的 `requireOwner`、`requireReopen` 确认（必要时改成）读 `current()`（3.0.6 第 2 步、3.2）。② `current()` 和 `/bar/shop/me` 第一件事判断进店，不再对登录人调 `isOwner`、`of`、`hasAnyRoles`（3.0.6 第 2、3 步）；守门测试照加（`fix-b-visit` ⑥）。③ 进店时 `getPositionList()` 不补岗位（3.0.6 第 4 步，Claude 定）；`fix-b-visit` ⑤ |
| 8 | 优惠列表把本月用了几次、让了多少给了只开建优惠的人（建议改） | 对。备份 `BarPromoController.list` 第 45–61 行回 `monthCount`、`monthAmount` | 照改：只有店主和能看营业数的人有这两栏，别人回空，页面上这两列跟着藏（3.0.2、3.0.8、4.2、6.3）；`fix-b-promo` ⑧ |
| 9 | 今日订单的合计只是界面不显示，后端照样给每一行金额（小问题） | 对 | 不改做法，写明（3.0.2、第 10 节第 11 条、完成记录）：每一行的金额收银、退款、反结账、答客人都要用，单子详情里也看得到，真拦要牵动收银的几个接口；这一条防的是一眼看到全店今天收了多少 |
| 10 | 自己改密码时原密码限 6 到 16 位，平台建店的 4、5 位密码改不了（小问题） | 对。`TenantSaveReqVO`、`UserSaveReqVO` 都是 4 到 16 位；我们的登录接口不限长度，这样的店主能登进来 | 照改：原密码只要求不为空，新密码 6 到 16 位（3.0.9、3.2、4.1） |
| 11 | 测试缺三处：管后台的人做不了只给店主的事；店长改手机号撞号；名额并发（小问题） | 对 | ①② 加进 `fix-b-manager` ⑪⑩；③ 名额不加锁、不写并发断言，7.4 去掉"名额有并发的条"（3.0.5） |
| 12 | 用词：再输一次、两次输的不一样、表头小字、"管后台"；新页面新按钮没进待看清单（小问题） | 对，照 06 第 1.7 节 | 改成"确认新密码""两次密码不一致"；删掉表头那句小字；开关名改"后台管理"（Claude 定）；赠送面板顺手改成"本班可赠 ¥32"；沽清页、两个改密码页、没有权限页、工作台第四个按钮和点单页"沽清"截图列进待用户看（5.6、5.8、6.2、7.4、第 10 节） |
| 13 | 沽清先查后改，会把同一刻的"下架"盖回去（小问题） | 对 | 照改：一句带条件的更新，改到 0 行再查一次分清不存在还是已下架（3.0.10）；`fix-b-split` ⑥ |
| 14 | 改密码页要用登录页的胶囊样式，但那几个类写在登录页里，小程序页面样式不共用（小问题） | 对。`lg-cap`、`lg-input` 在 `pages/login/index.vue` 里，`App.vue` 里没有 | 改密码页自己写一份（`pw-` 开头），不动 `App.vue`（5.6，Claude 定） |
| 15 | 忘了交班时，赠送额度几晚合用，员工不知道为什么是 0（小问题） | 对。A 只提醒、不自动交班 | 写进第 10 节第 6 条；`gift-quota` 多回 `bizDate`、`overdue`，赠送面板那行字未交班时带上"11月29日 未交班"（3.0.7、4.1、5.4）；`fix-b-gift-cap` ⑬ |
| 16 | 碰壁重取只认两个错误码，漏了好几个"权限变了"的码（小问题） | 对 | 照改：任何业务错误都调 `markStale()`（`/bar/shop/me` 自己的错除外），300 毫秒合并、两次至少隔 5 秒（5.1，Claude 定） |

核对时另外查到、评审没提的（都已改进上面各节）：

- `BarStaffDO.positionId` 是 `FieldStrategy.ALWAYS`：新加的"改密码标记""赠送计数"要是用新对象 `updateById` 去改，会把这个人的岗位清成空。写法定成只改那几栏（3.0.7、3.0.9、3.2），联调时 `grep` 一遍（第 9 节），`fix-b-account` ④ 核对改密码之后岗位还在。
- 底座的启用接口不查名额（见第 4 条）。
- 一次退单拆成几条记录，跟 A 的操作编号唯一索引冲突：D 方案 18:17 那一版已经用 `split_of` 解决了，B 先做拆记录，就照 D 的写法一起做（3.0.7、023）。
- 评审引用的事实有两处跟现在不一样：A 的门店设置 `get()` 在 A 定稿里已经是只读；店铺套餐里没有 `update-password` 这一项菜单。都不影响评审的结论。
