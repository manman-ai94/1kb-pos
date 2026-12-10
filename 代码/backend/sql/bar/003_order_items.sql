-- 第 1 批：点单。一张单上分好几次下单（每次叫"一轮"），每一轮里有几样酒。
-- 金额一律按"分"存整数；酒的名字、价格在下单那一刻抄一份存在明细里，以后改酒单不影响旧单。

ALTER TABLE `bar_order`
  ADD COLUMN `total_amount` int NOT NULL DEFAULT 0 COMMENT '这张单的总金额，单位：分。等于所有明细金额之和' AFTER `guests`,
  ADD COLUMN `merged_into` bigint NULL COMMENT '并台时并到了哪张单' AFTER `closed_at`;

CREATE TABLE IF NOT EXISTS `bar_order_batch` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `batch_no` int NOT NULL COMMENT '这张单的第几轮',
  `remark` varchar(200) NULL COMMENT '备注',
  `item_count` int NOT NULL DEFAULT 0 COMMENT '这一轮一共几份',
  `amount` int NOT NULL DEFAULT 0 COMMENT '这一轮的金额，单位：分',
  `made` bit(1) NOT NULL DEFAULT b'0' COMMENT '出品了没有',
  `made_by` bigint NULL COMMENT '谁出的品',
  `made_at` datetime NULL COMMENT '出品时间',
  `ordered_by` bigint NOT NULL COMMENT '谁下的单',
  `ordered_at` datetime NOT NULL COMMENT '下单时间',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_made` (`tenant_id`, `made`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '订单的一轮下单';

CREATE TABLE IF NOT EXISTS `bar_order_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `batch_id` bigint NOT NULL COMMENT '哪一轮',
  `product_id` bigint NOT NULL COMMENT '哪款商品',
  `product_name` varchar(64) NOT NULL COMMENT '下单时的名称',
  `pic_url` varchar(512) NULL COMMENT '下单时的图片',
  `spec_text` varchar(200) NULL COMMENT '选的规格，给人看的，比如"少冰 · 添加利"',
  `specs` json NULL COMMENT '选的规格',
  `unit_price` int NOT NULL COMMENT '下单时的单价（含规格加价），单位：分',
  `quantity` int NOT NULL COMMENT '数量',
  `amount` int NOT NULL COMMENT '金额 = 单价 × 数量，单位：分',
  `ordered_by` bigint NOT NULL COMMENT '谁点的。业绩记在这个人名下',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_order` (`tenant_id`, `order_id`),
  KEY `idx_tenant_batch` (`tenant_id`, `batch_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '订单明细';
