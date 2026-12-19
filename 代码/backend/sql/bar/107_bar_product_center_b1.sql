-- 1.0.5 Batch 1：商品中心底座升级（bar_product 扩展 + 多规格 bar_product_sku + bar_order_item 下单快照列）
-- 全程幂等可重入，严格向后兼容存量商品与老订单（804+ 测试零回归）

-- 1) bar_product 新增字段（全部带安全默认值；存酒默认不可存 storage_policy=0，首次加列时为老 can_store=1 回填 1）
SET @bp_pt := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'product_type');
SET @sql := IF(@bp_pt = 0, 'ALTER TABLE bar_product ADD COLUMN product_type TINYINT NOT NULL DEFAULT 0 COMMENT ''0单品 1店内套餐'' AFTER category_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_st := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'station_id');
SET @sql := IF(@bp_st = 0, 'ALTER TABLE bar_product ADD COLUMN station_id TINYINT NOT NULL DEFAULT 1 COMMENT ''出品部门：1吧台 2厨房/小吃 3前厅/水吧'' AFTER sort', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_sp := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'storage_policy');
SET @sql := IF(@bp_sp = 0, 'ALTER TABLE bar_product ADD COLUMN storage_policy TINYINT NOT NULL DEFAULT 0 COMMENT ''存酒类型：0不可存 1仅整支 2全部'' AFTER can_store', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @sql := IF(@bp_sp = 0, 'UPDATE bar_product SET storage_policy = 1 WHERE can_store = 1 AND deleted = 0', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_sd := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'storage_days');
SET @sql := IF(@bp_sd = 0, 'ALTER TABLE bar_product ADD COLUMN storage_days INT NULL COMMENT ''单品存酒天数覆盖（NULL=跟随门店默认）'' AFTER storage_policy', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_as := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'allow_sale');
SET @sql := IF(@bp_as = 0, 'ALTER TABLE bar_product ADD COLUMN allow_sale TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''允许销售'' AFTER status', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_aq := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'allow_qr_order');
SET @sql := IF(@bp_aq = 0, 'ALTER TABLE bar_product ADD COLUMN allow_qr_order TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''允许扫码点单'' AFTER allow_sale', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_cop := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'count_order_perf');
SET @sql := IF(@bp_cop = 0, 'ALTER TABLE bar_product ADD COLUMN count_order_perf TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''计入点单业绩'' AFTER commissionable', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_cmp := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'count_mkt_perf');
SET @sql := IF(@bp_cmp = 0, 'ALTER TABLE bar_product ADD COLUMN count_mkt_perf TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''计入营销业绩'' AFTER count_order_perf', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @sql := IF(@bp_cmp = 0, 'UPDATE bar_product SET count_mkt_perf = IF(commissionable = 0, 0, 1) WHERE deleted = 0', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_cms := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'count_min_spend');
SET @sql := IF(@bp_cms = 0, 'ALTER TABLE bar_product ADD COLUMN count_min_spend TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''计入低消'' AFTER count_mkt_perf', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_ti := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'track_inventory');
SET @sql := IF(@bp_ti = 0, 'ALTER TABLE bar_product ADD COLUMN track_inventory TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''管理库存可见（预留字段，P0 UI隐藏）'' AFTER count_min_spend', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_mpp := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'member_pay_policy');
SET @sql := IF(@bp_mpp = 0, 'ALTER TABLE bar_product ADD COLUMN member_pay_policy TINYINT NOT NULL DEFAULT 0 COMMENT ''会员卡结账：0全卡 1仅本金 2仅赠金 3禁止使用'' AFTER track_inventory', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_in := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'intro');
SET @sql := IF(@bp_in = 0, 'ALTER TABLE bar_product ADD COLUMN intro VARCHAR(255) NULL COMMENT ''商品简介（点单页展示）'' AFTER flavor', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_pu := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'pic_urls');
SET @sql := IF(@bp_pu = 0, 'ALTER TABLE bar_product ADD COLUMN pic_urls TEXT NULL COMMENT ''多图地址JSON数组（首图同步pic_url）'' AFTER pic_url', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bp_un := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'unit_name');
SET @sql := IF(@bp_un = 0, 'ALTER TABLE bar_product ADD COLUMN unit_name VARCHAR(32) NULL COMMENT ''商品单位（默认同默认规格名）'' AFTER name', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) 新增商品多规格 SKU 表 bar_product_sku（按门店+商品索引，支持独立售价/会员价/是否整支/条码可空）
CREATE TABLE IF NOT EXISTS bar_product_sku (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  product_id BIGINT NOT NULL COMMENT '所属商品ID',
  name VARCHAR(32) NOT NULL DEFAULT '份' COMMENT '规格名称（份/支/打/件等）',
  unit_name VARCHAR(32) NULL COMMENT '单位（空则同name）',
  price INT NOT NULL COMMENT '售价（分）',
  member_price INT NULL COMMENT '会员价（分，可空）',
  barcode VARCHAR(64) NULL COMMENT '条码（可空，本期不自动生成假码）',
  is_whole_bottle TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否整支（供仅整支存酒判断）',
  is_default TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否默认选中规格',
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0在售 1沽清 2下架',
  sort INT NOT NULL DEFAULT 0,
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_sku_tenant_prod (tenant_id, product_id, deleted),
  UNIQUE KEY uk_bar_sku_tenant_barcode (tenant_id, barcode)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品多规格SKU表';

-- 若已执行过旧版普通索引 idx_bar_sku_tenant_barcode，幂等升级为唯一索引 uk_bar_sku_tenant_barcode（MySQL 允许多行 NULL）
SET @uk_bc := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product_sku' AND INDEX_NAME = 'uk_bar_sku_tenant_barcode');
SET @sql := IF(@uk_bc = 0, 'ALTER TABLE bar_product_sku ADD UNIQUE KEY uk_bar_sku_tenant_barcode (tenant_id, barcode)', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @old_bc := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product_sku' AND INDEX_NAME = 'idx_bar_sku_tenant_barcode');
SET @sql := IF(@old_bc > 0, 'ALTER TABLE bar_product_sku DROP INDEX idx_bar_sku_tenant_barcode', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 幂等为存量尚无 SKU 的商品补齐 1 条默认 SKU
INSERT INTO bar_product_sku (tenant_id, product_id, name, unit_name, price, member_price, barcode, is_whole_bottle, is_default, status, sort, deleted)
SELECT p.tenant_id, p.id, COALESCE(NULLIF(p.unit_name, ''), '份'), COALESCE(NULLIF(p.unit_name, ''), '份'),
       COALESCE(p.price, 0), NULL, NULL, IF(p.can_store = 1, 1, 0), 1, COALESCE(p.status, 0), 0, b'0'
FROM bar_product p
WHERE p.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM bar_product_sku s
    WHERE s.tenant_id = p.tenant_id AND s.product_id = p.id AND s.deleted = 0
  );

-- 3) bar_order_item 增量快照列（SKU / 出品档口 / 计低消 / 双业绩开关）
SET @oi_sku := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'sku_id');
SET @sql := IF(@oi_sku = 0, 'ALTER TABLE bar_order_item ADD COLUMN sku_id BIGINT NULL COMMENT ''下单所选SKU ID'' AFTER product_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @oi_skn := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'sku_name');
SET @sql := IF(@oi_skn = 0, 'ALTER TABLE bar_order_item ADD COLUMN sku_name VARCHAR(32) NULL COMMENT ''下单所选SKU名称快照'' AFTER sku_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @oi_st := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'station_id');
SET @sql := IF(@oi_st = 0, 'ALTER TABLE bar_order_item ADD COLUMN station_id TINYINT NOT NULL DEFAULT 1 COMMENT ''下单时出品档口快照：1吧台 2厨房 3前厅'' AFTER open_gift', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @oi_cms := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'count_min_spend');
SET @sql := IF(@oi_cms = 0, 'ALTER TABLE bar_order_item ADD COLUMN count_min_spend TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''下单时是否计入低消快照'' AFTER station_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @oi_cop := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'count_order_perf');
SET @sql := IF(@oi_cop = 0, 'ALTER TABLE bar_order_item ADD COLUMN count_order_perf TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''下单时是否计入点单业绩快照'' AFTER count_min_spend', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @oi_cmp := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'count_mkt_perf');
SET @sql := IF(@oi_cmp = 0, 'ALTER TABLE bar_order_item ADD COLUMN count_mkt_perf TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''下单时是否计入营销业绩快照'' AFTER count_order_perf', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
