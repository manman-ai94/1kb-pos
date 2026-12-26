-- v1.1.2 切片 4（#3）：按订单结算加入活动折扣 + 所有结账支持多活动叠加（团购不享折扣红线）
-- 全部幂等（MySQL 8 可重复执行）

-- 1) bar_promo 新增 stack_with_promo（默认 0 互斥防误折亏本，显式勾选 1 才允许与其他活动叠加）
SET @c1 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'stack_with_promo'
);
SET @s1 := IF(@c1 = 0,
  'ALTER TABLE `bar_promo` ADD COLUMN `stack_with_promo` tinyint(1) NOT NULL DEFAULT 0 COMMENT ''v1.1.2 是否允许与其他活动叠加（默认0互斥防亏本）'' AFTER `stack_with_member`',
  'SELECT 1');
PREPARE stmt1 FROM @s1; EXECUTE stmt1; DEALLOCATE PREPARE stmt1;

-- 2) bar_order 新增 applied_promos（多活动叠加快照数组 JSON）与 revoked_promo_ids（已人工撤销的自动活动 ID 黑名单 JSON）
SET @c2 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'applied_promos'
);
SET @s2 := IF(@c2 = 0,
  'ALTER TABLE `bar_order` ADD COLUMN `applied_promos` json NULL COMMENT ''v1.1.2 多活动叠加列表 JSON: [{promoId,name,rule,off,by,auto,seq}]'' AFTER `promo_rule`',
  'SELECT 1');
PREPARE stmt2 FROM @s2; EXECUTE stmt2; DEALLOCATE PREPARE stmt2;

SET @c3 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'revoked_promo_ids'
);
SET @s3 := IF(@c3 = 0,
  'ALTER TABLE `bar_order` ADD COLUMN `revoked_promo_ids` json NULL COMMENT ''v1.1.2 已人工撤销的自动活动 ID 列表 JSON（防钩子重挂）'' AFTER `auto_promo_revoked`',
  'SELECT 1');
PREPARE stmt3 FROM @s3; EXECUTE stmt3; DEALLOCATE PREPARE stmt3;

-- 3) bar_order_settle 新增 promos_json（结清/反结账快照：记录叠加的每条活动及各自让利额，老记录为 NULL 自动回退单槽位）
SET @c4 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'promos_json'
);
SET @s4 := IF(@c4 = 0,
  'ALTER TABLE `bar_order_settle` ADD COLUMN `promos_json` json NULL COMMENT ''v1.1.2 结清时叠加的多活动明细 JSON: [{promoId,name,off}]'' AFTER `promo_name`',
  'SELECT 1');
PREPARE stmt4 FROM @s4; EXECUTE stmt4; DEALLOCATE PREPARE stmt4;
