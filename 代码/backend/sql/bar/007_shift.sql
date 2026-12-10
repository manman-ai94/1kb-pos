-- 第 1 批：交班。一家店同一时间只有一个进行中的班；这一班里发生的收款、退款、退单、赠送，按时间算在这一班下面。
-- 交班的那一刻把这一班的账算好、存下来（report），之后不再变。

CREATE TABLE IF NOT EXISTS `bar_shift` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 进行中 1 已交班',
  `open_key` tinyint NULL COMMENT '进行中时是 1，交班后清空。配合唯一索引，保证一家店同时只有一个进行中的班',
  `float_amount` int NOT NULL DEFAULT 0 COMMENT '备用金：开班时钱箱里的现金，单位：分',
  `auto_opened` bit(1) NOT NULL DEFAULT b'0' COMMENT '是不是系统自动开的班（没人点开班就开始营业了）',
  `opened_by` bigint NOT NULL COMMENT '谁开的班。自动开的记当时操作的那个人',
  `opened_at` datetime NOT NULL COMMENT '开班时间',
  `closed_by` bigint NULL COMMENT '谁交的班',
  `closed_at` datetime NULL COMMENT '交班时间',
  `cash_counted` int NULL COMMENT '交班时实际点出来的现金，单位：分',
  `received_amount` int NULL COMMENT '这一班的实收，单位：分。交班后才有',
  `cash_diff` int NULL COMMENT '现金差额 = 实点 − 应有，单位：分。交班后才有',
  `report` json NULL COMMENT '交班单：交班那一刻算好存下来的整张账',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_open` (`tenant_id`, `open_key`),
  KEY `idx_tenant_closed` (`tenant_id`, `closed_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '班次';

CREATE TABLE IF NOT EXISTS `bar_cash_expense` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `shift_id` bigint NOT NULL COMMENT '哪一班',
  `amount` int NOT NULL COMMENT '花了多少现金，单位：分',
  `note` varchar(50) NOT NULL COMMENT '花在什么上，比如买冰块',
  `spent_by` bigint NOT NULL COMMENT '谁记的',
  `spent_at` datetime NOT NULL COMMENT '什么时候',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_shift` (`tenant_id`, `shift_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '营业中临时花的现金';
