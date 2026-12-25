-- 1.1.0 Batch 2：多级部门(最多3级) + 职位6区精细权限与月度赠额 + 员工工号/部门/可看部门范围/个人赠品白名单/独立月赠额 + 员工操作日志
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v110_b2_migrate;
DELIMITER //
CREATE PROCEDURE bar_v110_b2_migrate()
BEGIN
    -- 1) 多级部门表 bar_dept
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_dept') THEN
        CREATE TABLE bar_dept (
            id                 BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id          BIGINT       NOT NULL DEFAULT 0,
            name               VARCHAR(32)  NOT NULL COMMENT '部门名称',
            parent_id          BIGINT       NOT NULL DEFAULT 0 COMMENT '父部门ID(0=顶级，最多3级)',
            sort               INT          NOT NULL DEFAULT 0 COMMENT '排序',
            can_book           BIT(1)       NOT NULL DEFAULT b'1' COMMENT '支持订台',
            commission_enabled BIT(1)       NOT NULL DEFAULT b'1' COMMENT '部门提成开关(0=不出现在营销员列表)',
            is_default         BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否门店默认兜底部门(总经办)',
            creator            VARCHAR(64)  NULL DEFAULT '',
            create_time        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater            VARCHAR(64)  NULL DEFAULT '',
            update_time        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted            BIT(1)       NOT NULL DEFAULT b'0',
            INDEX idx_bar_dept_parent (tenant_id, parent_id, sort)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧多级部门';
    END IF;

    -- 2) 扩展 bar_position：6 大区精细权限矩阵 + 职位默认月度赠送额度
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'ext_perms_json') THEN
        ALTER TABLE bar_position ADD COLUMN ext_perms_json TEXT NULL COMMENT '1.1.0 职位6大区精细权限JSON';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'monthly_gift_cap') THEN
        ALTER TABLE bar_position ADD COLUMN monthly_gift_cap INT NULL COMMENT '职位默认月度赠送额度(分，NULL=不限)';
    END IF;

    -- 3) 扩展 bar_staff：部门、工号、可看部门范围、个人赠品白名单、个人月赠额与独立锁、当月已用
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'dept_id') THEN
        ALTER TABLE bar_staff ADD COLUMN dept_id BIGINT NULL COMMENT '归属部门ID';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'staff_no') THEN
        ALTER TABLE bar_staff ADD COLUMN staff_no VARCHAR(16) NULL COMMENT '店内工号(从01起自动补零)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'staff_no_active') THEN
        ALTER TABLE bar_staff ADD COLUMN staff_no_active VARCHAR(16) NULL COMMENT '同店未删工号唯一键投影';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'view_dept_ids') THEN
        ALTER TABLE bar_staff ADD COLUMN view_dept_ids TEXT NULL COMMENT 'JSON数组：可查看数据的部门范围';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'gift_product_ids_override') THEN
        ALTER TABLE bar_staff ADD COLUMN gift_product_ids_override TEXT NULL COMMENT 'JSON数组：员工级可赠商品白名单(优先于职位)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'monthly_gift_cap') THEN
        ALTER TABLE bar_staff ADD COLUMN monthly_gift_cap INT NULL COMMENT '员工月度赠送额度(分，NULL=不限)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'custom_gift_cap') THEN
        ALTER TABLE bar_staff ADD COLUMN custom_gift_cap TINYINT NOT NULL DEFAULT 0 COMMENT '0=跟随职位额度变化 1=员工页手动独立设过';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'monthly_gift_month') THEN
        ALTER TABLE bar_staff ADD COLUMN monthly_gift_month CHAR(7) NULL COMMENT '当月已用月度赠额所属营业月YYYY-MM';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'monthly_gift_used') THEN
        ALTER TABLE bar_staff ADD COLUMN monthly_gift_used INT NOT NULL DEFAULT 0 COMMENT '当月已用手动赠送金额(分)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND INDEX_NAME = 'uk_bar_staff_no_active') THEN
        ALTER TABLE bar_staff ADD UNIQUE INDEX uk_bar_staff_no_active (tenant_id, staff_no_active);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND INDEX_NAME = 'idx_bar_staff_dept') THEN
        ALTER TABLE bar_staff ADD INDEX idx_bar_staff_dept (tenant_id, dept_id);
    END IF;

    -- 4) 员工操作日志表 bar_staff_op_log
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff_op_log') THEN
        CREATE TABLE bar_staff_op_log (
            id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id     BIGINT       NOT NULL DEFAULT 0,
            operator_id   BIGINT       NOT NULL COMMENT '操作人用户ID',
            operator_name VARCHAR(32)  NOT NULL DEFAULT '' COMMENT '操作人姓名快照',
            action_type   VARCHAR(32)  NOT NULL COMMENT 'OPEN/VOID/SWAP/GIFT/WINE/REFUND/STAFF_PERM',
            target_id     BIGINT       NULL COMMENT '关联单据或目标对象ID',
            summary       VARCHAR(255) NOT NULL DEFAULT '' COMMENT '操作摘要',
            operated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
            creator       VARCHAR(64)  NULL DEFAULT '',
            create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater       VARCHAR(64)  NULL DEFAULT '',
            update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted       BIT(1)       NOT NULL DEFAULT b'0',
            INDEX idx_bar_op_log_op_time (tenant_id, operator_id, operated_at),
            INDEX idx_bar_op_log_type_time (tenant_id, action_type, operated_at)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧员工关键操作日志';
    END IF;
END //
DELIMITER ;

CALL bar_v110_b2_migrate();
DROP PROCEDURE IF EXISTS bar_v110_b2_migrate;
