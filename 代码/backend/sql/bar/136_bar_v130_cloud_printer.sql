-- 1.3.0 Slice 6A：云打印机中心（bar_printer + bar_print_job）
-- 支持芯烨云（xpyun）/ 汉印（hprt）/ 佳博云（gpcloud），58mm/80mm，4 大单据场景，按出品部门路由，幂等防重打
-- 严守 MySQL 8 INFORMATION_SCHEMA 幂等可重入写法
DROP PROCEDURE IF EXISTS bar_v130_slice6a_migrate;
DELIMITER //
CREATE PROCEDURE bar_v130_slice6a_migrate()
BEGIN
    -- 1) 新建云打印机配置表 bar_printer
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_printer') THEN
        CREATE TABLE bar_printer (
            id                   BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id            BIGINT        NOT NULL DEFAULT 0 COMMENT '租户编号',
            name                 VARCHAR(40)   NOT NULL COMMENT '打印机名称',
            enabled              TINYINT(1)    NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用',
            paper_width          TINYINT       NOT NULL DEFAULT 80 COMMENT '纸张规格：58 或 80（mm，默认80）',
            vendor               VARCHAR(24)   NOT NULL COMMENT '云厂商：xpyun(芯烨云) | hprt(汉印) | gpcloud(佳博云)',
            sn                   VARCHAR(64)   NOT NULL COMMENT '打印机机身编号 SN',
            secret_key           VARCHAR(128)  NULL DEFAULT '' COMMENT '打印机秘钥 KEY',
            copies               TINYINT       NOT NULL DEFAULT 1 COMMENT '单次打印份数（1~5，默认1）',
            scene_output         TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '场景-出品单（0关 1开）',
            scene_runner         TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '场景-传菜单（0关 1开）',
            scene_cashier        TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '场景-收银台单（0关 1开）',
            scene_wine           TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '场景-存取酒单（0关 1开）',
            output_dept_ids_json VARCHAR(1000) NULL COMMENT 'JSON数组：关联出品部门ID列表（仅scene_output=1生效；空=全出品兜底）',
            registered           TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '是否已在云端注册（0否 1是）',
            last_status          VARCHAR(24)   NULL DEFAULT '' COMMENT '最近通信状态：ok / mock / fail / offline',
            last_error           VARCHAR(255)  NULL DEFAULT '' COMMENT '最近通信错误说明',
            creator              VARCHAR(64)   NULL DEFAULT '',
            create_time          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater              VARCHAR(64)   NULL DEFAULT '',
            update_time          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted              BIT(1)        NOT NULL DEFAULT b'0',
            INDEX idx_bar_printer_tenant_enabled (tenant_id, enabled, deleted),
            INDEX idx_bar_printer_tenant_sn (tenant_id, vendor, sn, deleted)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.3.0 云打印机配置';
    END IF;

    -- 2) 新建云打印任务表 bar_print_job（唯一键 (tenant_id, request_id) 防重打）
    IF NOT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_print_job') THEN
        CREATE TABLE bar_print_job (
            id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
            tenant_id       BIGINT       NOT NULL DEFAULT 0 COMMENT '租户编号',
            printer_id      BIGINT       NOT NULL COMMENT '目标打印机ID',
            printer_name    VARCHAR(40)  NULL DEFAULT '' COMMENT '打印机名称快照',
            vendor          VARCHAR(24)  NULL DEFAULT '' COMMENT '云厂商快照',
            biz_type        VARCHAR(32)  NOT NULL COMMENT '业务单据类型：output_place/output_void/runner_place/runner_void/cashier_settle/cashier_gift/cashier_verify/cashier_shift/wine_store/wine_take/test',
            biz_id          BIGINT       NULL COMMENT '关联业务主键',
            request_id      VARCHAR(96)  NOT NULL COMMENT '幂等防重请求号',
            payload_json    MEDIUMTEXT   NULL COMMENT '打印内容快照JSON（含renderedText小票预览与结构化字段）',
            status          TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0待打 1成功 2失败',
            retry_count     INT          NOT NULL DEFAULT 0 COMMENT '失败重试次数',
            last_error      VARCHAR(255) NULL DEFAULT '' COMMENT '最近错误信息或回执说明',
            external_job_id VARCHAR(96)  NULL DEFAULT '' COMMENT '云厂商返回任务号（沙盒为MOCK-...）',
            creator         VARCHAR(64)  NULL DEFAULT '',
            create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
            updater         VARCHAR(64)  NULL DEFAULT '',
            update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
            deleted         BIT(1)       NOT NULL DEFAULT b'0',
            UNIQUE KEY uk_bar_print_job_req (tenant_id, request_id),
            INDEX idx_bar_print_job_printer_time (tenant_id, printer_id, create_time),
            INDEX idx_bar_print_job_status_time (tenant_id, status, create_time)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='1.3.0 云打印任务与幂等记录';
    END IF;
END //
DELIMITER ;

CALL bar_v130_slice6a_migrate();
DROP PROCEDURE IF EXISTS bar_v130_slice6a_migrate;
