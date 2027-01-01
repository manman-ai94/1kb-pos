-- v1.6.0 Slice 4（#18 挂账状况全状态机：回款→审核→反审→撤销原路退回→再回款；严格幂等可重复执行）
-- 1) bar_credit_tab 扩展回款金额/回款营业日/审核状态/审核人时间/反审与撤销追踪/线上通道原路退冻结锁列
-- 2) 新建 bar_credit_repay_log 挂账回款与审核全链路审计流水表（request_id 租户内唯一幂等）
-- 3) 存量已回款签单（status=1 且尚未升级）回填 audit_status=1 与 repaid_amount；
--    存量未回款签单关联的未冲红结清记录对齐 credit_pending=0（落实老板 A2：签单下单当天即算业绩，不随回款审核变动）

DROP PROCEDURE IF EXISTS migrate_148_v160_credit_audit;
DELIMITER $$
CREATE PROCEDURE migrate_148_v160_credit_audit()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'audit_status') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN audit_status TINYINT NOT NULL DEFAULT 0 COMMENT '1.6.0 回款审核状态：0 待审核 1 已审核' AFTER status;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_amount') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_amount INT NULL COMMENT '1.6.0 本次回款金额（分）' AFTER repaid_payment_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_biz_date') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_biz_date DATE NULL COMMENT '1.6.0 回款操作所属营业日' AFTER repaid_at;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_channel_txn_no') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_channel_txn_no VARCHAR(64) NULL COMMENT '1.6.0 线上通道回款流水号' AFTER repaid_biz_date;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_log_id') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_log_id BIGINT NULL COMMENT '1.6.0 当前生效回款流水ID（bar_credit_repay_log.id）' AFTER repaid_channel_txn_no;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'audited_by') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN audited_by BIGINT NULL COMMENT '1.6.0 审核人 userId' AFTER repaid_log_id;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'audited_at') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN audited_at DATETIME NULL COMMENT '1.6.0 审核时间' AFTER audited_by;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'unaudited_by') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN unaudited_by BIGINT NULL COMMENT '1.6.0 最近反审人 userId' AFTER audited_at;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'unaudited_at') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN unaudited_at DATETIME NULL COMMENT '1.6.0 最近反审时间' AFTER unaudited_by;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'unaudit_reason') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN unaudit_reason VARCHAR(120) NULL COMMENT '1.6.0 最近反审原因' AFTER unaudited_at;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repay_revoked_by') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repay_revoked_by BIGINT NULL COMMENT '1.6.0 最近撤销回款人 userId' AFTER unaudit_reason;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repay_revoked_at') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repay_revoked_at DATETIME NULL COMMENT '1.6.0 最近撤销回款时间' AFTER repay_revoked_by;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repay_revoke_reason') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repay_revoke_reason VARCHAR(120) NULL COMMENT '1.6.0 最近撤销回款原因' AFTER repay_revoked_at;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repay_revoke_status') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repay_revoke_status TINYINT NOT NULL DEFAULT 0 COMMENT '1.6.0 通道原路退回冻结态：0 无 1 处理中 2 已完成' AFTER repay_revoke_reason;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repay_revoke_rid') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repay_revoke_rid VARCHAR(64) NULL COMMENT '1.6.0 通道原路退回幂等键' AFTER repay_revoke_status;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND INDEX_NAME = 'idx_bct_tenant_status_biz') THEN
        ALTER TABLE bar_credit_tab ADD INDEX idx_bct_tenant_status_biz (tenant_id, status, audit_status, biz_date);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND INDEX_NAME = 'idx_bct_tenant_order') THEN
        ALTER TABLE bar_credit_tab ADD INDEX idx_bct_tenant_order (tenant_id, order_id);
    END IF;

    CREATE TABLE IF NOT EXISTS `bar_credit_repay_log` (
        `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
        `tenant_id` BIGINT NOT NULL DEFAULT 0 COMMENT '租户编号',
        `tab_id` BIGINT NOT NULL COMMENT '关联 bar_credit_tab.id',
        `order_id` BIGINT NOT NULL COMMENT '关联 bar_order.id',
        `action` TINYINT NOT NULL COMMENT '1 回款登记 2 审核通过 3 反审 4 撤销原路退回',
        `amount` INT NOT NULL DEFAULT 0 COMMENT '涉及金额（分）',
        `method` INT NULL COMMENT '支付方式 legacyMethod',
        `pay_method_id` BIGINT NULL COMMENT '支付方式 ID',
        `pay_method_name` VARCHAR(40) NULL COMMENT '支付方式名称快照',
        `channel_txn_no` VARCHAR(64) NULL COMMENT '关联线上通道支付流水号',
        `refund_channel_txn_no` VARCHAR(64) NULL COMMENT '关联线上通道退款流水号',
        `biz_date` DATE NULL COMMENT '操作营业日',
        `operator_id` BIGINT NULL COMMENT '操作人 userId',
        `operated_at` DATETIME NOT NULL COMMENT '操作时间',
        `reason` VARCHAR(120) NULL COMMENT '原因/备注',
        `request_id` VARCHAR(64) NULL COMMENT '操作幂等编号',
        `creator` VARCHAR(64) NULL DEFAULT '',
        `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
        `updater` VARCHAR(64) NULL DEFAULT '',
        `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        `deleted` BIT(1) NOT NULL DEFAULT b'0',
        PRIMARY KEY (`id`),
        UNIQUE KEY `uk_bcrl_tenant_rid` (`tenant_id`, `request_id`),
        KEY `idx_bcrl_tenant_tab` (`tenant_id`, `tab_id`, `id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.6.0 挂账回款/审核/反审/撤销原路退回审计流水表';

    -- 存量历史已回款记录（v1.6.0 升级前已回款，无 repaid_log_id 且未反审）：自动归为已审核并按 06:00 营业日切点补齐 repaid_amount / repaid_biz_date
    UPDATE bar_credit_tab t
      LEFT JOIN bar_payment p
        ON p.id = t.repaid_payment_id
       AND p.tenant_id = t.tenant_id
       AND p.deleted = b'0'
       SET t.audit_status = 1,
           t.repaid_amount = COALESCE(t.repaid_amount, t.amount),
           t.audited_by = COALESCE(t.audited_by, t.repaid_by, 0),
           t.audited_at = COALESCE(t.audited_at, t.repaid_at, t.update_time),
           t.repaid_biz_date = COALESCE(t.repaid_biz_date, p.biz_date, DATE(DATE_SUB(t.repaid_at, INTERVAL 6 HOUR)), t.biz_date)
     WHERE t.deleted = b'0'
       AND t.status = 1
       AND t.audit_status = 0
       AND t.repaid_log_id IS NULL
       AND t.unaudited_at IS NULL;

    -- 存量未回款签单关联的未冲红结清记录对齐 credit_pending = 0（保证升级后旧未回款签单与新口径一致：签单当日计业绩，不随回款变动）
    UPDATE bar_order_settle s
      JOIN (
          SELECT DISTINCT s0.id
            FROM bar_order_settle s0
            JOIN bar_credit_tab ct
              ON ct.deleted = b'0'
             AND ct.tenant_id = s0.tenant_id
             AND ct.order_id = s0.order_id
             AND ct.status = 0
            LEFT JOIN bar_order_settle v
              ON v.deleted = b'0'
             AND v.tenant_id = s0.tenant_id
             AND v.type = 2
             AND v.ref_id = s0.id
            LEFT JOIN bar_order_settle s2
              ON s2.deleted = b'0'
             AND s2.tenant_id = s0.tenant_id
             AND s2.order_id = s0.order_id
             AND s2.type = 1
             AND s2.credit_pending = b'0'
             AND s2.id > s0.id
           WHERE s0.deleted = b'0'
             AND s0.type = 1
             AND s0.credit_pending = b'1'
             AND v.id IS NULL
             AND s2.id IS NULL
      ) target_ids ON target_ids.id = s.id
       SET s.credit_pending = b'0';
END$$
DELIMITER ;

CALL migrate_148_v160_credit_audit();
DROP PROCEDURE IF EXISTS migrate_148_v160_credit_audit;
