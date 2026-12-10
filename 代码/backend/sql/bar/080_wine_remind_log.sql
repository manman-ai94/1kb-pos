-- 0.6.0-Batch1（2026-12-10）：存酒到期唤醒。记下哪一天联系过哪位客人（打电话、发短信、复制话术），
-- 联系过的 3 天之内归到"已唤醒"、不再催（防打扰）。规矩见 BarWineWakeService。
CREATE TABLE IF NOT EXISTS `bar_wine_remind_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `phone` varchar(11) NOT NULL COMMENT '客人的手机号（存酒上留的）',
  `channel` tinyint NOT NULL COMMENT '怎么联系的：1 打电话 2 发短信 3 复制话术',
  `wine_count` int NOT NULL DEFAULT 0 COMMENT '当时这位客人名下快到期、已过期的有几瓶',
  `reminded_by` bigint NULL COMMENT '谁联系的',
  `reminded_at` datetime NOT NULL COMMENT '几点',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_phone` (`tenant_id`, `phone`, `reminded_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '存酒到期唤醒记录';
