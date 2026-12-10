-- 第 3 批第二步：业绩和提成（增值模块 perf）。

-- 提成规则。每保存一次就新增一条，旧的不改不删：一张单按它结清那一刻生效的那一版规则算提成，
-- 所以改规则只影响之后结的单，已经算给店员的提成不会变。
CREATE TABLE IF NOT EXISTS `bar_commission_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `rate_bp` int NOT NULL DEFAULT 0 COMMENT '全店统一比例，万分之几：500 就是 5%，可以是 0',
  `products` json NOT NULL COMMENT '指定酒款每卖一份提多少：[{productId, name, amount}]，amount 单位是分。在这里的酒款不再按比例算',
  `effective_from` datetime NOT NULL COMMENT '从什么时候起生效：这个时刻和之后结清的单按这一版算',
  `saved_by` bigint NOT NULL COMMENT '谁保存的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_effective` (`tenant_id`, `effective_from`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '提成规则（每次保存一版）';
