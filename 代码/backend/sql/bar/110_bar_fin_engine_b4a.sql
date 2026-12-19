-- 1.0.5 Batch 4A：三大资金引擎（3A 动态会员价 + 4A 混单 4 桶会员卡支付 + 5A 单品提成版本化）
-- 全幂等增量 DDL（所有金额单位均为整数“分”）

-- 1) bar_order_item 新增会员价快照、行级会员价优惠与限卡策略快照
SET @boi_mup := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'member_unit_price');
SET @sql := IF(@boi_mup = 0, 'ALTER TABLE bar_order_item ADD COLUMN member_unit_price INT NULL COMMENT ''下单时SKU会员价快照（分，空=无会员价）'' AFTER orig_unit_price', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_mpo := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'member_price_off');
SET @sql := IF(@boi_mpo = 0, 'ALTER TABLE bar_order_item ADD COLUMN member_price_off INT NOT NULL DEFAULT 0 COMMENT ''启用会员价后本行会员价优惠额（分，不打折做法加价）'' AFTER promo_off', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @boi_mpp := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'member_pay_policy');
SET @sql := IF(@boi_mpp = 0, 'ALTER TABLE bar_order_item ADD COLUMN member_pay_policy TINYINT NOT NULL DEFAULT 0 COMMENT ''下单时会员卡限卡策略快照：0全卡 1仅本金 2仅赠金 3禁会员卡'' AFTER count_mkt_perf', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) bar_order 新增绑定的会员价卡片 ID 与全单会员价优惠汇总
SET @bo_mpcid := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'member_price_card_id');
SET @sql := IF(@bo_mpcid = 0, 'ALTER TABLE bar_order ADD COLUMN member_price_card_id BIGINT NULL COMMENT ''结账启用会员价绑定的会员卡ID'' AFTER promo_off', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bo_mpo := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'member_price_off');
SET @sql := IF(@bo_mpo = 0, 'ALTER TABLE bar_order ADD COLUMN member_price_off INT NOT NULL DEFAULT 0 COMMENT ''整单会员价优惠总额（分）'' AFTER member_price_card_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 3) bar_order_settle 冻结结清瞬间的会员价绑定卡与会员价优惠额
SET @bos_mpcid := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'member_price_card_id');
SET @sql := IF(@bos_mpcid = 0, 'ALTER TABLE bar_order_settle ADD COLUMN member_price_card_id BIGINT NULL COMMENT ''结清时启用会员价绑定的会员卡ID'' AFTER promo_off', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @bos_mpo := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'member_price_off');
SET @sql := IF(@bos_mpo = 0, 'ALTER TABLE bar_order_settle ADD COLUMN member_price_off INT NOT NULL DEFAULT 0 COMMENT ''结清时整单会员价优惠额（分）'' AFTER member_price_card_id', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
