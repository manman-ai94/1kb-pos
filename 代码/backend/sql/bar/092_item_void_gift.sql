-- 0.9.0 #2 订单明细新增已退赠品份数（区分退掉的是正价还是赠品，让赠送退品保留在「赠送」页签灰杠展示）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'void_gift_quantity'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE bar_order_item ADD COLUMN void_gift_quantity INT NOT NULL DEFAULT 0 COMMENT ''退掉的里面原本是赠品的份数'' AFTER void_made_quantity',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
