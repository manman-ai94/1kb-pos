-- 第 4 批第一步：记账（增值模块 ledger）。

-- 固定开销：房租、工资、水电、其他，每个月填一次，系统按这个月的天数平摊到每一天。
CREATE TABLE IF NOT EXISTS `bar_ledger_fixed` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `month` char(7) NOT NULL COMMENT '哪个月，形如 2026-11',
  `category` tinyint NOT NULL COMMENT '类别：1 房租 2 工资 3 水电 4 其他固定',
  `amount` int NOT NULL COMMENT '这个月一共多少，单位：分',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_month_category` (`tenant_id`, `month`, `category`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '固定开销（按月）';

-- 零散开销：进货、冰块水果、维修这些，随手记一笔。记在付钱的那一天。
CREATE TABLE IF NOT EXISTS `bar_ledger_expense` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `category` tinyint NOT NULL COMMENT '类别：1 进货 2 冰块水果 3 维修 4 其他',
  `amount` int NOT NULL COMMENT '花了多少，单位：分',
  `note` varchar(50) NULL COMMENT '补一句说明',
  `spent_at` datetime NOT NULL COMMENT '哪天花的（补记以前的，记成那天中午）',
  `spent_by` bigint NOT NULL COMMENT '谁记的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_spent` (`tenant_id`, `spent_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '零散开销';

-- 记账的设置：现在只有一样，支付手续费的费率。只有平台能填；等接通支付、费率定了再填，没填就是 0（不算手续费）。
CREATE TABLE IF NOT EXISTS `bar_ledger_setting` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `fee_rate_bp` int NOT NULL DEFAULT 0 COMMENT '扫码收款的手续费率，万分之几：38 就是 0.38%',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '记账的设置';
