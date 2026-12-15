-- 0.9.0 Phase 3（2026-12-15 · 幂等可重入版）：
-- 1. 扩展 bar_void_request 支撑统一管理审批中心（#4：req_type 1=退品 2=换品 3=超额赠送）
-- 2. 扩展 bar_order_item 支撑已付款商品换品高价补差挂起（#9：付清差价自动解除挂起出吧台票）

ALTER TABLE `bar_void_request`
  MODIFY COLUMN `item_id` bigint NULL DEFAULT NULL COMMENT '订单明细编号（赠送点单超额审批可为空）';

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'req_type') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `req_type` tinyint NOT NULL DEFAULT 1 COMMENT ''1 退品 2 换品 3 超额赠送'' AFTER `order_id`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_product_id') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_product_id` bigint NULL DEFAULT NULL COMMENT ''换品目标商品编号'' AFTER `review_note`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_product_name') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_product_name` varchar(64) NULL DEFAULT NULL COMMENT ''换品目标商品名称'' AFTER `swap_product_id`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_unit_price') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_unit_price` int NULL DEFAULT NULL COMMENT ''换品目标单价(分)'' AFTER `swap_product_name`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_quantity') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_quantity` int NULL DEFAULT NULL COMMENT ''换品目标数量'' AFTER `swap_unit_price`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_diff_amount') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_diff_amount` int NULL DEFAULT NULL COMMENT ''换品补差额(分,>=0)'' AFTER `swap_quantity`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'swap_new_item_id') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `swap_new_item_id` bigint NULL DEFAULT NULL COMMENT ''换品同意后生成的新明细编号'' AFTER `swap_diff_amount`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'extra_json') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `extra_json` text NULL COMMENT ''超额赠送商品明细JSON'' AFTER `swap_new_item_id`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND COLUMN_NAME = 'over_gift_amount') = 0,
  'ALTER TABLE `bar_void_request` ADD COLUMN `over_gift_amount` int NULL DEFAULT NULL COMMENT ''超额赠送原价总额(分)'' AFTER `extra_json`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND INDEX_NAME = 'idx_bar_void_req_type_status') = 0,
  'ALTER TABLE `bar_void_request` ADD INDEX `idx_bar_void_req_type_status` (`tenant_id`, `req_type`, `status`, `id`) USING BTREE', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'swap_diff_pending') = 0,
  'ALTER TABLE `bar_order_item` ADD COLUMN `swap_diff_pending` tinyint NOT NULL DEFAULT 0 COMMENT ''0.9.0 #9 换品高价挂起待补差(付清自动解除挂起出票)'' AFTER `held`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'swap_diff_amount') = 0,
  'ALTER TABLE `bar_order_item` ADD COLUMN `swap_diff_amount` int NULL DEFAULT NULL COMMENT ''0.9.0 #9 本行换品待补差额(分)'' AFTER `swap_diff_pending`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'swap_request_id') = 0,
  'ALTER TABLE `bar_order_item` ADD COLUMN `swap_request_id` bigint NULL DEFAULT NULL COMMENT ''0.9.0 #9 关联换品审批单编号'' AFTER `swap_diff_amount`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
