-- 1.1.0 Batch 3：酒水进销存五件套全量闭环（商品管库存/预警/回收提成 + 库房/供应商/有符号余额/流水 + 11 前缀双审核单据 + 回收酒水闭环）
-- 100% MySQL 8 幂等可重入

DELIMITER $$

DROP PROCEDURE IF EXISTS bar_migrate_v110_b3 $$
CREATE PROCEDURE bar_migrate_v110_b3()
BEGIN
    DECLARE v_added_manage_stock INT DEFAULT 0;

    -- 1. bar_product 扩展：manage_stock / stock_warn_qty / recycle_comm_fen
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'manage_stock'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN manage_stock TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.1.0 是否管库存（1=是 0=否；0时库存与出入库/盘点不可见）';
        SET v_added_manage_stock = 1;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'stock_warn_qty'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN stock_warn_qty INT NULL COMMENT '1.1.0 库存预警阈值（基准单位，空=不预警）';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_product' AND COLUMN_NAME = 'recycle_comm_fen'
    ) THEN
        ALTER TABLE bar_product
            ADD COLUMN recycle_comm_fen INT NOT NULL DEFAULT 0 COMMENT '1.1.0 单瓶回收酒水提成（分）';
    END IF;

    -- 1.1.0 Batch 3 Helium P1-12：下单时固化 SKU unit_ratio 快照，防日结 XS 因 SKU 改删错扣
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_item' AND COLUMN_NAME = 'unit_ratio'
    ) THEN
        ALTER TABLE bar_order_item
            ADD COLUMN unit_ratio INT NOT NULL DEFAULT 1 COMMENT '1.1.0 下单时SKU与基准单位换算倍率快照';
    END IF;

    -- 1.1.0 Batch 3 Helium P0-1：结清/反结账记录固化库存快照 JSON（跨班反结账重结自动精准冲回，绝不双扣）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_order_settle' AND COLUMN_NAME = 'stock_snapshot_json'
    ) THEN
        ALTER TABLE bar_order_settle
            ADD COLUMN stock_snapshot_json TEXT NULL COMMENT '1.1.0 结清/反结账时管库存酒水净基准数量快照JSON';
    END IF;

    -- 1.1.0 Batch 3 L3 P1-1：存酒表固化存入时刻是否开启「存酒自动入库」快照，确保日结 CJ(+1)、取酒 QJ(-1)、撤销取酒 UQJ(+1) 严格对称不双扣
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine' AND COLUMN_NAME = 'auto_stock_in'
    ) THEN
        ALTER TABLE bar_wine
            ADD COLUMN auto_stock_in TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1.1.0 存入时是否开启存酒自动入库快照（1=走CJ/QJ/UQJ对称闭环，0=不进出库存）';
    END IF;

    -- 首次新增 manage_stock 列时，按商品类型与分类名称一次性智能回填（酒水默认1，小吃/果盘/店内套餐/团购/其他默认0）
    IF v_added_manage_stock = 1 THEN
        UPDATE bar_product p
        LEFT JOIN bar_category c ON p.category_id = c.id AND c.tenant_id = p.tenant_id
        SET p.manage_stock = CASE
            WHEN p.product_type = 1 THEN 0
            WHEN c.name IS NOT NULL AND c.name REGEXP '小吃|小食|果盘|拼盘|零食|炸物|烧烤|主食|甜品|套餐|团购|其他|其它|杂项|服务|香烟' THEN 0
            ELSE 1
        END
        WHERE p.deleted = b'0';
    END IF;

    -- 2. 库房表（每店静默预置 1 个「默认总库房」）
    CREATE TABLE IF NOT EXISTS bar_stock_warehouse (
        id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '库房编号',
        tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        name        VARCHAR(32)  NOT NULL COMMENT '库房名称',
        is_default  BIT(1)       NOT NULL DEFAULT b'0' COMMENT '是否默认库房',
        sort        INT          NOT NULL DEFAULT 1 COMMENT '排序',
        creator     VARCHAR(64)  NULL DEFAULT '',
        create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater     VARCHAR(64)  NULL DEFAULT '',
        update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted     BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bsw_tenant (tenant_id, deleted)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存库房';

    -- 3. 供应商表
    CREATE TABLE IF NOT EXISTS bar_stock_supplier (
        id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '供应商编号',
        tenant_id   BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        name        VARCHAR(64)  NOT NULL COMMENT '供应商名称',
        contact     VARCHAR(32)  NULL COMMENT '联系人',
        phone       VARCHAR(24)  NULL COMMENT '联系电话',
        remark      VARCHAR(200) NULL COMMENT '备注',
        sort        INT          NOT NULL DEFAULT 1 COMMENT '排序',
        creator     VARCHAR(64)  NULL DEFAULT '',
        create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater     VARCHAR(64)  NULL DEFAULT '',
        update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted     BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bss_tenant (tenant_id, deleted)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存供应商';

    -- 4. 库存余额表（有符号 BIGINT，允许负库存以便负库存一键查看）
    CREATE TABLE IF NOT EXISTS bar_stock_balance (
        id           BIGINT   NOT NULL AUTO_INCREMENT COMMENT '余额行编号',
        tenant_id    BIGINT   NOT NULL DEFAULT 0 COMMENT '租户编号',
        warehouse_id BIGINT   NOT NULL COMMENT '库房编号',
        product_id   BIGINT   NOT NULL COMMENT '商品编号',
        qty          BIGINT   NOT NULL DEFAULT 0 COMMENT '当前库存余额（基准单位，有符号允许负数）',
        avg_cost_fen INT      NOT NULL DEFAULT 0 COMMENT '移动加权平均成本（分/基准单位）',
        creator      VARCHAR(64) NULL DEFAULT '',
        create_time  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater      VARCHAR(64) NULL DEFAULT '',
        update_time  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted      BIT(1)   NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        UNIQUE KEY uk_bar_stock_bal (tenant_id, warehouse_id, product_id),
        KEY idx_bsb_prod (tenant_id, product_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存实时余额';

    -- 5. 库存单据主表（严格 11 种英文前缀：CG/TL/BY/HS/CJ/TH/BS/LY/XS/QJ/PD）
    CREATE TABLE IF NOT EXISTS bar_stock_doc (
        id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '单据编号',
        tenant_id        BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        doc_no           VARCHAR(32)  NOT NULL COMMENT '单号（严格前缀，同店唯一）',
        doc_type         VARCHAR(8)   NOT NULL COMMENT '单据类型：CG/TL/BY/HS/CJ/TH/BS/LY/XS/QJ/PD',
        direction        TINYINT      NOT NULL DEFAULT 1 COMMENT '方向：1入库 -1出库 0盘点',
        warehouse_id     BIGINT       NOT NULL COMMENT '库房编号',
        supplier_id      BIGINT       NULL COMMENT '供应商编号（采购/退货用）',
        supplier_name    VARCHAR(64)  NULL COMMENT '供应商名称快照',
        shift_id         BIGINT       NULL COMMENT '关联日结班次ID（仅 XS/CJ/日结HS 填，配合唯一键防重）',
        biz_date         DATE         NULL COMMENT '归属营业日',
        status           TINYINT      NOT NULL DEFAULT 0 COMMENT '0待审核 1已审核 2已作废',
        total_amount_fen BIGINT       NOT NULL DEFAULT 0 COMMENT '单据总金额（分）',
        remark           VARCHAR(255) NULL COMMENT '备注',
        request_id       VARCHAR(64)  NULL COMMENT '幂等请求号',
        created_by       BIGINT       NULL COMMENT '制单人',
        audited_by       BIGINT       NULL COMMENT '审核人',
        audited_at       DATETIME     NULL COMMENT '审核时间',
        canceled_by      BIGINT       NULL COMMENT '作废人',
        canceled_at      DATETIME     NULL COMMENT '作废时间',
        creator          VARCHAR(64)  NULL DEFAULT '',
        create_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater          VARCHAR(64)  NULL DEFAULT '',
        update_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted          BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        UNIQUE KEY uk_bsd_no (tenant_id, doc_no),
        UNIQUE KEY uk_bsd_req (tenant_id, request_id),
        UNIQUE KEY uk_bsd_shift_type (tenant_id, shift_id, doc_type),
        KEY idx_bsd_tenant_st (tenant_id, doc_type, status, id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存单据主表';

    -- 6. 库存单据明细表（多规格折算 base_qty = qty * unit_ratio）
    CREATE TABLE IF NOT EXISTS bar_stock_doc_item (
        id              BIGINT      NOT NULL AUTO_INCREMENT COMMENT '明细编号',
        tenant_id       BIGINT      NOT NULL DEFAULT 0 COMMENT '租户编号',
        doc_id          BIGINT      NOT NULL COMMENT '单据编号',
        product_id      BIGINT      NOT NULL COMMENT '商品编号',
        product_name    VARCHAR(64) NOT NULL COMMENT '商品名称快照',
        sku_id          BIGINT      NULL COMMENT '所选规格ID',
        unit_name       VARCHAR(16) NOT NULL DEFAULT '支' COMMENT '规格单位名',
        unit_ratio      INT         NOT NULL DEFAULT 1 COMMENT '与基准单位换算倍率',
        qty             BIGINT      NOT NULL DEFAULT 0 COMMENT '录入规格数量（PD为实盘基准数）',
        base_qty        BIGINT      NOT NULL DEFAULT 0 COMMENT '折算基准数量（qty * unit_ratio）',
        book_qty        BIGINT      NULL COMMENT '盘点审核时账面基准数（仅PD）',
        diff_qty        BIGINT      NULL COMMENT '盘点盈亏差量=base_qty-book_qty（仅PD）',
        unit_price_fen  INT         NOT NULL DEFAULT 0 COMMENT '规格单价（分）',
        total_price_fen BIGINT      NOT NULL DEFAULT 0 COMMENT '行总价（分）',
        before_avg_cost_fen INT     NULL COMMENT '1.1.0 CG审核前平均成本快照（反审精确还原）',
        creator         VARCHAR(64) NULL DEFAULT '',
        create_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater         VARCHAR(64) NULL DEFAULT '',
        update_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted         BIT(1)      NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bsdi_doc (tenant_id, doc_id),
        KEY idx_bsdi_prod (tenant_id, product_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存单据明细';

    -- 7. 库存变动流水表（商品详情穿透查「库存结余的由来」）
    CREATE TABLE IF NOT EXISTS bar_stock_ledger (
        id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '流水编号',
        tenant_id    BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        warehouse_id BIGINT       NOT NULL COMMENT '库房编号',
        product_id   BIGINT       NOT NULL COMMENT '商品编号',
        product_name VARCHAR(64)  NOT NULL COMMENT '商品名称快照',
        before_qty   BIGINT       NOT NULL COMMENT '变动前余额',
        delta_qty    BIGINT       NOT NULL COMMENT '变动量（正入负出）',
        after_qty    BIGINT       NOT NULL COMMENT '变动后余额',
        doc_id       BIGINT       NOT NULL COMMENT '来源单据ID',
        doc_no       VARCHAR(32)  NOT NULL COMMENT '来源单号',
        doc_type     VARCHAR(8)   NOT NULL COMMENT '单据类型',
        remark       VARCHAR(255) NULL COMMENT '变动说明',
        operator_id  BIGINT       NULL COMMENT '操作人ID',
        operated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '变动时间',
        creator      VARCHAR(64)  NULL DEFAULT '',
        create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater      VARCHAR(64)  NULL DEFAULT '',
        update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted      BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bsl_prod (tenant_id, product_id, operated_at, id),
        KEY idx_bsl_doc (tenant_id, doc_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧库存变动流水';

    -- 8. 回收酒水主表
    CREATE TABLE IF NOT EXISTS bar_wine_recycle (
        id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '回收单ID',
        tenant_id      BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        table_id       BIGINT       NULL COMMENT '关联桌台ID',
        table_no       VARCHAR(32)  NULL COMMENT '关联桌台号快照',
        order_id       BIGINT       NULL COMMENT '关联订单ID',
        staff_id       BIGINT       NOT NULL COMMENT '提交/提成归属员工ID',
        staff_name     VARCHAR(64)  NOT NULL COMMENT '员工姓名快照',
        status         TINYINT      NOT NULL DEFAULT 0 COMMENT '0待审核 1已审核 2已取消',
        total_comm_fen INT          NOT NULL DEFAULT 0 COMMENT '本单回收总提成（分）',
        remark         VARCHAR(255) NULL COMMENT '备注',
        request_id     VARCHAR(64)  NULL COMMENT '幂等请求号',
        audited_by     BIGINT       NULL COMMENT '审核人ID',
        audited_at     DATETIME     NULL COMMENT '审核时间',
        creator        VARCHAR(64)  NULL DEFAULT '',
        create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater        VARCHAR(64)  NULL DEFAULT '',
        update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted        BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        UNIQUE KEY uk_bwr_req (tenant_id, request_id),
        KEY idx_bwr_tenant_st (tenant_id, status, id),
        KEY idx_bwr_staff (tenant_id, staff_id, id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧回收酒水主表';

    -- 9. 回收酒水明细表（in_doc_id 加锁防手动与日结双重入库）
    CREATE TABLE IF NOT EXISTS bar_wine_recycle_item (
        id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '明细ID',
        tenant_id      BIGINT      NOT NULL DEFAULT 0 COMMENT '租户编号',
        recycle_id     BIGINT      NOT NULL COMMENT '回收单ID',
        product_id     BIGINT      NOT NULL COMMENT '商品ID',
        product_name   VARCHAR(64) NOT NULL COMMENT '商品名称快照',
        qty            INT         NOT NULL COMMENT '回收数量（基准单位）',
        comm_unit_fen  INT         NOT NULL DEFAULT 0 COMMENT '单瓶提成（分）',
        comm_total_fen INT         NOT NULL DEFAULT 0 COMMENT '行总提成（分）',
        in_doc_id      BIGINT      NULL COMMENT '已生成的HS回收入库单ID（非空代表已入库，绝不双入）',
        creator        VARCHAR(64) NULL DEFAULT '',
        create_time    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater        VARCHAR(64) NULL DEFAULT '',
        update_time    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted        BIT(1)      NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bwri_rec (tenant_id, recycle_id),
        KEY idx_bwri_indoc (tenant_id, in_doc_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧回收酒水明细';

    -- 10. 回收酒水操作日志表
    CREATE TABLE IF NOT EXISTS bar_wine_recycle_log (
        id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
        tenant_id     BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
        recycle_id    BIGINT       NOT NULL COMMENT '回收单ID',
        action        VARCHAR(24)  NOT NULL COMMENT 'SUBMIT/APPROVE/UNAPPROVE/CANCEL/STOCK_IN',
        operator_id   BIGINT       NULL COMMENT '操作人ID',
        operator_name VARCHAR(64)  NULL COMMENT '操作人姓名',
        note          VARCHAR(255) NULL COMMENT '操作说明',
        operated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
        creator       VARCHAR(64)  NULL DEFAULT '',
        create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
        updater       VARCHAR(64)  NULL DEFAULT '',
        update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
        deleted       BIT(1)       NOT NULL DEFAULT b'0',
        PRIMARY KEY (id),
        KEY idx_bwrl_rec (tenant_id, recycle_id, id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.1.0 酒吧回收酒水操作记录';

    -- 幂等补列（对已跑过旧版 126 的环境补加 before_avg_cost_fen）
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_stock_doc_item' AND COLUMN_NAME = 'before_avg_cost_fen'
    ) THEN
        ALTER TABLE bar_stock_doc_item
            ADD COLUMN before_avg_cost_fen INT NULL COMMENT '1.1.0 CG审核前平均成本快照（反审精确还原）';
    END IF;
END $$

CALL bar_migrate_v110_b3() $$
DROP PROCEDURE IF EXISTS bar_migrate_v110_b3 $$

DELIMITER ;
