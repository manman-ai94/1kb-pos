-- 1.0.5 Batch 3：做法管理底座（做法组 bar_recipe_group + 做法项 bar_recipe_option + 商品做法关联 bar_product_recipe_rel + bar_order_item 快照加价列）
-- 严格遵守 1A 老板拍板：做法加价留在 bar_recipe_option + 下单快照，绝不伪造“小料”商品污染商品库；关联表物理维护防唯一索引与软删冲突

-- 1) 做法组表
CREATE TABLE IF NOT EXISTS bar_recipe_group (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(32) NOT NULL COMMENT '做法组名称（如 冰度 / 甜度 / 加料）',
  required TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否必选（默认0）',
  multi_select TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否支持多选（默认0）',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_recipe_group_tenant (tenant_id, deleted, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品做法组表';

-- 2) 组内做法选项表
CREATE TABLE IF NOT EXISTS bar_recipe_option (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  group_id BIGINT NOT NULL COMMENT '所属做法组ID',
  name VARCHAR(32) NOT NULL COMMENT '做法名称（如 少冰 / 老冰球 / +一份Shot）',
  extra_price INT NOT NULL DEFAULT 0 COMMENT '加价（分，>=0）',
  is_default TINYINT(1) NOT NULL DEFAULT 0 COMMENT '默认选中（单选组至多1个）',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_recipe_opt_group (tenant_id, group_id, deleted, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品做法选项表';

-- 3) 商品-做法组关联表（物理删写，无逻辑删除列，彻底消除唯一索引重绑冲突）
CREATE TABLE IF NOT EXISTS bar_product_recipe_rel (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  product_id BIGINT NOT NULL COMMENT '商品ID',
  group_id BIGINT NOT NULL COMMENT '做法组ID',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_bar_prod_recipe (tenant_id, product_id, group_id),
  KEY idx_bar_recipe_rel_group (tenant_id, group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品关联做法组表';

-- 4) bar_order_item 增量列（原底价快照 + 每份做法加价 + 做法不可变快照JSON）
SET @boi_oup := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'orig_unit_price');
SET @sql := IF(@boi_oup = 0, 'ALTER TABLE bar_order_item ADD COLUMN orig_unit_price INT NULL COMMENT ''下单时SKU基础单价（分，不含做法加价）'' AFTER unit_price', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_reu := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'recipe_extra_unit');
SET @sql := IF(@boi_reu = 0, 'ALTER TABLE bar_order_item ADD COLUMN recipe_extra_unit INT NOT NULL DEFAULT 0 COMMENT ''每份做法加价合计（分）'' AFTER orig_unit_price', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_rsn := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'recipe_snapshot');
SET @sql := IF(@boi_rsn = 0, 'ALTER TABLE bar_order_item ADD COLUMN recipe_snapshot TEXT NULL COMMENT ''下单做法不可变快照JSON数组'' AFTER recipe_extra_unit', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
