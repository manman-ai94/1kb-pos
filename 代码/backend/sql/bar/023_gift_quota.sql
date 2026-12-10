-- 整改 B：赠送每班上限的计数，和"退掉的是哪一条赠送"。
-- 每个人这一班手动送出去、还没被退掉的（按原价），记在他自己那一行上。算额度时锁住这一行读（FOR UPDATE），
-- 读到的一定是最新提交的数。不能拿普通查询去加总赠送记录：MySQL 默认"可重复读"，事务里第一次普通查询之后看到的数就定住了，
-- 几张单同时送会一起超。

ALTER TABLE `bar_staff`
  ADD COLUMN `gift_shift_id` bigint NULL COMMENT '下面这个数是哪一班的；跟进行中的班对不上，就当这一班还没送过' AFTER `must_change_pwd`,
  ADD COLUMN `gift_used` int NOT NULL DEFAULT 0 COMMENT '这一班手动送出去、还没被退掉的，按原价，单位：分。预设优惠送的不算，店主不记' AFTER `gift_shift_id`;

-- 退单退到送出去的那几份时，记下退的是哪一条赠送；一次退单拆成几条时，第二条起串到第一条
-- （D 方案 042 原来要加的这三栏、三个索引，挪到 B 先加，名字和意思照 D 的）。老的退单都当"退的是收钱的"（from_gift = 0）
ALTER TABLE `bar_order_adjust`
  ADD COLUMN `from_gift` bit(1) NOT NULL DEFAULT b'0' COMMENT '退单退掉的是送出去的那几份' AFTER `promo_id`,
  ADD COLUMN `ref_id` bigint NULL COMMENT '退掉的是送出去的：退的是哪一条赠送记录' AFTER `from_gift`,
  ADD COLUMN `split_of` bigint NULL COMMENT '一次退单拆成了几条：第二条起记第一条的编号；第一条和没拆的是空' AFTER `ref_id`,
  ADD KEY `idx_tenant_ref` (`tenant_id`, `ref_id`),
  ADD KEY `idx_tenant_item` (`tenant_id`, `item_id`),
  ADD KEY `idx_tenant_split` (`tenant_id`, `split_of`);

-- 进行中的那一班：每个人已经手动送出去的补进计数。老的"送了又退"分不出退的是哪一条，照送出去的算（Claude 定）。
-- 店主一般没有 bar_staff 那一行，补不到他头上（店主本来就不记）
UPDATE `bar_staff` s
JOIN (
  SELECT a.`tenant_id`, a.`operated_by`, a.`shift_id`, SUM(a.`amount`) AS used
  FROM `bar_order_adjust` a
  JOIN `bar_shift` sh ON sh.`id` = a.`shift_id` AND sh.`status` = 0 AND sh.`deleted` = b'0'
  WHERE a.`type` = 2 AND a.`promo_id` IS NULL AND a.`deleted` = b'0'
  GROUP BY a.`tenant_id`, a.`operated_by`, a.`shift_id`
) g ON g.`tenant_id` = s.`tenant_id` AND g.`operated_by` = s.`user_id`
SET s.`gift_shift_id` = g.`shift_id`, s.`gift_used` = g.used
WHERE s.`deleted` = b'0';
