-- v1.0.10-rc2 (L3 P1-6)：为 bar_member_card(tenant_id, level_code) 补索引，支撑删除会员等级当前读防全表锁与悬空等级竞态
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_member_card'
      AND INDEX_NAME = 'idx_bar_member_card_level'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_bar_member_card_level ON bar_member_card (tenant_id, level_code)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
