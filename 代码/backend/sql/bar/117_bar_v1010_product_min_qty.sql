-- 1.0.10 Wave 1（今日-3b）：商品表 bar_product 新增起点数 min_qty（NULL 或 <=1 表示不限制起点数）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'min_qty'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE `bar_product` ADD COLUMN `min_qty` int NULL DEFAULT NULL COMMENT ''1.0.10 起点数（NULL或<=1不限制）'' AFTER `unit_name`',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
