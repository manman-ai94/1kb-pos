-- 1.0.5 Batch 4B：店内商品套餐与换品组（bar_combo_group + bar_combo_item + bar_order_item.is_combo / combo_snapshot）
-- 设计契约：
-- 1) 套餐主体复用 bar_product (product_type=1) + 默认 bar_product_sku，严禁套餐套娃（组件仅限 product_type=0 单品）
-- 2) 下单父行沿用 kind=KIND_NORMAL(0) + is_combo=1 承接全部金额/会员价/4桶限卡/5A提成/低消/预设优惠，子杯复用 kind=KIND_IN_SET(2) 管分档口出品/存酒/估清
-- 3) 物理表均带 tenant_id 接受 TenantLineInnerInterceptor 隔离；不在 bar_combo_item 上建 UNIQUE(group_id, sku_id) 避免软删重加冲突

-- 1) 店内套餐分组表（固定商品组 / 换品组）
CREATE TABLE IF NOT EXISTS bar_combo_group (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  product_id BIGINT NOT NULL COMMENT '所属套餐 bar_product.id (product_type=1)',
  name VARCHAR(64) NOT NULL COMMENT '分组名称（固定商品组如 固定搭配；换品组如 软饮任选）',
  group_type TINYINT NOT NULL COMMENT '1 固定商品组 2 换品组',
  pick_qty INT NOT NULL DEFAULT 0 COMMENT '换品组必选总杯数(>=1)；固定组固定填 0',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_combo_group_prod (tenant_id, product_id, deleted, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='店内商品套餐分组表';

-- 2) 店内套餐组件表
CREATE TABLE IF NOT EXISTS bar_combo_item (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  combo_product_id BIGINT NOT NULL COMMENT '冗余所属套餐 bar_product.id，零 JOIN 反查',
  group_id BIGINT NOT NULL COMMENT '所属分组 bar_combo_group.id',
  product_id BIGINT NOT NULL COMMENT '组件单品 bar_product.id（严禁 product_type=1 套娃）',
  sku_id BIGINT NOT NULL COMMENT '组件 SKU bar_product_sku.id（必须归属 product_id）',
  qty INT NOT NULL DEFAULT 0 COMMENT '固定组=固定份数(>=1)；换品组=默认选数(>=0，组内合计=pick_qty)',
  sort INT NOT NULL DEFAULT 0 COMMENT '组内排序，小的在前',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_combo_item_group (tenant_id, group_id, deleted, sort),
  KEY idx_bar_combo_item_combo (tenant_id, combo_product_id, deleted),
  KEY idx_bar_combo_item_sku (tenant_id, sku_id, deleted),
  KEY idx_bar_combo_item_prod (tenant_id, product_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='店内商品套餐组件表';

-- 3) bar_order_item 增量列（is_combo + combo_snapshot + idx_order_parent 索引）
SET @boi_ic := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'is_combo');
SET @sql := IF(@boi_ic = 0, 'ALTER TABLE bar_order_item ADD COLUMN is_combo TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否店内商品套餐父行(仅kind=0可为1)'' AFTER kind', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_cs := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'combo_snapshot');
SET @sql := IF(@boi_cs = 0, 'ALTER TABLE bar_order_item ADD COLUMN combo_snapshot TEXT NULL COMMENT ''下单时店内套餐分组与实选组件不可变快照JSON'' AFTER recipe_snapshot', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_idx := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND INDEX_NAME = 'idx_bar_oi_order_parent');
SET @sql := IF(@boi_idx = 0, 'ALTER TABLE bar_order_item ADD INDEX idx_bar_oi_order_parent (order_id, parent_id)', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bci_pidx := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_combo_item' AND INDEX_NAME = 'idx_bar_combo_item_prod');
SET @sql := IF(@bci_pidx = 0, 'ALTER TABLE bar_combo_item ADD INDEX idx_bar_combo_item_prod (tenant_id, product_id, deleted)', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
