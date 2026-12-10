-- 整改 A：营业日跟着班走。
-- 一班的营业日 = 开班那一刻往前推 6 小时的日期（凌晨 0 点到 5:59 开的班算前一天），开班时定下，之后不变。
-- 这一班里发生的每一样东西（收款到账、退款、退单赠送、每一轮下单、现金支出、存取酒），
-- 发生的那一刻就记下当时那一班的营业日；没有班时发生的，按"那一刻往前推 6 小时的日期"记。
-- 工作台、提成、记账、出品、小结的"今天、本周、本月"一律按这个日期查，不再按时间段查。
-- 只加栏、不动数据：以前的行这几栏是空的，补老数据在 018_backfill_a.sql（写的时候先放在 sql/bar-later/，联调时挪进来）。

ALTER TABLE `bar_shift`
  ADD COLUMN `auto_action` varchar(10) NULL COMMENT '自动开班时在做什么：开台、点单、收款、到账、退款、退单、赠送、结清、反结账。手动开的是空' AFTER `auto_opened`,
  ADD COLUMN `biz_date` date NULL COMMENT '营业日：开班那一刻往前推 6 小时的日期，之后不变' AFTER `opened_at`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_payment`
  ADD COLUMN `biz_date` date NULL COMMENT '到账时属于哪个营业日。等待支付、已取消的是空' AFTER `shift_id`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_refund`
  ADD COLUMN `biz_date` date NULL COMMENT '退款时属于哪个营业日' AFTER `shift_id`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_order_adjust`
  ADD COLUMN `biz_date` date NULL COMMENT '退单、赠送时属于哪个营业日' AFTER `shift_id`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_order_batch`
  ADD COLUMN `shift_id` bigint NULL COMMENT '下单时属于哪一班' AFTER `ordered_at`,
  ADD COLUMN `biz_date` date NULL COMMENT '下单时属于哪个营业日' AFTER `shift_id`,
  ADD KEY `idx_tenant_shift` (`tenant_id`, `shift_id`),
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_cash_expense`
  ADD COLUMN `biz_date` date NULL COMMENT '记在哪个营业日：就是那一班的营业日' AFTER `spent_at`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_wine_log`
  ADD COLUMN `shift_id` bigint NULL COMMENT '存、取、延期、作废时属于哪一班。没开班时是空' AFTER `operated_at`,
  ADD COLUMN `biz_date` date NULL COMMENT '存、取、延期、作废时属于哪个营业日' AFTER `shift_id`,
  ADD KEY `idx_tenant_shift` (`tenant_id`, `shift_id`),
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);

ALTER TABLE `bar_ledger_expense`
  ADD COLUMN `biz_date` date NULL COMMENT '记在哪个营业日：今天记的就是今天的营业日，补记的就是补的那一天' AFTER `spent_at`,
  ADD KEY `idx_tenant_biz` (`tenant_id`, `biz_date`);
