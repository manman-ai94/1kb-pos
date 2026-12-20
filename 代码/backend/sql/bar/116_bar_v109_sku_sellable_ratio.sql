-- 1.0.9 Batch 2（PM #3 + 老板 1A/2A 拍板）：
-- bar_product_sku 新增默认单位“为售卖”开关（sellable）与多规格相对默认单位的正整数换算数量关系（unit_ratio）
-- 严格 MySQL 8 幂等可重复执行。

SET @col_sellable := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product_sku' AND COLUMN_NAME = 'sellable'
);
SET @sql_sellable := IF(@col_sellable = 0,
    'ALTER TABLE bar_product_sku ADD COLUMN sellable TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''点单是否可见可卖：1是 0仅作库存/存酒/赠送基准单位'' AFTER is_default',
    'SELECT 1');
PREPARE stmt_sellable FROM @sql_sellable;
EXECUTE stmt_sellable;
DEALLOCATE PREPARE stmt_sellable;

SET @col_ratio := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product_sku' AND COLUMN_NAME = 'unit_ratio'
);
SET @sql_ratio := IF(@col_ratio = 0,
    'ALTER TABLE bar_product_sku ADD COLUMN unit_ratio INT UNSIGNED NOT NULL DEFAULT 1 COMMENT ''与默认规格的换算数量关系（正整数>=1，默认规格恒为1，如1打=12支、1件=24支）'' AFTER sellable',
    'SELECT 1');
PREPARE stmt_ratio FROM @sql_ratio;
EXECUTE stmt_ratio;
DEALLOCATE PREPARE stmt_ratio;
