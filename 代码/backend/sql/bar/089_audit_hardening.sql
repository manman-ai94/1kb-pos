-- 0.7.4 Opus 5.5 审计加固（2026-12-14）：
-- 1. bar_void_request.part：保存待审退品是正价(charged)还是赠送(gift)，防止审批通过时误退正价酒导致少收钱（P0-2）
-- 2. bar_wine.card_miss + idx_bar_wine_take_code：酒卡号+取酒号 5 次错误锁定防穷举 + 索引优化（P1-14）
-- 3. 清理本地库此前 088 公式回填的可预测老存酒 take_code（P0-5）

ALTER TABLE `bar_void_request`
  ADD COLUMN `part` varchar(16) NULL DEFAULT NULL COMMENT '0.7.4 退品部位：charged先退正价 / gift只退赠送' AFTER `quantity`;

ALTER TABLE `bar_wine`
  ADD COLUMN `card_miss` tinyint NOT NULL DEFAULT 0 COMMENT '0.7.4 酒卡+取酒号连续错误次数（到5次锁定）' AFTER `phone_miss`,
  ADD INDEX `idx_bar_wine_take_code`(`tenant_id`, `take_code`) USING BTREE;

UPDATE `bar_wine`
   SET `take_code` = NULL
 WHERE `take_code` IS NOT NULL
   AND `take_code` = LPAD((id * 7919 + 13579) % 1000000, 6, '0');
