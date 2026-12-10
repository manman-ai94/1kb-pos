# 整改 B：权限和员工 · 实现方案

> 2026-11-30 Claude 起草。依据：`文档/05-开发文档.md` 第 3、4 节和第 5 节"过目规矩"那张表（第 1、5、10 条）、"整改计划"B 那一行；`文档/规矩清单-2026-11-29.md` 第一部分第 1、5、10 题，第三、四、七部分里跟 B 有关的条目，第八部分的原话；`文档/03-决策记录.md` 第 102、113、116、120、124 行；`文档/02-系统设计.md` 第 2.2、2.5、2.6、2.9 节和第 3 节"岗位、员工、交班"；`文档/06-设计规范.md`（界面文字照第 1.7 节）；`文档/整改/A-收银和交班-方案.md`。
> 读代码读的是改动前的备份 `备份/整改前-2026-11-30/代码`（自动测试 123 条那一版）。下面说"现在"指备份里的样子，说"A 之后"指 A 方案做完的样子。B 的代码在 A 做完之后写：B 改的类里凡是 A 也改过的，B 的改动叠在 A 的结果上；A 定下的做法（营业日跟着班走、`hold(动作)`、岗位只补一次、反结账、清台、今日订单按营业日、`/bar/work/mine` 改成本班……）一律沿用。
> 这份只写怎么做，不改代码。规矩清单的编号（比如 1f-13）指清单第八部分那一条。凡是 Claude 自己定、用户没定过的做法，标"（Claude 定）"。

## 0. 先说结论

- 岗位上能设的从 6 样变成 10 样：原来的退单、赠送、最多优惠到、退款、交班，加上**每班赠送上限、看营业数、看账和提成、建优惠、管后台**；原来的"看全店的数"拆掉。老数据：开着"看全店的数"的岗位改成只开"看营业数"，"看账和提成"一律先关（房租工资和全员提成默认只给店主）；名字叫"店长"的岗位顺手开上"管后台"和"建优惠"（Claude 定）。
- "谁能做什么"仍然只在 `BarPermService` 一处算。新加一个"不超过自己"的检查，店长给别人开权限、员工建优惠都用它。
- 底座的三件事不动底座的代码，在酒吧模块里加两样"外挂"：一个切面，管账号名全平台不重名、停用的账号不占名额；一个拦截器，让平台进店只能看。
- 店长管员工时要绕开底座的"数据范围"：没有底座角色的账号（我们建的员工都没有）只能查改自己，不绕开的话店长改名、改密码、停用会悄悄不生效或报"用户不存在"。这是这一步最容易漏的坑（3.0.4）。
- 平板认法改成看屏幕短边（短边 ≥ 600 算平板，手机横过来不算）；平板上默认店员版，"这台是我自己的"记在这台设备上、按账号分开记。这一条只管界面怎么显示，后端不认设备。
- 工作量：数据库 3 个脚本；后端改 27 个类、新加 3 个；商家端 18 个文件（新加 2 页、1 个工具）；店铺后台 12 个文件（新加 1 页）；测试新加 6 个文件约 40 条、改 11 个旧文件（其中 2 个照理不用改，跑一遍确认）。按第 9 节拆成 9 个包，地基包先做，其余几包可以同时写。

## 1. 总览：每一条落到哪一节

| # | 要做的 | 规矩编号 | 主要在 |
| --- | --- | --- | --- |
| 1 | 预设优惠按条勾岗位：新建默认全部岗位；没分岗位的人不能用；店主都能用 | 第 1 题（4b-1、1f-补1） | 2（022）、3.0.8、3.2（BarPromoService、BarPromoController）、4、6.3 |
| 2 | 平板默认店员版；认平板改看屏幕短边；老板自己的平板在"我的"里点"这台是我自己的" | 第 5 题（1f-19）；第七部分"吧台公用平板" | 5.1、5.2、5.3 |
| 3 | 赠送每班上限：每人每班各算各的，按原价，不填就是不限；超了送不了；预设送酒不算；店主不受限；赠送面板上显示还能送多少 | 第 10 题（1f-16） | 2（020）、3.0.7、3.2（BarAdjustService、BarOrderController）、4、5.4、6.2 |
| 4 | 店长能在后台管酒单、桌台、员工：岗位加"管后台"开关，只能给别人开不超过自己的权限；后台侧栏写真实的岗位名 | 第三部分（1f-13）；1f-3 | 2（020）、3.0.3、3.0.4、3.2（BarStaffService 等）、6 |
| 5 | 有权限的员工能建优惠：岗位加"建优惠"开关，他建的优惠不能低于他自己的"最多几折" | 第三部分（4b-2）；第七部分"谁能建预设优惠" | 2（020）、3.0.8、6.3 |
| 6 | 店员一键沽清 | 第三部分（1f-14） | 3.0.10、4、5.5 |
| 7 | "看全店的数"拆成"看营业数"和"看账和提成"；房租工资、全员提成默认只给店主；今日订单顶上的合计只给能看营业数的人 | 第四部分（1f-18、4a-11、3b-19、4c-24、1e-40） | 2（020）、3.0.1、3.0.2、3.2（各控制器）、5.3、5.7、6 |
| 8 | "每人卖了多少"收进"业绩和提成"模块：没开通的店，老板工作台、员工页不显示每个人的业绩，店员工作台不显示"我的业绩"，小结不写谁卖得最多；交班单上每个人卖了多少照旧 | 第三部分（1e-41、3b-16） | 3.0.11、3.2（BarWorkController、BarStaffController、BarDigestService）、5.3、6.2 |
| 9 | 员工页"最多优惠到"补 7.5 折、6 折 | 1f-4 | 6.2 |
| 10 | 首次登录改密码（顺带：员工能在"我的"里自己改密码，Claude 定） | 1f-21 | 2（021）、3.0.9、4、5.6、6.5 |
| 11 | 停用前问一句；添加员工默认选权限最少的岗位 | 1f-24、1f-30 | 6.2 |
| 12 | 停用的账号不占名额 | 1f-补7 | 3.0.5、3.2（BarStaffService） |
| 13 | 平台建店时店主账号名全平台不重名 | 第三部分（1f-22） | 3.0.5 |
| 14 | 平台进店：先实测现在能做什么，再改成只能看 | 1f-20 | 3.0.6、6.1、7.2 |
| 15 | 关掉模块后工作台不再停住；回到工作台重新取权限和开通情况；店主改了权限，员工手机上的按钮也跟着变 | 3a-4、3a-补3、1f-15 | 5.1、5.3 |

不在 B 的（避免两步都做或都不做，这里点名）：别人给的折扣谁能撤（1f-8，D）；删优惠点两下（4b-25，D）；记账里谁能删别人记的（4a-13，E）；存酒延期、作废谁能做（3a-10，E）。

## 2. 数据库改动

### 2.1 脚本清单

都放 `代码/backend/sql/bar/`，用 B 的号段，按文件名顺序排在 A 的 013–017 之后，`bash 代码/scripts/migrate-db.sh` 执行。没有新表。跟 A 一样：MySQL 的 `ADD COLUMN` 不能重跑，**执行前先 `bash 代码/scripts/backup-db.sh`，先在恢复出来的副本库上试跑**。

| 文件 | 管什么 |
| --- | --- |
| `020_position_perms.sql` | 岗位加五栏；"看全店的数"迁到"看营业数"；叫"店长"的岗位开上管后台和建优惠 |
| `021_staff_password.sql` | 员工加"下次登录先改密码" |
| `022_promo_positions.sql` | 预设优惠加"哪些岗位能用" |

### 2.2 每个脚本的内容

**020_position_perms.sql**

```sql
-- 整改 B：岗位上能设的从 6 样变成 10 样。"看全店的数"拆成"看营业数"和"看账和提成"。
ALTER TABLE `bar_position`
  ADD COLUMN `gift_cap` int NULL COMMENT '每班最多送多少，单位：分。空着是不限。按原价算，每人各算各的，预设优惠送的不算' AFTER `can_gift`,
  ADD COLUMN `can_see_sales` bit(1) NOT NULL DEFAULT b'0' COMMENT '看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单' AFTER `can_shift`,
  ADD COLUMN `can_see_books` bit(1) NOT NULL DEFAULT b'0' COMMENT '看账和提成：记账、房租工资、全员的提成' AFTER `can_see_sales`,
  ADD COLUMN `can_promo` bit(1) NOT NULL DEFAULT b'0' COMMENT '建优惠：建、改、停用、删预设优惠，不能超过自己的权限' AFTER `can_see_books`,
  ADD COLUMN `can_admin` bit(1) NOT NULL DEFAULT b'0' COMMENT '管后台：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限' AFTER `can_promo`,
  MODIFY COLUMN `can_see_shop` bit(1) NOT NULL DEFAULT b'0' COMMENT '已拆成 can_see_sales 和 can_see_books（2026-11-30），代码不再读写，收尾时删掉';

-- 原来开着"看全店的数"的，只开"看营业数"；"看账和提成"一律先关（房租工资和全员提成默认只给店主）
UPDATE `bar_position` SET `can_see_sales` = `can_see_shop`;
-- 叫"店长"的岗位，照新店自带的样子开上"管后台"和"建优惠"（Claude 定）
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
  ADD COLUMN `position_ids` json NULL COMMENT '哪些岗位能用。空着是全部岗位（以后新加的岗位也算）；没分岗位的人一律不能用；店主都能用' AFTER `enabled`;
```

已经有的优惠都是空，也就是全部岗位，跟用户定的"默认全部"一致。

### 2.3 老数据补完以后的样子

- 演示店二楼酒馆：店长岗位（现在没人在上面）是 退单、赠送、7 折、退款、交班、看营业数、建优惠、管后台 开，看账和提成 关；调酒师（小周）、服务员（阿杰）原来就没开"看全店的数"，两个新开关都是关。五条演示优惠都是全部岗位能用。
- 小周、阿杰下次登录不会被要求改密码，`代码/本机测试账号.md` 里的密码照样能用。
- 顺手查一遍有没有已经重名的账号（只看，不改）：`SELECT username, COUNT(*) c FROM system_users WHERE deleted = 0 GROUP BY username HAVING c > 1;`。以前跑测试留下的"same……"那种（bar-login 测试故意建的同名账号，在已经删掉的测试店里）会列出来，不影响什么；真店的重名要报给用户。

