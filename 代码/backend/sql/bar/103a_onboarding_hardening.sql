-- 1.0.0 Batch 4 加固（Helium P0-2 + P2-4 + P2-8）：bar_merchant_apply 先幂等去重存量重复租户行（优先保留 deleted=0 有效行，其次已过审/最新行），再补齐 uk_tenant_id
SET @idx := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_merchant_apply' AND INDEX_NAME = 'uk_tenant_id');
SET @dedup := IF(@idx = 0, 'DELETE a FROM bar_merchant_apply a JOIN bar_merchant_apply b ON a.tenant_id = b.tenant_id WHERE (a.deleted = 1 AND b.deleted = 0) OR (a.deleted = b.deleted AND ((a.status <> 3 AND b.status = 3) OR ((a.status = 3) = (b.status = 3) AND a.id < b.id)))', 'SELECT 1');
PREPARE sd FROM @dedup; EXECUTE sd; DEALLOCATE PREPARE sd;
SET @sql := IF(@idx = 0, 'ALTER TABLE bar_merchant_apply ADD UNIQUE KEY uk_tenant_id (tenant_id)', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
