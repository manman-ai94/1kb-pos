-- 6.2 终极重画（2026-12-09）：签单挂账。
-- 签单 ≠ 实收：客人（股东、协议单位、老板朋友）签了字先走，这张单照常结清，但签的这部分不算今天的实收、不进任何收款方式、不进结余；
-- 单独进"签单未回款"的账本，哪天回了款，哪天才按回款的方式（现金、微信、支付宝）算进实收。
-- 做法：签单不记收款（bar_payment 里只有真收到的钱），记在这张表里，单上记着签了多少（credit_amount）；
-- 回款时才在这张单上补一笔真的收款（营业日、班次是回款那天的），所有按收款算的数（实收、渠道、交班、记账）自然就对。
ALTER TABLE `bar_order`
  ADD COLUMN `credit_amount` int NOT NULL DEFAULT 0 COMMENT '签单还没回款的，单位：分。结清时算已经"收了"；回款以后转成真的收款' AFTER `refund_amount`;

CREATE TABLE IF NOT EXISTS `bar_credit_tab` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `table_no` varchar(32) NOT NULL DEFAULT '' COMMENT '签单时的桌号',
  `signer` varchar(32) NOT NULL COMMENT '谁签的（股东、协议单位、朋友的称呼）',
  `amount` int NOT NULL COMMENT '签了多少，单位：分',
  `note` varchar(100) NULL COMMENT '备注',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0 没回款 1 已回款 2 作废（这张单全退冲回了）',
  `signed_by` bigint NOT NULL COMMENT '哪个店员经手的',
  `signed_at` datetime NOT NULL COMMENT '几点签的',
  `shift_id` bigint NULL COMMENT '签单时的班',
  `biz_date` date NULL COMMENT '签单时的营业日',
  `repaid_payment_id` bigint NULL COMMENT '回款记成了哪一笔收款',
  `repaid_method` tinyint NULL COMMENT '回款的方式：1 微信 2 支付宝 3 现金',
  `repaid_by` bigint NULL COMMENT '谁收的回款',
  `repaid_at` datetime NULL COMMENT '几点回的款',
  `request_id` varchar(36) NULL COMMENT '操作编号（防重复）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_status` (`tenant_id`, `status`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '签单挂账的账本';
