-- 整改 D：单上的优惠拆成三个位置，各记是谁给的；预设优惠按每一样酒记让掉多少；每改一次优惠留一条记录。
-- 三个位置（手动和预设同一时间只有一个在起作用；抹零跟谁都不冲突）：
--   手动：discount_rate、reduce_amount，谁打的折 rate_by、谁减的 reduce_by，manual_floor
--   预设优惠（打折、满减）：promo_id、promo_name、promo_rule（用的那一刻的样子）、promo_off（单上合计）、每样酒的 promo_off，谁用的 promo_by
--   抹零：wipe_zero，谁抹的 wipe_by
-- 应收 = 抹零(max(0, round(N × 折扣 ÷ 100) − 减免 − 预设优惠让的)) + 套餐部分 − 团购优惠，N = 合计 − 套餐部分。
-- 用着预设优惠时折扣是 100、减免是 0；用着手动的时 promo_off 是 0。
-- discount_by 不删，以后不再读写。这里只改结构、不动数据；老数据在 bar-later/045 里补。

ALTER TABLE `bar_order`
  ADD COLUMN `rate_by` bigint NULL COMMENT '手动打折是谁打的' AFTER `discount_by`,
  ADD COLUMN `reduce_by` bigint NULL COMMENT '手动减免是谁减的' AFTER `rate_by`,
  ADD COLUMN `wipe_by` bigint NULL COMMENT '谁抹的零' AFTER `reduce_by`,
  ADD COLUMN `manual_floor` int NULL COMMENT '最后一次把手动折扣改深（或深度不变）的人当时的"最多优惠到几折"，百分数。退单后减免自动降看它：10 是不限；空是老数据（不自动降）' AFTER `wipe_by`,
  ADD COLUMN `promo_off` int NOT NULL DEFAULT 0 COMMENT '预设优惠（打折、满减）让掉多少，单位：分。等于这张单每样酒的 promo_off 之和。用着手动折扣的单是 0' AFTER `promo_name`,
  ADD COLUMN `promo_by` bigint NULL COMMENT '谁用的预设优惠' AFTER `promo_off`,
  ADD COLUMN `promo_rule` json NULL COMMENT '用的那一刻这条优惠的样子：{type, rate, scope, threshold, reduce, days, startTime, endTime, positionIds}。之后老板改了、停了、删了，这张单照旧按它算；谁能取消它也按它查' AFTER `promo_by`,
  MODIFY COLUMN `discount_by` bigint NULL COMMENT '（整改 D 起不再读写，拆成 rate_by、reduce_by、wipe_by、promo_by）谁给的优惠';

ALTER TABLE `bar_order_item`
  ADD COLUMN `promo_off` int NOT NULL DEFAULT 0 COMMENT '这一样酒被预设优惠（打折、满减）让掉多少，单位：分。不在时段、不在范围的，团购套餐那一行和套餐里的杯都是 0' AFTER `amount`;

-- 结清记录跟着加：预设优惠让掉的单独一样，四个位置各记是谁。反结账记录整条照抄（见 BarSettleService.reverse）。
-- items 里每一样多三项 promoOff、specText、unitPrice（不改表，代码里写；老记录没有，当 0、空）
ALTER TABLE `bar_order_settle`
  ADD COLUMN `promo_off` int NOT NULL DEFAULT 0 COMMENT '预设优惠（打折、满减）让掉多少，单位：分' AFTER `reduce_off`,
  ADD COLUMN `rate_by` bigint NULL COMMENT '手动打折是谁打的' AFTER `discount_by`,
  ADD COLUMN `reduce_by` bigint NULL COMMENT '手动减免是谁减的' AFTER `rate_by`,
  ADD COLUMN `wipe_by` bigint NULL COMMENT '谁抹的零' AFTER `reduce_by`,
  ADD COLUMN `promo_by` bigint NULL COMMENT '谁用的预设优惠' AFTER `wipe_by`,
  MODIFY COLUMN `wipe_off` int NOT NULL DEFAULT 0 COMMENT '抹零让掉多少，单位：分。打折、减免、预设优惠、抹零、团购优惠五样加起来 = 合计 − 应收',
  MODIFY COLUMN `groupon_off` int NOT NULL DEFAULT 0 COMMENT '当时的团购优惠（代金券抵掉的 − 售价），单位：分。pay_amount = total_amount − rate_off − reduce_off − promo_off − wipe_off − groupon_off',
  MODIFY COLUMN `discount_by` bigint NULL COMMENT '（整改 D 起不再写，拆成 rate_by、reduce_by、wipe_by、promo_by）谁给的优惠',
  MODIFY COLUMN `items` json NOT NULL COMMENT '当时每样酒的样子：[{itemId, productId, productName, specText, unitPrice, orderedBy, chargeQty, amount, promoOff, kind, grouponId}]。chargeQty = 点的 − 退的 − 送的，amount = 单价 × chargeQty，promoOff 是预设优惠让掉的，单位：分。kind：0 单点 1 团购套餐（productId 是 0，grouponId 是哪个团购项目）；套餐里的杯不进来。老记录没有 kind、promoOff，按单点、0 算';

-- 每改一次优惠记一条（只增不改），结账页能翻
CREATE TABLE IF NOT EXISTS `bar_order_discount_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `action` tinyint NOT NULL COMMENT '改了什么：1 打折 2 减免 3 抹零 4 用预设优惠 5 取消预设优惠 6 手动和预设互相换掉 7 退单后减免自动降 8 删掉的优惠自动取消（只有老数据会有）',
  `before_text` varchar(40) NULL COMMENT '改之前，给人看的：无、8 折、减 ¥20、熟客 9 折',
  `after_text` varchar(40) NULL COMMENT '改之后，给人看的',
  `operated_by` bigint NULL COMMENT '谁改的；系统自动的是空',
  `operated_at` datetime NOT NULL COMMENT '几点',
  `shift_id` bigint NULL COMMENT '当时进行中的那一班（只读一下，不按住、不开班：改优惠不动钱）。没有班是空',
  `biz_date` date NULL COMMENT '当时的营业日',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '单上优惠的改动记录（只增不改）';
