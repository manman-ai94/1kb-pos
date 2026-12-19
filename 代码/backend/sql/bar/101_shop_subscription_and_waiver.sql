-- 1.0.0 Batch 2（3A + 4C + 5A）：门店订阅授权、基础年费（最低¥2,000/年）、5天试用、¥99/月AI管家订阅、真实通道月流水达标免单（默认¥60,000/月，含扫码储值净额与跨月退款冲红）

-- 1. 平台级动态键值配置表（全局默认达标门槛、基础年费下限等，不按门店隔离）
CREATE TABLE IF NOT EXISTS `bar_platform_kv` (
  `k` varchar(64) NOT NULL COMMENT '配置键',
  `v` varchar(255) NOT NULL COMMENT '配置值',
  `remark` varchar(200) NULL COMMENT '说明',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`k`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '平台级全局商业参数';

INSERT IGNORE INTO `bar_platform_kv` (`k`, `v`, `remark`) VALUES
  ('waiver.monthly_threshold_fen', '6000000', '免次月99元AI订阅费的默认月真实通道净流水门槛（单位：分，默认60000元）'),
  ('base.min_annual_fee_fen', '200000', '基础收银软件最低年费（单位：分，不免，最低2000元/年）'),
  ('ai.monthly_fee_fen', '9900', 'AI管家与经营增值模块默认月订阅费（单位：分，99元/月）');

-- 2. 门店订阅与授权主表（一店一行，全时间统一对齐 06:00 营业日切点）
CREATE TABLE IF NOT EXISTS `bar_shop_sub` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `tenant_id` bigint NOT NULL COMMENT '门店租户ID',
  `plan_type` varchar(24) NOT NULL DEFAULT 'TRIAL_MONTHLY_WAIVE' COMMENT '销售模式：TRIAL_MONTHLY_WAIVE(年费+5天试用+99元/月或流水免单) / ANNUAL_BUYOUT(年费买断增值模块)',
  `base_annual_fee_fen` int NOT NULL DEFAULT 200000 COMMENT '基础收银年费（分，严禁低于200000）',
  `base_expire_at` datetime NULL COMMENT '基础收银软件到期时间（对齐06:00）',
  `trial_start_at` datetime NULL COMMENT '5天全功能试用开始时间',
  `trial_end_at` datetime NULL COMMENT '5天全功能试用到期时间（对齐06:00）',
  `ai_expire_at` datetime NULL COMMENT 'AI管家与增值模块有效期（对齐06:00，付费/达标免单/买断统一写入）',
  `ai_monthly_fee_fen` int NOT NULL DEFAULT 9900 COMMENT '月订阅费（分，默认9900）',
  `monthly_threshold_fen` int NULL COMMENT '单店免单月门槛覆写（分；NULL表示跟随平台全局默认6000000）',
  `grace_until_month` varchar(7) NULL COMMENT '新店注册当月不满整月顺延首个完整自然月观察期截止月(YYYY-MM)',
  `carry_refund_fen` bigint NOT NULL DEFAULT 0 COMMENT '跨月退款滚账冲红余额（分，<=0，扣减下月达标净流水）',
  `last_waiver_month` varchar(7) NULL COMMENT '最近已结算免单考核的月份(YYYY-MM)',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态：1 正常 2 停用',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `remark` varchar(200) NULL COMMENT '平台备注',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_id` (`tenant_id`),
  KEY `idx_status_plan` (`status`, `plan_type`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '门店商业订阅与试用授权表';

-- 3. 门店订阅账单与月度流水免单快照表
CREATE TABLE IF NOT EXISTS `bar_shop_sub_bill` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `tenant_id` bigint NOT NULL COMMENT '门店租户ID',
  `bill_no` varchar(40) NOT NULL COMMENT '账单号（S 开头随机串）',
  `billing_month` varchar(7) NOT NULL COMMENT '对应账期月份(YYYY-MM)',
  `kind` tinyint NOT NULL COMMENT '1 月度AI订阅 2 基础收银年费 3 年费买断增值包 4 达标自动免单',
  `amount_fen` int NOT NULL DEFAULT 0 COMMENT '应付/实付金额（分，免单为0）',
  `channel_order_net_fen` bigint NOT NULL DEFAULT 0 COMMENT '当月真实通道订单净实收（分）',
  `member_topup_net_fen` bigint NOT NULL DEFAULT 0 COMMENT '当月真实通道扫码储值净额（分）',
  `carry_in_fen` bigint NOT NULL DEFAULT 0 COMMENT '上月结转跨月退款冲红（分，<=0）',
  `effective_net_fen` bigint NOT NULL DEFAULT 0 COMMENT '有效考核净流水（分）',
  `threshold_fen` int NOT NULL DEFAULT 6000000 COMMENT '本次考核门槛（分）',
  `pay_status` tinyint NOT NULL DEFAULT 0 COMMENT '0 待支付 1 已支付 2 已达标免单 3 已取消',
  `pay_method` tinyint NOT NULL DEFAULT 0 COMMENT '0 未付 1 独立H5平台主商户扫码 2 平台对公人工补录 3 流水达标免单',
  `platform_pay_txn_no` varchar(64) NULL COMMENT '关联平台通道收款流水号（biz_scene=3）',
  `waiver_once` varchar(32) NULL COMMENT '月度考核幂等键（仅月度考核任务赋值 YYYY-MM，唯一约束防重复免单）',
  `period_start_at` datetime NULL COMMENT '授权生效起',
  `period_end_at` datetime NULL COMMENT '授权生效止（对齐06:00）',
  `paid_at` datetime NULL COMMENT '支付或免单生效时间',
  `remark` varchar(200) NULL COMMENT '备注',
  `request_id` varchar(64) NULL COMMENT '防重操作编号',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bill_no` (`bill_no`),
  UNIQUE KEY `uk_tenant_waiver_once` (`tenant_id`, `waiver_once`),
  UNIQUE KEY `uk_tenant_bill_req` (`tenant_id`, `request_id`),
  KEY `idx_tenant_month` (`tenant_id`, `billing_month`),
  KEY `idx_pay_txn_no` (`platform_pay_txn_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '门店订阅账单与达标免单快照表';

-- 4. bar_member_txn 增加 channel_txn_no 字段（真实支付通道扫码储值 biz_scene=2 关联，区分线下手工记账储值）
SET @mc1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND COLUMN_NAME = 'channel_txn_no');
SET @ms1 := IF(@mc1 = 0, 'ALTER TABLE bar_member_txn ADD COLUMN channel_txn_no varchar(64) NULL COMMENT ''真实支付通道扫码储值流水号(biz_scene=2)，线下手工记账为NULL'' AFTER request_id', 'SELECT 1');
PREPARE mp1 FROM @ms1; EXECUTE mp1; DEALLOCATE PREPARE mp1;

SET @mi1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_member_txn' AND INDEX_NAME = 'idx_channel_txn_no');
SET @msi1 := IF(@mi1 = 0, 'ALTER TABLE bar_member_txn ADD INDEX idx_channel_txn_no (tenant_id, channel_txn_no) USING BTREE', 'SELECT 1');
PREPARE mpi1 FROM @msi1; EXECUTE mpi1; DEALLOCATE PREPARE mpi1;
