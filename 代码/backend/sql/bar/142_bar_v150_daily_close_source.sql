-- 1.5.0 Slice 4（#11 日结推进营业日 + #12 一键补日结 + 定时自动日结对齐）：
-- 1) bar_daily_close 增列 close_source（1=手工收银日结 2=定时自动日结 3=一键补日结）
-- 2) bar_daily_close 新增复合索引 idx_bdc_tenant_biz_del (tenant_id, deleted, biz_date)，支撑 BarBizDayService.today() 毫秒级倒序点查
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v150_slice4_migrate;
DELIMITER //
CREATE PROCEDURE bar_v150_slice4_migrate()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_daily_close' AND COLUMN_NAME = 'close_source'
    ) THEN
        ALTER TABLE bar_daily_close
            ADD COLUMN close_source TINYINT NOT NULL DEFAULT 1 COMMENT '1.5.0 #12 日结来源：1=手工收银日结 2=定时自动日结 3=一键补日结' AFTER request_id;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_daily_close' AND INDEX_NAME = 'idx_bdc_tenant_biz_del'
    ) THEN
        ALTER TABLE bar_daily_close
            ADD INDEX idx_bdc_tenant_biz_del (tenant_id, deleted, biz_date);
    END IF;
END //
DELIMITER ;

CALL bar_v150_slice4_migrate();
DROP PROCEDURE IF EXISTS bar_v150_slice4_migrate;