## 3. 后端改动

### 3.0 几个难点的做法

#### 3.0.1 岗位的十样、新店自带的三个岗位

| 能设的 | 栏 | 管什么 | 新店自带的店长 | 调酒师、服务员 |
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
| 管后台 | `can_admin` | 见 3.0.3 | 开 | 关 |

- 店主不属于任何岗位，十样全开、不限、不受上限（同现在）。
- 新店自带的三个岗位在 A 之后由 `BarShopSettingService.seedPositionsOnce` 只补一次；B 只改补进去的样子（上表）。店长默认关"看账和提成"、开"管后台"和"建优惠"是 Claude 定的：照用户定的"房租工资只给店主"和"店铺后台给老板、店长用"（05 第 3 节）推出来的。
- 店主自己新加的岗位照旧全关（1f-29 照现在）。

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
| 以前的交班单、交班记录 | 交班或看全店的数 | 交班或看营业数 |
| 今日订单顶上的合计 | 人人 | 看营业数（商家端不显示，见 5.7；每一行照旧人人看得到，退款要用） |
| 今日订单里的退送、退款明细（A 新加的 `day-log`） | A：人人 | 交班或看营业数（A 方案第 4.1 节留给 B 收紧的，Claude 定成跟交班记录同一个门） |
| 店员工作台的"我的业绩"、提成 | 人人（提成要开通） | 开通了业绩和提成才有（3.0.11） |

平板上默认店员版（5.2）只决定界面上显示哪一版，后端照样按人给数；所以上表都是"这个人能不能看"，跟在哪台设备上无关。

#### 3.0.3 管后台，和"只能给别人开不超过自己的"

**管后台能做的**：酒单（分类增改删、商品增改删和改价、在售/沽清/下架）、桌台（区域、桌台、批量加、启用停用）、员工和岗位。**不包括**：门店设置（A，只有店主）、提成规则、房租工资（只有店主）、模块开关（平台）。

**"不超过自己"怎么算**（`BarPermService.within(我, 岗位)`，只有一处）：

1. 我是店主：一律不超过。
2. 八个开关（退单、赠送、退款、交班、看营业数、看账和提成、建优惠、管后台）：岗位开着的，我也得开着。
3. 最多优惠到：岗位的数不能比我小（数小就是优惠深）。我是"不限"就不管。
4. 每班赠送：岗位开了赠送时，我的上限是空（不限）就不管；我有上限的话，岗位必须也有上限，而且不比我的大。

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
- 岗位表、员工名单每一行回两个标记给界面用：岗位 `editable`（能改开关、改名、删）和 `assignable`（能把人分进来）；员工 `editable`。界面按它变灰，后端照样拦。

#### 3.0.4 底座的"数据范围"：店长改员工要绕开

- 底座给每个账号算"能看到哪些人"：没有任何底座角色的账号只能看到、改到自己（`PermissionServiceImpl.getDeptDataPermission`：角色为空就 `self = true`；`system_users` 表按这个过滤）。店主有底座的 `tenant_admin` 角色，范围是全部，所以现在没出问题。
- 我们在员工页建的员工都没有底座角色。店长调底座的用户接口时：查别人查不到（底座的 `updateUserPassword`、`updateUserStatus` 会先按编号查人，查不到就报"用户不存在"），改别人改不到（`updateById` 被加上"只能改自己"的条件，0 行，**不报错**），连底座建账号时的名额计数也只数到他自己（名额检查形同虚设）。
- 所以 `BarStaffService` 里调底座的地方一律包在 `DataPermissionUtils.executeIgnore(...)` 里：`userMapper.updateById`、`userMapper.selectByMobile`、`userService.createUser`、`userService.updateUserPassword(id, 密码)`、`userService.updateUserStatus`、在职账号计数；`getUserList`、`requireStaff` 现在已经包了。谁能改谁，由 3.0.3 的检查管。只看本店的那道条件（店铺编号）是另一套，不受影响，别家店照样碰不到。
- 测试里每个"店长改员工"的动作，都要回头查一遍数据真的变了（7.2 的 `fix-b-manager`），不能只看接口回了成功。

#### 3.0.5 账号名全平台不重名、停用的不占名额：在酒吧模块里加一个切面

为什么用切面：店主账号是平台建店时底座的 `TenantServiceImpl.createTenant` 里顺手建的，员工页之外还有底座的 `/system/user/create`（测试在用），这些都不经过我们的代码。按规矩不改底座业务代码，就在酒吧模块里用 Spring 的切面（`@Aspect`，底座本身也在用，比如 `TenantIgnoreAspect`）在底座的方法前后加检查。底座的服务都是从别的类注入进来调用的（`TenantServiceImpl` 调 `userService.createUser`、我们的 `BarStaffService` 调 `userService`），所以都会经过切面。

新类 `framework/BarAccountRules`（`@Aspect @Component`），五处：

| 切在哪 | 做什么 |
| --- | --- |
| `TenantService.createTenant(TenantSaveReqVO)` 之前 | 查 `username` 在所有店里有没有人用；有就报 `STAFF_USERNAME_TAKEN`。在建店之前就拦，店、角色都还没建 |
| `AdminUserService.createUser(UserSaveReqVO)` 之前 | 同上。兜住所有建账号的路：员工页、底座的用户接口、建店时建店主 |
| `AdminUserService.updateUser(UserSaveReqVO)` 之前 | 账号名改成别人在用的（不算他自己）就报错。底座的用户管理能改账号名，员工页不能 |
| `AdminUserService.registerUser(AuthRegisterReqVO)` 之前 | 同上（底座的自助注册默认关着，顺手兜住） |
| `TenantService.handleTenantInfo(TenantInfoHandler)` 外面包一层 | 把交给底座名额检查的那家店抄一份，`accountCount` 加上这家店已停用的账号数，再交给底座原来的检查。效果就是停用的不占名额 |

- "有没有人用"：`TenantUtils.executeIgnore` + `DataPermissionUtils.executeIgnore` 里 `userMapper.selectCount(username = ?, id != 自己)`。底座的"删除"是打标记，删掉的账号不算；停用的、已删掉的店里的账号照样算（删掉的店里的账号名也不能再用，Claude 定，宁可严）。数据库的排序规则不分大小写，`XiaoZhou` 和 `xiaozhou` 算重名，跟底座登录时的查法一致。
- `BarStaffService.createStaff` 里现在那段"账号名全平台唯一"的检查删掉，统一交给切面（一处）。错误码沿用 `STAFF_USERNAME_TAKEN`（1_100_007_007，"这个账号名已经有人用了，换一个"）。
- 名额那一处为什么能这样包：底座里 `handleTenantInfo` 只在两处用，`createUser` 和 `registerUser`，都是"账号数到了上限就不让建"（查过 `AdminUserServiceImpl` 第 108、140 行）。以后换底座版本要再查一遍（第 10 节）。
- `BarStaffService` 自己先查一遍在职账号数（停用的不算），满了报 `STAFF_QUOTA_FULL`"在职账号已满 20 个，先停用不用的账号"，免得店主看到底座的原话"超过租户最大租户配额"；启用一个停用的员工时也查（启用之后会超的不让启用）。
- 同时建同名账号（两家店在同一瞬间建同一个名字）理论上能都建成：先查后建，中间没锁。不加全平台的唯一索引，因为那要改底座的表，而且删掉的账号会一直占着名字（Claude 定）。真碰上了，登录时会提示填店铺名（现在就有这条路），不会登错店。

#### 3.0.6 平台进店只能看

**现在能做什么**（查代码得出的，**还没实测**，动手前先实测，见下面第 5 步）：

- 底座有"平台切换进某家店"的功能：平台账号请求时带 `visit-tenant-id` 头，`TenantVisitContextInterceptor` 把这次请求的店铺换成那家店，并在登录信息上记 `visitTenantId`。这时底座的 `SecurityFrameworkUtils.skipPermissionCheck()` 为真，`@ss.hasAnyRoles`、`@ss.hasPermission` 一律放行。
- 所以凡是只靠 `@PreAuthorize(BarRoles.CAN_MANAGE)` 拦的都能做：改酒单改价、桌台、加员工改密码停用、改岗位权限、预设优惠、提成规则、房租工资、存酒延期作废；底座的接口也一样（比如 `/system/user/create` 能直接在店里建账号，绕开我们的岗位和账号规矩）。
- 不看权限的也都能做：开台、点单、出品、换桌、并台、收现金和团购券、出码、存酒取酒、记一笔。
- 走 `BarPermService` 的做不了：他在那家店既不是店主（他的角色在平台那家，按那家店去查查不到），也没有岗位，所以退单、赠送、打折、退款、交班、看全店的数都被拦。
- `/bar/shop/me` 会报错：按那家店去查平台账号查不到，`user.getNickname()` 空指针。

**改成**：

1. 新类 `framework/BarVisitGuard`（`HandlerInterceptor`）+ `framework/BarWebConfig`（`WebMvcConfigurer`，挂在所有 `/admin-api/**` 上，跳过 `yudao.tenant.ignore-visit-urls` 里那几条，也就是登录和个人资料）。请求有登录人、带了 `visit-tenant-id` 而且跟登录人自己的店不一样、方法不是 GET/HEAD/OPTIONS，就抛 `PLATFORM_VIEW_ONLY`"平台进店只能看，不能改"。酒吧的接口和底座的接口一起管住。直接读请求头，不依赖它跟底座拦截器谁先谁后。
   - 顺带兜一道防串店（Claude 定）：带了别家店的 `visit-tenant-id`、而登录人不是平台那家的账号（登录人的店铺编号不是平台的 1，跟 `BarAuthController.PLATFORM_TENANT_ID` 同一个数），不管看还是改一律拒绝（同一个错误码）。现在底座已经会拒绝（要有"租户切换"这一项权限，2026-11-30 查过本机库，店铺用的"普通套餐"里没有这一项），这一道是防以后有人把它加进套餐。
