-- 1.0.12 Part B2（新增#5b）：桌台级商品规则表（桌台限制可见 / 开台必点 / 桌台限点）
-- 幂等可重放：支持单桌与批量多桌局部覆盖保存，严格多租户隔离

CREATE TABLE IF NOT EXISTS `bar_table_rule` (
    `id`                  BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `table_id`            BIGINT      NOT NULL                COMMENT '桌台编号（bar_table.id）',
    `visible_mode`        TINYINT     NOT NULL DEFAULT 0      COMMENT '商品可见模式：0不限 1仅所选可见(白名单) 2隐藏所选(黑名单)',
    `visible_product_ids` TEXT        NULL                    COMMENT '可见/隐藏商品ID列表 JSON 数组 [1,2]',
    `mandatory_items`     TEXT        NULL                    COMMENT '开台必点 JSON 数组 [{"productId":1,"byTable":true,"tableQty":1,"byGuest":false,"guestQty":1}]',
    `qty_limits`          TEXT        NULL                    COMMENT '桌台限点 JSON 数组 [{"productId":1,"maxQty":2}]',
    `creator`             VARCHAR(64)          DEFAULT ''     COMMENT '创建者',
    `create_time`         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             VARCHAR(64)          DEFAULT ''     COMMENT '更新者',
    `update_time`         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             BIT(1)      NOT NULL DEFAULT b'0'   COMMENT '是否删除',
    `tenant_id`           BIGINT      NOT NULL DEFAULT 0      COMMENT '租户编号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bar_table_rule_tenant_table` (`tenant_id`, `table_id`),
    KEY `idx_bar_table_rule_tenant` (`tenant_id`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧桌台商品规则（可见限制/开台必点/桌台限点）';
