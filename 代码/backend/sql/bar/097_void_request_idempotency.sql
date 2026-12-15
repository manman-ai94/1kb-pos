-- 0.9.2 审计加固：bar_void_request 增设 request_id 幂等防重键与 refunded_amount 快照，bar_member_coupon 补 card_id 索引
SET @has_vr_rid := (
    SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_void_request'
      AND COLUMN_NAME = 'request_id'
);
SET @sql_vr_rid := IF(
    @has_vr_rid = 0,
    'ALTER TABLE bar_void_request ADD COLUMN request_id VARCHAR(64) NULL COMMENT ''幂等操作编号（防连点双退双退款）'' AFTER review_note',
    'SELECT 1'
);
PREPARE stmt_vr_rid FROM @sql_vr_rid;
EXECUTE stmt_vr_rid;
DEALLOCATE PREPARE stmt_vr_rid;

SET @has_vr_ref := (
    SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_void_request'
      AND COLUMN_NAME = 'refunded_amount'
);
SET @sql_vr_ref := IF(
    @has_vr_ref = 0,
    'ALTER TABLE bar_void_request ADD COLUMN refunded_amount INT NULL DEFAULT 0 COMMENT ''直退同步原路退款总额(分)'' AFTER request_id',
    'SELECT 1'
);
PREPARE stmt_vr_ref FROM @sql_vr_ref;
EXECUTE stmt_vr_ref;
DEALLOCATE PREPARE stmt_vr_ref;

SET @has_vr_uk := (
    SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_void_request'
      AND INDEX_NAME = 'uk_tenant_rid'
);
SET @sql_vr_uk := IF(
    @has_vr_uk = 0,
    'ALTER TABLE bar_void_request ADD UNIQUE KEY uk_tenant_rid (tenant_id, request_id)',
    'SELECT 1'
);
PREPARE stmt_vr_uk FROM @sql_vr_uk;
EXECUTE stmt_vr_uk;
DEALLOCATE PREPARE stmt_vr_uk;

SET @has_cp_card := (
    SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_member_coupon'
      AND INDEX_NAME = 'idx_tenant_card'
);
SET @sql_cp_card := IF(
    @has_cp_card = 0,
    'ALTER TABLE bar_member_coupon ADD KEY idx_tenant_card (tenant_id, card_id)',
    'SELECT 1'
);
PREPARE stmt_cp_card FROM @sql_cp_card;
EXECUTE stmt_cp_card;
DEALLOCATE PREPARE stmt_cp_card;
