-- 0.6.8（2026-12-12）：支付通道流水。真支付通道（合作方的接口）的适配层用，规矩见 BarPayChannelService 开头。
-- 一行是"本系统跟支付通道之间的一笔往来"：kind 1 是一笔收款在通道那边下的单，kind 2 是一笔原路退款。
-- 只记对账要用的东西（流水号、金额、状态、通知来了几次、最近一次通知原文的摘要），不记通知原文、不记任何密钥。
-- 钱照旧只认 bar_payment、bar_refund：这张表不参加任何算钱，删掉它不影响应收、实收、业绩。
CREATE TABLE IF NOT EXISTS `bar_pay_channel_txn` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `kind` tinyint NOT NULL COMMENT '1 收款 2 退款',
  `txn_no` varchar(40) NOT NULL COMMENT '本系统流水号（给通道当商户单号）：收款是支付流水号 P 开头，退款是退款流水号 R 开头。随机串，全平台不重复',
  `pay_txn_no` varchar(40) NULL COMMENT '退款：原来那笔收款的支付流水号',
  `channel` varchar(16) NOT NULL COMMENT '走的哪个通道：mock 模拟、real 真通道',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `payment_id` bigint NOT NULL COMMENT '单上的哪一笔收款（bar_payment）',
  `pay_once` bigint NULL COMMENT '收款：等于 payment_id（一笔收款只有一条通道流水，靠唯一索引兜底）；退款是空',
  `refund_id` bigint NULL COMMENT '退款：本地记上的那一笔退款（bar_refund）；还没记上是空',
  `amount` int NOT NULL COMMENT '金额，单位：分',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '收款：0 等通道到账 1 已到账并入账 2 通道说关了或失败 3 通道到账了但本地入不了账（待人工）；退款：10 已登记等通道 11 通道已退等本地记账 12 本地已记账 13 通道没退成',
  `channel_trade_no` varchar(64) NULL COMMENT '通道那边的流水号（到账通知、退款回包里带的）',
  `payload` varchar(2000) NULL COMMENT '收款：下单时通道回的、给前端拉起支付用的参数（JSON）',
  `request_id` varchar(64) NULL COMMENT '退款：店员这次退款的操作编号（查同一次重试用）',
  `notify_count` int NOT NULL DEFAULT 0 COMMENT '验签通过的到账通知来了几次',
  `last_notify_at` datetime NULL COMMENT '最近一次通知几点来的',
  `last_notify_digest` char(64) NULL COMMENT '最近一次通知原文的 SHA-256（只留摘要，不留原文）',
  `note` varchar(200) NULL COMMENT '最近一次被拒、出异常的原因（金额不符、本地已取消……）',
  `done_at` datetime NULL COMMENT '到账入账、退款了结的时间',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_txn_no` (`txn_no`),
  UNIQUE KEY `uk_tenant_pay_once` (`tenant_id`, `pay_once`),
  KEY `idx_tenant_payment` (`tenant_id`, `payment_id`, `kind`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_status` (`tenant_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '支付通道流水';
