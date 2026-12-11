-- 0.6.7（2026-12-11，真店开业四块）。金额一律是分；新表都带店铺编号。

-- 1. 酒品"是否可存酒"：只是酒单上的一个标记（门店管理里勾），这一轮不改存酒流程的任何校验。老的酒都是 0
ALTER TABLE `bar_product`
  ADD COLUMN `can_store` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否可存酒（只是标记，存酒流程不看它）' AFTER `featured`;

-- 2. 充卡档位的短标（"最划算"这种，最多 6 个字，可空）
ALTER TABLE `bar_member_preset`
  ADD COLUMN `tag` varchar(16) NULL COMMENT '短标，最多 6 个字；没有是空' AFTER `gift`;

-- 3. 常用签单人白名单：签单挂账时快捷点选的名字。只是名单，签单本身照旧可以手打不在名单里的名字。
--    同店不重名：在用的一行 active_key 是 0，删掉的那一行改成自己的编号（删了以后同一个名字还能再加）
CREATE TABLE IF NOT EXISTS `bar_credit_signer` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(32) NOT NULL COMMENT '签单人的名字（1 到 16 个字）',
  `active_key` bigint NOT NULL DEFAULT 0 COMMENT '在用的是 0；删掉的是这一行自己的编号（让出名字）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_name` (`tenant_id`, `name`, `active_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '常用签单人白名单';

-- 4. 开台例送：一家店一条规则。开台时命中（规则开着、酒在售、桌子的区域符合）就自动送这款酒
CREATE TABLE IF NOT EXISTS `bar_open_gift_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `enabled` bit(1) NOT NULL DEFAULT b'0' COMMENT '开没开',
  `product_id` bigint NULL COMMENT '送哪款酒',
  `quantity` int NOT NULL DEFAULT 1 COMMENT '送几份（1 到 20）',
  `area_ids` varchar(1000) NULL COMMENT '只在这些区域的桌送（JSON 数组）；空数组是全店',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '开台例送规则';

-- 5. 订单明细上标出"开台例送"的那一行：单价 0、整行都算送的（gift_quantity = quantity），所以不带钱；
--    靠这个标记跟员工手动送的分开（不占谁的赠送额度、不进赠送的统计），撤台时随单清掉
ALTER TABLE `bar_order_item`
  ADD COLUMN `open_gift` bit(1) NOT NULL DEFAULT b'0' COMMENT '开台例送的那一行（店里的规则送的，不是哪个员工送的）' AFTER `cross_note`;
