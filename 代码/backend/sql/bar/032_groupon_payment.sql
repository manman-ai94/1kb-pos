-- 整改 C：收团购券。团购券（method = 4）只走结账页的"团购核销"（/bar/pay/groupon），一行就是一张券。
-- 三种记法：套餐（点单上哪一行套餐，金额是那一行下单时的团购价）、代金券（金额是售价，抵多少跟着单子重算）、
-- 手填（没建项目的券：选平台、填一共多少，几张平分）。这几栏只有团购券才填，别的收款方式都是空。
--
-- 券码选填，去掉所有空白以后原样存、原样比（所以用区分大小写的 utf8mb4_bin）。
-- 唯一索引 (店、券码、还有效)：同一家店同一个码只能有一张还有效的；退了的（coupon_active 是空）不占，
-- 没填码的（coupon_code 是空）不占，两家店各管各的。两张桌同时记同一个码，后插的撞键。

ALTER TABLE `bar_payment`
  ADD COLUMN `groupon_type` tinyint NULL COMMENT '团购券怎么记的：1 套餐 2 代金券 3 手填。不是团购券的是空' AFTER `method`,
  ADD COLUMN `groupon_platform` tinyint NULL COMMENT '团购券的平台：1 美团 2 抖音。以前记的团购券是空（不知道）' AFTER `groupon_type`,
  ADD COLUMN `groupon_id` bigint NULL COMMENT '哪个团购项目。手填的是空' AFTER `groupon_platform`,
  ADD COLUMN `groupon_item_id` bigint NULL COMMENT '套餐券：付的是单上哪一行套餐（订单明细的编号）' AFTER `groupon_id`,
  ADD COLUMN `groupon_name` varchar(16) NULL COMMENT '记的时候团购项目的名字' AFTER `groupon_item_id`,
  ADD COLUMN `groupon_batch_id` bigint NULL COMMENT '同一次记的几张连在一起：都写第一张的编号（防重复、界面上合成一行用）' AFTER `groupon_name`,
  ADD COLUMN `coupon_face` int NULL COMMENT '代金券：这张的券面（一张能抵多少，记的时候抄下来），单位：分' AFTER `groupon_batch_id`,
  ADD COLUMN `coupon_offset` int NULL COMMENT '代金券：这张现在抵掉多少，单位：分。在售价和券面之间；单子没结清时跟着重算，结清后不动；退了的留着最后那个数' AFTER `coupon_face`,
  ADD COLUMN `coupon_code` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL COMMENT '券码，选填，去掉所有空白以后存' AFTER `coupon_offset`,
  ADD COLUMN `coupon_active` tinyint NULL COMMENT '1 = 这张券还有效（没退）；退了改成空。配合唯一索引，同一个码同时只能有一张有效的' AFTER `coupon_code`,
  ADD UNIQUE KEY `uk_tenant_coupon` (`tenant_id`, `coupon_code`, `coupon_active`);
