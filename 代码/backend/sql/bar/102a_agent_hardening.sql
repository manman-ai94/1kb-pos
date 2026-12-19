-- 1.0.0 Batch 3 加固（Helium P1-3）：bar_agent 增加 token_version，改密/停用立即全量吊销旧 Token，不依赖 Redis KEY_SET 完整性
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_agent' AND COLUMN_NAME = 'token_version');
SET @s := IF(@c = 0, 'ALTER TABLE bar_agent ADD COLUMN token_version int NOT NULL DEFAULT 1 COMMENT ''会话版本号（改密/停用+1立即吊销全部旧Token）'' AFTER status', 'SELECT 1');
PREPARE p FROM @s; EXECUTE p; DEALLOCATE PREPARE p;
