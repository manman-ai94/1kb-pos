-- 1.0.6 Batch 2 (#7d) 岗位权限：查看全部存酒订单（幂等可重入，默认 1 兼容老店与既有测试）
-- 关闭（0）后，该岗位员工无法拉取全店存酒名单，仅可输入客人手机号/后4位精确查询（防私下导出客户资料）
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'can_view_all_wine');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_position ADD COLUMN can_view_all_wine TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''查看全部存酒订单（1 可看全店 0 仅按手机号查）'' AFTER can_audit_wine', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;
