-- 0.7.2 Phase 3（2026-12-14）：
-- 1. 退品审批表 bar_void_request（#4/#5：无退品权限员工提交挂审「审」，有权限直接退「退」；挂审期间严格拦结账）
-- 2. bar_table.temp_reopen（#11/#12：占桌复台时自动生成的「桌台号-复1」隔离临时桌，结清清台后自动隐藏不污染日常桌台图）

CREATE TABLE IF NOT EXISTS `bar_void_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `order_id` bigint NOT NULL COMMENT '订单编号',
  `item_id` bigint NOT NULL COMMENT '订单明细编号',
  `quantity` int NOT NULL DEFAULT 1 COMMENT '申请退品份数',
  `reason` varchar(100) NOT NULL COMMENT '退品原因',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0 待审批(审) 1 已通过(退) 2 已驳回',
  `applicant_id` bigint NOT NULL COMMENT '申请人用户编号',
  `applied_at` datetime NOT NULL COMMENT '申请时间',
  `reviewer_id` bigint NULL DEFAULT NULL COMMENT '审核人用户编号',
  `reviewed_at` datetime NULL DEFAULT NULL COMMENT '审核时间',
  `review_note` varchar(100) NULL DEFAULT NULL COMMENT '审核备注',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_bar_void_req_order`(`tenant_id`, `order_id`, `status`) USING BTREE,
  INDEX `idx_bar_void_req_item`(`tenant_id`, `item_id`, `status`) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧退品审批申请';

ALTER TABLE `bar_table`
  ADD COLUMN `temp_reopen` tinyint NOT NULL DEFAULT 0 COMMENT '0.7.2 是否为占桌复台自动生成的临时桌台（结清清台后自动停用隐藏）' AFTER `sort`;
