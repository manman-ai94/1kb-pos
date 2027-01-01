-- 1.6.0 Slice 2（#14 会员等级方案折扣联动）：
-- 1) bar_member_level 增列 discount_mode（0=固定会员折扣率，1=方案折扣关联活动折扣）
-- 2) bar_member_level 增列 discount_promo_id（discount_mode=1 时关联的 bar_promo.id）
-- 3) 增建 (tenant_id, discount_promo_id) 索引便于关联检索
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v160_member_level_promo_discount;
DELIMITER //
CREATE PROCEDURE bar_v160_member_level_promo_discount()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_level' AND COLUMN_NAME = 'discount_mode'
    ) THEN
        ALTER TABLE bar_member_level
            ADD COLUMN discount_mode TINYINT NOT NULL DEFAULT 0 COMMENT '1.6.0 #14 折扣模式：0=固定会员折扣率 1=方案折扣(关联bar_promo)' AFTER discount_rate;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_level' AND COLUMN_NAME = 'discount_promo_id'
    ) THEN
        ALTER TABLE bar_member_level
            ADD COLUMN discount_promo_id BIGINT NULL DEFAULT NULL COMMENT '1.6.0 #14 discount_mode=1 时关联的活动折扣 bar_promo.id' AFTER discount_mode;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_level' AND INDEX_NAME = 'idx_bml_tenant_promo'
    ) THEN
        ALTER TABLE bar_member_level
            ADD INDEX idx_bml_tenant_promo (tenant_id, discount_promo_id);
    END IF;
END //
DELIMITER ;
CALL bar_v160_member_level_promo_discount();
DROP PROCEDURE IF EXISTS bar_v160_member_level_promo_discount;
