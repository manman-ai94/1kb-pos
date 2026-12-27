-- 1.3.0 Slice 6B：企业号 shop_code + 员工自主注册与审批（bar_staff_apply）+ 员工微信绑定 wx_openid
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v130_slice6b_migrate;
DELIMITER //
CREATE PROCEDURE bar_v130_slice6b_migrate()
BEGIN
    DECLARE v_done INT DEFAULT 0;
    DECLARE v_id BIGINT;
    DECLARE v_code VARCHAR(16);
    DECLARE v_alphabet VARCHAR(32) DEFAULT 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
    DECLARE v_alpha_len INT DEFAULT 31;
    DECLARE v_i INT;
    DECLARE v_exists INT;
    DECLARE cur_shops CURSOR FOR SELECT id FROM bar_shop_setting WHERE shop_code IS NULL OR shop_code = '';
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET v_done = 1;

    -- 1) bar_shop_setting 增加非顺序随机企业号 shop_code
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'shop_code'
    ) THEN
        ALTER TABLE bar_shop_setting
            ADD COLUMN shop_code VARCHAR(16) NULL COMMENT '1.3.0 全平台唯一企业号（6位不可枚举随机字母数字）' AFTER id;
    END IF;

    -- 为历史已存在的 bar_shop_setting 行回填不可枚举 6 位随机企业号
    OPEN cur_shops;
    shop_loop: LOOP
        FETCH cur_shops INTO v_id;
        IF v_done = 1 THEN
            LEAVE shop_loop;
        END IF;
        SET v_exists = 1;
        WHILE v_exists > 0 DO
            SET v_code = '';
            SET v_i = 1;
            WHILE v_i <= 6 DO
                SET v_code = CONCAT(v_code, SUBSTRING(v_alphabet, FLOOR(1 + RAND() * v_alpha_len), 1));
                SET v_i = v_i + 1;
            END WHILE;
            SELECT COUNT(1) INTO v_exists FROM bar_shop_setting WHERE shop_code = v_code;
        END WHILE;
        UPDATE bar_shop_setting SET shop_code = v_code WHERE id = v_id;
    END LOOP;
    CLOSE cur_shops;

    -- 建全平台唯一索引 uk_shop_code
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND INDEX_NAME = 'uk_shop_code'
    ) THEN
        ALTER TABLE bar_shop_setting ADD UNIQUE INDEX uk_shop_code (shop_code);
    END IF;

    -- 2) bar_staff 增加 wx_openid 列与索引（用于员工微信快捷绑定）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'wx_openid'
    ) THEN
        ALTER TABLE bar_staff
            ADD COLUMN wx_openid VARCHAR(64) NULL COMMENT '1.3.0 员工微信登录绑定 openid' AFTER credit_in_flight;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND INDEX_NAME = 'idx_bar_staff_wx_openid'
    ) THEN
        ALTER TABLE bar_staff ADD INDEX idx_bar_staff_wx_openid (wx_openid);
    END IF;

    -- 3) 新建员工入职审批表 bar_staff_apply
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.TABLES
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff_apply'
    ) THEN
        CREATE TABLE bar_staff_apply (
            id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
            shop_code       VARCHAR(16)  NOT NULL COMMENT '申请时的门店企业号快照',
            nickname        VARCHAR(32)  NOT NULL COMMENT '申请人姓名',
            mobile          VARCHAR(20)  NOT NULL COMMENT '申请人11位手机号',
            wx_openid       VARCHAR(64)  NULL COMMENT '微信授权绑定openid（选填）',
            dept_id         BIGINT       NULL COMMENT '申请加入部门ID',
            position_id     BIGINT       NULL COMMENT '申请职位ID',
            status          TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0待审批 1已通过 2已拒绝',
            reviewed_by     BIGINT       NULL COMMENT '审批人userId',
            reviewed_at     DATETIME     NULL COMMENT '审批时间',
            reject_reason   VARCHAR(200) NULL DEFAULT '' COMMENT '拒绝原因',
            created_user_id BIGINT       NULL COMMENT '审批通过后创建的system_users.id',
            creator         VARCHAR(64)  NULL DEFAULT '',
            create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater         VARCHAR(64)  NULL DEFAULT '',
            update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted         BIT(1)       NOT NULL DEFAULT b'0',
            INDEX idx_bar_staff_apply_tenant_status (tenant_id, status, deleted, id),
            INDEX idx_bar_staff_apply_tenant_mobile (tenant_id, mobile, status, deleted)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.3.0 员工自主注册与入职审批';
    END IF;
END //
DELIMITER ;

CALL bar_v130_slice6b_migrate();
DROP PROCEDURE IF EXISTS bar_v130_slice6b_migrate;
