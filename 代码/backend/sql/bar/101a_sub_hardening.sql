-- 1.0.0 Batch 2 加固（Helium P0-1 & P1-5）：bar_shop_sub_bill 持久化 periods 防重放少付多得；bar_member_txn 增加 undo_status 防扫码储值撤销 TOCTOU 双损
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_sub_bill' AND COLUMN_NAME = 'periods');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_shop_sub_bill ADD COLUMN periods int NOT NULL DEFAULT 1 COMMENT ''购买期数（月数或年数，回调以落库期数为准）'' AFTER kind', 'SELECT 1');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

SET @c2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'undo_status');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE bar_member_txn ADD COLUMN undo_status tinyint NOT NULL DEFAULT 0 COMMENT ''扫码储值撤销状态：0 正常 1 原路退款中(已预扣卡余额防双花) 2 已完成撤销'' AFTER undone', 'SELECT 1');
PREPARE p2 FROM @s2; EXECUTE p2; DEALLOCATE PREPARE p2;
