-- 1.0.10 Wave 3（昨日-24 / 今日-11 / 今日-13）：
-- 1) bar_member_card 新增可选卡号 card_no + 租户唯一索引（空串由后端转 NULL 防冲突）
SET @c1 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND COLUMN_NAME = 'card_no');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE `bar_member_card` ADD COLUMN `card_no` varchar(64) NULL DEFAULT NULL COMMENT ''1.0.10 会员实体/自定义卡号'' AFTER `phone_tail`', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @i1 := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND INDEX_NAME = 'uk_bar_member_card_no');
SET @s2 := IF(@i1 = 0, 'ALTER TABLE `bar_member_card` ADD UNIQUE INDEX `uk_bar_member_card_no`(`tenant_id`, `card_no`) USING BTREE', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

-- 2) bar_coupon_template 新增 items_json 支持商品券多品打包全送（2B 老板拍板）
SET @c2 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_coupon_template' AND COLUMN_NAME = 'items_json');
SET @s3 := IF(@c2 = 0, 'ALTER TABLE `bar_coupon_template` ADD COLUMN `items_json` text NULL COMMENT ''1.0.10 商品券多品打包清单 JSON'' AFTER `product_name`', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

-- 3) bar_member_coupon 支持手工发券（topup_txn_id 可空 + issue_source/operator_id/issue_reason/issue_request_id）及多品券快照
ALTER TABLE `bar_member_coupon` MODIFY COLUMN `topup_txn_id` bigint NULL DEFAULT NULL COMMENT '关联充值流水ID（手工发券为NULL）';

SET @c3 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'issue_source');
SET @s4 := IF(@c3 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `issue_source` tinyint NOT NULL DEFAULT 1 COMMENT ''1充值赠送 2手工发券'' AFTER `topup_txn_id`', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

SET @c4 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'operator_id');
SET @s5 := IF(@c4 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `operator_id` bigint NULL DEFAULT NULL COMMENT ''发券操作人ID'' AFTER `issue_source`', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;

SET @c5 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'issue_reason');
SET @s6 := IF(@c5 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `issue_reason` varchar(128) NULL DEFAULT NULL COMMENT ''手工发券备注'' AFTER `operator_id`', 'SELECT 1');
PREPARE st6 FROM @s6; EXECUTE st6; DEALLOCATE PREPARE st6;

SET @c6 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'issue_request_id');
SET @s7 := IF(@c6 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `issue_request_id` varchar(64) NULL DEFAULT NULL COMMENT ''手工发券幂等键(rid:idx)'' AFTER `issue_reason`', 'SELECT 1');
PREPARE st7 FROM @s7; EXECUTE st7; DEALLOCATE PREPARE st7;

SET @c7 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'items_json');
SET @s8 := IF(@c7 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `items_json` text NULL COMMENT ''发券时刻冻结的商品券多品打包快照'' AFTER `product_name`', 'SELECT 1');
PREPARE st8 FROM @s8; EXECUTE st8; DEALLOCATE PREPARE st8;

SET @c8 := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'used_item_ids_json');
SET @s9 := IF(@c8 = 0, 'ALTER TABLE `bar_member_coupon` ADD COLUMN `used_item_ids_json` varchar(512) NULL DEFAULT NULL COMMENT ''多品券核销生成的全部明细ID列表'' AFTER `used_item_id`', 'SELECT 1');
PREPARE st9 FROM @s9; EXECUTE st9; DEALLOCATE PREPARE st9;

SET @i2 := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND INDEX_NAME = 'uk_bar_member_coupon_issue_req');
SET @s10 := IF(@i2 = 0, 'ALTER TABLE `bar_member_coupon` ADD UNIQUE INDEX `uk_bar_member_coupon_issue_req`(`tenant_id`, `issue_request_id`) USING BTREE', 'SELECT 1');
PREPARE st10 FROM @s10; EXECUTE st10; DEALLOCATE PREPARE st10;
