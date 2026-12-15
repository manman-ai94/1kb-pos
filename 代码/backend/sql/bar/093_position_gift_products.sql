-- 0.9.0 #5 按职位勾选可赠送商品（NULL=全店商品可赠，JSON数组=仅限指定商品ID列表）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'gift_product_ids'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE bar_position ADD COLUMN gift_product_ids TEXT NULL COMMENT ''0.9.0 按职位勾选的可赠送商品ID列表(JSON数组; NULL=全店可赠)'' AFTER gift_cap',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
