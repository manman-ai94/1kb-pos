-- 6.2（2026-12-10，Gemini 验收第 5 项）：预订带日期。桌台只锁"今晚"的预订；订了明后天的不锁今晚的空桌，到那一天才锁。
-- 以前只记几点到、不记哪一天，给明天的客人锁了、今天这张桌就用不了。
-- reserve_date 是营业日（过了零点、早上 6 点以前还算前一天）。
ALTER TABLE `bar_reservation`
  ADD COLUMN `reserve_date` date NULL COMMENT '预订的是哪个营业日' AFTER `arrive_time`,
  ADD KEY `idx_tenant_date` (`tenant_id`, `reserve_date`);
-- 老数据：当成接预订那天的
UPDATE `bar_reservation` SET `reserve_date` = DATE(DATE_SUB(`create_time`, INTERVAL 6 HOUR)) WHERE `reserve_date` IS NULL;
-- open_key 的含义跟着变：以前是"桌台编号"（一张桌同时只锁一个预订），现在是"桌台编号 × 一亿 + 年月日"
-- （一张桌同一天只有一个还没处理的预订，不同的日子可以各有一个）。处理过的照旧是空。
UPDATE `bar_reservation` SET `open_key` = `table_id` * 100000000 + CAST(DATE_FORMAT(`reserve_date`, '%Y%m%d') AS UNSIGNED) WHERE `status` = 0 AND `open_key` IS NOT NULL;
ALTER TABLE `bar_reservation`
  MODIFY COLUMN `open_key` bigint NULL COMMENT '还没处理的预订：桌台编号 × 一亿 + 年月日（一张桌同一天只有一个）。到店、取消以后清空';
