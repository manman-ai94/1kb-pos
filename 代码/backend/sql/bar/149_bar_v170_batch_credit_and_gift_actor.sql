-- v1.7.0 Slice 3（#1 结账选人赠送代操作人 + 继续点单幂等 / #6 按单挂账与单笔撤销；严格幂等可重复执行）
-- 1) bar_credit_tab 扩展 batch_id、mark_items，支持按批次/按明细独立挂账与按 tabId 精准撤销
-- 2) bar_order_adjust 扩展 proxy_by，记录结账页选人赠送的实际点击操作员（operated_by 仍记赠额归属员工）
-- 3) bar_order_item 扩展 append_request_id，保障结账页「继续点单」追加同批次弱网重试 100% 幂等

DROP PROCEDURE IF EXISTS migrate_149_v170_batch_credit_and_gift_actor;
DELIMITER $$
CREATE PROCEDURE migrate_149_v170_batch_credit_and_gift_actor()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'batch_id') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN batch_id BIGINT NULL COMMENT 'v1.7.0 #6 按单挂账关联批次ID' AFTER order_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'mark_items') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN mark_items VARCHAR(512) NULL COMMENT 'v1.7.0 #6 按单/按品挂账覆盖明细ID列表（逗号分隔）' AFTER batch_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND INDEX_NAME = 'idx_bct_tenant_order_batch') THEN
        ALTER TABLE bar_credit_tab ADD INDEX idx_bct_tenant_order_batch (tenant_id, order_id, batch_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_adjust' AND COLUMN_NAME = 'proxy_by') THEN
        ALTER TABLE bar_order_adjust ADD COLUMN proxy_by BIGINT NULL COMMENT 'v1.7.0 #1 代操作人 userId（结账页选人赠送实际点击操作员）' AFTER operated_by;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'append_request_id') THEN
        ALTER TABLE bar_order_item ADD COLUMN append_request_id VARCHAR(64) NULL COMMENT 'v1.7.0 #1 继续点单追加同批次幂等编号' AFTER promo_comm_rate_bp;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND INDEX_NAME = 'idx_boi_tenant_append_rid') THEN
        ALTER TABLE bar_order_item ADD INDEX idx_boi_tenant_append_rid (tenant_id, append_request_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'cancel_request_id') THEN
        ALTER TABLE bar_order_batch ADD COLUMN cancel_request_id VARCHAR(64) NULL COMMENT 'v1.7.0 #1.3 取消未结先付批次幂等编号' AFTER settled_mark;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND INDEX_NAME = 'idx_bob_tenant_cancel_rid') THEN
        ALTER TABLE bar_order_batch ADD INDEX idx_bob_tenant_cancel_rid (tenant_id, cancel_request_id);
    END IF;
END $$
DELIMITER ;

CALL migrate_149_v170_batch_credit_and_gift_actor();
DROP PROCEDURE IF EXISTS migrate_149_v170_batch_credit_and_gift_actor;
