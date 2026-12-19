-- 1.0.1 PM-Bug#4 + Helium P1-#2：bar_order_batch 新增显式标记 cash_called，精准区分「仅点结账付款未操作付款」与「显式呼叫吧台收现金」的先付未结批次，彻底消除秒级时间戳竞争与 unpaidCancelMinutes=0 歧义。
SET @col := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'cash_called');
SET @sql := IF(@col = 0, 'ALTER TABLE bar_order_batch ADD COLUMN cash_called TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否已被现金呼叫覆盖（仅显式呼吧台收现置 1）'' AFTER prepay_expire_at', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
