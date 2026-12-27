-- 1.3.0 Slice 3：支付方式独立大重构（#2、#3 a~e）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法，不改历史数据金额，零破坏存量对账
DROP PROCEDURE IF EXISTS bar_v130_slice3_migrate;
DELIMITER //
CREATE PROCEDURE bar_v130_slice3_migrate()
BEGIN
    -- 1) 新建独立支付方式配置表 bar_pay_method
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_method') THEN
        CREATE TABLE bar_pay_method (
            id                     BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id              BIGINT      NOT NULL DEFAULT 0 COMMENT '租户编号',
            code                   VARCHAR(32) NOT NULL COMMENT '唯一编码：wx/ali/cash/member/meituan/douyin/custom_xxx',
            name                   VARCHAR(40) NOT NULL COMMENT '支付方式名称',
            builtin                TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '是否系统内置6项(1是不可删 0自定义可软删)',
            legacy_method          INT         NOT NULL DEFAULT 90 COMMENT '兼容旧方式码：1微信 2支付宝 3现金 4团购券 5会员卡 90自定义线下',
            groupon_platform       TINYINT     NULL COMMENT '团购平台：1美团 2抖音 null其他',
            perf_ratio             TINYINT     NOT NULL DEFAULT 100 COMMENT '销售/营销业绩占比 0~100（会员卡为本金占比）',
            member_gift_perf_ratio TINYINT     NOT NULL DEFAULT 0 COMMENT '会员卡赠金业绩占比 0~100（仅会员卡使用）',
            allow_refund           TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否允许退款（1开 0关）',
            count_in_rev           TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否计入营业实收（1计入 0非实收）',
            pos_order_on           TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '收银端点单收款可用（1开 0关）',
            pos_topup_on           TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '收银端会员充值可用（1开 0关）',
            scan_order_on          TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '客人扫码点单可用（仅在线真通道与会员卡可开）',
            scan_topup_on          TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '客人扫码充值可用（仅在线真通道可开）',
            enabled                TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '总开关（1启用 0停用）',
            sort                   INT         NOT NULL DEFAULT 0 COMMENT '排序（小的在前）',
            creator                VARCHAR(64) NULL DEFAULT '',
            create_time            DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater                VARCHAR(64) NULL DEFAULT '',
            update_time            DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted                BIT(1)      NOT NULL DEFAULT b'0',
            UNIQUE KEY uk_bar_pay_method_code (tenant_id, code),
            INDEX idx_bar_pay_method_tenant (tenant_id, deleted, enabled, sort, id)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.3.0 门店独立支付方式配置';
    END IF;

    -- 2) bar_payment 增列（历史老订单保持 pay_method_id=NULL, count_in_rev=1, perf_ratio=100 零漂移）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND COLUMN_NAME = 'pay_method_id') THEN
        ALTER TABLE bar_payment ADD COLUMN pay_method_id BIGINT NULL COMMENT '1.3.0 支付方式ID(bar_pay_method.id)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND COLUMN_NAME = 'pay_method_name') THEN
        ALTER TABLE bar_payment ADD COLUMN pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 收款时冻结的支付方式名称';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND COLUMN_NAME = 'count_in_rev') THEN
        ALTER TABLE bar_payment ADD COLUMN count_in_rev TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.3.0 收款时冻结：是否计入营业实收(1是 0否)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND COLUMN_NAME = 'perf_ratio') THEN
        ALTER TABLE bar_payment ADD COLUMN perf_ratio TINYINT NOT NULL DEFAULT 100 COMMENT '1.3.0 收款时冻结：业绩占比 0~100';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_payment' AND INDEX_NAME = 'idx_bar_payment_method_id') THEN
        ALTER TABLE bar_payment ADD INDEX idx_bar_payment_method_id (tenant_id, pay_method_id);
    END IF;

    -- 3) bar_refund 同步增列（Helium P0-1：冻结原收款的支付方式/实收口径/业绩占比，防改配置或软删后退款对账断裂）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_refund' AND COLUMN_NAME = 'pay_method_id') THEN
        ALTER TABLE bar_refund ADD COLUMN pay_method_id BIGINT NULL COMMENT '1.3.0 原收款支付方式ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_refund' AND COLUMN_NAME = 'pay_method_name') THEN
        ALTER TABLE bar_refund ADD COLUMN pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 原收款冻结的支付方式名称';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_refund' AND COLUMN_NAME = 'count_in_rev') THEN
        ALTER TABLE bar_refund ADD COLUMN count_in_rev TINYINT(1) NOT NULL DEFAULT 1 COMMENT '1.3.0 原收款冻结：是否计入营业实收(1是 0否)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_refund' AND COLUMN_NAME = 'perf_ratio') THEN
        ALTER TABLE bar_refund ADD COLUMN perf_ratio TINYINT NOT NULL DEFAULT 100 COMMENT '1.3.0 原收款冻结：业绩占比 0~100';
    END IF;

    -- 4) bar_pay_method_log 增列
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_method_log' AND COLUMN_NAME = 'from_pay_method_id') THEN
        ALTER TABLE bar_pay_method_log ADD COLUMN from_pay_method_id BIGINT NULL COMMENT '1.3.0 原支付方式ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_method_log' AND COLUMN_NAME = 'to_pay_method_id') THEN
        ALTER TABLE bar_pay_method_log ADD COLUMN to_pay_method_id BIGINT NULL COMMENT '1.3.0 目标支付方式ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_method_log' AND COLUMN_NAME = 'from_pay_method_name') THEN
        ALTER TABLE bar_pay_method_log ADD COLUMN from_pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 原支付方式名称';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_method_log' AND COLUMN_NAME = 'to_pay_method_name') THEN
        ALTER TABLE bar_pay_method_log ADD COLUMN to_pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 目标支付方式名称';
    END IF;

    -- 5) bar_order_settle 增列（Helium P0-2：逐笔收款冻结快照JSON）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'pay_method_snapshot_json') THEN
        ALTER TABLE bar_order_settle ADD COLUMN pay_method_snapshot_json TEXT NULL COMMENT '1.3.0 结清时逐笔收款冻结快照JSON';
    END IF;

    -- 6) bar_member_txn 增列
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'pay_method_id') THEN
        ALTER TABLE bar_member_txn ADD COLUMN pay_method_id BIGINT NULL COMMENT '1.3.0 充值/撤回支付方式ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'pay_method_name') THEN
        ALTER TABLE bar_member_txn ADD COLUMN pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 充值/撤回支付方式名称';
    END IF;

    -- 7) bar_credit_tab 增列（回款自定义方式名称留痕）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_pay_method_id') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_pay_method_id BIGINT NULL COMMENT '1.3.0 签单回款支付方式ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_credit_tab' AND COLUMN_NAME = 'repaid_pay_method_name') THEN
        ALTER TABLE bar_credit_tab ADD COLUMN repaid_pay_method_name VARCHAR(40) NULL COMMENT '1.3.0 签单回款支付方式名称';
    END IF;
END //
DELIMITER ;

CALL bar_v130_slice3_migrate();
DROP PROCEDURE IF EXISTS bar_v130_slice3_migrate;
