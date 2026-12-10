-- 0.6.0-Prep（2026-12-10，Gemini 6.3 体检第 2 颗雷）：
-- 1. 岗位多一项"经手现金和挂账"（can_cash）：手工收现金、签单挂账、交班盲盘。
--    老岗位一律是能（默认 1），行为不变；6.3 做"外场服务员不收银、现金收口到吧台"时，把外场的岗位关掉这一项。
ALTER TABLE `bar_position`
  ADD COLUMN `can_cash` bit(1) NOT NULL DEFAULT b'1' COMMENT '经手现金和挂账：手工收现金、签单、交班盲盘。只有明确关掉的岗位不能' AFTER `can_admin`;

-- 2. 三个查得勤的地方补索引（看板翻日期、风控日志按天取）
ALTER TABLE `bar_order_settle`
  ADD KEY `idx_tenant_biz_pending` (`tenant_id`, `biz_date`, `credit_pending`);
ALTER TABLE `bar_pay_method_log`
  ADD KEY `idx_tenant_changed` (`tenant_id`, `changed_at`);
ALTER TABLE `bar_reservation`
  ADD KEY `idx_tenant_status_handled` (`tenant_id`, `status`, `handled_at`);
