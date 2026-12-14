-- 0.8.0 #14 门店设置：付款后是否默认自动清台（0=不默认清台，保留在座变消费红卡；1=付款后自动清台）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_clear_after_pay'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE bar_shop_setting ADD COLUMN auto_clear_after_pay TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''付款后是否默认自动清台(0否 1是)'' AFTER positions_seeded',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
