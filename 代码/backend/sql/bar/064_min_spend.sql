-- 6.2 终极重画（2026-12-09）：低消。开台时可以定这一桌最少消费多少；结账时合计不到低消的，差的那一截补上（"低消补差"），
-- 有权限的人可以免掉。合计按单上没退的酒的原价算（送的不算，打折前），扫码已付的、按品分账付过的照算。
-- 应收 = 原来的应收 + 低消补差。补差是这张单应收的一部分，跟着结清记录走，业绩照单点的比例摊给这桌的人。
ALTER TABLE `bar_order`
  ADD COLUMN `min_spend` int NOT NULL DEFAULT 0 COMMENT '低消，单位：分。0 是没有' AFTER `precheck`,
  ADD COLUMN `min_waived` bit(1) NOT NULL DEFAULT b'0' COMMENT '免低消' AFTER `min_spend`,
  ADD COLUMN `min_waived_by` bigint NULL COMMENT '谁免的' AFTER `min_waived`;
ALTER TABLE `bar_order_settle`
  ADD COLUMN `min_diff` int NOT NULL DEFAULT 0 COMMENT '低消补差：结清时合计不到低消、补上的那一截，单位：分。已经含在应收里' AFTER `pay_amount`;
