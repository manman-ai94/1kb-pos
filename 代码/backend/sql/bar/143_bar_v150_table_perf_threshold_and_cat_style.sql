-- 1.5.0 Slice 5 & Slice 6（#13 桌台满额起算营业计提业绩 + #14/#15 分类图标图片与分类商品4种布局模式）：
-- 1) bar_table / bar_order / bar_order_settle 同步增列 perf_threshold_fen / perf_threshold_mkt / perf_threshold_waiter
-- 2) bar_category 增列 icon_url / display_mode
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v150_slice5_migrate;
DELIMITER //
CREATE PROCEDURE bar_v150_slice5_migrate()
BEGIN
    -- 1. bar_table
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_table' AND COLUMN_NAME = 'perf_threshold_fen'
    ) THEN
        ALTER TABLE bar_table
            ADD COLUMN perf_threshold_fen INT NOT NULL DEFAULT 0 COMMENT '1.5.0 #13 桌台满额起算营业计提业绩门槛（分，0=不限）' AFTER min_spend;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_table' AND COLUMN_NAME = 'perf_threshold_mkt'
    ) THEN
        ALTER TABLE bar_table
            ADD COLUMN perf_threshold_mkt TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 满额起算门槛是否作用于营销业绩（1=是 0=否）' AFTER perf_threshold_fen;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_table' AND COLUMN_NAME = 'perf_threshold_waiter'
    ) THEN
        ALTER TABLE bar_table
            ADD COLUMN perf_threshold_waiter TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 满额起算门槛是否作用于点单业绩（1=是 0=否）' AFTER perf_threshold_mkt;
    END IF;

    -- 2. bar_order
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'perf_threshold_fen'
    ) THEN
        ALTER TABLE bar_order
            ADD COLUMN perf_threshold_fen INT NOT NULL DEFAULT 0 COMMENT '1.5.0 #13 冻结的桌台业绩起算门槛（分，0=不限；搭台子单置0，续点扣减，转并台取max）' AFTER min_spend;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'perf_threshold_mkt'
    ) THEN
        ALTER TABLE bar_order
            ADD COLUMN perf_threshold_mkt TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 冻结的是否作用于营销业绩（1=是 0=否）' AFTER perf_threshold_fen;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'perf_threshold_waiter'
    ) THEN
        ALTER TABLE bar_order
            ADD COLUMN perf_threshold_waiter TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 冻结的是否作用于点单业绩（1=是 0=否）' AFTER perf_threshold_mkt;
    END IF;

    -- 3. bar_order_settle
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'perf_threshold_fen'
    ) THEN
        ALTER TABLE bar_order_settle
            ADD COLUMN perf_threshold_fen INT NOT NULL DEFAULT 0 COMMENT '1.5.0 #13 结清时冻结的桌台业绩起算门槛（分，0=不限；反结账原样照抄）' AFTER min_diff;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'perf_threshold_mkt'
    ) THEN
        ALTER TABLE bar_order_settle
            ADD COLUMN perf_threshold_mkt TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 结清时冻结的是否作用于营销业绩（1=是 0=否）' AFTER perf_threshold_fen;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'perf_threshold_waiter'
    ) THEN
        ALTER TABLE bar_order_settle
            ADD COLUMN perf_threshold_waiter TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.5.0 #13 结清时冻结的是否作用于点单业绩（1=是 0=否）' AFTER perf_threshold_mkt;
    END IF;

    -- 4. bar_category (Slice 6 字段同批建齐)
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_category' AND COLUMN_NAME = 'icon_url'
    ) THEN
        ALTER TABLE bar_category
            ADD COLUMN icon_url VARCHAR(512) NULL COMMENT '1.5.0 #14 分类图标图片URL' AFTER manage_stock_visible;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_category' AND COLUMN_NAME = 'display_mode'
    ) THEN
        ALTER TABLE bar_category
            ADD COLUMN display_mode TINYINT NOT NULL DEFAULT 1 COMMENT '1.5.0 #15 分类商品展示布局：1=小图 2=商品大图 3=两列图 4=无图' AFTER icon_url;
    END IF;
END //
DELIMITER ;

CALL bar_v150_slice5_migrate();
DROP PROCEDURE IF EXISTS bar_v150_slice5_migrate;