2. `BarPermService.visiting()`：登录信息上的 `visitTenantId` 不为空、跟登录人自己的店不一样。`current()` 碰上 visiting 返回 `Perms.platformView()`：跟店主一样什么都开（所以只给店主看的也看得到，A 和 E 用 `requireOwner` 拦的查看接口也放行），岗位名写"平台"，`readOnly = true`。改的接口反正在第 1 步就被拦了，这里放开只是为了"能看"。
3. `/bar/shop/me` 碰上 visiting：`platform = true`、`owner = false`、`readOnly = true`，名字用 `TenantUtils.executeIgnore` 去平台那家查，`perms` 用上面那份，`modules` 是这家店开的。
4. 店铺后台碰上 `readOnly`：每一页都能进、所有改的按钮都不显示，侧栏写"平台 · 只读"（6.1）。
5. **先实测**：写 `代码/scripts/probe-visit.mjs`（建一家测试店，用平台账号带 `visit-tenant-id` 挨个调一遍下面这些接口，打印每一个回的代码和字，最后删店），在写第 1 步之前对着 A 做完的后端跑一次，结果原样写进 05 的 B 完成记录。要是跟上面查代码的结论不一样，先停下来看为什么，再定拦法。要调的：GET `/bar/shop/me`、`/bar/category/list`、`/bar/staff/list`、`/bar/work/boss`；写 `/bar/category/create`、`/bar/product/create`、`/bar/table/create`、`/bar/staff/position-create`、`/bar/staff/create`、`/system/user/create`、`/bar/order/open`、`/bar/order/place`、`/bar/pay/pay`（现金）、`/bar/pay/discount`、`/bar/order/gift-item`、`/bar/promo/create`、`/bar/perf/rule-save`、`/bar/ledger/fixed-save`、`/bar/shift/open`、`/bar/wine/store`。
- 平台在底座的页面里选了"访问某家店"以后，平台自己的写操作（建店、开模块）也会被拦，要先退出访问。这正是"进店只能看"的意思；平台后台（第 5 批）做"进店看看"时照这个来。

#### 3.0.7 赠送每班上限

- 存在岗位上：`bar_position.gift_cap`，单位分，空着是不限；岗位开了赠送才有用。员工页按元填，0 不收（"不限就空着"），最多 10 万元（Claude 定）。
- 管谁：手动赠送（`/bar/order/gift-item`），包括反结账中的单上送的。**不管**：预设优惠送的（`giftItemByPromo`，用户定的"另有第 1 条的岗位勾选管着"）、店主。
- 怎么数：这一班里、这个人动手送的、手动的赠送记录的金额加起来（`bar_order_adjust`：`type = 赠送`、`promo_id` 为空、`operated_by = 我`、`shift_id = 这一班`；金额就是记录上按原价记的那个数，用户定的"按送出去的酒的价钱算"）。新的一班重新算。
- 什么时候查：只有手动赠送、做的人不是店主、岗位有上限时才查。在 `BarAdjustService.adjust` 的事务里，锁单之后、A 加的"这个操作编号做过没有"之后、`hold("赠送")` 拿到这一班之后，再锁住自己在 `bar_staff` 的那一行（`FOR UPDATE`），读岗位的上限，算已经送了多少；加上这次超了就报 `GIFT_CAP_EXCEEDED`"本班还能送 32 元，超出的请店主来送"，整个事务回滚。锁自己那一行是为了同一个人在两台手机上同时送两桌时排队，不然两边都看到"还没送"会一起超。上锁顺序固定成"订单 → 班次（共享锁）→ 自己的员工行"，别的地方改员工行（`BarStaffService` 换岗位）不碰订单和班次，不会互相卡死。
- 送了又退（退单把送出去的那杯退掉）：额度不退回（Claude 定）。原因：一样酒可能好几个人都送过，退掉的是谁送的那一杯分不清；而且"先送再退、再送"本来就该少见，额度宁可紧一点。
- 赠送面板上的"还能送多少"：新接口 `GET /bar/order/gift-quota`（`BarAdjustService.giftQuota(userId)`），回 `{cap, used, left}`；现在没有进行中的班时 `used = 0`；店主和不限的 `cap`、`left` 都是空。

#### 3.0.8 预设优惠按条勾岗位，有权限的员工建优惠

**用**（结账页点一条优惠）：

- `canUsePromo(我, 优惠)` = 我是店主；或者我有岗位，而且优惠的 `position_ids` 是空（全部岗位）或者包含我的岗位。没分岗位的人一律不能用。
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
- 改、停用、删一条已有的优惠：这条优惠本来就不超过我（不然报 `PROMO_ABOVE_ME`"这条优惠超出了你的权限，只有店主能改"）；改完也不能超过。比如店主建的"老板朋友 5 折"，最多 9 折的人只能看，不能改、不能停、不能删。
- 勾岗位：空 = 全部岗位；勾了就只有这几个。勾的岗位必须是本店现有的（别家店的、删掉的报 `PROMO_POSITION_INVALID`"有的岗位已经不在了，刷新后再试"），至少一个，去重。岗位后来删了：这条优惠里它的编号不再算；一个都不剩时只有店主能用，后台显示"无"（Claude 定）。
- 列表（`/bar/promo/list`）每条多回 `positionIds`、`positionText`（"全部岗位"或"店长、调酒师"）、`editable`。
- 建优惠的人拿不到员工页的岗位表（那要管后台），所以新加 `GET /bar/promo/position-options`，只回岗位的编号和名字。

#### 3.0.9 首次登录改密码

- 存在 `bar_staff.must_change_pwd`。店主或管后台的人建账号（`/bar/staff/create`）、给别人重设密码（`/bar/staff/update` 带了新密码）之后是 1；员工自己改过（`/bar/auth/password`）之后是 0。店主在员工页改自己的密码不算重设，不置 1。
- 登录（`/bar/auth/login`）和"我是谁"（`/bar/shop/me`）都回 `mustChangePassword`。商家端、店铺后台登录完先进改密码那一步，改完才往下走；商家端每次回到主页、后台每次换页也看一眼"我是谁"，中途关掉应用再打开照样会被带回去。
- 只在我们自己的两个界面上管，后端的其他接口不拦（Claude 定）。为的是员工的密码只有他自己知道，防的不是攻击；每个请求都查一次数据库不值得。
- 已经有的账号不逼着改（迁移补 0）；平台建店时建的店主账号这一次也不逼（平台知道这个密码，等第 5 批做平台后台建店时一起定）（Claude 定）。
- 自己改密码：`POST /bar/auth/password {oldPassword, newPassword}`，新密码 6 到 16 位、不能跟原来一样；原密码交给底座的 `updateUserPassword(id, UserProfileUpdatePasswordReqVO)` 去验（它会先核对原密码），底座报原密码不对时换成我们的 `PASSWORD_OLD_WRONG`"原密码不对"。改完不踢掉他别的已登录的设备（Claude 定：都是他自己的）。人人能用，店主也能用。
- 演示数据：`seed-demo.mjs` 新建的员工账号（全新库时的阿杰、新加的店长老王，见 7.4）建完马上用这个人的身份调一次自己改密码，换成一个新的随机密码，写进 `本机测试账号.md`，所以演示账号不会被要求改密码。

#### 3.0.10 店员一键沽清

- 新接口 `POST /bar/product/sold-out {id, soldOut}`：登录了就能做（平台进店时被拦），只在"在售"和"沽清"之间切；下架的报 `PRODUCT_OFF_SHELF`"已下架的酒不能沽清"。`BarCatalogService.setSoldOut`。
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
| `BarAccountRules` | `framework/`（新包） | 切面：账号名全平台不重名（建店、建账号、改账号名、注册）；停用的不占名额（3.0.5） |
| `BarVisitGuard` | `framework/` | 拦截器：平台进店时除了查看一律拦下（3.0.6） |
| `BarWebConfig` | `framework/` | 把 `BarVisitGuard` 挂到 `/admin-api/**`，跳过底座的 `ignore-visit-urls` |

没有新表，所以没有新的数据对象和 Mapper。

### 3.2 改的类（按类列）

**BarPositionDO**：加 `giftCap`（`@TableField(updateStrategy = FieldStrategy.ALWAYS)`，改成"不限"时要能写回空）、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`；去掉 `canSeeShop`。

**BarStaffDO**：加 `mustChangePwd`。

**BarPromoDO**：加 `positionIds`（`List<Long>`，`JacksonTypeHandler`，空 = 全部岗位）。

**BarRoles**：

- `OWNER = "@ss.hasAnyRoles('tenant_admin', 'super_admin')"`：只有店主。
- `ADMIN = "@barPermService.canAdmin()"`：店主或者管后台的人。
- `CAN_MANAGE`：标 `@Deprecated`，等于 `OWNER`，B 改到的文件都换成 `OWNER`；没改到的（`BarWineController`）先留着，收尾时删。名字容易让人以为是"管后台"，所以换掉。

**ErrorCodeConstants**：见 3.4。

**BarPermService**

- `Perms` 多 `positionId`、`giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`readOnly`，去掉 `canSeeShop`；`all()`、`none()`、`of(position)` 跟着改；新 `platformView()`（= `all()` 加 `readOnly`，岗位名"平台"，3.0.6 第 2 步）。
- `of(userId)`：同现在，多带岗位编号。`current()`：`visiting()` 时回 `platformView()`。新 `visiting()`。
- 新 `requireSeeSales()`（文字"看营业数"）、`requireSeeBooks()`（"看账和提成"）、`requireAdmin()`（"管后台"）、`requirePromo()`（"建优惠"）、`requireShiftOrSales()`（交班或看营业数，文字"看交班记录"），都抛 `PERM_DENIED`。
- 新 `canAdmin()`：给 `BarRoles.ADMIN` 的 `@PreAuthorize` 用。
- 新 `within(我, 岗位)`、`requireWithin(我, 岗位)`：3.0.3 的四条，`requireWithin` 按哪一条不满足抛 `PERM_GRANT_SWITCH`、`PERM_GRANT_FLOOR`、`PERM_GRANT_GIFT_CAP`。
- 新 `promoWithin(我, 优惠)`、`requirePromoWithin(我, 优惠, 新建还是改)`：3.0.8 的几条，新建或改出来的超了抛 `PROMO_BEYOND_FLOOR` 或 `PROMO_GIFT_DENIED`，改已有的、而原来那条就超了抛 `PROMO_ABOVE_ME`。
- 新 `canUsePromo(我, 优惠)`。
- A 加的 `requireOwner`、`requireReopen` 不动。
- 地基包里先留一个 `@Deprecated` 的 `requireSeeShop()`（转调 `requireSeeSales`）和 `Perms.isCanSeeShop()`（回 `canSeeSales`），让别的包没改完之前也能编译；联调时删掉，编译报错的地方就是漏改的。

