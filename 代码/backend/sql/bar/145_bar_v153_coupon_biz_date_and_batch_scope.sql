-- 1.5.3 PM 8 项修复与升级（#4 批次代金券归属 + #5 撤销充值同卡替代券追溯 + #6 优惠汇总表营业日精确对齐 + #7 复台最大批次快照）：
-- 1) bar_member_coupon 增列 biz_date（发券营业日）与 used_biz_date（核销营业日）+ 租户联合索引
-- 2) bar_member_coupon 增列 used_batch_ids_json TEXT（门店代金券核销覆盖的未结批次 ID 列表 JSON，兼容旧 VARCHAR(512) 升级）
-- 3) bar_member_coupon 增列 voided_by_undo_txn_id（被哪笔充值撤销冻结/作废，支持同卡同款替代券三阶段追溯）+ 索引
-- 4) bar_order 增列 reopen_max_batch_id（复台/反结账时刻该单最大批次 ID，精确区分同秒复台后新增批次）
-- 5) 先建索引再于 IF 块外幂等回填历史行 biz_date / used_biz_date / issue_source（中断可重入补齐）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v153_coupon_biz_and_scope;
DELIMITER //
CREATE PROCEDURE bar_v153_coupon_biz_and_scope()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'biz_date'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD COLUMN biz_date DATE NULL COMMENT '1.5.3 #6 发券归属营业日（对齐门店推进后营业日）' AFTER expire_date;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'used_biz_date'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD COLUMN used_biz_date DATE NULL COMMENT '1.5.3 #6 核销归属营业日（对齐门店推进后营业日）' AFTER used_at;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'used_batch_ids_json'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD COLUMN used_batch_ids_json TEXT NULL COMMENT '1.5.3 #4 门店代金券核销时覆盖的未结批次ID列表JSON' AFTER used_item_ids_json;
    ELSEIF EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'used_batch_ids_json' AND DATA_TYPE = 'varchar'
    ) THEN
        ALTER TABLE bar_member_coupon
            MODIFY COLUMN used_batch_ids_json TEXT NULL COMMENT '1.5.3 #4 门店代金券核销时覆盖的未结批次ID列表JSON';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND COLUMN_NAME = 'voided_by_undo_txn_id'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD COLUMN voided_by_undo_txn_id BIGINT NULL COMMENT '1.5.3 #5 被哪笔充值撤销冻结/作废（支持原笔或同卡同款替代券三阶段追溯）' AFTER topup_txn_id;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'reopen_max_batch_id'
    ) THEN
        ALTER TABLE bar_order
            ADD COLUMN reopen_max_batch_id BIGINT NULL COMMENT '1.5.3 #7 复台/反结账时刻该单已有最大批次ID（精确区分同秒复台后新增批次）' AFTER reopened_by;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND INDEX_NAME = 'idx_bmc_tenant_biz_date'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD INDEX idx_bmc_tenant_biz_date (tenant_id, biz_date);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND INDEX_NAME = 'idx_bmc_tenant_used_biz'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD INDEX idx_bmc_tenant_used_biz (tenant_id, status, used_biz_date);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND INDEX_NAME = 'idx_bmc_tenant_undo_txn'
    ) THEN
        ALTER TABLE bar_member_coupon
            ADD INDEX idx_bmc_tenant_undo_txn (tenant_id, voided_by_undo_txn_id);
    END IF;

    -- 幂等回填（置于建索引与 IF 块之外，确保中途中断重跑仍可补齐）
    UPDATE bar_member_coupon c
    LEFT JOIN bar_member_txn t ON t.id = c.topup_txn_id AND t.tenant_id = c.tenant_id
    SET c.biz_date = COALESCE(t.biz_date, DATE(DATE_SUB(c.create_time, INTERVAL 6 HOUR)))
    WHERE c.biz_date IS NULL;

    UPDATE bar_member_coupon c
    LEFT JOIN (
        SELECT tenant_id, order_id, MAX(biz_date) AS settle_biz_date
        FROM bar_order_settle
        WHERE type = 1
        GROUP BY tenant_id, order_id
    ) s ON s.tenant_id = c.tenant_id AND s.order_id = c.used_order_id
    SET c.used_biz_date = COALESCE(s.settle_biz_date, DATE(DATE_SUB(c.used_at, INTERVAL 6 HOUR)))
    WHERE c.status = 1 AND c.used_at IS NOT NULL AND c.used_biz_date IS NULL;

    -- 补齐旧充值商品券 issue_source（topup_txn_id 非空且 issue_source 为空的归 1=充值赠送）
    UPDATE bar_member_coupon
    SET issue_source = 1
    WHERE topup_txn_id IS NOT NULL AND issue_source IS NULL;
END //
DELIMITER ;

CALL bar_v153_coupon_biz_and_scope();
DROP PROCEDURE IF EXISTS bar_v153_coupon_biz_and_scope;
