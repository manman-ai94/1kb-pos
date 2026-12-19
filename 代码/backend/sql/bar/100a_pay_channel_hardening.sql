-- 1.0.0 Batch 1 加固（Helium P1-#7 & P1-#11）：bar_pay_channel_txn 补充 channel_app_id 快照并将 guest_meta 拓宽至 varchar(1024)
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'channel_app_id');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN channel_app_id varchar(64) NULL COMMENT ''下单时锁定的通道侧 AppID 快照'' AFTER sub_mch_id', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

ALTER TABLE `bar_pay_channel_txn`
  MODIFY COLUMN `guest_meta` varchar(1024) NULL COMMENT '客人真支付回调元数据JSON（摘要先截断再序列化）';
