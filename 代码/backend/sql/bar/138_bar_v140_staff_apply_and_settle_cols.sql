-- 1.4.0 Slice 2（提前建齐 Slice 2/3/5 轻量扩展列）：
-- 1) bar_staff_apply.sms_verified（#15 员工注册短信非必填与防刷、未验池隔离）
-- 2) bar_order_batch.settled_mark（#4 后结/整单结清独立标记，与 item.paid_mark 隔离）
-- 3) bar_credit_tab.credit_staff_id / revoked_by / revoked_at / revoke_reason + 索引 + 存量未回款回填（#20/#21）
-- 4) bar_order_settle.voucher_off（#14b 门店代金券独立抵扣额，防与手动减免双算）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v140_slice2_migrate;
DELIMITER //
CREATE PROCEDURE bar_v140_slice2_migrate()
BEGIN
    -- 1) bar_staff_apply 增列 sms_verified（存量历史申请均为强制验短信提交，首次加列时一次性回填 1，不占 50 条未验池）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff_apply' AND COLUMN_NAME = 'sms_verified'
    ) THEN
        ALTER TABLE bar_staff_apply
            ADD COLUMN sms_verified TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.4.0 #15 是否已通过短信验证（1=已验可绑微信 0=免短信不可绑微信）' AFTER wx_openid;
        UPDATE bar_staff_apply SET sms_verified = 1 WHERE sms_verified = 0;
    END IF;

    -- 2) bar_order_batch 增列 settled_mark
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'settled_mark'
    ) THEN
        ALTER TABLE bar_order_batch
            ADD COLUMN settled_mark TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.4.0 #4 后结/整单结清标记（与 item.paid_mark 分账标记隔离，复台保留已结）' AFTER cash_called;
    END IF;

    -- 3) bar_credit_tab 增列 credit_staff_id / revoked_by / revoked_at / revoke_reason 及索引
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'credit_staff_id'
    ) THEN
        ALTER TABLE bar_credit_tab
            ADD COLUMN credit_staff_id BIGINT NULL COMMENT '1.4.0 #21 挂账归属员工 userId' AFTER signed_by;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'revoked_by'
    ) THEN
        ALTER TABLE bar_credit_tab
            ADD COLUMN revoked_by BIGINT NULL COMMENT '1.4.0 #20 撤销签单操作人 userId' AFTER repaid_at;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'revoked_at'
    ) THEN
        ALTER TABLE bar_credit_tab
            ADD COLUMN revoked_at DATETIME NULL COMMENT '1.4.0 #20 撤销签单时间' AFTER revoked_by;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'revoke_reason'
    ) THEN
        ALTER TABLE bar_credit_tab
            ADD COLUMN revoke_reason VARCHAR(120) NULL COMMENT '1.4.0 #20 撤销签单原因' AFTER revoked_at;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND INDEX_NAME = 'idx_bar_credit_tab_staff'
    ) THEN
        ALTER TABLE bar_credit_tab
            ADD INDEX idx_bar_credit_tab_staff (tenant_id, credit_staff_id, status);
    END IF;

    -- 存量 status=0 未回款签单回填 credit_staff_id = signed_by（仅非店主且存在 bar_staff 的记录）
    UPDATE bar_credit_tab t
    INNER JOIN bar_staff s
        ON s.tenant_id = t.tenant_id AND s.user_id = t.signed_by AND s.deleted = b'0'
    SET t.credit_staff_id = t.signed_by
    WHERE t.status = 0
      AND t.deleted = b'0'
      AND t.credit_staff_id IS NULL
      AND NOT EXISTS (
          SELECT 1
          FROM system_user_role ur
          INNER JOIN system_role r ON r.id = ur.role_id AND r.tenant_id = t.tenant_id AND r.deleted = b'0'
          WHERE ur.user_id = t.signed_by
            AND IFNULL(ur.deleted, b'0') = b'0'
            AND r.code IN ('tenant_admin', 'super_admin')
      );

    -- 4) bar_order_settle 增列 voucher_off
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'voucher_off'
    ) THEN
        ALTER TABLE bar_order_settle
            ADD COLUMN voucher_off INT NOT NULL DEFAULT 0 COMMENT '1.4.0 #14b 门店会员代金券独立抵扣额（分），与手动减免分离防双算' AFTER reduce_off;
    END IF;
END //
DELIMITER ;

CALL bar_v140_slice2_migrate();
DROP PROCEDURE IF EXISTS bar_v140_slice2_migrate;
