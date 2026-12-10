-- 第 1 批：结账。整单优惠记在订单上，每收一次钱记一笔收款。金额一律按"分"存整数。

ALTER TABLE `bar_order`
  ADD COLUMN `discount_rate` int NOT NULL DEFAULT 100 COMMENT '整单折扣，百分数：100 是不打折，90 是 9 折，88 是 8.8 折' AFTER `total_amount`,
  ADD COLUMN `reduce_amount` int NOT NULL DEFAULT 0 COMMENT '再减多少钱，单位：分' AFTER `discount_rate`,
  ADD COLUMN `wipe_zero` bit(1) NOT NULL DEFAULT b'0' COMMENT '抹零：抹掉角和分' AFTER `reduce_amount`,
  ADD COLUMN `discount_by` bigint NULL COMMENT '谁给的优惠' AFTER `wipe_zero`,
  ADD COLUMN `paid_amount` int NOT NULL DEFAULT 0 COMMENT '已经收到的钱，单位：分。等于所有"已收"的收款之和' AFTER `discount_by`,
  ADD COLUMN `pay_amount` int NULL COMMENT '结清时的应收，单位：分。结清之后才有' AFTER `paid_amount`;

CREATE TABLE IF NOT EXISTS `bar_payment` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `method` tinyint NOT NULL COMMENT '收款方式：1 微信 2 支付宝 3 现金 4 团购券',
  `amount` int NOT NULL COMMENT '金额，单位：分',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 等待支付 1 已收 2 已取消',
  `remark` varchar(200) NULL COMMENT '备注',
  `received_by` bigint NOT NULL COMMENT '谁收的钱',
  `paid_at` datetime NULL COMMENT '到账时间',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '收款';