**BarStaffService**

- 新店自带的三个岗位改成 3.0.1 的样子（A 的 `seedPositionsOnce` 里那段）。
- `createPosition`、`updatePosition`、`deletePosition`：加 3.0.3 的检查（`POSITION_IS_MINE`、`POSITION_ABOVE_ME`、`requireWithin`）；`validatePosition` 加 `giftCap`：空或者 1 分到 10 万元（`GIFT_CAP_INVALID`）。
- `createStaff`：查岗位存在 → 不是店主就看分到的岗位是不是不超过自己（`within`），超过报 `POSITION_ABOVE_ME` → 在职账号数（停用的不算，`DataPermissionUtils.executeIgnore`）满了报 `STAFF_QUOTA_FULL` → 删掉账号名全平台唯一那段（交给切面）→ `DataPermissionUtils.executeIgnore` 里调 `userService.createUser` → 分岗位 → `must_change_pwd = 1`。
- `updateStaff`：不是店主时对方是店主报 `STAFF_IS_OWNER`、是自己报 `STAFF_SELF_EDIT`、对方现在的岗位超过自己报 `STAFF_ABOVE_ME`、换去的岗位超过自己报 `POSITION_ABOVE_ME`；查手机号重复、改名字手机、改密码都包 `DataPermissionUtils.executeIgnore`；带了新密码而且改的不是自己 → `must_change_pwd = 1`，并照旧踢下线。
- `updateStaffStatus`：现有的两条（店主停不了、不能停自己）+ 不是店主时对方岗位不超过自己；启用时查名额；调底座包 `DataPermissionUtils.executeIgnore`。
- 新 `changeOwnPassword(old, new)`、`mustChangePassword(userId)`、`enabledCount()`。
- 新 `positionFlags(我, 岗位)`、`staffEditable(我, 账号, 岗位)`，给控制器拼 `editable`、`assignable` 用。
- 类开头的注释改（3.3）。

**BarStaffController**

- 类上的 `@PreAuthorize(BarRoles.CAN_MANAGE)` 换成 `BarRoles.ADMIN`。
- `PositionVO`：加 `giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`（这四个不填当关，不加 `@NotNull`）、`editable`、`assignable`（只在返回时有）；去掉 `canSeeShop`。
- `StaffVO`：`monthAmount` 改成可空（3.0.11）；加 `editable`。
- `list`：A 之后按营业日的本月；只在开通了业绩和提成、而且看的人有看营业数时才算业绩。
- `CreateVO` 的密码说明不变（6 到 16 位）。

**BarAuthController**：`login` 回的 `LoginRespVO` 加 `mustChangePassword`（登录成功后在那家店里查 `bar_staff`，店主和平台都是假）；新 `POST /bar/auth/password`（`PasswordVO`：`oldPassword`、`newPassword`，6 到 16 位）。

**BarShopController**：`me` 多回 `mustChangePassword`、`readOnly`；visiting 时照 3.0.6 第 3 步；A 加的 `bizDate` 照留。

**BarCatalogService**：新 `setSoldOut(id, soldOut)`。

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

**BarAdjustService**：`adjust` 里手动赠送查上限（3.0.7）；新 `giftQuota(userId)`。注入 `BarStaffMapper`、`BarPositionMapper`、`BarPermService`。

**BarPromoService**：

- `create/update/setEnabled/delete` 里加 3.0.8 的"建优惠的人不能超过自己"（服务自己取 `permService.current()`）；`clean` 多校验 `positionIds`；`update` 的整条覆盖多写 `position_ids`。
- `apply`：锁单 → 查优惠 → 停用、时段（A、D 的写法）→ `canUsePromo`，不能用报 `PROMO_POSITION_DENIED`。
- 新 `usableFor(我)`（启用的、我能用的）、`positionText(优惠, 岗位名)`。
- 类开头那句"店员用它不看岗位的折扣权限、赠送权限；建和改只有店主能做"改掉（3.3）。

**BarPromoController**：`list/create/update/enable/delete` 的 `@PreAuthorize(CAN_MANAGE)` 去掉，改成第一行 `moduleService.require(PROMO)`、第二行 `permService.requirePromo()`；`usable` 只回能用的；`PromoVO` 加 `positionIds`、`positionText`、`editable`；`SaveVO` 加 `positionIds`；新 `GET /bar/promo/position-options`。

**配置和脚本**：`scripts/seed-demo.mjs`（3.0.9 和 7.4：新加店长老王、新建的账号自己改一次密码）；新 `scripts/probe-visit.mjs`（3.0.6 第 5 步）。

### 3.3 新规矩写进哪个类开头的注释

| 类 | 写什么 |
| --- | --- |
| `BarPermService` | 十样能设的各管什么（3.0.1、3.0.2 的两张表压成几句）；"不超过自己"的四条；预设优惠谁能用、建优惠的人不能超过自己；平台进店只能看；平板默认店员版只是界面，后端按人给数 |
| `BarRoles` | `OWNER` 和 `ADMIN` 各是谁；`CAN_MANAGE` 已作废 |
| `BarStaffService` | 店主和管后台的人分别能管谁（3.0.3 的表）；为什么调底座要绕开数据范围（3.0.4）；账号名和名额交给切面；首次登录改密码什么时候置 1、什么时候清 |
| `BarAccountRules` | 为什么用切面不改底座；切了哪五处；`handleTenantInfo` 只在两处用、换底座版本要再查 |
| `BarVisitGuard` | 平台进店（带 `visit-tenant-id`）只能看；为什么连底座的接口一起拦；平台自己的写操作要先退出访问 |
| `BarAdjustService` | 赠送上限：按人按班、按原价、预设送酒和店主不算、送了又退不退额度、为什么要锁自己那一行 |
| `BarPromoService` | 每条优惠勾哪些岗位能用；建优惠的人不能超过自己；送酒优惠要不限额才能建 |
| `BarWorkController`、`BarDigestService` | "每人卖了多少"要开通业绩和提成；小结里账的那两句只给看账和提成的人 |
| `BarCatalogService` | 沽清人人能点，下架要管后台 |

### 3.4 新错误码（`ErrorCodeConstants`）

B 只用 1_100_007_011 到 1_100_007_049（"岗位、权限、员工"那一段），免得跟 A（1_100_004_010 起、1_100_005_010、1_100_008_004 起、1_100_017_000）和 C、D、E 撞。跟优惠、商品有关的也放这一段，就是为了不撞。

| 编号 | 名字 | 文字 |
| --- | --- | --- |
| 1_100_007_011 | `PERM_GRANT_SWITCH` | 你自己没有「{}」，不能给别人开 |
| 1_100_007_012 | `PERM_GRANT_FLOOR` | 你自己最多优惠到 {} 折，给别人的不能更低 |
| 1_100_007_013 | `PERM_GRANT_GIFT_CAP` | 你自己每班最多送 {} 元，给别人的不能更多 |
| 1_100_007_014 | `POSITION_IS_MINE` | 不能改自己所在岗位的权限 |
| 1_100_007_015 | `POSITION_ABOVE_ME` | 这个岗位的权限比你大，只有店主能改 |
| 1_100_007_016 | `STAFF_ABOVE_ME` | 这个员工所在岗位的权限比你大，只有店主能改 |
| 1_100_007_017 | `STAFF_SELF_EDIT` | 自己的资料请店主改，密码在"我的"里改 |
| 1_100_007_018 | `STAFF_QUOTA_FULL` | 在职账号已满 {} 个，先停用不用的账号 |
| 1_100_007_019 | `GIFT_CAP_INVALID` | 每班赠送填大于 0 的金额，最多 10 万元；不限就空着 |
| 1_100_007_020 | `GIFT_CAP_EXCEEDED` | 本班还能送 {} 元，超出的请店主来送 |
| 1_100_007_021 | `PROMO_BEYOND_FLOOR` | 你最多优惠到 {} 折，建的优惠不能更低 |
| 1_100_007_022 | `PROMO_GIFT_DENIED` | 送酒的优惠，要岗位能赠送而且每班不限额才能建 |
| 1_100_007_023 | `PROMO_ABOVE_ME` | 这条优惠超出了你的权限，只有店主能改 |
| 1_100_007_024 | `PROMO_POSITION_DENIED` | 你的岗位不能用这条优惠 |
| 1_100_007_025 | `PROMO_POSITION_INVALID` | 有的岗位已经不在了，刷新后再试 |
| 1_100_007_026 | `PLATFORM_VIEW_ONLY` | 平台进店只能看，不能改 |
| 1_100_007_027 | `PRODUCT_OFF_SHELF` | 已下架的酒不能沽清 |
| 1_100_007_028 | `PASSWORD_OLD_WRONG` | 原密码不对 |
| 1_100_007_029 | `PASSWORD_SAME` | 新密码不能跟原来的一样 |

## 4. 接口改动

约定同 A：金额一律是"分"的整数；可空的数回 `null`。"登录了就能"都不包括平台进店（进店时一切写的接口被 `BarVisitGuard` 拦下）。

### 4.1 新接口

| 路径 | 谁能用 | 入参 | 出参 |
| --- | --- | --- | --- |
| `POST /bar/product/sold-out` | 登录了就能 | `{id, soldOut}` | `true`。下架的报 `PRODUCT_OFF_SHELF`；别家店的、不存在的报 `PRODUCT_NOT_EXISTS` |
| `GET /bar/order/gift-quota` | 登录了就能 | 无 | `{cap, used, left}`：`cap` 是岗位的每班上限（空 = 不限，店主也是空），`used` 是这一班我手动送出去的原价合计，`left = cap − used`（不小于 0；不限时空） |
| `GET /bar/promo/position-options` | 开通了预设优惠，店主或建优惠的人 | 无 | `[{id, name}]`，本店的岗位，按排序 |
| `POST /bar/auth/password` | 登录了就能 | `{oldPassword, newPassword}`，都是 6 到 16 位 | `true`；`PASSWORD_OLD_WRONG`、`PASSWORD_SAME` |

### 4.2 改了的接口

