-- 0.9.2 #3/#4：会员充值方案附赠「系统商品券」与统一验券/退品解锁撤充闭环
SET @has_gc := (
    SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bar_member_preset'
      AND COLUMN_NAME = 'gift_coupons'
);
SET @sql_gc := IF(
    @has_gc = 0,
    'ALTER TABLE bar_member_preset ADD COLUMN gift_coupons VARCHAR(2000) NULL COMMENT ''充值方案附赠商品券 JSON: [{productId,productName,quantity,validDays}]'' AFTER tag',
    'SELECT 1'
);
PREPARE stmt_gc FROM @sql_gc;
EXECUTE stmt_gc;
DEALLOCATE PREPARE stmt_gc;

CREATE TABLE IF NOT EXISTS bar_member_coupon (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '商品券编号',
    tenant_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
    card_id       BIGINT       NOT NULL COMMENT '会员卡编号',
    topup_txn_id  BIGINT       NOT NULL COMMENT '来源充值流水编号',
    phone         VARCHAR(20)  NOT NULL COMMENT '会员手机号',
    code          VARCHAR(32)  NOT NULL COMMENT '系统商品券核销码（1K开头）',
    product_id    BIGINT       NOT NULL COMMENT '关联商品编号',
    product_name  VARCHAR(64)  NOT NULL COMMENT '关联商品名称快照',
    quantity      INT          NOT NULL DEFAULT 1 COMMENT '本券可兑换数量',
    status        TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0可用 1已核销 2已作废(撤充)',
    expire_date   DATE         NULL COMMENT '到期营业日（NULL为长期有效）',
    used_order_id BIGINT       NULL COMMENT '核销落入的订单编号',
    used_item_id  BIGINT       NULL COMMENT '核销生成的订单明细编号（退品时用于解锁恢复）',
    used_at       DATETIME     NULL COMMENT '核销时间',
    used_by       BIGINT       NULL COMMENT '核销操作人',
    creator       VARCHAR(64)  NULL DEFAULT '' COMMENT '创建者',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updater       VARCHAR(64)  NULL DEFAULT '' COMMENT '更新者',
    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted       BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tenant_code (tenant_id, code),
    KEY idx_tenant_txn (tenant_id, topup_txn_id),
    KEY idx_tenant_phone (tenant_id, phone, status),
    KEY idx_tenant_item (tenant_id, used_item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='酒吧 - 会员充值赠送商品券';
