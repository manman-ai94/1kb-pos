-- 1.0.6 Batch 4 (#9 会员列表/V0-V9等级/积分调整 + #10 限时折扣活动与防亏本互斥)
-- 全部 DDL 严格幂等可重入

-- 1) 会员等级配置表（V0..V9，支持按累计充值/消费自动升级、关联价格类型与会员折扣）
CREATE TABLE IF NOT EXISTS bar_member_level (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '编号',
  tenant_id BIGINT NOT NULL DEFAULT 0 COMMENT '租户编号',
  level_code VARCHAR(16) NOT NULL COMMENT '等级编码 V0..V9',
  name VARCHAR(32) NOT NULL COMMENT '等级名称',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序 0..9',
  upgrade_mode TINYINT NOT NULL DEFAULT 1 COMMENT '0=仅手工 1=按累计充值 2=按累计消费',
  upgrade_threshold INT NOT NULL DEFAULT 0 COMMENT '升级门槛金额（分）',
  price_type TINYINT NOT NULL DEFAULT 0 COMMENT '0=零售价 1=会员价',
  discount_rate INT NOT NULL DEFAULT 100 COMMENT '会员等级折扣（100=无折，85=8.5折）',
  enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
  creator VARCHAR(64) DEFAULT '' COMMENT '创建者',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater VARCHAR(64) DEFAULT '' COMMENT '更新者',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  KEY idx_bar_member_level_tenant (tenant_id, deleted, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.6 酒吧会员等级配置（V0-V9）';

-- 2) bar_promo 扩展：活动日期区间 / 参与渠道 / 与会员优惠同享开关（默认0互斥防亏本）/ 自动参与开关
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'valid_start_date');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN valid_start_date DATE NULL COMMENT ''活动开始日期'' AFTER end_time', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'valid_end_date');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN valid_end_date DATE NULL COMMENT ''活动结束日期'' AFTER valid_start_date', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'allow_scan');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN allow_scan TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''参与渠道：扫码点单'' AFTER valid_end_date', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'allow_cashier');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN allow_cashier TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''参与渠道：收银台'' AFTER allow_scan', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'stack_with_member');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN stack_with_member TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否与会员优惠同享（默认0互斥防亏本）'' AFTER allow_cashier', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'auto_apply_cashier');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN auto_apply_cashier TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''收银台自动参与折扣'' AFTER stack_with_member', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_promo' AND COLUMN_NAME = 'auto_apply_scan');
SET @s := IF(@c = 0, 'ALTER TABLE bar_promo ADD COLUMN auto_apply_scan TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''扫码点单自动参与折扣'' AFTER auto_apply_cashier', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
