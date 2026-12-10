-- 0.6.0-Batch1（2026-12-10，Gemini 拍板的会员储值）：会员卡和它的流水。金额一律是分。
-- 规矩见 BarMemberService 开头：充卡不算酒水实收；现金充卡进本班应有现金；扣卡消费记成一笔收款（方式 5）、消费当天算业绩；
-- 退款原路退回卡里；建卡、充卡、撤回、扣卡都要"经手现金和挂账"。
CREATE TABLE IF NOT EXISTS `bar_member_card` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `phone` varchar(11) NOT NULL COMMENT '手机号（一家店里一个手机号一张卡）',
  `phone_tail` char(4) NOT NULL COMMENT '手机尾号 4 位（跟熟客尾号对得上）',
  `name` varchar(32) NOT NULL DEFAULT '' COMMENT '称呼',
  `principal_balance` int NOT NULL DEFAULT 0 COMMENT '本金余额，单位：分（客人真金白银充进来的）',
  `gift_balance` int NOT NULL DEFAULT 0 COMMENT '赠送余额，单位：分（充值时店里送的）',
  `total_topup` int NOT NULL DEFAULT 0 COMMENT '累计充值的本金，单位：分（撤回的减掉）',
  `total_spend` int NOT NULL DEFAULT 0 COMMENT '累计消费，单位：分（退回卡里的减掉）',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0 正常 1 停用',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_phone` (`tenant_id`, `phone`),
  KEY `idx_tenant_tail` (`tenant_id`, `phone_tail`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会员卡';

CREATE TABLE IF NOT EXISTS `bar_member_txn` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `card_id` bigint NOT NULL COMMENT '哪张卡',
  `type` tinyint NOT NULL COMMENT '1 充值 2 消费扣卡 3 退款退回卡里 4 充值撤回',
  `principal_delta` int NOT NULL DEFAULT 0 COMMENT '本金变了多少，单位：分（充值、退回是正，扣卡、撤回是负）',
  `gift_delta` int NOT NULL DEFAULT 0 COMMENT '赠送变了多少，单位：分',
  `pay_method` tinyint NULL COMMENT '充值、撤回：钱是怎么收（退）的 1 微信 2 支付宝 3 现金；别的是空',
  `order_id` bigint NULL COMMENT '扣卡、退回：哪张单',
  `payment_id` bigint NULL COMMENT '扣卡、退回：单上的哪一笔收款',
  `ref_txn_id` bigint NULL COMMENT '撤回：撤的是哪一笔充值',
  `undone` bit(1) NOT NULL DEFAULT b'0' COMMENT '充值：已经撤回了',
  `shift_id` bigint NULL COMMENT '记在哪一班',
  `biz_date` date NULL COMMENT '记在哪个营业日',
  `operator_id` bigint NULL COMMENT '谁经手的',
  `operated_at` datetime NOT NULL COMMENT '几点',
  `note` varchar(64) NULL COMMENT '备注（撤回的原因）',
  `request_id` varchar(64) NULL COMMENT '操作编号，同一个编号只做一次',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`),
  KEY `idx_tenant_biz` (`tenant_id`, `biz_date`, `type`),
  KEY `idx_tenant_card` (`tenant_id`, `card_id`),
  KEY `idx_tenant_shift` (`tenant_id`, `shift_id`),
  KEY `idx_tenant_payment` (`tenant_id`, `payment_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会员卡流水';

-- 扣卡的那一笔收款上记着是哪张卡（退款时原路退回去）
ALTER TABLE `bar_payment`
  ADD COLUMN `member_card_id` bigint NULL COMMENT '方式是 5（会员卡）时：扣的是哪张卡' AFTER `remark`;
