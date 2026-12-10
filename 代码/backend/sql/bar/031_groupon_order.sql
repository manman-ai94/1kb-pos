-- 整改 C：团购套餐进单。
-- 点一份套餐，单上是一行"套餐"带钱（团购价 × 份数），下面几行"杯"不带钱、只管出品：
--   管钱的（应收、业绩、提成、结清记录、预设优惠）只看单点和套餐那一行（kind 0、1）；
--   管活的（待出品、吧台单子、出品统计、从单上选酒存酒）只看单点和杯（kind 0、2），套餐那一行不算份数。
-- 一张单分两部分收钱：套餐部分只收它自己的套餐券；现金、收款码、代金券、手填只收单点部分（见 BarPayService）。
-- 老数据不用补：以前没有套餐、没有代金券，默认值就对。

ALTER TABLE `bar_order_item`
  ADD COLUMN `kind` tinyint NOT NULL DEFAULT 0 COMMENT '哪一种：0 单点 1 团购套餐（这一行带钱，不算出品份数） 2 套餐里的一杯（出品用，金额 0）' AFTER `batch_id`,
  ADD COLUMN `parent_id` bigint NULL COMMENT '套餐里的一杯：属于哪一行套餐（订单明细的编号）' AFTER `kind`,
  ADD COLUMN `groupon_id` bigint NULL COMMENT '团购套餐那一行：哪个团购项目' AFTER `parent_id`,
  ADD COLUMN `groupon_platform` tinyint NULL COMMENT '团购套餐那一行：下单时项目属于哪个平台，1 美团 2 抖音（抄下来，项目以后改了删了也认得出）' AFTER `groupon_id`,
  ADD COLUMN `set_qty` int NULL COMMENT '套餐里的一杯：每份套餐里有几杯。退几份套餐，这几杯就跟着退几倍' AFTER `gift_quantity`,
  MODIFY COLUMN `product_id` bigint NOT NULL COMMENT '哪款商品。团购套餐那一行是 0',
  ADD KEY `idx_tenant_parent` (`tenant_id`, `parent_id`);

ALTER TABLE `bar_order`
  ADD COLUMN `groupon_amount` int NOT NULL DEFAULT 0 COMMENT '套餐部分：单上没退的团购套餐行金额之和，单位：分。不参加打折、减免、抹零、预设优惠。total_amount 里照样含它' AFTER `total_amount`,
  ADD COLUMN `groupon_paid` int NOT NULL DEFAULT 0 COMMENT '套餐券收了多少（还有效的），单位：分。套餐待收 = groupon_amount − 它' AFTER `groupon_amount`,
  ADD COLUMN `groupon_off` int NOT NULL DEFAULT 0 COMMENT '团购优惠：还有效的代金券"抵掉的 − 售价"之和，单位：分。没结清时跟着单子重算，结清以后跟应收一起定死' AFTER `reduce_amount`;
