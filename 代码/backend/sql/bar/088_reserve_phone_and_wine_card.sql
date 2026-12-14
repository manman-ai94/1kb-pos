-- 0.7.3 Phase 4（2026-12-14）：
-- 1. bar_reservation.phone / bar_order.reserve_phone（#9：预订登记手机号，到店开台自动透传至订单，取酒默认查该号存酒）
-- 2. bar_wine.card_no / bar_wine.take_code（#9：每瓶存酒自带酒卡号与 6 位取酒号，支持「酒卡号 + 取酒号」核验取酒）

ALTER TABLE `bar_reservation`
  ADD COLUMN `phone` varchar(20) NULL DEFAULT NULL COMMENT '0.7.3 预订客人手机号（11 位）' AFTER `name`;

ALTER TABLE `bar_order`
  ADD COLUMN `reserve_phone` varchar(20) NULL DEFAULT NULL COMMENT '0.7.3 预订/开台登记手机号（用于取酒默认查询存酒）' AFTER `customer_name`;

ALTER TABLE `bar_wine`
  ADD COLUMN `card_no` varchar(32) NULL DEFAULT NULL COMMENT '0.7.3 酒卡号（如 JK000123）' AFTER `locker`,
  ADD COLUMN `take_code` varchar(16) NULL DEFAULT NULL COMMENT '0.7.3 取酒号（6 位核验码）' AFTER `card_no`,
  ADD INDEX `idx_bar_wine_card`(`tenant_id`, `card_no`) USING BTREE;

-- 老存酒仅补齐展示用酒卡号；take_code 刻意留空（严禁使用可反推公式生成老酒取酒号，老酒统一走手机号+验证码取酒）
UPDATE `bar_wine`
   SET `card_no` = CONCAT('JK', LPAD(id % 1000000, 6, '0'))
 WHERE `card_no` IS NULL;
