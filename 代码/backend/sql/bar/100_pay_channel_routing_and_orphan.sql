-- 1.0.0 Batch 1（2026-12-18）：支付自主可控底座（一店一特约号动态路由、流水路由快照、超时补偿查单、孤儿单原路退回）
-- 幂等可重入

-- 1. 门店支付通道动态路由表（跨租户全局路由表，需加入 yudao.tenant.ignore-tables，禁存明文密钥）
CREATE TABLE IF NOT EXISTS `bar_pay_merchant_route` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `tenant_id` bigint NOT NULL COMMENT '门店租户编号',
  `route_scene` tinyint NOT NULL DEFAULT 0 COMMENT '路由场景：0 全店默认 1 店员出码 2 客人小程序',
  `channel_code` varchar(24) NOT NULL COMMENT '通道编码：mock / real / agg_primary / agg_backup / mock_backup',
  `config_key` varchar(40) NOT NULL DEFAULT 'default' COMMENT '服务商配置组标识（指向环境变量密钥组，库里绝不存明文密钥）',
  `sub_mch_id` varchar(64) NULL COMMENT '一店一特约商户号（直清门店账户防二清；mock 通道可空）',
  `channel_app_id` varchar(64) NULL COMMENT '通道侧关联 AppID（可空）',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '状态：1 启用 0 停用',
  `version` int NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `remark` varchar(200) NULL COMMENT '备注（切通道原因/费率记录等）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_scene` (`tenant_id`, `route_scene`),
  KEY `idx_channel_sub_mch` (`channel_code`, `sub_mch_id`),
  KEY `idx_status` (`status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '门店支付通道动态路由（一店一特约商户号）';

-- 2. 拓宽 bar_pay_channel_txn.channel 并增量补齐快照/补偿/客人异步支付/孤儿退字段
ALTER TABLE `bar_pay_channel_txn`
  MODIFY COLUMN `channel` varchar(24) NOT NULL COMMENT '走的哪个通道：mock / real / agg_primary / agg_backup / mock_backup';

SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'config_key');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN config_key varchar(40) NOT NULL DEFAULT ''default'' COMMENT ''下单时锁定的服务商配置组快照'' AFTER channel', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @c2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'sub_mch_id');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN sub_mch_id varchar(64) NULL COMMENT ''下单时锁定的门店特约商户号快照（防切通道后历史单退不了款）'' AFTER config_key', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @c3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'biz_scene');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN biz_scene tinyint NOT NULL DEFAULT 1 COMMENT ''业务场景：1 订单收款 2 会员扫码储值 3 平台SaaS订阅'' AFTER sub_mch_id', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

SET @c4 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'next_query_at');
SET @s4 := IF(@c4 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN next_query_at datetime NULL COMMENT ''超时补偿Job下次主动查单时间'' AFTER calling_until', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

SET @c5 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'query_count');
SET @s5 := IF(@c5 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN query_count int NOT NULL DEFAULT 0 COMMENT ''超时补偿已主动查单次数'' AFTER next_query_at', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;

SET @c6 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'payer_openid_hash');
SET @s6 := IF(@c6 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN payer_openid_hash char(64) NULL COMMENT ''客人付款人 openid 的 SHA-256（防换人复用 prepay_id）'' AFTER query_count', 'SELECT 1');
PREPARE st6 FROM @s6; EXECUTE st6; DEALLOCATE PREPARE st6;

SET @c7 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'payload_expire_at');
SET @s7 := IF(@c7 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN payload_expire_at datetime NULL COMMENT ''拉起支付参数有效期（过期需重下）'' AFTER payer_openid_hash', 'SELECT 1');
PREPARE st7 FROM @s7; EXECUTE st7; DEALLOCATE PREPARE st7;

SET @c8 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'guest_meta');
SET @s8 := IF(@c8 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN guest_meta varchar(1024) NULL COMMENT ''客人真支付回调元数据（到账后再释放跨桌赠酒与顶部任务）'' AFTER payload_expire_at', 'ALTER TABLE bar_pay_channel_txn MODIFY COLUMN guest_meta varchar(1024) NULL COMMENT ''客人真支付回调元数据（到账后再释放跨桌赠酒与顶部任务）''');
PREPARE st8 FROM @s8; EXECUTE st8; DEALLOCATE PREPARE st8;

SET @c10 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'channel_app_id');
SET @s10 := IF(@c10 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN channel_app_id varchar(64) NULL COMMENT ''下单时锁定的通道侧 AppID 快照'' AFTER sub_mch_id', 'SELECT 1');
PREPARE st10 FROM @s10; EXECUTE st10; DEALLOCATE PREPARE st10;

SET @c9 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND COLUMN_NAME = 'orphan_refund_status');
SET @s9 := IF(@c9 = 0, 'ALTER TABLE bar_pay_channel_txn ADD COLUMN orphan_refund_status tinyint NOT NULL DEFAULT 0 COMMENT ''孤儿单退款状态：0 未退 1 退款中 2 已原路退回'' AFTER guest_meta', 'SELECT 1');
PREPARE st9 FROM @s9; EXECUTE st9; DEALLOCATE PREPARE st9;

SET @i1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND INDEX_NAME = 'idx_pending_query');
SET @si1 := IF(@i1 = 0, 'ALTER TABLE bar_pay_channel_txn ADD INDEX idx_pending_query (kind, status, next_query_at) USING BTREE', 'SELECT 1');
PREPARE sti1 FROM @si1; EXECUTE sti1; DEALLOCATE PREPARE sti1;

SET @i2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_pay_channel_txn' AND INDEX_NAME = 'idx_tenant_biz_done');
SET @si2 := IF(@i2 = 0, 'ALTER TABLE bar_pay_channel_txn ADD INDEX idx_tenant_biz_done (tenant_id, biz_scene, status, done_at) USING BTREE', 'SELECT 1');
PREPARE sti2 FROM @si2; EXECUTE sti2; DEALLOCATE PREPARE sti2;
