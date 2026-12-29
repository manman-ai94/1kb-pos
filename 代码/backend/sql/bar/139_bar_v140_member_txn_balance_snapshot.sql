-- 1.4.0 Slice 4（#9 会员交易记录余额快照；Helium P1-4 & P2-5 硬锁）：
-- 1) bar_member_txn 增列 after_principal / after_gift / after_points
-- 2) 新增联合索引 idx_bmt_tenant_card_id (tenant_id, card_id, id)
-- 3) 历史流水按卡分批 ORDER BY id ASC 正向累计回填（完整纳入 TYPE_MIGRATION_INIT=6 与 TYPE_POINTS_ADJUST=5；
--    严禁从当前卡余额逆推，避免 undo_status=1 预扣余额污染历史行）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v140_slice4_migrate;
DELIMITER //
CREATE PROCEDURE bar_v140_slice4_migrate()
BEGIN
    DECLARE v_batch_cnt INT DEFAULT 0;
    DECLARE v_guard INT DEFAULT 0;

    -- 1) 增列 after_principal / after_gift / after_points
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'after_principal'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD COLUMN after_principal INT NULL COMMENT '1.4.0 #9 交易后卡本金余额快照（分）' AFTER points_delta;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'after_gift'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD COLUMN after_gift INT NULL COMMENT '1.4.0 #9 交易后卡赠金余额快照（分）' AFTER after_principal;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'after_points'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD COLUMN after_points INT NULL COMMENT '1.4.0 #9 交易后卡积分余额快照' AFTER after_gift;
    END IF;

    -- 2) 联合索引 idx_bmt_tenant_card_id (tenant_id, card_id, id)
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND INDEX_NAME = 'idx_bmt_tenant_card_id'
    ) THEN
        ALTER TABLE bar_member_txn
            ADD INDEX idx_bmt_tenant_card_id (tenant_id, card_id, id);
    END IF;

    -- 3) 按卡分批 ORDER BY id ASC 正向累计回填历史交易后余额快照（幂等：仅补 NULL 行）
    DROP TEMPORARY TABLE IF EXISTS tmp_v140_bmt_batch;
    CREATE TEMPORARY TABLE tmp_v140_bmt_batch (
        tenant_id BIGINT NOT NULL,
        card_id BIGINT NOT NULL,
        PRIMARY KEY (tenant_id, card_id)
    ) ENGINE = InnoDB;

    REPEAT
        TRUNCATE TABLE tmp_v140_bmt_batch;

        INSERT INTO tmp_v140_bmt_batch (tenant_id, card_id)
        SELECT DISTINCT tenant_id, card_id
        FROM bar_member_txn
        WHERE deleted = b'0'
          AND (after_principal IS NULL OR after_gift IS NULL OR after_points IS NULL)
        LIMIT 500;

        SELECT COUNT(*) INTO v_batch_cnt FROM tmp_v140_bmt_batch;

        IF v_batch_cnt > 0 THEN
            UPDATE bar_member_txn t
            INNER JOIN (
                SELECT
                    m.id,
                    SUM(IFNULL(m.principal_delta, 0)) OVER (
                        PARTITION BY m.tenant_id, m.card_id
                        ORDER BY m.id ASC
                        ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                    ) AS run_principal,
                    SUM(IFNULL(m.gift_delta, 0)) OVER (
                        PARTITION BY m.tenant_id, m.card_id
                        ORDER BY m.id ASC
                        ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                    ) AS run_gift,
                    SUM(IFNULL(m.points_delta, 0)) OVER (
                        PARTITION BY m.tenant_id, m.card_id
                        ORDER BY m.id ASC
                        ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                    ) AS run_points
                FROM bar_member_txn m
                INNER JOIN tmp_v140_bmt_batch b
                    ON b.tenant_id = m.tenant_id AND b.card_id = m.card_id
                WHERE m.deleted = b'0'
            ) calc ON calc.id = t.id
            SET
                t.after_principal = COALESCE(t.after_principal, CAST(calc.run_principal AS SIGNED)),
                t.after_gift = COALESCE(t.after_gift, CAST(calc.run_gift AS SIGNED)),
                t.after_points = COALESCE(t.after_points, CAST(calc.run_points AS SIGNED))
            WHERE t.deleted = b'0'
              AND (t.after_principal IS NULL OR t.after_gift IS NULL OR t.after_points IS NULL);
        END IF;

        SET v_guard = v_guard + 1;
    UNTIL v_batch_cnt = 0 OR v_guard >= 100000 END REPEAT;

    DROP TEMPORARY TABLE IF EXISTS tmp_v140_bmt_batch;
END //
DELIMITER ;

CALL bar_v140_slice4_migrate();
DROP PROCEDURE IF EXISTS bar_v140_slice4_migrate;
