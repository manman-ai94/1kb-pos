-- 1.0.0 Batch 1 加固（Helium 复审 P1-2）：独立支付意图（跨桌赠酒/扫码储值/订阅）按 (tenant_id, intent_req_once) 唯一键防并发双单
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'intent_req_once');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN intent_req_once varchar(64) NULL COMMENT ''独立支付意图幂等键（仅 payment_id=0 的独立意图填写，NULL 允许重复）'' AFTER request_id', 'SELECT 1');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

SET @i1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND INDEX_NAME = 'uk_tenant_intent_req');
SET @si1 := IF(@i1 = 0, 'ALTER TABLE bar_pay_channel_txn ADD UNIQUE KEY uk_tenant_intent_req (tenant_id, intent_req_once) USING BTREE', 'SELECT 1');
PREPARE pi1 FROM @si1; EXECUTE pi1; DEALLOCATE PREPARE pi1;
