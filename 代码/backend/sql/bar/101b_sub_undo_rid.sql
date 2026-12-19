-- 1.0.0 Batch 2 加固 R2（Helium R2 P0）：bar_member_txn 持久化扫码储值撤回首笔锁定幂等号 undo_rid，彻底阻断换 rid 重试误解冻双花
SET @c3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'undo_rid');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE bar_member_txn ADD COLUMN undo_rid varchar(64) DEFAULT NULL COMMENT ''扫码储值撤回首笔锁定幂等号（重启/重试/解冻CAS强绑定）'' AFTER undo_status', 'SELECT 1');
PREPARE p3 FROM @s3; EXECUTE p3; DEALLOCATE PREPARE p3;
