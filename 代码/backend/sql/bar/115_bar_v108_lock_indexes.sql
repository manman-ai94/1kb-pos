-- 1.0.8 Batch 1（必改 1）：补齐 3 张高频 FOR UPDATE 表缺失联合索引 + 回填已完结通道流水 done_at 消除 COALESCE 索引失效
-- 全部 DDL 严格幂等可重入

-- 1) bar_order：按租户+桌台+状态查/锁在座同桌订单（lockOnTableSiblings / activeOnOrig）
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order' AND INDEX_NAME = 'idx_tenant_table_status');
SET @s := IF(@c = 0, 'ALTER TABLE bar_order ADD INDEX idx_tenant_table_status (tenant_id, table_id, status)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 2) bar_member_coupon：按租户+核销订单+状态加 FOR UPDATE（releaseVouchersOfOrder / recheckVouchersAfterChange）
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_coupon' AND INDEX_NAME = 'idx_tenant_used_order');
SET @s := IF(@c = 0, 'ALTER TABLE bar_member_coupon ADD INDEX idx_tenant_used_order (tenant_id, used_order_id, status)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 3) bar_live_event：按租户+订单+类型+状态加 FOR UPDATE（BarCashCallService / BarOrderService）
SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_live_event' AND INDEX_NAME = 'idx_tenant_order_kind_status');
SET @s := IF(@c = 0, 'ALTER TABLE bar_live_event ADD INDEX idx_tenant_order_kind_status (tenant_id, order_id, kind, status)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 4) 一次性回填历史已完结通道流水缺失的 done_at，使汇总查询可直接走 idx_tenant_biz_done 范围索引
UPDATE bar_pay_channel_txn
SET done_at = create_time
WHERE done_at IS NULL AND status IN (1, 11, 12);
