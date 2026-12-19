-- 1.0.0 Opus 5.5 L3 红队加固（P2-3）：bar_pay_merchant_route 补齐 (channel_code, route_scene, sub_mch_id) 唯一索引兜底，
-- 在 READ COMMITTED 隔离级别下防止两家门店并发写入同一个特约商户号 sub_mch_id（同店多场景仍可共用本店自有 sub_mch_id，跨场景冲突由服务层互斥锁兜底）。
SET @idx := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_merchant_route' AND INDEX_NAME = 'uk_channel_scene_sub_mch');
SET @sql := IF(@idx = 0, 'ALTER TABLE bar_pay_merchant_route ADD UNIQUE KEY uk_channel_scene_sub_mch (channel_code, route_scene, sub_mch_id)', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
