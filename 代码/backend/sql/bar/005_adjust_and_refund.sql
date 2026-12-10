-- 第 1 批：退单、赠送、退款。金额一律按"分"存整数。

-- 一样酒点了几份（quantity）不改；退掉几份、送了几份另记。要收钱的份数 = 点的 − 退的 − 送的，金额 = 单价 × 要收钱的份数。
ALTER TABLE `bar_order_item`
  ADD COLUMN `void_quantity` int NOT NULL DEFAULT 0 COMMENT '退掉了几份' AFTER `quantity`,
  ADD COLUMN `gift_quantity` int NOT NULL DEFAULT 0 COMMENT '送了几份（不收钱）' AFTER `void_quantity`;

ALTER TABLE `bar_order`
  ADD COLUMN `refund_amount` int NOT NULL DEFAULT 0 COMMENT '退回去的钱，单位：分。等于这张单所有退款之和' AFTER `paid_amount`;

ALTER TABLE `bar_payment`
  ADD COLUMN `refunded_amount` int NOT NULL DEFAULT 0 COMMENT '这笔收款已经退回去多少，单位：分' AFTER `amount`;

CREATE TABLE IF NOT EXISTS `bar_order_adjust` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `batch_id` bigint NOT NULL COMMENT '哪一轮',
  `item_id` bigint NOT NULL COMMENT '哪样酒',
  `type` tinyint NOT NULL COMMENT '类型：1 退单 2 赠送',
  `product_name` varchar(64) NOT NULL COMMENT '当时的酒名',
  `quantity` int NOT NULL COMMENT '几份',
  `amount` int NOT NULL COMMENT '按原价算值多少钱，单位：分',
  `reason` varchar(50) NOT NULL COMMENT '原因',
  `operated_by` bigint NOT NULL COMMENT '谁操作的',
  `operated_at` datetime NOT NULL COMMENT '什么时候',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_time` (`tenant_id`, `operated_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '退单和赠送的记录';

CREATE TABLE IF NOT EXISTS `bar_refund` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `payment_id` bigint NOT NULL COMMENT '退的是哪一笔收款',
  `method` tinyint NOT NULL COMMENT '原路退回：1 微信 2 支付宝 3 现金 4 团购券',
  `amount` int NOT NULL COMMENT '退多少，单位：分',
  `reason` varchar(50) NOT NULL COMMENT '原因',
  `after_settle` bit(1) NOT NULL DEFAULT b'0' COMMENT '是不是结清之后才退的。结清之后退的要从营业额和业绩里扣；没结清时退的只是收款改错',
  `refunded_by` bigint NOT NULL COMMENT '谁退的',
  `refunded_at` datetime NOT NULL COMMENT '什么时候退的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_time` (`tenant_id`, `refunded_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '退款';
