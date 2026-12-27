-- 1.2.1：MCP 双向接入专属密钥表（bar_mcp_token）
-- 物理隔离于 Admin OAuth2 令牌与渠道分润代理表（bar_agent），仅存 SHA-256 令牌摘要，支持独立限权、配额、一键吊销与主动推送 Webhook。
-- 严格幂等可重入。

CREATE TABLE IF NOT EXISTS `bar_mcp_token` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键编号',
  `tenant_id` BIGINT NOT NULL DEFAULT 1 COMMENT '归属租户（1=平台超管总控；>1=具体门店）',
  `user_id` BIGINT NOT NULL COMMENT '绑定的后台用户编号（实时校验未停用且权限有效）',
  `name` VARCHAR(64) NOT NULL COMMENT '接入名称（如：Muse 私人助手）',
  `token_prefix` VARCHAR(32) NOT NULL COMMENT '脱敏展示前缀（如：1kb_mcp_a1b2...）',
  `token_hash` VARCHAR(64) NOT NULL COMMENT '令牌 SHA-256 十六进制摘要（绝不明文落库）',
  `scope` VARCHAR(16) NOT NULL DEFAULT 'shop' COMMENT '作用域：platform / shop',
  `risk_cap` VARCHAR(16) NOT NULL DEFAULT 'read' COMMENT '最高允许风险档位：read / medium / high / critical',
  `daily_quota` INT NOT NULL DEFAULT 500 COMMENT '单日调用配额上限（<=0 不限）',
  `webhook_url` VARCHAR(512) NULL COMMENT '主动汇报 HTTPS Webhook 回调地址（强防 SSRF）',
  `webhook_secret` VARCHAR(128) NULL COMMENT 'Webhook HMAC-SHA256 签名密钥',
  `webhook_events` VARCHAR(256) NULL COMMENT '订阅的主动推送事件主题（逗号分隔）',
  `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1=启用 2=已吊销',
  `last_used_at` DATETIME NULL COMMENT '最近一次 MCP 调用时间',
  `expires_at` DATETIME NULL COMMENT '令牌过期时间（NULL 表示长期有效）',
  `creator` VARCHAR(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` VARCHAR(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` BIT(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_token_hash` (`token_hash`),
  KEY `idx_tenant_status` (`tenant_id`, `status`),
  KEY `idx_user_status` (`user_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '1.2.1 MCP / 个人 Agent 双向接入专属令牌表';
