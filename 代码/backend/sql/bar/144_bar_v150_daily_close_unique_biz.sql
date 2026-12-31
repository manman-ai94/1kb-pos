-- 1.5.0 L3+ 复审加固（P0-B / P1-C）：
-- 为 bar_daily_close 增加有效营业日生成列 active_biz_date = IF(deleted = b'0', biz_date, NULL)
-- 与租户级唯一索引 uk_bdc_tenant_active_biz (tenant_id, active_biz_date)，从 DB 物理层彻底杜绝同店同营业日写入双日结台账。
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法。
DROP PROCEDURE IF EXISTS bar_v150_l3plus_daily_close_unique_biz;
DELIMITER //
CREATE PROCEDURE bar_v150_l3plus_daily_close_unique_biz()
BEGIN
    -- 1) 若尚未加唯一索引，先幂等收敛 v1.4.0 遗留的同租户同营业日重复活跃行（保留关联班次/最新 id 的 1 条，其余软删留痕）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'bar_daily_close'
          AND INDEX_NAME = 'uk_bdc_tenant_active_biz'
    ) THEN
        UPDATE bar_daily_close dc
        JOIN (
            SELECT id,
                   ROW_NUMBER() OVER (
                       PARTITION BY tenant_id, biz_date
                       ORDER BY (shift_id IS NOT NULL) DESC, id DESC
                   ) AS rn
            FROM bar_daily_close
            WHERE deleted = b'0'
        ) ranked ON ranked.id = dc.id
        SET dc.deleted = b'1'
        WHERE ranked.rn > 1;
    END IF;

    -- 2) 新增 STORED 生成列 active_biz_date（已软删行为 NULL，不占唯一键）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'bar_daily_close'
          AND COLUMN_NAME = 'active_biz_date'
    ) THEN
        ALTER TABLE bar_daily_close
            ADD COLUMN active_biz_date DATE
            GENERATED ALWAYS AS (IF(deleted = b'0', biz_date, NULL)) STORED
            COMMENT '1.5.0 L3+：有效日结营业日（未软删时等于 biz_date，供唯一约束防同日双台账）'
            AFTER biz_date;
    END IF;

    -- 3) 新增唯一索引 uk_bdc_tenant_active_biz (tenant_id, active_biz_date)
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'bar_daily_close'
          AND INDEX_NAME = 'uk_bdc_tenant_active_biz'
    ) THEN
        ALTER TABLE bar_daily_close
            ADD UNIQUE INDEX uk_bdc_tenant_active_biz (tenant_id, active_biz_date);
    END IF;
END //
DELIMITER ;

CALL bar_v150_l3plus_daily_close_unique_biz();
DROP PROCEDURE IF EXISTS bar_v150_l3plus_daily_close_unique_biz;
