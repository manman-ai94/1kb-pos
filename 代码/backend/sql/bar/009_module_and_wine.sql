-- 第 3 批第一步：模块开关的骨架，和第一个增值模块"存酒取酒"。

-- 每家店开了哪些增值模块。没有记录或 enabled 是 0，就是没开。现在只有平台能开关；老板自己付费开通放在第 5 批。
CREATE TABLE IF NOT EXISTS `bar_shop_module` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `module` varchar(20) NOT NULL COMMENT '模块：wine 存酒取酒、perf 业绩和提成、output 出品数量统计、ledger 记账、digest 每日小结、promo 预设优惠',
  `enabled` bit(1) NOT NULL DEFAULT b'0' COMMENT '开没开',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_module` (`tenant_id`, `module`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '店铺开通的增值模块';

-- 存酒：一瓶一条。没开封的存几瓶就是几条。
CREATE TABLE IF NOT EXISTS `bar_wine` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `customer_name` varchar(20) NOT NULL COMMENT '客人的称呼',
  `customer_phone` varchar(11) NOT NULL COMMENT '客人的手机号。只在存酒时才问',
  `product_id` bigint NULL COMMENT '酒单上的哪款。不在酒单上的酒这里是空',
  `product_name` varchar(64) NOT NULL COMMENT '酒名',
  `pic_url` varchar(512) NULL COMMENT '图片',
  `remain` int NOT NULL COMMENT '还剩多少，百分数：100 没开封，75、67、50、33、25 是大概剩四分之三、三分之二、一半、三分之一、四分之一，0 是取完了',
  `locker` varchar(20) NULL COMMENT '放在哪个酒柜格子',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 存着 1 已取完 2 已作废',
  `stored_by` bigint NOT NULL COMMENT '谁经手存的',
  `stored_at` datetime NOT NULL COMMENT '存入时间',
  `expire_at` date NOT NULL COMMENT '到期日（这一天还能取，过了这一天算过期）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_status_expire` (`tenant_id`, `status`, `expire_at`),
  KEY `idx_tenant_phone` (`tenant_id`, `customer_phone`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '存酒';

-- 存酒的记录：每次存、取、延期、作废都记一条，只增不改。
CREATE TABLE IF NOT EXISTS `bar_wine_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `wine_id` bigint NOT NULL COMMENT '哪一瓶',
  `type` tinyint NOT NULL COMMENT '类型：1 存入 2 取酒 3 延期 4 作废',
  `remain_after` int NOT NULL COMMENT '做完之后还剩多少，百分数',
  `note` varchar(50) NULL COMMENT '补充：延期到哪天、为什么作废',
  `operated_by` bigint NOT NULL COMMENT '谁做的',
  `operated_at` datetime NOT NULL COMMENT '什么时候',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_wine` (`tenant_id`, `wine_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '存酒的存取记录';
