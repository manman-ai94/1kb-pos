-- 1.2.0：门店软冻结标记（bar_shop_setting.frozen*）+ Apache Fesod 迁店导表幂等审计表（bar_excel_import_log，带 tenant_id）
-- 严格幂等可重入（MySQL 8 INFORMATION_SCHEMA 检查）

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'frozen');
SET @s := IF(@c = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN frozen BIT(1) NOT NULL DEFAULT b''0'' COMMENT ''平台软冻结：1=拦截门店业务写操作，放行只读查账与导出''', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'frozen_reason');
SET @s := IF(@c = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN frozen_reason VARCHAR(200) NULL COMMENT ''平台软冻结原因''', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'frozen_at');
SET @s := IF(@c = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN frozen_at DATETIME NULL COMMENT ''平台软冻结时间''', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'frozen_by');
SET @s := IF(@c = 0, 'ALTER TABLE bar_shop_setting ADD COLUMN frozen_by BIGINT NULL COMMENT ''执行软冻结的平台操作人编号''', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

CREATE TABLE IF NOT EXISTS `bar_excel_import_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键编号',
  `tenant_id` BIGINT NOT NULL DEFAULT 0 COMMENT '店铺编号',
  `biz_type` VARCHAR(24) NOT NULL COMMENT '导入业务类型：menu / member / wine',
  `request_id` VARCHAR(64) NOT NULL COMMENT '幂等操作编号',
  `request_hash` VARCHAR(64) NOT NULL COMMENT '导入载荷 SHA-256 摘要（防同 rid 错载荷重放）',
  `imported_count` INT NOT NULL DEFAULT 0 COMMENT '成功写入条数',
  `skipped_count` INT NOT NULL DEFAULT 0 COMMENT '同名/同号跳过条数',
  `summary_json` TEXT NULL COMMENT '导入结果摘要 JSON',
  `operator_id` BIGINT NULL COMMENT '操作人用户编号',
  `creator` VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_rid` (`tenant_id`, `request_id`),
  KEY `idx_tenant_biz_time` (`tenant_id`, `biz_type`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '1.2.0 Apache Fesod Excel 迁店导表幂等落库日志';
