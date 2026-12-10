-- 第 1 批：酒单（分类、商品）和桌台（区域、桌台）
-- 规矩：每张业务表都带 tenant_id（店铺编号）；金额按"分"存整数。

CREATE TABLE IF NOT EXISTS `bar_category` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(32) NOT NULL COMMENT '分类名',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '酒单分类';

CREATE TABLE IF NOT EXISTS `bar_product` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `category_id` bigint NOT NULL COMMENT '分类编号',
  `name` varchar(64) NOT NULL COMMENT '名称',
  `en_name` varchar(64) NULL COMMENT '英文名',
  `pic_url` varchar(512) NULL COMMENT '图片地址',
  `price` int NOT NULL COMMENT '售价，单位：分',
  `cost_price` int NULL COMMENT '进价，单位：分',
  `specs` json NULL COMMENT '规格',
  `flavor` varchar(64) NULL COMMENT '口味的一句话',
  `tone` tinyint NULL COMMENT '口味圆点的颜色',
  `strength` tinyint NULL COMMENT '酒感 1 到 5',
  `sweetness` tinyint NULL COMMENT '甜度 1 到 5',
  `freshness` tinyint NULL COMMENT '清爽 1 到 5',
  `is_new` bit(1) NOT NULL DEFAULT b'0' COMMENT '是不是新品',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 在售 1 沽清 2 下架',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_category` (`tenant_id`, `category_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '商品';

CREATE TABLE IF NOT EXISTS `bar_area` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(32) NOT NULL COMMENT '区域名',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '区域';

CREATE TABLE IF NOT EXISTS `bar_table` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `area_id` bigint NOT NULL COMMENT '所在区域',
  `no` varchar(16) NOT NULL COMMENT '桌号',
  `seats` int NOT NULL DEFAULT 2 COMMENT '座位数',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 启用 1 停用',
  `qr_token` varchar(32) NOT NULL COMMENT '桌码里带的随机串',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_area` (`tenant_id`, `area_id`),
  UNIQUE KEY `uk_qr_token` (`qr_token`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '桌台';
