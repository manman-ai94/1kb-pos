-- 1.1.0 Batch 1：门店设置扩展（门面/营业时段/证照/自动抹零/基础参数/22项短信配置）+ 自动抹零订单落账字段 + 短信发送记录表 bar_sms_log
-- 幂等可重入（MySQL 8 INFORMATION_SCHEMA 检查）

DROP PROCEDURE IF EXISTS bar_v110_b1_migrate;
DELIMITER //
CREATE PROCEDURE bar_v110_b1_migrate()
BEGIN
    -- 1) bar_shop_setting 扩展门店门面、自动抹零、参数与短信配置
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'shop_name') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN shop_name VARCHAR(64) NULL COMMENT '门店名称';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'short_name') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN short_name VARCHAR(24) NULL COMMENT '短信签名简称(<=12字)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'contact_phone') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN contact_phone VARCHAR(32) NULL COMMENT '联系电话';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'complaint_phone') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN complaint_phone VARCHAR(32) NULL COMMENT '投诉电话';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'address') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN address VARCHAR(255) NULL COMMENT '定位详细地址';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'latitude') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN latitude DECIMAL(10,7) NULL COMMENT '门店纬度';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'longitude') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN longitude DECIMAL(10,7) NULL COMMENT '门店经度';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'open_weekdays') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN open_weekdays VARCHAR(32) NULL COMMENT '营业星期(1-7英文逗号,空=全周)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'open_time_slots') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN open_time_slots TEXT NULL COMMENT '营业时段JSON数组';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'notice') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN notice VARCHAR(500) NULL COMMENT '门店公告';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'media_json') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN media_json TEXT NULL COMMENT '门店图片与证照JSON';
    END IF;

    -- 自动抹零
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'wipe_mode') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN wipe_mode TINYINT NOT NULL DEFAULT 0 COMMENT '自动抹零:0实款实收 1抹分 2抹角分 3抹个位元及角分';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'wipe_scan_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN wipe_scan_enabled BIT(1) NOT NULL DEFAULT b'1' COMMENT '自动抹零适用扫码点单';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'wipe_pos_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN wipe_pos_enabled BIT(1) NOT NULL DEFAULT b'1' COMMENT '自动抹零适用收银点单';
    END IF;

    -- 基础参数扩展
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'allow_delete_product') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN allow_delete_product BIT(1) NOT NULL DEFAULT b'1' COMMENT '允许删除商品档案';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'allow_channel_refund') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN allow_channel_refund BIT(1) NOT NULL DEFAULT b'1' COMMENT '允许微信支付宝原路退款';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'void_approval_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN void_approval_enabled BIT(1) NOT NULL DEFAULT b'1' COMMENT '退品审批开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'swap_approval_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN swap_approval_enabled BIT(1) NOT NULL DEFAULT b'1' COMMENT '换品审批开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'show_table_amount') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN show_table_amount BIT(1) NOT NULL DEFAULT b'1' COMMENT '点单桌台显示金额总开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'postpay_allow_cancel') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN postpay_allow_cancel BIT(1) NOT NULL DEFAULT b'1' COMMENT '后结允许取消订单';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'table_colors_json') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN table_colors_json TEXT NULL COMMENT '桌台6态自定义色JSON';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'long_press_enter_table') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN long_press_enter_table BIT(1) NOT NULL DEFAULT b'0' COMMENT '长按进入桌台开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_clear_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN auto_clear_enabled BIT(1) NOT NULL DEFAULT b'0' COMMENT '定时自动清台开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_clear_time') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN auto_clear_time VARCHAR(8) NULL COMMENT '定时自动清台时间HH:mm';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_daily_close_enabled') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN auto_daily_close_enabled BIT(1) NOT NULL DEFAULT b'0' COMMENT '定时自动日结开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'auto_daily_close_time') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN auto_daily_close_time VARCHAR(8) NULL COMMENT '定时自动日结时间HH:mm';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'wine_auto_stock_in') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN wine_auto_stock_in BIT(1) NOT NULL DEFAULT b'0' COMMENT '日结存酒自动入库开关';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'sms_config_json') THEN
        ALTER TABLE bar_shop_setting ADD COLUMN sms_config_json TEXT NULL COMMENT '全量短信开关与到期提醒配置JSON';
    END IF;

    -- 2) bar_order 扩展自动抹零记录字段（保证订单、交班、看板 100% 恒等且收银员手动修改抹零优先）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'auto_wipe_off') THEN
        ALTER TABLE bar_order ADD COLUMN auto_wipe_off INT NOT NULL DEFAULT 0 COMMENT '系统自动抹零减免(分)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND COLUMN_NAME = 'manual_wipe_touched') THEN
        ALTER TABLE bar_order ADD COLUMN manual_wipe_touched BIT(1) NOT NULL DEFAULT b'0' COMMENT '收银员是否手动改过抹零(1=不再自动覆写)';
    END IF;

    -- 3) 短信发送记录表 bar_sms_log
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_sms_log') THEN
        CREATE TABLE bar_sms_log (
            id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id   BIGINT       NOT NULL DEFAULT 0,
            biz_type    VARCHAR(32)  NOT NULL COMMENT '短信业务类型编码',
            biz_label   VARCHAR(48)  NOT NULL DEFAULT '' COMMENT '业务类型中文名',
            phone_mask  VARCHAR(24)  NOT NULL DEFAULT '' COMMENT '脱敏手机号',
            phone_tail  VARCHAR(4)   NOT NULL DEFAULT '' COMMENT '手机号后4位',
            content     VARCHAR(500) NOT NULL DEFAULT '' COMMENT '短信内容摘要',
            status      TINYINT      NOT NULL DEFAULT 1 COMMENT '0失败 1模拟落库 2已发送',
            channel     VARCHAR(32)  NOT NULL DEFAULT 'mock' COMMENT '通道标识',
            error_msg   VARCHAR(255) NULL COMMENT '失败原因',
            ref_id      BIGINT       NULL COMMENT '关联业务主键',
            operator_id BIGINT       NULL COMMENT '触发人ID',
            dedup_key   VARCHAR(80)  NULL COMMENT '幂等防重键(如存酒每日提醒)',
            sent_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
            creator     VARCHAR(64)  NULL DEFAULT '',
            create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater     VARCHAR(64)  NULL DEFAULT '',
            update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted     BIT(1)       NOT NULL DEFAULT b'0',
            UNIQUE KEY uk_bar_sms_dedup (tenant_id, dedup_key),
            INDEX idx_bar_sms_log_type_time (tenant_id, biz_type, sent_at),
            INDEX idx_bar_sms_log_tail_time (tenant_id, phone_tail, sent_at),
            INDEX idx_bar_sms_log_status_time (tenant_id, status, sent_at)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧短信发送记录';
    END IF;
    -- 幂等补齐 dedup_key 与唯一约束（适配已跑过旧版 124 脚本的库）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_sms_log' AND COLUMN_NAME = 'dedup_key') THEN
        ALTER TABLE bar_sms_log ADD COLUMN dedup_key VARCHAR(80) NULL COMMENT '幂等防重键(如存酒每日提醒)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_sms_log' AND INDEX_NAME = 'uk_bar_sms_dedup') THEN
        ALTER TABLE bar_sms_log ADD UNIQUE INDEX uk_bar_sms_dedup (tenant_id, dedup_key);
    END IF;
END //
DELIMITER ;

CALL bar_v110_b1_migrate();
DROP PROCEDURE IF EXISTS bar_v110_b1_migrate;
