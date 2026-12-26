-- 1.1.2 切片3（#11/#13b）：商品默认供应商 + 库存单据业务时间 doc_time 与索引（幂等 MySQL 8 迁移）
DROP PROCEDURE IF EXISTS bar_v112_slice3_migrate;
DELIMITER $$
CREATE PROCEDURE bar_v112_slice3_migrate()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'supplier_id'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN supplier_id BIGINT NULL COMMENT '1.1.2 #11 默认供应商ID' AFTER recycle_comm_fen;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_stock_doc' AND COLUMN_NAME = 'doc_time'
    ) THEN
        ALTER TABLE bar_stock_doc
            ADD COLUMN doc_time DATETIME NULL COMMENT '1.1.2 #13b 单据业务时间（默认建单时刻）' AFTER biz_date;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_stock_doc' AND INDEX_NAME = 'idx_bsd_wh_doctime'
    ) THEN
        ALTER TABLE bar_stock_doc
            ADD INDEX idx_bsd_wh_doctime (tenant_id, warehouse_id, doc_time);
    END IF;
END$$
DELIMITER ;
CALL bar_v112_slice3_migrate();
DROP PROCEDURE IF EXISTS bar_v112_slice3_migrate;
