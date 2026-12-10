-- 整改 A：防重复。同一个人连点两下、或者网络重试，不能当成两次（一笔 100 元的收款，"确认退款 30"点了两下就退了 60）。
-- 前端每次操作带一个"操作编号"（打开确认面板、点下单、点出码、点记上时各生成一个；同一次操作重试用同一个），
-- 存在这一栏，唯一索引兜底：同一家店里同一个编号只能落下一行。老数据是空，唯一索引不管空值；两家店用同一个编号互不影响。

ALTER TABLE `bar_payment`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）' AFTER `biz_date`,
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);

ALTER TABLE `bar_refund`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）' AFTER `biz_date`,
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);

ALTER TABLE `bar_order_adjust`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）' AFTER `promo_id`,
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);

ALTER TABLE `bar_order_batch`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）' AFTER `backfill`,
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);

ALTER TABLE `bar_cash_expense`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）' AFTER `removed_at`,
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);
