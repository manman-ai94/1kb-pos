-- 每一笔钱、每一次退单赠送，发生的那一刻就记下它属于哪一班。交班单按这个编号算，不按时间算：
-- 按时间算的话，两班交接在同一秒里的钱分不清该算哪一班（测试抓到过）。
-- 这个脚本之前的旧数据没有班次，这一栏是空的，不算进任何一班。

ALTER TABLE `bar_payment`
  ADD COLUMN `shift_id` bigint NULL COMMENT '到账时属于哪一班' AFTER `paid_at`,
  ADD KEY `idx_tenant_shift` (`tenant_id`, `shift_id`);

ALTER TABLE `bar_refund`
  ADD COLUMN `shift_id` bigint NULL COMMENT '退款时属于哪一班' AFTER `refunded_at`,
  ADD KEY `idx_tenant_shift` (`tenant_id`, `shift_id`);

ALTER TABLE `bar_order_adjust`
  ADD COLUMN `shift_id` bigint NULL COMMENT '退单、赠送时属于哪一班' AFTER `operated_at`,
  ADD KEY `idx_tenant_shift` (`tenant_id`, `shift_id`);

ALTER TABLE `bar_order`
  ADD COLUMN `closed_shift_id` bigint NULL COMMENT '结清时属于哪一班' AFTER `closed_at`,
  ADD KEY `idx_tenant_closed_shift` (`tenant_id`, `closed_shift_id`);
