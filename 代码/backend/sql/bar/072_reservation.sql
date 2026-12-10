-- 6.2 终极重画（2026-12-09，用户定"新建预订的入口放空台面板"）：预订锁台和定金。
-- 空台可以先锁给预订的客人：记下称呼、几位、几点到、收了多少定金（微信或支付宝，不收现金：现金进了钱箱要算进这一班的应有现金，先不做）。
-- 锁着的桌不能直接开台。三条出路：
--   到店开台：在这张桌开单，定金这时才记成这张单的一笔收款（实收算在到店那天），结账时自动抵掉；定金比消费多的，结清时把多的退回去。
--   退定金释台：只记一笔"退了"，钱原路退给客人（定金从头到尾没进过实收）。
--   爽约没收：定金记成一张只有钱、没有酒的单（实收算在没收那天），今日订单里看得到。
CREATE TABLE IF NOT EXISTS `bar_reservation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `table_id` bigint NOT NULL COMMENT '锁的哪张桌',
  `table_no` varchar(32) NOT NULL DEFAULT '' COMMENT '桌号',
  `open_key` bigint NULL COMMENT '锁着的时候等于 table_id，到店、取消以后清空。配合唯一索引，一张桌同时只锁一个预订',
  `name` varchar(32) NOT NULL COMMENT '客人称呼',
  `guests` int NOT NULL DEFAULT 2 COMMENT '几位',
  `arrive_time` varchar(5) NOT NULL DEFAULT '' COMMENT '预计几点到，形如 23:30',
  `deposit` int NOT NULL DEFAULT 0 COMMENT '定金，单位：分。0 是没收定金',
  `deposit_method` tinyint NULL COMMENT '定金怎么收的：1 微信 2 支付宝',
  `staff_id` bigint NULL COMMENT '负责员工（到店开台时带到单上）',
  `min_spend` int NOT NULL DEFAULT 0 COMMENT '低消（到店开台时带到单上），单位：分',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0 锁着 1 到店开台了 2 退定金释台了 3 爽约没收了',
  `order_id` bigint NULL COMMENT '到店开的那张单，或者没收定金记成的那张单',
  `payment_id` bigint NULL COMMENT '定金记成了哪一笔收款（到店、没收时才有）',
  `created_by` bigint NOT NULL COMMENT '谁接的预订',
  `handled_by` bigint NULL COMMENT '谁处理的（到店、退、没收）',
  `handled_at` datetime NULL COMMENT '几点处理的',
  `request_id` varchar(36) NULL COMMENT '操作编号（防重复）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_open` (`tenant_id`, `open_key`),
  UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`),
  KEY `idx_tenant_status` (`tenant_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '预订锁台';

ALTER TABLE `bar_order`
  ADD COLUMN `deposit_amount` int NOT NULL DEFAULT 0 COMMENT '预订定金带进来多少（已经记成这张单的一笔收款），单位：分' AFTER `cross_amount`,
  ADD COLUMN `reserve_kind` tinyint NOT NULL DEFAULT 0 COMMENT '0 普通的单 1 预订到店开的单 2 爽约没收定金记成的单（只有钱、没有酒）' AFTER `deposit_amount`;
