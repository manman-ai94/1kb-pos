-- 整改 A：清台、反结账、结清记录。

-- 1. 订单：结清了不等于桌子空了，要点"清台"才空；结清的单可以反结账（改回进行中，改完再结清）。
--    open_key 的意思从"进行中时等于桌号"改成"占着这张桌时等于桌号"：进行中，或者结清了还没清台。
--    唯一索引 uk_one_open_order_per_table 不动，所以一张桌同时还是只挂一张单。
ALTER TABLE `bar_order`
  ADD COLUMN `cleared_at` datetime NULL COMMENT '清台的时间。结清了还没清台的是空' AFTER `closed_shift_id`,
  ADD COLUMN `cleared_by` bigint NULL COMMENT '谁清的台' AFTER `cleared_at`,
  ADD COLUMN `reopen_count` int NOT NULL DEFAULT 0 COMMENT '反结账过几次。状态是进行中、这里大于 0，就是"反结账中"' AFTER `cleared_by`,
  ADD COLUMN `reopened_at` datetime NULL COMMENT '最近一次反结账的时间' AFTER `reopen_count`,
  ADD COLUMN `reopened_by` bigint NULL COMMENT '最近一次是谁反结账的' AFTER `reopened_at`,
  MODIFY COLUMN `open_key` bigint NULL COMMENT '占着这张桌时等于 table_id：进行中，或者结清了还没清台；清台、撤台、并台后清空。配合唯一索引，保证一张桌同时只挂一张单';

-- 2. 每一轮下单：反结账时从结账页"补单"下的那一轮，是补记账（酒早就上过了），下单时直接记成已出品。
ALTER TABLE `bar_order_batch`
  ADD COLUMN `backfill` bit(1) NOT NULL DEFAULT b'0' COMMENT '是不是反结账时的补单：补记账，酒早就上过了，下单时直接记成已出品' AFTER `made_at`;

-- 3. 结清记录：每次结清记一条（正），每次反结账记一条（负，把那次结清原样抄一份冲掉）。只增不改。
--    业绩、提成、单数、份数、打折减免抹零、预设优惠用了几次，都从这里算；每一条只看它自己存下的样子，
--    不看单子现在的样子（反结账之后单上的酒会变，原来那天的数必须按当时的样子算）。
CREATE TABLE IF NOT EXISTS `bar_order_settle` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `type` tinyint NOT NULL COMMENT '类型：1 结清 2 反结账（冲掉 ref_id 那一次结清）',
  `ref_id` bigint NULL COMMENT '反结账冲掉的是哪一条结清记录。结清的这里是空',
  `table_no` varchar(16) NOT NULL COMMENT '当时的桌号',
  `guests` int NOT NULL DEFAULT 1 COMMENT '当时的人数',
  `opened_by` bigint NULL COMMENT '谁开的台',
  `total_amount` int NOT NULL DEFAULT 0 COMMENT '当时的合计，单位：分',
  `discount_rate` int NOT NULL DEFAULT 100 COMMENT '当时的整单折扣，百分数：100 是不打折',
  `reduce_amount` int NOT NULL DEFAULT 0 COMMENT '当时的减免，单位：分',
  `wipe_zero` bit(1) NOT NULL DEFAULT b'0' COMMENT '当时抹没抹零',
  `rate_off` int NOT NULL DEFAULT 0 COMMENT '打折让掉多少，单位：分',
  `reduce_off` int NOT NULL DEFAULT 0 COMMENT '减免让掉多少，单位：分',
  `wipe_off` int NOT NULL DEFAULT 0 COMMENT '抹零让掉多少，单位：分。三样加起来 = 合计 − 应收',
  `pay_amount` int NOT NULL COMMENT '应收，单位：分',
  `discount_by` bigint NULL COMMENT '谁给的优惠',
  `promo_id` bigint NULL COMMENT '用的哪条预设优惠（打折、满减）',
  `promo_name` varchar(12) NULL COMMENT '那条预设优惠当时的名字',
  `items` json NOT NULL COMMENT '当时每样酒的样子：[{itemId, productId, productName, orderedBy, chargeQty, amount}]。chargeQty = 点的 − 退的 − 送的，amount = 单价 × chargeQty，单位：分',
  `rule_at` datetime NULL COMMENT '提成按哪个时刻生效的规则算：这张单第一次结清的时刻',
  `shift_id` bigint NULL COMMENT '发生时属于哪一班。老数据、没班时是空',
  `biz_date` date NOT NULL COMMENT '发生时属于哪个营业日',
  `operated_by` bigint NULL COMMENT '谁结清的、谁反结账的。老数据是空',
  `operated_at` datetime NOT NULL COMMENT '什么时候',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_shift` (`tenant_id`, `shift_id`),
  KEY `idx_tenant_biz` (`tenant_id`, `biz_date`),
  UNIQUE KEY `uk_tenant_ref` (`tenant_id`, `ref_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '结清和反结账的记录（只增不改）';

-- 4. 退款：结清之后才退的，记下从哪一次结清里扣（这张单最后一条没被冲掉的结清记录）。
ALTER TABLE `bar_refund`
  ADD COLUMN `settle_id` bigint NULL COMMENT '结清之后才退的：从哪一次结清里扣（bar_order_settle 的编号）。结清前退的是空' AFTER `after_settle`,
  ADD KEY `idx_tenant_settle` (`tenant_id`, `settle_id`);

-- 5. 收款：扫码的那一笔可以带"结清并清台"，到账、正好收齐时照它清台。只管这一笔。
ALTER TABLE `bar_payment`
  ADD COLUMN `clear_table` bit(1) NOT NULL DEFAULT b'0' COMMENT '扫码的：这一笔到账、正好收齐时顺手清台' AFTER `remark`;
