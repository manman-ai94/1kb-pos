-- 0.8.0 #9 并台来源桌号标记：并台时记录原桌号，前端仅在被并过来的轮次单号左侧显示「并」字
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'merged_from_table'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE bar_order_batch ADD COLUMN merged_from_table VARCHAR(32) NULL COMMENT ''并台来源桌号'' AFTER self_order',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
