-- 6.2 终极重画（2026-12-09）：请邻桌喝一杯（跨桌赠酒）。客人在自己桌上扫码，挑一张在座的邻桌、挑一杯酒、先付钱；
-- 这杯酒记在受赠那一桌的单上（吧台照它出），钱也收在那张单上、把这一行标成已付，所以受赠桌一分钱不用出。
-- 明细上记下是谁送的（桌号，或者"神秘邻桌"）和附言。邻桌婉拒：这一行退掉、钱原路退回。
ALTER TABLE `bar_order_item`
  ADD COLUMN `cross_from` varchar(32) NULL COMMENT '跨桌赠酒：来自谁（"A1 桌"或者"神秘邻桌"）。不是赠酒是空' AFTER `paid_mark`,
  ADD COLUMN `cross_note` varchar(60) NULL COMMENT '跨桌赠酒的附言' AFTER `cross_from`;
