-- 1.0.14：
-- 1) bar_order 新增 auto_promo_revoked（人工撤销过活动折扣后置 1，防后续加单/改账自动重挂）
-- 2) bar_combo_item 新增 is_default（套餐单选组 group_type=3 默认选中标记，配合每项独立出品数量 qty>=1）

SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'auto_promo_revoked'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE `bar_order` ADD COLUMN `auto_promo_revoked` tinyint(1) NOT NULL DEFAULT 0 COMMENT ''1.0.14 人工撤销过活动折扣(1=不再自动重挂)'' AFTER `promo_off`',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists2 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_combo_item' AND COLUMN_NAME = 'is_default'
);
SET @sql2 := IF(@col_exists2 = 0,
  'ALTER TABLE `bar_combo_item` ADD COLUMN `is_default` tinyint(1) NOT NULL DEFAULT 0 COMMENT ''1.0.14 单选组(group_type=3)是否默认选中'' AFTER `qty`',
  'SELECT 1');
PREPARE stmt2 FROM @sql2;
EXECUTE stmt2;
DEALLOCATE PREPARE stmt2;
