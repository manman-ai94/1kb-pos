-- 1.0.5 Batch 2：商品估清并发防超卖底座（热锁分离 bar_sku_soldout + 幂等流水 bar_soldout_log + bar_order_item 估清快照列）
-- 全程幂等可重入，严格遵守 7A 老板拍板：06:00 切日自动复原当日估清、未出品撤单自动回补、已出品退单默认不回补、时段品按可售时段纯计算

-- 1) 热锁分离表 bar_sku_soldout（下单只按 sku_id ASC 锁本表，绝不锁 bar_product 大表）
CREATE TABLE IF NOT EXISTS bar_sku_soldout (
  sku_id BIGINT NOT NULL PRIMARY KEY COMMENT '商品SKU编号（主键，热锁粒度）',
  tenant_id BIGINT NOT NULL DEFAULT 0,
  product_id BIGINT NOT NULL COMMENT '所属商品ID',
  mode TINYINT NOT NULL DEFAULT 0 COMMENT '当日估清模式：0正常 1手动估清 2数量估清',
  remain_qty INT NOT NULL DEFAULT 0 COMMENT '数量估清剩余可售份数',
  init_qty INT NULL COMMENT '本次设定的初始限量份数',
  biz_day DATE NULL COMMENT 'mode=1/2生效的营业日（跨06:00自动失效恢复在售）',
  epoch INT NOT NULL DEFAULT 1 COMMENT '人工修改估清/限量版本号，防老退单回补污染新库存',
  window_mode TINYINT NOT NULL DEFAULT 0 COMMENT '时段品模式：0关闭 1仅所设时段可售（其余自动估清）',
  windows VARCHAR(512) NULL COMMENT '可售时段JSON数组，如 [{"start":"21:00","end":"02:00"}]，半开区间[start,end)',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  KEY idx_bar_soldout_tenant_prod (tenant_id, product_id),
  KEY idx_bar_soldout_tenant_biz (tenant_id, biz_day, mode)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品SKU估清与时段品配置表';

-- 2) 估清扣减与回补幂等流水表 bar_soldout_log
CREATE TABLE IF NOT EXISTS bar_soldout_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  rid VARCHAR(64) NOT NULL COMMENT '幂等操作编号（同店唯一，防重试双扣/双补）',
  sku_id BIGINT NOT NULL COMMENT '商品SKU编号',
  product_id BIGINT NOT NULL COMMENT '所属商品ID',
  order_id BIGINT NULL COMMENT '关联订单ID',
  order_item_id BIGINT NULL COMMENT '关联订单明细ID',
  delta INT NOT NULL COMMENT '变动量（扣减为负、回补为正）',
  after_qty INT NOT NULL COMMENT '变动后剩余份数',
  biz_day DATE NOT NULL COMMENT '发生时的营业日',
  epoch INT NOT NULL COMMENT '发生时的epoch版本号',
  action VARCHAR(24) NOT NULL COMMENT 'DEDUCT/RESTORE_PREPAY/RESTORE_VOID/RESTORE_SWAP/ADMIN_SET',
  creator VARCHAR(64) DEFAULT '',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updater VARCHAR(64) DEFAULT '',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted BIT(1) NOT NULL DEFAULT b'0',
  UNIQUE KEY uk_bar_soldout_log_tenant_rid (tenant_id, rid),
  KEY idx_bar_soldout_log_sku (tenant_id, sku_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商品估清扣减与回补幂等流水表';

-- 3) bar_order_item 增量列（用于退单/取消先付时的精准条件回补 + 跨日/跨epoch防加幽灵库存）
SET @boi_sbd := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'soldout_biz_day');
SET @sql := IF(@boi_sbd = 0, 'ALTER TABLE bar_order_item ADD COLUMN soldout_biz_day DATE NULL COMMENT ''下单扣减数量估清时的营业日'' AFTER count_mkt_perf', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_sep := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'soldout_epoch');
SET @sql := IF(@boi_sep = 0, 'ALTER TABLE bar_order_item ADD COLUMN soldout_epoch INT NULL COMMENT ''下单扣减数量估清时的epoch版本号'' AFTER soldout_biz_day', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_sdq := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'soldout_deducted_qty');
SET @sql := IF(@boi_sdq = 0, 'ALTER TABLE bar_order_item ADD COLUMN soldout_deducted_qty INT NOT NULL DEFAULT 0 COMMENT ''下单从数量估清扣减的份数'' AFTER soldout_epoch', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_srq := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'soldout_restored_qty');
SET @sql := IF(@boi_srq = 0, 'ALTER TABLE bar_order_item ADD COLUMN soldout_restored_qty INT NOT NULL DEFAULT 0 COMMENT ''已回补至数量估清的份数'' AFTER soldout_deducted_qty', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
