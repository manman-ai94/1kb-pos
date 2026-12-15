-- 0.9.3 商品 + 支付方式双维度计提、有效业绩引擎、待收现金带金额/按品（交接单 0.9.3 第 ⑥ 项）
-- 全部幂等：列已经有了就跳过。老数据：bar_product.commissionable 默认 1（计提）；结清记录新列老行是 0/空，
-- 引擎按 pay_commission_json 为空认出老记录，照 0.6.4 口径算（会员卡扣款不计提），一分不漂。

SET @h0 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'commissionable');
SET @s0 := IF(@h0 = 0, 'ALTER TABLE bar_product ADD COLUMN commissionable TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''0.9.3 商品是否计提（参与营销业绩计提）：1 计提 0 不计提''', 'SELECT 1');
PREPARE st0 FROM @s0;
EXECUTE st0;
DEALLOCATE PREPARE st0;

SET @h1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'pay_commission_json');
SET @s1 := IF(@h1 = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN pay_commission_json VARCHAR(500) NULL COMMENT ''0.9.3 支付方式计提开关 JSON：{wx,ali,cash,groupon,memberPrincipal,memberGift}；空=默认（会员本金、会员赠送不计提，其余计提）''', 'SELECT 1');
PREPARE st1 FROM @s1;
EXECUTE st1;
DEALLOCATE PREPARE st1;

SET @h2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'member_principal_paid');
SET @s2 := IF(@h2 = 0, 'ALTER TABLE bar_order_settle ADD COLUMN member_principal_paid INT NOT NULL DEFAULT 0 COMMENT ''0.9.3 结清那一刻会员卡扣的本金（分）''', 'SELECT 1');
PREPARE st2 FROM @s2;
EXECUTE st2;
DEALLOCATE PREPARE st2;

SET @h3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'member_gift_paid');
SET @s3 := IF(@h3 = 0, 'ALTER TABLE bar_order_settle ADD COLUMN member_gift_paid INT NOT NULL DEFAULT 0 COMMENT ''0.9.3 结清那一刻会员卡扣的赠送（分）''', 'SELECT 1');
PREPARE st3 FROM @s3;
EXECUTE st3;
DEALLOCATE PREPARE st3;

SET @h4 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'pay_commission_json');
SET @s4 := IF(@h4 = 0, 'ALTER TABLE bar_order_settle ADD COLUMN pay_commission_json VARCHAR(500) NULL COMMENT ''0.9.3 结清那一刻冻结的支付方式计提规则；空=0.9.3 之前的老记录（按 0.6.4 口径：会员卡扣款不计提）''', 'SELECT 1');
PREPARE st4 FROM @s4;
EXECUTE st4;
DEALLOCATE PREPARE st4;

SET @h5 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'pay_nocomm_amount');
SET @s5 := IF(@h5 = 0, 'ALTER TABLE bar_order_settle ADD COLUMN pay_nocomm_amount INT NULL COMMENT ''0.9.3 结清那一刻不计提支付方式收的钱（分，M不）；空=老记录（当作会员卡扣的 member_paid）''', 'SELECT 1');
PREPARE st5 FROM @s5;
EXECUTE st5;
DEALLOCATE PREPARE st5;

SET @h6 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_live_event' AND COLUMN_NAME = 'cash_amount');
SET @s6 := IF(@h6 = 0, 'ALTER TABLE bar_live_event ADD COLUMN cash_amount INT NULL COMMENT ''0.9.3 待收现金指定金额（分，组合付扫码后剩的现金）；空=收这张单还差的全部''', 'SELECT 1');
PREPARE st6 FROM @s6;
EXECUTE st6;
DEALLOCATE PREPARE st6;

SET @h7 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_live_event' AND COLUMN_NAME = 'cash_items');
SET @s7 := IF(@h7 = 0, 'ALTER TABLE bar_live_event ADD COLUMN cash_items VARCHAR(1000) NULL COMMENT ''0.9.3 待收现金按品分账勾的明细编号（逗号分隔）；空=整单''', 'SELECT 1');
PREPARE st7 FROM @s7;
EXECUTE st7;
DEALLOCATE PREPARE st7;
