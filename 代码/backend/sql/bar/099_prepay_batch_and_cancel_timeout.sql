-- 0.9.6 #4 点单→结账先付清再出票、未结订单手动取消与参数化超时自动取消（幂等可重入）
-- 1. bar_order_batch 新增 prepay_pending / prepay_canceled / prepay_expire_at 及联合索引
-- 2. bar_shop_setting 新增 unpaid_cancel_minutes（默认 10 分钟，0=关闭自动取消）

SET @h0 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'prepay_pending');
SET @s0 := IF(@h0 = 0, 'ALTER TABLE bar_order_batch ADD COLUMN prepay_pending TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''0.9.6 #4 先付后出票未结批次：1=待支付未出吧台票 0=已出票或普通后结''', 'SELECT 1');
PREPARE st0 FROM @s0;
EXECUTE st0;
DEALLOCATE PREPARE st0;

SET @h1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'prepay_canceled');
SET @s1 := IF(@h1 = 0, 'ALTER TABLE bar_order_batch ADD COLUMN prepay_canceled TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''0.9.6 #4 未结批次是否已手动或超时取消：1=已取消 0=有效''', 'SELECT 1');
PREPARE st1 FROM @s1;
EXECUTE st1;
DEALLOCATE PREPARE st1;

SET @h2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND COLUMN_NAME = 'prepay_expire_at');
SET @s2 := IF(@h2 = 0, 'ALTER TABLE bar_order_batch ADD COLUMN prepay_expire_at DATETIME NULL COMMENT ''0.9.6 #4 未结批次超时自动取消截止时间（空=不自动取消）''', 'SELECT 1');
PREPARE st2 FROM @s2;
EXECUTE st2;
DEALLOCATE PREPARE st2;

SET @h3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_batch' AND INDEX_NAME = 'idx_bar_batch_prepay_expire');
SET @s3 := IF(@h3 = 0, 'ALTER TABLE bar_order_batch ADD INDEX idx_bar_batch_prepay_expire (prepay_pending, prepay_expire_at) USING BTREE', 'SELECT 1');
PREPARE st3 FROM @s3;
EXECUTE st3;
DEALLOCATE PREPARE st3;

SET @h4 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'unpaid_cancel_minutes');
SET @s4 := IF(@h4 = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN unpaid_cancel_minutes INT NOT NULL DEFAULT 10 COMMENT ''0.9.6 #4 未结订单超时自动取消分钟数（0=关闭自动取消，1-120=分钟）''', 'SELECT 1');
PREPARE st4 FROM @s4;
EXECUTE st4;
DEALLOCATE PREPARE st4;
