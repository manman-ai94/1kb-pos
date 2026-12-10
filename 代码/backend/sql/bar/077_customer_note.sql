-- 6.2（2026-12-10，Gemini 拍板）：熟客小抄。按手机尾号（4 位）记一位熟客的称呼和口味（"少糖 · 老冰球"这种），
-- 开台填尾号、桌台详情顶上、存酒黑卡上都带出来。不建单独的会员系统：只有尾号、称呼、一句口味。
CREATE TABLE IF NOT EXISTS `bar_customer_note` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `tail` char(4) NOT NULL COMMENT '手机尾号 4 位',
  `name` varchar(32) NOT NULL DEFAULT '' COMMENT '称呼',
  `pref` varchar(60) NOT NULL DEFAULT '' COMMENT '口味：快捷标签加手写的一句，用 · 连着',
  `noted_by` bigint NULL COMMENT '最后是谁记的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_tail` (`tenant_id`, `tail`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '熟客小抄';
