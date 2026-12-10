-- 6.2 终极重画（2026-12-09，用户定"交班改成盲盘、老板验收后才开下一班"）。
-- 盲盘交班：店员只填钱箱里实点的现金，填之前看不到应有多少；交完这一班等老板验收，验收了才开下一班。
-- 老的交班（/bar/shift/close，交完不用验收）照旧，这几栏空着。
ALTER TABLE `bar_shift`
  ADD COLUMN `blind` bit(1) NOT NULL DEFAULT b'0' COMMENT '是不是盲盘交的' AFTER `cash_diff`,
  ADD COLUMN `accept_pending` bit(1) NOT NULL DEFAULT b'0' COMMENT '盲盘交了、等老板验收（验收前不能开下一班）' AFTER `blind`,
  ADD COLUMN `accepted_by` bigint NULL COMMENT '谁验收的' AFTER `accept_pending`,
  ADD COLUMN `accepted_at` datetime NULL COMMENT '几点验收的' AFTER `accepted_by`,
  ADD KEY `idx_tenant_accept` (`tenant_id`, `accept_pending`);
