-- 第 4 批第二步：预设优惠（增值模块 promo）。

-- 老板预先建好的常用优惠。店员结账时点一下就用上，一张单只能用一条。
CREATE TABLE IF NOT EXISTS `bar_promo` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(12) NOT NULL COMMENT '名称，比如"欢乐时光"',
  `type` tinyint NOT NULL COMMENT '方式：1 打折 2 满减 3 送一杯指定的酒',
  `rate` int NULL COMMENT '打几折，百分数：80 是 8 折，88 是 8.8 折。只有打折用',
  `category_ids` json NULL COMMENT '打折只对哪几个分类的酒算。空着就是整单都打。只有打折用',
  `threshold` int NULL COMMENT '满多少，单位：分。只有满减用',
  `reduce` int NULL COMMENT '减多少，单位：分。只有满减用',
  `gift_product_id` bigint NULL COMMENT '送哪款酒。只有送酒用',
  `gift_product_name` varchar(64) NULL COMMENT '保存时那款酒的名字',
  `days` varchar(20) NULL COMMENT '星期几能用，比如 "1,2,3,4,7"（1 是周一，7 是周日）。空着就是每天',
  `start_time` char(5) NULL COMMENT '几点开始能用，比如 19:00。空着就是不限时段',
  `end_time` char(5) NULL COMMENT '几点结束。比开始早就是跨过半夜',
  `enabled` bit(1) NOT NULL DEFAULT b'1' COMMENT '启用着没有',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '预设优惠';

-- 一张单用了哪条预设优惠（打折、满减）。折扣和减免还是记在原来那两栏里，这里只多记是哪一条。
ALTER TABLE `bar_order`
  ADD COLUMN `promo_id` bigint NULL COMMENT '用了哪条预设优惠。手动打折的是空' AFTER `discount_by`,
  ADD COLUMN `promo_name` varchar(12) NULL COMMENT '用的时候那条优惠的名字' AFTER `promo_id`,
  ADD KEY `idx_tenant_promo` (`tenant_id`, `promo_id`);

-- 赠送是按哪条预设优惠送的（"送一杯指定的酒"那种）。手动赠送的是空。
ALTER TABLE `bar_order_adjust`
  ADD COLUMN `promo_id` bigint NULL COMMENT '按哪条预设优惠送的。手动赠送的是空' AFTER `shift_id`,
  ADD KEY `idx_tenant_promo` (`tenant_id`, `promo_id`);
