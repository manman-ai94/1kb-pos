-- 0.6.4（2026-12-11，老板定稿"销售业绩排行"的新口径）：会员卡充值算业绩（只算本金，算到业绩归属员工头上，撤回的冲减）；
-- 会员卡扣卡消费不算业绩、不算提成（充卡时已经算过了）。规矩见 BarShareService 开头第四部分、BarMemberService、BarTeamRankService。

-- 1. 充值流水记下"业绩归谁"和"在哪一桌充的"
ALTER TABLE `bar_member_txn`
  ADD COLUMN `staff_id` bigint NULL COMMENT '充值、撤回：业绩归属员工（撤回抄原来那一笔充值的）；别的是空' AFTER `operator_id`,
  ADD COLUMN `table_no` varchar(32) NULL COMMENT '充值、撤回：在哪一桌充的（桌台内充卡）；无桌散充是空' AFTER `staff_id`;
-- 老的充值：归到经手人头上
UPDATE `bar_member_txn` SET `staff_id` = `operator_id` WHERE `type` = 1 AND `staff_id` IS NULL;
-- 老的撤回：冲减到原来那一笔充值的归属员工头上
UPDATE `bar_member_txn` u JOIN `bar_member_txn` t ON t.`id` = u.`ref_txn_id` AND t.`tenant_id` = u.`tenant_id`
  SET u.`staff_id` = t.`staff_id` WHERE u.`type` = 4 AND u.`staff_id` IS NULL;

-- 2. 结清记录记下"这次结清时，单上有多少钱是会员卡扣的"：这一截不算业绩、不算提成（反结账记录原样照抄）
ALTER TABLE `bar_order_settle`
  ADD COLUMN `member_paid` int NOT NULL DEFAULT 0 COMMENT '结清那一刻单上会员卡扣卡收的钱（结清前退回卡里的减掉），单位：分。这一截不算业绩和提成' AFTER `pay_amount`;
-- 老的结清记录补上：这张单上扣卡收的 − 结清前就退回卡里的，夹在 0 和应收之间
UPDATE `bar_order_settle` s
  JOIN (
    SELECT p.`tenant_id`, p.`order_id`,
           SUM(p.`amount`) - IFNULL(SUM((SELECT SUM(r.`amount`) FROM `bar_refund` r
                                         WHERE r.`payment_id` = p.`id` AND r.`after_settle` = b'0' AND r.`deleted` = b'0')), 0) AS m
    FROM `bar_payment` p
    WHERE p.`method` = 5 AND p.`status` = 1 AND p.`deleted` = b'0'
    GROUP BY p.`tenant_id`, p.`order_id`
  ) x ON x.`tenant_id` = s.`tenant_id` AND x.`order_id` = s.`order_id`
  SET s.`member_paid` = LEAST(GREATEST(x.m, 0), GREATEST(s.`pay_amount`, 0));

-- 3. 提成规则多一项"充值提成比例"（万分之几，跟全店比例一个写法）：默认 500 = 5%，老规则也是 5%
ALTER TABLE `bar_commission_rule`
  ADD COLUMN `topup_rate_bp` int NOT NULL DEFAULT 500 COMMENT '会员充值的提成比例，万分之几：500 就是 5%。只按充值的本金算' AFTER `rate_bp`;
