-- 1.1.2 切片 2：商品分类三开关与排序（#8）+ 促销品与促销员双轨提成快照（#9/#10）
-- 100% MySQL 8 幂等可重入

DELIMITER $$

DROP PROCEDURE IF EXISTS bar_migrate_v112_s2 $$
CREATE PROCEDURE bar_migrate_v112_s2()
BEGIN
    -- 1. bar_category 扩展：allow_sale / allow_qr_order / manage_stock_visible
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_category' AND COLUMN_NAME = 'allow_sale'
    ) THEN
        ALTER TABLE bar_category
            ADD COLUMN allow_sale TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.1.2 允许收银台销售（1=允许 0=禁止）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_category' AND COLUMN_NAME = 'allow_qr_order'
    ) THEN
        ALTER TABLE bar_category
            ADD COLUMN allow_qr_order TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.1.2 允许扫码点单销售（1=允许 0=禁止）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_category' AND COLUMN_NAME = 'manage_stock_visible'
    ) THEN
        ALTER TABLE bar_category
            ADD COLUMN manage_stock_visible TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.1.2 管理库存可见（1=可见 0=不可见）';
    END IF;

    -- 2. bar_product 扩展：促销品开关、促销员 ID 列表、促销提成模式/固定额/比例
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'is_promo_item'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN is_promo_item TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.1.2 是否促销品（1=是 0=否）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'promo_staff_ids'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN promo_staff_ids JSON NULL COMMENT '1.1.2 可选促销员 userId 数组';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'promo_comm_mode'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN promo_comm_mode TINYINT NOT NULL DEFAULT 0 COMMENT '1.1.2 促销提成模式：0不计 1固定额 2比例 3固定额+比例';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'promo_comm_amount'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN promo_comm_amount INT NOT NULL DEFAULT 0 COMMENT '1.1.2 每份固定促销提成（分）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'promo_comm_rate_bp'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN promo_comm_rate_bp INT NOT NULL DEFAULT 0 COMMENT '1.1.2 促销提成比例（万分之几，0..5000）';
    END IF;

    -- 3. bar_order_item 扩展：下单固化促销员与促销提成不可变快照
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'promoter_id'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN promoter_id BIGINT NULL COMMENT '1.1.2 促销员用户 ID';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'promoter_name'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN promoter_name VARCHAR(64) NULL COMMENT '1.1.2 促销员称呼快照';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'promo_comm_mode'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN promo_comm_mode TINYINT NOT NULL DEFAULT 0 COMMENT '1.1.2 下单固化促销提成模式：0不计 1固定额 2比例 3固定额+比例';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'promo_comm_amount'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN promo_comm_amount INT NOT NULL DEFAULT 0 COMMENT '1.1.2 下单固化促销固定提成（分/份）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'promo_comm_rate_bp'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN promo_comm_rate_bp INT NOT NULL DEFAULT 0 COMMENT '1.1.2 下单固化促销提成比例（万分之几）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND INDEX_NAME = 'idx_bar_order_item_promoter'
    ) THEN
        CREATE INDEX idx_bar_order_item_promoter ON bar_order_item (tenant_id, promoter_id);
    END IF;
END $$

CALL bar_migrate_v112_s2() $$
DROP PROCEDURE IF EXISTS bar_migrate_v112_s2 $$

DELIMITER ;
