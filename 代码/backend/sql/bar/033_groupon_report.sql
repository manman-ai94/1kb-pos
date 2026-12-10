-- 整改 C：结清记录和提成规则跟着团购改。

-- 结清记录多存两样：当时的套餐部分、当时的团购优惠。应收 = 合计 − 打折 − 减免 − 抹零 − 团购优惠。
-- 套餐里的杯（kind 2）金额是 0，不进结清记录；套餐那一行（kind 1）进，带上 kind 和哪个团购项目。老记录读出来按单点算。
ALTER TABLE `bar_order_settle`
  ADD COLUMN `groupon_amount` int NOT NULL DEFAULT 0 COMMENT '当时的套餐部分（没退的团购套餐行金额之和），单位：分' AFTER `wipe_off`,
  ADD COLUMN `groupon_off` int NOT NULL DEFAULT 0 COMMENT '当时的团购优惠（代金券抵掉的 − 售价），单位：分。pay_amount = total_amount − rate_off − reduce_off − wipe_off − groupon_off' AFTER `groupon_amount`,
  MODIFY COLUMN `wipe_off` int NOT NULL DEFAULT 0 COMMENT '抹零让掉多少，单位：分。打折、减免、抹零、团购优惠四样加起来 = 合计 − 应收',
  MODIFY COLUMN `items` json NOT NULL COMMENT '当时每样酒的样子：[{itemId, productId, productName, orderedBy, chargeQty, amount, kind, grouponId}]。chargeQty = 点的 − 退的 − 送的，amount = 单价 × chargeQty，单位：分。kind：0 单点 1 团购套餐（productId 是 0，grouponId 是哪个团购项目）；套餐里的杯不进来。老记录没有 kind，按单点算';

-- 提成规则多一栏"团购套餐"：每个套餐每份提多少，可以填 0（这个套餐不算提成）。在这里的套餐按份给，不按比例算。
-- 老规则是空，等于"没有单设的套餐"。
ALTER TABLE `bar_commission_rule`
  ADD COLUMN `groupons` json NULL COMMENT '团购套餐每份提多少：[{grouponId, name, platform, amount}]，amount 单位是分。在这里的套餐按份给，不按比例算；空就是没有单设的套餐' AFTER `products`;
