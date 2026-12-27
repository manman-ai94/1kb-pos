-- 1.3.0 Slice 4：服务员阶梯提成 + 商品服务员单品固定提成批量设置（#4 a~c）
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法，不改历史数据金额，零破坏存量规则与对账
DROP PROCEDURE IF EXISTS bar_v130_slice4_migrate;
DELIMITER //
CREATE PROCEDURE bar_v130_slice4_migrate()
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 'bar_commission_rule'
          AND COLUMN_NAME = 'waiter_tiers_json'
    ) THEN
        ALTER TABLE `bar_commission_rule`
            ADD COLUMN `waiter_tiers_json` TEXT NULL
                COMMENT '1.3.0 服务员业绩阶梯提成 JSON：[{minAmount,maxAmount,rateBp}]，单位分/万分比，空=0%'
                AFTER `topup_rate_bp`;
    END IF;
END //
DELIMITER ;

CALL bar_v130_slice4_migrate();
DROP PROCEDURE IF EXISTS bar_v130_slice4_migrate;
