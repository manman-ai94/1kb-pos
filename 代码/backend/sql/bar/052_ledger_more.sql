-- 整改 E：记账的零散开销。
-- 1. "哪个营业日动手记的"（record_date）：跟"记在哪一天"（biz_date）不一样。店员今天补记一笔昨天的，
--    biz_date 是昨天、record_date 是今天，所以它出现在"今天记的"里，自己能删。
--    这一栏一直可空，不改成必填：这个脚本跑完时，"记一笔"可能还是老代码、不写这一栏，改成必填就会报"没有默认值"；
--    新代码的 BarLedgerService.addExpense 每次都写上（测试守着）。老数据在 bar-later/053_backfill_e.sql 里补。
-- 2. 删了不真删：记下谁几点删的，页面上划线留痕，算钱的地方只算没删的（照现金支出的写法）。
--    以前用底座的 deleted 删掉的几笔照旧看不到（不知道是谁删的，不补）。
-- 3. 操作编号防重复：同一家店里同一个编号只能落下一行。老数据是空，唯一索引不管空值。
-- 只改结构、不动数据。不用"AFTER 某一栏"，免得依赖别的步骤加的栏。

ALTER TABLE `bar_ledger_expense`
  ADD COLUMN `record_date` date NULL COMMENT '哪个营业日动手记的。补记昨天的，这里还是今天。一直可空：新代码每次都写上，老数据在 053 里补',
  ADD COLUMN `removed_by` bigint NULL COMMENT '谁删的。删了不真删，划线留痕。没删的是空',
  ADD COLUMN `removed_at` datetime NULL COMMENT '什么时候删的。没删的是空',
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '操作编号（前端每次操作生成一个，防重复）',
  ADD KEY `idx_tenant_recorder` (`tenant_id`, `spent_by`, `record_date`),
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);