| 路径 | 改了什么 |
| --- | --- |
| `POST /bar/auth/login` | 回的多 `mustChangePassword` |
| `GET /bar/shop/me` | 多 `mustChangePassword`、`readOnly`；`perms` 去掉 `canSeeShop`，多 `positionId`、`giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`readOnly`；平台进店时照 3.0.6 第 3 步 |
| `/bar/staff/*` 全部 | 店主 → 店主或管后台（`BarRoles.ADMIN`），加 3.0.3 的检查 |
| `GET /bar/staff/position-list` | 每个岗位多 `giftCap`、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`、`editable`、`assignable`；去掉 `canSeeShop` |
| `POST /bar/staff/position-create`、`/position-update` | 入参多 `giftCap`（分，空 = 不限）、`canSeeSales`、`canSeeBooks`、`canPromo`、`canAdmin`（不填当关）；`canSeeShop` 不再认（传了也不管） |
| `GET /bar/staff/list` | `monthAmount` 可空（3.0.11）；多 `editable` |
| `POST /bar/staff/create`、`/update`、`/status` | 3.0.3 的检查；名额（停用的不算）；建账号和重设密码后要求首次登录改密码；账号名重名由切面报 |
| `POST /bar/category/*`、`/bar/product/*`、`/bar/area/*`、`/bar/table/*` 写的接口 | 店主 → 店主或管后台；查的不变 |
| `GET /bar/promo/list`、`POST /bar/promo/create`、`/update`、`/enable`、`/delete` | 店主 → 店主或建优惠的人，加 3.0.8 的检查；入参出参多 `positionIds`；出参多 `positionText`、`editable` |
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
| 平台进店时所有不是 GET 的 `/admin-api/**` | 报 `PLATFORM_VIEW_ONLY` |
| 底座的 `/system/tenant/create`、`/system/user/create`、`/system/user/update` | 账号名在所有店里重名的报 `STAFF_USERNAME_TAKEN` |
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
  - 新 `markStale()`：过 300 毫秒重取一次"我是谁"（几个请求同时报也只取一次），由 `api/bar.ts` 注册具体怎么取（避免 `request.ts` 和 `api/bar.ts` 互相引用）。
  - 新 `pendingPassword`：刚登录时填的密码，只放内存，首次改密码那一页用，改完就清。
- **`utils/request.ts`**：续期改调 `setTokens`；回的错误码是 `PERM_DENIED`（1100007000）或 `MODULE_OFF`（1100009000）时调 `markStale()`。店主刚关掉某人的权限、平台刚关掉某个模块时，界面在下一次碰壁后自己更新（1f-15、3a-4）。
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
  - 快捷按钮多一个"沽清"（排在最后），点了进沽清页（5.5）。手机上四个按钮也放得下。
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

- 新 prop `giftLeft`（数字，分；空 = 不限或不知道）。
- 切到"赠送"时，数量那一行下面一行小字"本班还能送 ¥32"（`giftLeft` 是空就不显示这一行）；这一次（单价 × 份数）超了，这行字变红、按钮变灰。后端照样拦。
- 主页面（`home`）和结账页（A 之后反结账时也用这个面板）打开面板前：这个人能赠送、不是店主、岗位有上限时，先调 `getGiftQuota()`，把 `left` 传进来；送完下次打开重新取。

### 5.5 沽清页（新 `pages/soldout/index.vue`）

- 入口：店员工作台的"沽清"；点单页右上角的"沽清"。
- 标题"沽清"，标题下一行小字"沽清 3 款"。上面一排分类（跟点单页一样），下面一行一款：酒名、价格，右边一个小胶囊"在售"（绿点）或"沽清"（红点）。点胶囊就切换，不用确认（随时能切回来）；切换中那一行变灰，失败就切回去并在顶上显示原因。下架的不列出来。
- 平板上两列。
- 从点单页进来的，回到点单页时重新取一遍酒单（点单页加 `onShow` 重取）。

### 5.6 改密码（新 `pages/password/index.vue`；`pages/login/index.vue`）

- 登录页：登录成功后 `mustChangePassword` 为真 → 把刚填的密码放进 `pendingPassword`，`reLaunch` 到改密码页（带 `first=1`）；否则照旧进主页。
- 改密码页：标题"修改密码"（首次登录时标题"设置新密码"，下面一行小字"首次登录"）。三栏：原密码（有 `pendingPassword` 就不显示这一栏）、新密码、再输一次；一个银色按钮"确认"。版式照登录页的胶囊输入框。
- 页面上自己先查：两次不一样"两次输的不一样"；长度"6 到 16 位"。后端的错照显示。
- 改好：`me.mustChangePassword = false`，清掉 `pendingPassword`；首次登录的 `reLaunch` 到主页，从"我的"进来的返回。
- 首次登录时这一页没有返回按钮。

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
| 赠送面板 | 本班还能送 ¥32 |
| 我的 | 这台是我自己的、修改密码、退出登录 |
| 改密码页 | 设置新密码、首次登录、修改密码、原密码、新密码、再输一次、确认、两次输的不一样、6 到 16 位 |

## 6. 店铺后台改动（`代码/admin-web/src/`）

页面自己的新类名一律加前缀：员工页 `sf-`，优惠页沿用 `pm-`，新页 `nx-`。

### 6.1 谁能进哪一页（`views/shop/guard.ts`、`views/shop/ShopLayout.vue`、`router/modules/remaining.ts`、新 `views/shop/none/index.vue`）

- 路由的 `meta` 加 `need`（类型上已经允许自定义字段，`types/router.d.ts` 不用改）：

| 页 | need | 能进的人 |
| --- | --- | --- |
| 酒单、桌台、员工 | `admin` | 店主、管后台 |
| 优惠 | `promo` | 开通了预设优惠，店主或建优惠 |
| 提成 | `books` | 开通了业绩和提成，店主或看账和提成 |
| 门店设置（A） | `owner` | 店主 |
| 新的"没有权限"页 `/shop/none` | 无 | 人人 |

- `guard.ts`：店铺账号每次进 `/shop` 下的页面都重取一次"我是谁"（后台换页不频繁，换来的是权限、开通一变下一次点就对）；存在一个共用的 `shopMe` 里，`ShopLayout` 直接用（不用再等）。`readOnly`（平台进店）一律放行。要求改密码的（`mustChangePassword`）送到 `/login?change=1`。进不了的页送到第一个能进的（顺序：酒单、桌台、员工、优惠、提成、门店设置），一个都进不了的送到 `/shop/none`。原来"店铺账号点到别的地方一律送回 `/shop/menu`"改成送回第一个能进的页。导出 `allows(me, need)`、`firstAllowed(me)` 给 `ShopLayout` 和各页用。
- `ShopLayout.vue`：导航按 `allows` 显示；左下角那个人下面原来写死的"店主/店员"改成岗位名（店主写"店主"），平台进店写"平台 · 只读"（修 1f-13 里"侧栏还显示成店员"）。
- `none/index.vue`：正中一行"没有店铺后台的权限"，下面一个"退出"按钮。
- 登录后（`Login.vue`）店铺账号跳 `/shop`，由 `guard.ts` 决定落到哪一页（原来写死 `/shop/menu`）。

### 6.2 员工页（`views/shop/staff/index.vue`）

- 能进的人：店主、管后台（原来只有店主）。各处"能不能改"不再看 `me.owner`，看后端回的 `editable`、`assignable`，再加 `!me.readOnly`。
- **员工名单**：列为 员工、岗位、本月业绩（开通了业绩和提成而且能看营业数才有这一列）、本月提成（开通了而且能看账和提成才有）、最近登录、状态、操作；"编辑"只在这一行 `editable` 时有。
- **岗位权限表**：仍然一行一个岗位；表头分两组，"收银"：退单、赠送、每班赠送、最多优惠到、退款、交班；"管理"：看营业数、看账和提成、建优惠、管后台；最后一列删除。原来的"看全店的数"一列去掉。在 1440 宽的屏幕上放得下；窄了这张表自己横着滚。表头上那句"每个岗位能做什么，点一下开，再点一下关，马上生效"缩成"点一下开关 · 马上生效"（1.7：不写整句）。
  - 店主那一行：全开、"不限"、"不限"，灰着改不了（同现在）。
  - 每班赠送：一个小胶囊输入框，按元填，空着显示"不限"；赠送没开时这一格是"—"。离开输入框或按回车就存，存不进去恢复原样。
  - 最多优惠到的下拉：不能优惠、9.5 折、9 折、8.5 折、8 折、**7.5 折**、7 折、**6 折**、5 折、不限（1f-4）。管后台的人比自己深的那几档是灰的。
  - 不能改的行（`editable` 为假：自己所在的岗位、比自己大的岗位）：开关灰着、下拉和输入框不能点、名字不能点着改。
  - 删除：点两下，第一下变"确认删除"（红），3 秒不点自己恢复（Claude 定：照"删除都要点两下"）。
- **添加员工**：岗位下拉只列 `assignable` 的；默认选权限最少的那个（1f-30）：开着的开关最少的；一样多的，最多优惠到的折扣浅的；再一样，排在前面的。一个岗位都没有（A 之后店主删光了不再自动补）时，岗位那一栏写"先添加岗位"。密码那一栏的提示改成"6 到 16 位 · 首次登录需改"。
- **编辑员工**：只在 `editable` 时能打开；岗位下拉同上；"停用"点两下：第一下变"确认停用"（红），3 秒不点自己恢复（1f-24）；"启用"不用确认。名额满了，后端的错显示在面板里。
- 现有的类名 `sw`、`pos-select`、`pos-input`、`pos-count` 顺手改成 `sf-` 开头（Claude 定，防撞底座全局样式）。

### 6.3 优惠页（`views/shop/promo/index.vue`）

- 能进的人：开通了预设优惠，店主或建优惠（原来只有店主）。
- 列表不加列（做减法）；右边详情多一行"适用岗位"（`positionText`）。`editable` 为假的那条：开关灰着；详情底下没有"停用""编辑"。
- 新增、编辑面板加一栏"适用岗位"：一排胶囊"全部"和每个岗位（从 `position-options` 取）。点"全部"就清掉别的；点具体岗位就去掉"全部"；一个都没选时保存报"至少选一个岗位"。新建默认"全部"。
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

### 6.5 登录页：首次登录改密码（`views/shop/Login.vue`）

- 登录成功、回的 `mustChangePassword` 为真：不跳走，同一页换成"设置新密码"：新密码、再输一次两栏（原密码就是刚填的，留在内存里），银色按钮"确认"。用刚拿到的凭证调 `/bar/auth/password`，成功再跳 `/shop`。
- 从 `guard.ts` 送过来的（`/login?change=1`，已经登录着）：三栏（原密码、新密码、再输一次），这时不清掉登录状态。
- 版式照现在的登录页：标志、胶囊输入框、银色按钮。

## 7. 测试（`代码/tests/`）

### 7.1 测试的帮手（`lib.mjs`，叠在 A 加的 `sql()`、`rid()` 等上面）

- `call(method, path, { token, tenantId, body, query, headers })`：多一个 `headers`。
- `addPosition`：默认请求体换成新字段：`canVoid、canGift、canRefund、canShift、canSeeSales、canSeeBooks、canPromo、canAdmin` 全是 `false`，`giftCap: null`，`discountFloor: 100`。
- 新 `visit(root, shop)`：回 `{ token: root.token, tenantId: root.tenantId, headers: { 'visit-tenant-id': String(shop.tenantId) } }`。
- 新 `pwd(who, oldPassword, newPassword)`：调 `/bar/auth/password`。

### 7.2 新加的测试

| 文件（归哪个包） | 测什么 |
| --- | --- |
| `fix-b-manager.test.mjs`（WP-B1） | ① 新店自带的三个岗位是 3.0.1 那样。② 店主建一个"合伙人"（开看账和提成）。店长（新店自带的店长岗位）能看员工名单和岗位表，`editable`：自己的店长岗位假、合伙人假、调酒师和服务员真。③ 店长加员工：分到服务员行、分到店长行；分到合伙人报 `POSITION_ABOVE_ME`；把一个服务员换到合伙人报 `POSITION_ABOVE_ME`；改合伙人岗位上的人报 `STAFF_ABOVE_ME`。④ 店长建岗位：开看账和提成报 `PERM_GRANT_SWITCH`、6 折报 `PERM_GRANT_FLOOR`、7.5 折行；改自己的店长岗位报 `POSITION_IS_MINE`；改、删合伙人报 `POSITION_ABOVE_ME`。⑤ 店长改服务员的名字、手机号，用店主的名单核对**真的改了**；给他重设密码，他原来的登录掉线、新密码能登；停用他，他马上掉线、名单上是停用；店长改不了店主、改不了自己。⑥ 赠送上限的授权：店长不限时能给别人设任意上限；把店长改成每班 200 元后，他设 300 元或"不限"报 `PERM_GRANT_GIFT_CAP`，设 100 元行。⑦ `giftCap` 填 0、填带小数的、超过 10 万元都存不进；空着行。⑧ 店长能建分类、商品、改价、建桌台；调酒师（没开管后台）不能。⑨ B 店的店长碰不到 A 店的员工和岗位 |
| `fix-b-account.test.mjs`（WP-B1） | ① 平台建店时店主账号名跟别家店已有的账号（店主或员工）重名：报 `STAFF_USERNAME_TAKEN`，而且这家店没建出来（按店名查不到）。② 底座的 `/system/user/create` 在 B 店建一个 A 店已有的账号名：报同一个错；`/system/user/update` 把 B 店的人改成 A 店已有的名字：报错。③ 名额：把一家店的账号上限改成 3（店主 + 2），加两个员工行、第三个报 `STAFF_QUOTA_FULL`；停用一个之后能加第三个；再启用那个停用的报 `STAFF_QUOTA_FULL`；用底座的接口建账号时停用的也不算。④ 首次登录：员工页建的账号登录回 `mustChangePassword: true`，`/bar/shop/me` 也是；原密码错报 `PASSWORD_OLD_WRONG`、新旧一样报 `PASSWORD_SAME`、太短被拒；改成功后变假，新密码能登、旧的不能；店主给他重设密码后又变真；店主改自己的密码不会变真；店主也能用 `/bar/auth/password` 改自己的 |
| `fix-b-visit.test.mjs`（WP-B1） | 平台账号带 `visit-tenant-id` 进一家测试店（开通全部模块）：① `/bar/shop/me` 回 `readOnly: true`、`platform: true`、`owner: false`；酒单、员工名单、老板工作台、记账、今日订单都能看。② 3.0.6 第 5 步那一串写的接口都回 `PLATFORM_VIEW_ONLY`（1100007026），店里的数一条没多（分类数、员工数、单数不变）。③ 不带 `visit-tenant-id` 时平台自己的写操作照常（给这家店开关模块）。④ 店主带一个别家店的 `visit-tenant-id`，看和改都被拒绝 |
| `fix-b-split.test.mjs`（WP-B2） | 开通全部模块，三个人：只开看营业数的、只开看账和提成的、都没开的。① 只开营业数：老板工作台、出品、小结行，小结里没有"花了"那句；记账两接口不行；业绩排行行但提成那几栏是空；月度提成表和导出不行；规则里有售出没有提成；交班记录、`day-log` 行。② 只开账：记账、月度提成表行；老板工作台、出品、小结、业绩排行、交班记录、`day-log` 都不行。③ 都没开：上面全不行。④ 店主全行。⑤ 关掉业绩和提成：`/bar/work/mine` 回 `MODULE_OFF`；老板工作台 `staff` 是空；员工名单 `monthAmount` 是空；小结没有"卖得最多"；交班单每个人的业绩照有。⑥ 沽清：没任何权限的服务员能沽清、能恢复；`update-status` 下架不行；下架的报 `PRODUCT_OFF_SHELF`；B 店沽清不了 A 店的酒 |
| `fix-b-gift-cap.test.mjs`（WP-B3） | ① 调酒师岗位能赠送、每班 100 元：送一杯 68 行；`gift-quota` 是 `{cap: 10000, used: 6800, left: 3200}`；再送一杯 68 报 `GIFT_CAP_EXCEEDED`，账没动。② 同岗位的另一个人从 0 算起。③ 预设优惠"生日赠饮"照样能送，不算进额度；店主随便送。④ 交班后新的一班从 0 算起。⑤ 上限空着就是不限，连送三杯都行。⑥ 送了又退，额度不退回。⑦ 同一个人在 5 张单上同时各送一杯 68、上限 200：正好成功 2 次。⑧ B 店的人额度不受 A 店影响 |
| `fix-b-promo.test.mjs`（WP-B3） | ① 店主建"老板朋友 5 折"只勾店长：服务员 `usable` 里没有、`apply` 报 `PROMO_POSITION_DENIED`；店长、店主能用。② 不勾就是全部：有岗位的都能用；之后新加的岗位也能用；用底座接口建的没岗位的人谁都用不了。③ 勾 B 店的岗位存不进。④ 建优惠的人（最多 9 折、不能赠送）：9 折行、8 折报 `PROMO_BEYOND_FLOOR`、满 300 减 30 行、满 100 减 20 不行、送酒报 `PROMO_GIFT_DENIED`；改、停用、删店主的 5 折报 `PROMO_ABOVE_ME`；把自己建的改成 8.5 折不行；列表里 `editable` 对得上。⑤ 能赠送但每班有上限的建不了送酒优惠，不限的能建。⑥ `position-options` 只回本店的岗位；没开建优惠的人调不了。⑦ 模块没开通时这些都不行 |

`isolation.test.mjs`（WP-B2）补一条：B 店沽清不了 A 店的酒。B 没有新表，赠送额度、优惠勾岗位这几样跨店的检查放在 `fix-b-gift-cap` ⑧、`fix-b-promo` ③⑥ 里，不再放进 `isolation`，免得两个包改同一个文件。

### 7.3 规矩变了、要改的旧测试

| 文件（归哪个包） | 哪条 | 怎么改 |
| --- | --- | --- |
| `lib.mjs`（WP-B0） | `addPosition` | 见 7.1 |
| `bar-staff.test.mjs`（WP-B1） | 常量 `NONE` | 换成新字段 |
| 同上 | 新店自带三个岗位 | 服务员那一行查新字段；店长查 3.0.1 那样 |
| 同上 | 没给权限的事一样都做不了 | "自己的业绩人人能看"改成：没开通业绩和提成时 `/bar/work/mine` 不行 |
| 同上 | 店长默认什么都能做，但改不了员工和岗位 | 改成：店长能看员工页、能在自己的岗位上加人；改不了自己的岗位；"店长不能加员工"那句删掉（细的放 `fix-b-manager`） |
| 同上 | 员工不能看员工页 | 不变（服务员没开管后台） |
| `bar-login.test.mjs`（WP-B1） | 同一个账号名在两家店都有 | 底座的接口已经建不出同名账号了：先断言建不出来；要测"同名要填店铺名"这条老路，就在 B 店建一个别的名字，再用 A 加的 `sql()` 把它的账号名改成跟 A 店的一样（模拟以前留下来的同名账号） |
| `bar-adjust.test.mjs`（WP-B2） | 工作台业绩那几条 | C 店先开通业绩和提成（`setModules(ctx.root, C, ['perf'])`），数不变 |
| `bar-digest.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }` |
| 同上 | 只开通了小结 | 期望的句子里去掉"阿杰卖得最多"；开通记账和出品那一条一起开通业绩和提成，句子照旧 |
| `bar-ledger.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }`；"能看全店的数的人谁记的都能删"的说明改成"能看账和提成的人" |
| `bar-output.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true }` |
| `bar-perf.test.mjs`（WP-B2） | 店长 | `{ canSeeSales: true, canSeeBooks: true }` |
| 同上 | 关掉模块后核心的业绩照常 | 改成：关掉后 `/bar/work/mine` 不行；交班单上每个人的业绩照常 |
| `bar-promo.test.mjs`（WP-B3） | — | 照理不用改（阿杰有岗位，全部岗位的优惠照样能用；小周没开建优惠，照样建不了）；跑一遍确认 |
| `bar-catalog.test.mjs`（WP-B2） | — | 照理不用改（没岗位的店员照样改不了酒单）；跑一遍确认 |

### 7.4 跑法、点一遍

- 先在数据库副本上跑通 3 个脚本，再在本机库跑；`node --test tests/` 全过，连跑两遍都过（赠送上限、名额有并发的条）。
- `fix-b-visit` 和 `probe-visit.mjs`：先跑 `probe-visit.mjs` 记下现状（3.0.6 第 5 步），再写拦截器，再跑测试。
- 演示数据：`seed-demo.mjs` 在二楼酒馆加一个店长账号"老王"（店长岗位），建完自己改一次密码，账号和密码写进 `本机测试账号.md`（不写进对话和别的文件）。
- 测试全过后，Claude 用店主（erlou）、店长（新加的老王）、调酒师（xiaozhou）、服务员（ajie）四个账号，在手机、平板、电脑三种尺寸点一遍：
  1. 平板尺寸用店主登录 → 店员版；"我的"打开"这台是我自己的" → 老板版；关掉换回去。手机尺寸用店主登录 → 老板版。手机横过来 → 还是手机的排法。
  2. 店长老王在后台：改酒单、加桌台、加一个服务员（岗位下拉没有比他大的、默认是权限最少的）、店长那一行灰着、给调酒师设每班赠送 100 元；看不到"提成""门店设置"；建一条 8 折的优惠行、7 折以下的不行。
  3. 店主建"老板朋友 5 折"只给店长：阿杰的结账页没有这条，老王有。
  4. 小周连送两杯：面板显示"本班还能送 ¥32"，第二杯送不出去；"生日赠饮"照样能用。
  5. 阿杰在工作台点"沽清"把金汤力沽清 → 点单页金汤力点不了 → 恢复。
  6. 阿杰看今日订单：没有顶上的合计，没有退送、退款两段。
  7. 店主在后台加一个员工 → 用新账号登录商家端和后台，都先被要求设新密码。
  8. 停用一个员工 → 启用；停用时第一下是"确认停用"。
  9. 平台账号在底座页面选"访问二楼酒馆"，打开 `/shop/menu`：能看、没有改的按钮、侧栏写"平台 · 只读"。
  10. 工作台开着时，平台关掉二楼酒馆的存酒 → 工作台照常刷新、"存酒"从导航里消失；再开回来。
- 截图放 `界面稿/开发截图/`，有问题先修，结果照实写进 05 的 B 完成记录。

## 8. 跟 A 和别的步骤的衔接、要留的口子

**跟 A**（A 做完 B 才写代码。下面是 B 要接着 A 的地方；跟 A 定的规矩没有正面打架的，只有第二条改了 A 的一处界面安排，是 A 自己留给 B 的）：

- A 的 `BarShiftController.requireView`（交班或看全店的数）、商家端交班记录的显示条件、老板工作台"本班"那一块的"交班记录"按钮：B 把"看全店的数"换成"看营业数"。
- A 新加的 `/bar/order/day-log` 写的是"第 B 步再按'看营业数'收紧"：B 定成"交班或看营业数"，今日订单里"退送""退款"两段跟着只给这些人。这改了 A 第 5.5 节"三段切换人人都有"。
- A 把 `/bar/work/mine` 改成本班并写明"还没按模块藏，B 照收费表收"：B 让它要开通业绩和提成，店员工作台没开通时不显示"我的业绩"。
- A 的"岗位只补一次"（`seedPositionsOnce`）：B 只改补进去的样子；A 之后店主删光岗位不再补，B 的添加员工在没有岗位时提示"先添加岗位"。
- A 的 `BarPermService.requireOwner`、`requireReopen`、`OWNER_ONLY`（1_100_017_000）照留；B 的 `BarRoles.OWNER` 是给 `@PreAuthorize` 用的同一个意思。
- A 的 `BarShiftLock.hold(动作)` 回 `Held(id, bizDate)`：赠送上限用 `id`。B 在赠送的事务里多锁一行（自己的员工行），顺序排在 A 定的"先订单、后班次"之后。
- A 的门店设置页只给店主：B 的后台门禁里它是 `owner`。
- A 给 `lib.mjs` 加的 `sql()`：B 改 `bar-login` 时用它模拟老的同名账号。
- A 给商家端加的 `bizDate`、`rid.ts`、`App.vue` 的共用样式：B 不动。

C、D、E 的方案是跟 B 同时写的（17:24–17:25 那一版），里面对 B 的猜测这里逐条对上；对不上的以 B 为准，在各自的完成记录里说明。

**给 C（团购项目）**：

- C 写的"团购项目的增删改用 B 定下的'管酒单'那一道"：就是 `@PreAuthorize(BarRoles.ADMIN)`（店主或管后台）；页面上能不能改跟酒单页一样看 `canEdit`（6.4）。
- C 写的"平台进店时 `/bar/groupon/` 的增删改、`/bar/pay/groupon` 也算写操作"：`BarVisitGuard` 拦的是所有不是 GET 的请求，C 的新接口不用另外登记。
- C 用的错误码段（1_100_030_xxx）跟 B 不撞。

**给 D（优惠、出品、业绩）**：

- `BarPromoService` B 先改（岗位勾选、建优惠的人不能超过自己）；D 加"限定某一款酒"、欢乐时光按下单时间、用量那些时，`promoWithin` 的折扣深度检查要把"只对某一款打折"也算进去（同打折）。
- "别人给的折扣谁能撤"（1f-8）、"删优惠点两下"（4b-25）都是 D 的，B 改优惠页时不碰删除按钮。
- "每条优惠用了几次、让了多少在老板手机上看得到"：老板手机上那一块是营业数，要看营业数（商家端看 `view.sales`）。
- "店员手机能看提成规则"：`/bar/perf/rule` B 之后人人能调（开通了就行），售出和提成两栏会按权限回空，D 直接用。
- "赠送记在动手送的人头上""送了又退只算一次"是报表的算法；B 的赠送上限本来就按动手送的人算。D 方案建议上限改成按净数算（送了又退的那杯不占额度，用 D 的 `lossesOfShift` 里按人的手动赠送净数）：B 先写的时候还没有 D 的净数，所以 B 按毛数算（3.0.7）；D 做完净数后要改的话，只改 `BarAdjustService` 里算"这一班已经送了多少"那一个方法，`fix-b-gift-cap` 第 ⑥ 条跟着改。改不改请用户定，Claude 倾向改（D 做完后对店员更公平）。
- D 方案里"取消别人用的优惠、手动折扣替换预设优惠、并进用着预设优惠的单"三处要用 B 的岗位勾选：直接调 `BarPermService.canUsePromo(我, 优惠)`。D 改 `usable` 时保留 B 的"不能用的不列"。D 的测试建优惠时不用特意勾岗位，不勾就是全部岗位。
- D 加的"限定某一款酒""满减范围""先停用"都要走 B 的 `promoWithin`：限定某一款酒的打折跟分类打折同样比折扣深浅；满减照 3.0.8 的算法。
- **跟 D 方案对不上的一处**：D 写的是"提成表、业绩排行用'看账和提成'"；B 定的是业绩排行看营业数、排行里的提成数和月度提成表看账和提成（3.0.2）。D 改业绩排行时照 B。要是用户觉得排行整页都该归"看账和提成"，改 `BarPerfController.board` 的门和 `PerfPanel` 的导航条件两处，很小。D 写的出品（含翻以前）、`/bar/promo/usage`、老板工作台的优惠那一行用"看营业数"，跟 B 一致，方法是 `requireSeeSales()`，商家端看 `view.sales`。
- `BarPerfController` B 先改了权限，D 改"店主不算提成、提成表列全员"时保留这些门。
- D 在工作台新加的两处（优惠那一行、提成规则）照 B 在 `home/index.vue` 里的写法：每一样各取各的，取不到不挡别的；模块没开就不显示。

**给 E（存酒、记账、小结）**：

- 记账"删别人记的"：B 把"看全店的数"换成"看账和提成"，E 再照用户定的改成"别人记的只有店主能删"。
- `BarDigestService`：B 先加了"账的两句只给看账和提成的人""谁卖得最多要开通业绩和提成"，E 加本月累计等时保留。以后接大模型、要把生成的文字存下来时注意：同一天的小结对能看账和不能看账的人不一样，要么存两份，要么账那两句单独存。
- 存酒延期、作废现在是 `CAN_MANAGE`（B 没碰 `BarWineController`，它在 B 之后仍然等于"只有店主"），E 方案写的是换成 A 的 `permService.requireOwner(...)`，可以；记账的 `fixed`、`fixed-save` B 先把 `CAN_MANAGE` 换成 `OWNER`，E 再换成 `requireOwner` 也行，意思一样。平台进店时 `requireOwner` 拦的查看接口也能看（3.0.6 第 2 步）。
- E 方案里写的 `requireSeeAccounts()` 就是 B 的 `requireSeeBooks()`；"看营业数"是 `requireSeeSales()`。
- E 方案写的"小结给看营业数的人看，支出那两句只给能看账的人""谁卖得最多要开通业绩和提成"，跟 B 一致，B 已经做了，E 叠在上面加本月累计。
- E 新加的店主改动（编辑存酒、撤回取酒、设默认天数、拍照上传）都是 POST，平台进店时被 `BarVisitGuard` 一起拦下，不用另外登记；按手机号查历史是 GET，平台进店能看（只能看）。
- E 方案里"存酒模块关了照样能查能取"：B 的商家端碰到"还没开通"会把模块从本地的开通名单里拿掉（5.3）；存酒关着时接口不再报"还没开通"（E 改成关着也能用），所以不会被误拿掉。商家端"有没有存酒入口"那里 E 照自己的 `readonly` 改。

**给第 2 批（真收款、扫码点单）**：客人小程序走 `/app-api/**`，支付通道的回调没有登录人，都不受 `BarVisitGuard` 影响。

**给第 5 批（平台后台、模块收费）**：平台后台的"进店看看"就是带 `visit-tenant-id` 打开店铺后台，B 已经让它只能看；平台建店时建的店主账号要不要首次登录改密码，到时候定；底座以后升级，`BarAccountRules` 切的那几处要再查一遍。

**文档**：B 做完以后回写 05 的 B 完成记录（含 `probe-visit.mjs` 的实测结果）；CLAUDE.md 里"岗位按五样开关"那几句改成十样，写上 `BarRoles.OWNER/ADMIN`、`BarPermService.within`、认平板看短边和"这台是我自己的"、首次登录改密码、平台进店只读、账号名全平台唯一和停用不占名额靠 `BarAccountRules`、店长管员工要绕开底座的数据范围；02 第 3 节"岗位"那一行的内容；03 决策记录记下这一步 Claude 定的几条（第 10 节末尾那张清单），标"待用户过目"。

## 9. 工作包划分

**动手前**：A 全部做完、测试全过；`bash 代码/scripts/backup-db.sh` 备份数据库；代码整份拷一份到项目外的备份文件夹（跳过 `node_modules`、`target`、`dist`）。按用户的规矩不存版本（不 `git commit`），除非用户说。

**顺序**：WP-B0 先做完 → WP-B1、WP-B2、WP-B3、WP-B4、WP-B6a 可以同时写 → WP-B5a、WP-B5b 在 WP-B4 之后同时写；WP-B6b 在 WP-B6a 之后 → 联调 → 点一遍。

后端路径省略前缀 `backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/`；商家端省略 `app/src/`；后台省略 `admin-web/src/`。

| 包 | 做什么 | 文件（互不重叠） | 要等谁 |
| --- | --- | --- | --- |
| WP-B0 地基 | 数据库脚本、三个数据对象、权限服务、两个外挂、错误码、测试帮手 | `backend/sql/bar/020_position_perms.sql`、`021_staff_password.sql`、`022_promo_positions.sql`；`dal/dataobject/BarPositionDO.java`、`BarStaffDO.java`、`BarPromoDO.java`；`enums/BarRoles.java`、`enums/ErrorCodeConstants.java`；`service/BarPermService.java`；新 `framework/BarAccountRules.java`、`framework/BarVisitGuard.java`、`framework/BarWebConfig.java`；`tests/lib.mjs` | A 做完。交付标准：能编译（留着 `@Deprecated` 的 `requireSeeShop`、`isCanSeeShop`）；3 个脚本在副本库和本机库都跑通；A 之后的测试除了下面这几处照样全过：`bar-staff` 里查 `canSeeShop` 的那一句、`bar-login` 的同名账号那一条（归 WP-B1 改），`bar-digest`、`bar-ledger`、`bar-output`、`bar-perf` 里给店长传 `canSeeShop` 的那些（归 WP-B2 改） |
| WP-B1 员工、账号、平台 | 管后台和"不超过自己"、数据范围、名额、首次登录改密码、"我是谁"、平台进店 | `service/BarStaffService.java`；`controller/admin/staff/BarStaffController.java`、`auth/BarAuthController.java`、`shop/BarShopController.java`；`scripts/seed-demo.mjs`、新 `scripts/probe-visit.mjs`；测试 `fix-b-manager`、`fix-b-account`、`fix-b-visit`（新），`bar-staff`、`bar-login`（改） | WP-B0 |
| WP-B2 各处的门 | 拆看全店的数、管后台管酒单桌台、沽清、每人卖了多少收进模块 | `service/BarCatalogService.java`、`BarLedgerService.java`、`BarDigestService.java`；`controller/admin/catalog/BarProductController.java`、`BarCategoryController.java`、`floor/BarAreaController.java`、`BarTableController.java`、`work/BarWorkController.java`、`perf/BarPerfController.java`、`ledger/BarLedgerController.java`、`output/BarOutputController.java`、`digest/BarDigestController.java`、`shift/BarShiftController.java`；测试 `fix-b-split`（新），`bar-adjust`、`bar-digest`、`bar-ledger`、`bar-output`、`bar-perf`、`bar-catalog`、`isolation`（改） | WP-B0 |
| WP-B3 赠送上限、预设优惠 | 每班赠送上限、额度接口、`day-log` 的门、优惠按岗位、建优惠的人 | `service/BarAdjustService.java`、`BarPromoService.java`；`controller/admin/order/BarOrderController.java`、`promo/BarPromoController.java`；测试 `fix-b-gift-cap`、`fix-b-promo`（新），`bar-promo`（改，照理不用） | WP-B0 |
| WP-B4 商家端共用 | 认平板、"我是谁"、续期不清版面、碰壁重取、接口 | 新 `utils/device.ts`；`utils/session.ts`、`utils/request.ts`、`api/bar.ts` | 第 4 节的接口约定（不用等后端写完） |
| WP-B5a 商家端主页面 | 导航、两版工作台、工作台不停住、"我的"、赠送面板、业绩页、登录和改密码 | `pages/home/index.vue`、`components/WorkStaff.vue`、`components/WorkBoss.vue`、`components/ItemAdjust.vue`、`components/PerfPanel.vue`、`pages/login/index.vue`、新 `pages/password/index.vue`、`pages.json` | WP-B4；真点要等 WP-B1、B2、B3 |
| WP-B5b 商家端其他页 | 沽清页、点单、结账、交班、出品、今日订单 | 新 `pages/soldout/index.vue`；`pages/order/index.vue`、`pages/pay/index.vue`、`pages/shift/index.vue`、`pages/output/index.vue`、`pages/orders/index.vue` | WP-B4（沽清页的路由登记在 WP-B5a 的 `pages.json` 里）；真点要等后端 |
| WP-B6a 后台框架 | 门禁、外框、路由、没有权限页、登录改密码、接口类型 | `views/shop/guard.ts`、`views/shop/ShopLayout.vue`、`router/modules/remaining.ts`、新 `views/shop/none/index.vue`、`views/shop/Login.vue`、`api/bar/index.ts` | 第 4 节的接口约定 |
| WP-B6b 后台各页 | 员工页、优惠页、酒单、桌台、提成、门店设置 | `views/shop/staff/index.vue`、`views/shop/promo/index.vue`、`views/shop/menu/index.vue`、`views/shop/tables/index.vue`、`views/shop/commission/index.vue`、`views/shop/settings/index.vue` | WP-B6a |

**联调**（WP-B1 到 B3 都交了以后，一个人做）：删掉 `BarPermService` 里留着的 `requireSeeShop`、`Perms.isCanSeeShop`，全量编译，编译报错的地方就是漏改的；`grep -rn "canSeeShop" backend app admin-web tests` 应该一条都没有（02、05 这些文档里的除外）；`bash scripts/restart-backend.sh --build`；`node --test tests/` 连跑两遍；`node scripts/seed-demo.mjs`；再接上商家端和后台，照 7.4 点一遍。

## 10. 没把握的地方和风险

1. **切面切在底座的方法上**（`BarAccountRules`）：不改底座的代码，但依赖底座内部的样子：建店时用 `userService.createUser` 建店主、名额检查只在 `handleTenantInfo` 的两处用。现在查过是这样；以后换底座版本，这几处要再查，`fix-b-account` 是守门的测试。名额那一处是"把交给底座检查的上限加上停用的个数"，看着绕，类开头的注释要写清楚。
2. **平台进店的现状是查代码推出来的，没实测**。底座的跨店访问还有一个底座自己的毛病：缓存"这个人有哪些角色"那一项不分店（`ignore-caches` 里的 `user_role_ids`），要是平台账号的角色头一次是在进店时查的，可能把"没有角色"缓存下来，平台账号自己的权限会暂时不对，等缓存过期才好。实测前先用平台账号正常登录、点一下平台自己的页面，让缓存先存对。这个毛病是底座的，B 不修，记进完成记录。
3. **店长管员工要绕开底座的数据范围**（3.0.4）：漏包一处，店长改员工就会"接口回成功、其实没改"。`fix-b-manager` 逐个核对数据真的变了。
4. **认平板的门槛 600 是行业惯例**（安卓把短边 600 以上的算平板），不是查证过的"标准"：折叠屏手机展开后会被当成平板（老板点一下"这台是我自己的"就行）；电脑浏览器打开网页版也算平板。
5. **"这台是我自己的"存在本地**：清掉应用数据、微信清缓存之后要重新点一次。
6. **老数据迁移的取舍是 Claude 定的**：原来开着"看全店的数"的岗位（新店自带的店长）迁过去以后看不到记账和提成表了，演示店店长岗位上现在没人，不影响；叫"店长"的岗位自动开上管后台、建优惠。真店还没有，影响只在演示店。
7. **首次登录改密码只在我们的两个界面里管**，后端别的接口不拦；已有账号、平台建的店主账号不逼着改。
8. **赠送上限**：送了又退不退额度；靠锁自己的员工行防同一个人同时在两张单上送超。
9. **业绩排行放在"看营业数"下、排行里的提成数放在"看账和提成"下**，是 Claude 照两个开关的名字分的，用户没细说过。
10. **`/bar/work/mine` 改成要开通业绩和提成**：没开通的店，店员工作台上没有"我的业绩"了（照收费表，用户定过），用户看到时可能会问。
11. **员工页的岗位表从 6 列变 10 列**：1440 宽放得下，窄屏要横着滚；表头分"收银""管理"两组是 Claude 定的，界面要请用户看。
12. **账号名全平台唯一没有数据库兜底**：先查后建，同一瞬间两家店建同一个名字理论上能都建成（概率极小，登录时有"填店铺名"的老路兜着）。

Claude 定、要请用户过目的：店长默认开管后台和建优惠、默认关看账和提成；叫"店长"的老岗位自动开这两样；管后台的人在员工页改不了自己、同岗位能互相改；删掉的店里的账号名也不能再用；平台进店时平台自己的写操作要先退出访问；送了又退不退额度；赠送上限最多 10 万元；送酒优惠要"能赠送而且不限额"才能建；用不了的优惠在结账页直接不显示；岗位删光后优惠只剩店主能用；首次登录改密码只在界面上管、已有账号不逼；自己改密码不踢别的设备；沽清不记是谁点的；平板门槛 600；"这台是我自己的"按账号分开记；业绩排行和提成数分属两个开关；`day-log` 跟交班记录同一个门；岗位删除点两下；员工页表头分两组、类名改 `sf-`。

**最没把握的三处**：第一，账号名和名额靠切面切在底座的方法上，能做成，但是"看不见的规矩"，以后换底座版本或别人改代码时最容易被忽略；第二，平台进店现在到底能做什么，是读代码推的，底座跨店访问那一套（权限跳过、角色缓存不分店）有好几层，要等 `probe-visit.mjs` 实测才算数；第三，"看营业数"和"看账和提成"的分界（尤其业绩排行和排行里的提成、小结里账的两句）是 Claude 按名字推的，用户没逐条定过，老数据迁过去以后店长会少看到记账和提成表。
