-- 1.4.0 Slice 6（#22/#23 收银日结与未完成项阻断闭环；Helium P0-6 硬锁）：
-- 1) 新建收银日结台账表 bar_daily_close（带 tenant_id、uk_bar_daily_close_req 幂等防重与 idx_bar_daily_close_biz 营业日查询索引）
-- 2) 为阻断当前读（FOR SHARE）补齐轻量状态索引，杜绝 EOD 复验全表扫描历史流水
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v140_slice6_migrate;
DELIMITER //
CREATE PROCEDURE bar_v140_slice6_migrate()
BEGIN
    -- 1) 新建 bar_daily_close
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.TABLES
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_daily_close'
    ) THEN
        CREATE TABLE bar_daily_close (
            id                 BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY COMMENT '日结记录编号',
            tenant_id          BIGINT      NOT NULL DEFAULT 0 COMMENT '租户编号',
            biz_date           DATE        NOT NULL COMMENT '营业日（06:00切日）',
            shift_id           BIGINT      NULL COMMENT '自动盲盘交班关联班次ID（无开放班次日结时为NULL）',
            operator_id        BIGINT      NOT NULL COMMENT '执行日结操作人userId',
            cash_counted       INT         NULL COMMENT '钱箱实点现金（分；无开放班次为NULL）',
            cash_expected      INT         NULL COMMENT '班次应有现金（分；无开放班次为NULL）',
            cash_diff          INT         NULL COMMENT '现金差额=实点-应有（分；无开放班次为NULL）',
            turnover_fen       BIGINT      NOT NULL DEFAULT 0 COMMENT '当日营业额折后快照（分）',
            actual_rev_fen     BIGINT      NOT NULL DEFAULT 0 COMMENT '当日营业实收快照（分）',
            total_received_fen BIGINT      NOT NULL DEFAULT 0 COMMENT '当日收款总额快照（分）',
            closed_at          DATETIME    NOT NULL COMMENT '日结完成时间',
            request_id         VARCHAR(64) NULL COMMENT '幂等请求编号',
            creator            VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
            create_time        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
            updater            VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
            update_time        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
            deleted            BIT(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
            UNIQUE KEY uk_bar_daily_close_req (tenant_id, request_id),
            KEY idx_bar_daily_close_biz (tenant_id, biz_date)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.4.0 收银日结台账';
    END IF;

    -- 防御性补索引（表已存在时幂等补齐）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_daily_close' AND INDEX_NAME = 'uk_bar_daily_close_req'
    ) THEN
        ALTER TABLE bar_daily_close ADD UNIQUE INDEX uk_bar_daily_close_req (tenant_id, request_id);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_daily_close' AND INDEX_NAME = 'idx_bar_daily_close_biz'
    ) THEN
        ALTER TABLE bar_daily_close ADD INDEX idx_bar_daily_close_biz (tenant_id, biz_date);
    END IF;

    -- 2) 为 EOD 当前读（FOR SHARE）补齐轻量状态索引，避免锁历史流水
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND INDEX_NAME = 'idx_bar_payment_tenant_status'
    ) THEN
        ALTER TABLE bar_payment ADD INDEX idx_bar_payment_tenant_status (tenant_id, status);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND INDEX_NAME = 'idx_bar_member_txn_undo_status'
    ) THEN
        ALTER TABLE bar_member_txn ADD INDEX idx_bar_member_txn_undo_status (tenant_id, undo_status);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_void_request' AND INDEX_NAME = 'idx_bar_void_req_tenant_status'
    ) THEN
        ALTER TABLE bar_void_request ADD INDEX idx_bar_void_req_tenant_status (tenant_id, status);
    END IF;
END //
DELIMITER ;

CALL bar_v140_slice6_migrate();
DROP PROCEDURE IF EXISTS bar_v140_slice6_migrate;
