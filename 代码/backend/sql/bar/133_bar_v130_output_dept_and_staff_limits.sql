-- 1.3.0 Slice 2：出品部门（bar_output_dept + bar_product.output_dept_id）+ 员工商品分类数据范围（view_category_ids）与挂账签单额度/在途原子计数（credit_sign_enabled/cap/in_flight）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v130_slice2_migrate;
DELIMITER //
CREATE PROCEDURE bar_v130_slice2_migrate()
BEGIN
    -- 1) 新建出品部门表 bar_output_dept
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_output_dept') THEN
        CREATE TABLE bar_output_dept (
            id          BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id   BIGINT      NOT NULL DEFAULT 0 COMMENT '租户编号',
            name        VARCHAR(32) NOT NULL COMMENT '出品部门名称',
            sort        INT         NOT NULL DEFAULT 0 COMMENT '排序',
            status      TINYINT     NOT NULL DEFAULT 0 COMMENT '状态：0启用 1停用',
            creator     VARCHAR(64) NULL DEFAULT '',
            create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater     VARCHAR(64) NULL DEFAULT '',
            update_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted     BIT(1)      NOT NULL DEFAULT b'0',
            INDEX idx_bar_output_dept_name (tenant_id, name, deleted),
            INDEX idx_bar_output_dept_sort (tenant_id, sort, id)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.3.0 出品部门';
    END IF;

    -- 2) bar_product 增列 output_dept_id（单商品仅归属 1 个出品部门）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'output_dept_id') THEN
        ALTER TABLE bar_product ADD COLUMN output_dept_id BIGINT NULL COMMENT '1.3.0 出品部门ID（单商品仅归属1个出品部门）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND INDEX_NAME = 'idx_bar_product_output_dept') THEN
        ALTER TABLE bar_product ADD INDEX idx_bar_product_output_dept (tenant_id, output_dept_id);
    END IF;

    -- 3) bar_staff 增列：商品分类数据范围、挂账签单开关、挂账在途上限（分）、在途未回款原子计数（分）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'view_category_ids') THEN
        ALTER TABLE bar_staff ADD COLUMN view_category_ids VARCHAR(1000) NULL COMMENT '1.3.0 JSON数组：可查看数据的商品分类ID范围（NULL/空=全部）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'credit_sign_enabled') THEN
        ALTER TABLE bar_staff ADD COLUMN credit_sign_enabled TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.3.0 是否开启员工挂账签单（0关 1开，店主免限）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'credit_sign_cap') THEN
        ALTER TABLE bar_staff ADD COLUMN credit_sign_cap INT NULL COMMENT '1.3.0 员工挂账签单在途未回款上限（分）';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_staff' AND COLUMN_NAME = 'credit_in_flight') THEN
        ALTER TABLE bar_staff ADD COLUMN credit_in_flight INT NOT NULL DEFAULT 0 COMMENT '1.3.0 当前未回款在途挂账原子计数（分）';
        -- 迁移回算初始化：从现有未回款签单按租户+经手人聚合回填，防存量在途挂账额度穿透
        UPDATE bar_staff s
        LEFT JOIN (
            SELECT tenant_id, signed_by, COALESCE(SUM(amount), 0) AS total_unpaid
            FROM bar_credit_tab
            WHERE status = 0 AND deleted = 0 AND signed_by IS NOT NULL
            GROUP BY tenant_id, signed_by
        ) c ON c.tenant_id = s.tenant_id AND c.signed_by = s.user_id
        SET s.credit_in_flight = LEAST(2147483647, GREATEST(0, COALESCE(c.total_unpaid, 0)))
        WHERE s.deleted = 0;
    END IF;
END //
DELIMITER ;

CALL bar_v130_slice2_migrate();
DROP PROCEDURE IF EXISTS bar_v130_slice2_migrate;
