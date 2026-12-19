-- 1.0.6 Batch 3 (#5 充值方案升级 + #6 礼品券商品券/代金券 + 积分与代金券0实收抵扣底座)
-- 全部 DDL 严格幂等可重入

-- 1) bar_member_preset 扩展：方案名称 / 赠送类型（1按方案 2按比例）/ 金额区间 / 赠送比例 / 积分 / 端开关 / 礼券模板
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'name');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN name VARCHAR(48) NULL COMMENT ''充值方案名称'' AFTER id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'preset_type');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN preset_type TINYINT NOT NULL DEFAULT 1 COMMENT ''1=按方案赠送 2=按比例赠送'' AFTER name', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'min_amount');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN min_amount INT NOT NULL DEFAULT 0 COMMENT ''按比例起始金额（分，含）'' AFTER gift', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'max_amount');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN max_amount INT NULL COMMENT ''按比例截止金额（分，NULL=不限）'' AFTER min_amount', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'gift_rate_bp');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN gift_rate_bp INT NOT NULL DEFAULT 0 COMMENT ''按比例赠送金额比例（万分比，如2000=20%）'' AFTER max_amount', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'gift_points');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN gift_points INT NOT NULL DEFAULT 0 COMMENT ''固定赠送积分'' AFTER gift_rate_bp', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'points_rate_bp');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN points_rate_bp INT NOT NULL DEFAULT 0 COMMENT ''按比例赠积分万分比（按元计，10000=1元1分）'' AFTER gift_points', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'allow_cashier');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN allow_cashier TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''允许收银端'' AFTER points_rate_bp', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'allow_waiter');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN allow_waiter TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''允许服务员'' AFTER allow_cashier', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'allow_member');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN allow_member TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''允许会员端'' AFTER allow_waiter', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_preset' AND COLUMN_NAME = 'gift_templates');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_preset ADD COLUMN gift_templates TEXT NULL COMMENT ''赠送礼券模板JSON'' AFTER gift_coupons', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) 礼品券模板表（商品券 coupon_type=1 / 代金券 coupon_type=2；代金券严守不计入实收红线）
CREATE TABLE IF NOT EXISTS bar_coupon_template (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '编号',
  tenant_id BIGINT NOT NULL DEFAULT 0 COMMENT '租户编号',
  name VARCHAR(64) NOT NULL COMMENT '礼品券名称',
  coupon_type TINYINT NOT NULL DEFAULT 1 COMMENT '1=商品券 2=代金券',
  total_stock INT NOT NULL DEFAULT 999999 COMMENT '总券数',
  issued_count INT NOT NULL DEFAULT 0 COMMENT '已发放数',
  face_value INT NOT NULL DEFAULT 0 COMMENT '代金券面值（分，核销固定计优惠0实收）',
  product_id BIGINT NULL COMMENT '商品券关联商品/套餐ID',
  product_name VARCHAR(64) NULL COMMENT '商品券关联商品名',
  item_limit_mode TINYINT NOT NULL DEFAULT 0 COMMENT '0=不限 1=限制可用 2=限制不可用',
  item_limit_json TEXT NULL COMMENT '分类/商品限制JSON',
  valid_mode TINYINT NOT NULL DEFAULT 2 COMMENT '1=固定日期 2=相对生效+相对天数 3=相对生效+固定截止',
  valid_start DATE NULL COMMENT '固定开始日期',
  valid_end DATE NULL COMMENT '固定结束日期',
  delay_value INT NOT NULL DEFAULT 0 COMMENT '领券后延迟生效数值',
  delay_unit TINYINT NOT NULL DEFAULT 1 COMMENT '1=日 2=小时',
  valid_days INT NOT NULL DEFAULT 30 COMMENT '相对有效天数',
  threshold_mode TINYINT NOT NULL DEFAULT 0 COMMENT '0=不限 1=应付满X用1张 2=应付每满X用1张',
  threshold_amount INT NOT NULL DEFAULT 0 COMMENT '门槛金额（分）',
  max_per_table INT NOT NULL DEFAULT 99 COMMENT '会员每桌最多使用张数',
  area_mode TINYINT NOT NULL DEFAULT 0 COMMENT '0=全部区域 1=部分区域',
  area_ids_json VARCHAR(512) NULL COMMENT '适用区域ID数组JSON',
  allow_scan TINYINT(1) NOT NULL DEFAULT 1 COMMENT '允许扫码点单',
  allow_waiter TINYINT(1) NOT NULL DEFAULT 1 COMMENT '允许服务员核销',
  allow_cashier TINYINT(1) NOT NULL DEFAULT 1 COMMENT '允许收银台核销',
  usage_note VARCHAR(300) NULL COMMENT '礼券使用说明',
  enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
  creator VARCHAR(64) DEFAULT '' COMMENT '创建者',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater VARCHAR(64) DEFAULT '' COMMENT '更新者',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (id),
  KEY idx_bar_coupon_tpl_tenant (tenant_id, deleted, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.0.6 酒吧礼品券模板（商品券/代金券）';

-- 3) bar_member_coupon 扩展：来源模板 / 券类型 / 代金券面值 / 门槛 / 每桌上限 / 生效时间 / 实际抵扣金额
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'template_id');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN template_id BIGINT NULL COMMENT ''礼券模板ID'' AFTER topup_txn_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'coupon_type');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN coupon_type TINYINT NOT NULL DEFAULT 1 COMMENT ''1=商品券 2=代金券'' AFTER template_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'face_value');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN face_value INT NOT NULL DEFAULT 0 COMMENT ''代金券面值（分）'' AFTER coupon_type', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'threshold_mode');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN threshold_mode TINYINT NOT NULL DEFAULT 0 COMMENT ''0=不限 1=满用1张 2=每满用1张'' AFTER face_value', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'threshold_amount');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN threshold_amount INT NOT NULL DEFAULT 0 COMMENT ''门槛金额（分）'' AFTER threshold_mode', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'max_per_table');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN max_per_table INT NOT NULL DEFAULT 99 COMMENT ''每桌最多使用张数'' AFTER threshold_amount', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'valid_from');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN valid_from DATETIME NULL COMMENT ''生效时间（NULL=立即可用）'' AFTER expire_date', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'used_discount_amount');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD COLUMN used_discount_amount INT NOT NULL DEFAULT 0 COMMENT ''代金券实际抵扣金额（分，纯优惠0实收）'' AFTER used_item_id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 4) bar_member_card & bar_member_txn 积分/等级底座列
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND COLUMN_NAME = 'points');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_card ADD COLUMN points INT NOT NULL DEFAULT 0 COMMENT ''积分余额'' AFTER total_spend', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND COLUMN_NAME = 'level_code');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_card ADD COLUMN level_code VARCHAR(16) NOT NULL DEFAULT ''V0'' COMMENT ''会员等级 V0..V9'' AFTER points', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND COLUMN_NAME = 'price_type');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_card ADD COLUMN price_type TINYINT NULL DEFAULT NULL COMMENT ''0=零售价 1=会员价(NULL兼容既有会员价)'' AFTER level_code', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_card' AND COLUMN_NAME = 'discount_rate');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_card ADD COLUMN discount_rate INT NOT NULL DEFAULT 100 COMMENT ''会员等级折扣（100=无折）'' AFTER price_type', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'points_delta');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_txn ADD COLUMN points_delta INT NOT NULL DEFAULT 0 COMMENT ''本次积分变动'' AFTER gift_delta', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 5) bar_order 代金券抵扣金额（纯优惠，严禁计入实收！）
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'voucher_discount_amount');
SET @s := IF(@c = 0, 'ALTER TABLE bar_order ADD COLUMN voucher_discount_amount INT NOT NULL DEFAULT 0 COMMENT ''会员代金券抵扣总额（分，纯优惠0实收）'' AFTER member_price_off', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
