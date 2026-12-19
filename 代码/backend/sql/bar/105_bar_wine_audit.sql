-- 1.0.2 #5 存酒入库审核并入管理审批：bar_wine_setting 新增 audit_required（默认 0 兼容存量与老测试）；bar_wine 新增入库审核人/时间/备注字段（status=3 待入库审核，status=4 审核驳回）
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_setting' AND COLUMN_NAME = 'audit_required');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_wine_setting ADD COLUMN audit_required TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''是否开启存酒入库审核（0 关闭 1 开启）'' AFTER default_days', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

SET @c2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine' AND COLUMN_NAME = 'reviewer_id');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE bar_wine ADD COLUMN reviewer_id BIGINT NULL COMMENT ''入库审核人'' AFTER status', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @c3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine' AND COLUMN_NAME = 'reviewed_at');
SET @s3 := IF(@c3 = 0, 'ALTER TABLE bar_wine ADD COLUMN reviewed_at DATETIME NULL COMMENT ''入库审核时间'' AFTER reviewer_id', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

SET @c4 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine' AND COLUMN_NAME = 'audit_note');
SET @s4 := IF(@c4 = 0, 'ALTER TABLE bar_wine ADD COLUMN audit_note VARCHAR(120) NULL COMMENT ''入库审核备注'' AFTER reviewed_at', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;
