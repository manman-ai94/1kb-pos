-- 1.5.0 Slice 2（#3/#4 会员等级扣款顺序 + #6b 充值关联在桌订单）：
-- 1) bar_member_level 增列 deduct_mode（1=优先本金 2=优先赠金 3=按实时余额比例）
-- 2) bar_member_txn 增列 table_order_id + 联合索引 idx_bmt_tenant_table_order (tenant_id, table_order_id)
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v150_slice2_migrate;
DELIMITER //
CREATE PROCEDURE bar_v150_slice2_migrate()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_level' AND COLUMN_NAME = 'deduct_mode'
    ) THEN
        ALTER TABLE bar_member_level
            ADD COLUMN deduct_mode TINYINT NOT NULL DEFAULT 1 COMMENT '1.5.0 #3 消费扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例' AFTER discount_rate;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'table_order_id'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD COLUMN table_order_id BIGINT NULL COMMENT '1.5.0 #6b 充值关联在桌订单ID' AFTER table_no;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND INDEX_NAME = 'idx_bmt_tenant_table_order'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD INDEX idx_bmt_tenant_table_order (tenant_id, table_order_id);
    END IF;
END //
DELIMITER ;

CALL bar_v150_slice2_migrate();
DROP PROCEDURE IF EXISTS bar_v150_slice2_migrate;
