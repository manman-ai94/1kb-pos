-- 整改 D：结清之后的退款，先选"按杯退"还是"按比例"。
-- 按杯退：勾了哪几杯记在 bar_refund_item（每样酒一条），业绩、提成只从点这几杯的人头上扣；出品数不变（退款只退钱）。
-- 按比例：只摊普通酒（团购套餐不参加），按每个人、每样酒还没被扣掉的摊（见 BarShareService）。
-- 结清前的退款（没结清、反结账中）是"收错了改回来"，不扣业绩、不分杯。

CREATE TABLE IF NOT EXISTS `bar_refund_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `refund_id` bigint NOT NULL COMMENT '哪一笔退款',
  `order_id` bigint NOT NULL COMMENT '哪张单',
  `settle_id` bigint NOT NULL COMMENT '从哪一次结清里退（跟 bar_refund.settle_id 一样）',
  `item_id` bigint NOT NULL COMMENT '哪样酒（订单明细的编号，只能是单点的酒）',
  `product_id` bigint NOT NULL COMMENT '当时是哪款酒',
  `product_name` varchar(64) NOT NULL COMMENT '当时的酒名',
  `ordered_by` bigint NULL COMMENT '谁点的（扣谁的业绩）。客人自助是空',
  `quantity` int NOT NULL COMMENT '勾了几杯',
  `amount` int NOT NULL COMMENT '这笔退款里摊到这样酒上的钱，单位：分。一笔退款的几条加起来正好等于退款金额',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_refund` (`tenant_id`, `refund_id`),
  KEY `idx_tenant_settle` (`tenant_id`, `settle_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '结清后的退款勾了哪几杯（只增不改）';

ALTER TABLE `bar_refund`
  ADD COLUMN `share_mode` tinyint NULL COMMENT '结清之后的退款怎么从业绩里扣：1 按杯（勾了哪几杯见 bar_refund_item） 2 按比例。结清前的退款和老数据是空（老数据当按比例）' AFTER `settle_id`;
