-- 第 1 批：订单（一桌从开台到结账是一张单）。这一步先只有"开台、撤台"，点的酒、收款在后面的脚本里加。

CREATE TABLE IF NOT EXISTS `bar_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `table_id` bigint NOT NULL COMMENT '哪张桌',
  `table_no` varchar(16) NOT NULL COMMENT '开台时的桌号（桌号以后改了，旧单上还是当时的）',
  `guests` int NOT NULL DEFAULT 1 COMMENT '人数',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 进行中 1 已结账 2 已撤台',
  `open_key` bigint NULL COMMENT '进行中时等于 table_id，结束后清空。配合唯一索引，保证一张桌同时只有一张进行中的单',
  `opened_by` bigint NOT NULL COMMENT '谁开的台',
  `opened_at` datetime NOT NULL COMMENT '开台时间',
  `closed_at` datetime NULL COMMENT '结账或撤台的时间',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_one_open_order_per_table` (`tenant_id`, `open_key`),
  KEY `idx_tenant_status` (`tenant_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '订单';
