-- 6.2 终极重画（2026-12-09，用户定"全部按原型改"）：订单里原位改收款方式。
-- 手滑点错了现金、微信、支付宝，在订单详情里直接改，不用反结账；渠道实收和现金账跟着收款记录上的方式走，自然就改过来了。
-- 改一次记一行，只增不改，风控日志从这里读。
CREATE TABLE IF NOT EXISTS `bar_pay_method_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `payment_id` bigint NOT NULL COMMENT '哪一笔收款',
  `from_method` tinyint NOT NULL COMMENT '原来的方式：1 微信 2 支付宝 3 现金',
  `to_method` tinyint NOT NULL COMMENT '改成的方式：1 微信 2 支付宝 3 现金',
  `amount` int NOT NULL COMMENT '这一笔的金额，单位：分',
  `changed_by` bigint NOT NULL COMMENT '谁改的',
  `changed_at` datetime NOT NULL COMMENT '几点改的',
  `shift_id` bigint NULL COMMENT '改的时候是哪一班',
  `request_id` varchar(36) NULL COMMENT '操作编号（防重复）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '原位改收款方式的记录（只增不改）';
