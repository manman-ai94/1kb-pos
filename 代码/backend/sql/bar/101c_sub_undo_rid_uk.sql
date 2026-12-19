-- 1.0.0 Batch 2 加固 R3（Helium R3 P1-3）：为 bar_member_txn(tenant_id, undo_rid) 补唯一索引，物理杜绝跨单复用 rid 冻结死锁
SET @idx := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND INDEX_NAME = 'uk_tenant_undo_rid');
SET @sql := IF(@idx = 0, 'ALTER TABLE bar_member_txn ADD UNIQUE KEY uk_tenant_undo_rid (tenant_id, undo_rid)', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
