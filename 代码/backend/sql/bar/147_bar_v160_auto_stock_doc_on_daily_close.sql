-- 1.6.0 Slice 3（#16 日结统一生成库存单据参数控制）：
-- bar_shop_setting 增列 auto_stock_doc_on_daily_close（默认 0 关闭；打开后当日日结时统一汇总生成 XS/TL/CJ/QJ/HS 库存单据，营业中结账/反结账/存取酒不再实时生单）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v160_auto_stock_doc_on_daily_close;
DELIMITER //
CREATE PROCEDURE bar_v160_auto_stock_doc_on_daily_close()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_stock_doc_on_daily_close'
    ) THEN
        ALTER TABLE bar_shop_setting
            ADD COLUMN auto_stock_doc_on_daily_close BIT(1) NOT NULL DEFAULT b'0' COMMENT '1.6.0 #16 日结自动生成库存单据开关（含销售XS/反结TL/存取酒CJ·QJ/回收HS）' AFTER wine_auto_stock_in;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_log' AND COLUMN_NAME = 'stock_doc_id'
    ) THEN
        ALTER TABLE bar_wine_log
            ADD COLUMN stock_doc_id BIGINT NULL COMMENT '1.6.0 #16 日结自动生成库存单据 ID（CJ/QJ/UQJ 精确落账追踪；0 表示已核验无需生单）' AFTER request_id;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_log' AND COLUMN_NAME = 'ref_take_log_id'
    ) THEN
        ALTER TABLE bar_wine_log
            ADD COLUMN ref_take_log_id BIGINT NULL COMMENT '1.6.0 #16 撤销取酒关联的原取酒 bar_wine_log.id（精确匹配，杜绝多轮撤取错配）' AFTER stock_doc_id;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_log' AND COLUMN_NAME = 'product_id_snap'
    ) THEN
        ALTER TABLE bar_wine_log
            ADD COLUMN product_id_snap BIGINT NULL COMMENT '1.6.0 #16 存取酒日志发生时的商品ID快照（防撤取后改酒款导致日结错冲）' AFTER ref_take_log_id;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_log' AND INDEX_NAME = 'idx_bwl_tenant_type_doc_biz'
    ) THEN
        ALTER TABLE bar_wine_log
            ADD INDEX idx_bwl_tenant_type_doc_biz (tenant_id, type, stock_doc_id, biz_date);
    END IF;
END //
DELIMITER ;
CALL bar_v160_auto_stock_doc_on_daily_close();
DROP PROCEDURE IF EXISTS bar_v160_auto_stock_doc_on_daily_close;
