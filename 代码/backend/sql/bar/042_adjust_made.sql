-- 整改 D：出品后退；退单赠送记录多记几样；点单人可以是空（客人自助）。
-- 退掉的是送出去的那几份（from_gift）、退的是哪一条赠送（ref_id）、一次退单拆成几条时怎么串（split_of）
-- 这三栏和 idx_tenant_ref、idx_tenant_item、idx_tenant_split 三个索引，整改 B 的 023 已经加了，这里不再加。
-- 这里只改结构、不动数据：老的退单都算"出品前退"（after_made = 0），按优惠送的老记录的优惠名在 bar-later/045 里补。

-- 出品后退：退单那一刻这一轮已经出品了（补单那一轮除外），就算出品后退。出品份数 = 点的 − 退的 + 出品后退的。
-- 点单人改成可以是空：客人自己扫码点的（第 2 批）记在"客人自助"名下。bar_order_batch.ordered_by 这一步不动，第 2 批再改
ALTER TABLE `bar_order_item`
  ADD COLUMN `void_made_quantity` int NOT NULL DEFAULT 0 COMMENT '退掉的里面，有几份是出品之后才退的（出品后退）。团购套餐那一行是 0，记在下面几杯上' AFTER `void_quantity`,
  MODIFY COLUMN `ordered_by` bigint NULL COMMENT '谁点的，业绩记在这个人名下。客人自己扫码点的是空，算"客人自助"';

ALTER TABLE `bar_order_adjust`
  ADD COLUMN `promo_name` varchar(12) NULL COMMENT '按预设优惠送的（和退掉这种送的）：当时那条优惠的名字。交班单、明细里显示，不用去查预设优惠的表' AFTER `promo_id`,
  ADD COLUMN `after_made` bit(1) NOT NULL DEFAULT b'0' COMMENT '这条退单算出品后退（退单那一刻这一轮已出品、不是补单）。赠送的不用这一栏' AFTER `split_of`,
  ADD COLUMN `made_set_by` bigint NULL COMMENT '反结账中，这一轮已出品、却被店员改成"未出品"的人；照数据走的是空' AFTER `after_made`;
