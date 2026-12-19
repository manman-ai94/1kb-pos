-- 1.0.4 #3 (2A) 存酒入库审核下沉至「员工与岗位」独立岗位权限（幂等可重入，向后兼容存量岗位与旧测试）
-- 1) can_store_wine_direct：1=存酒免审直入柜（默认 1 兼容老店），0=该岗位存酒须进「管理审批 → 存酒」审核
SET @c1 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'can_store_wine_direct');
SET @s1 := IF(@c1 = 0, 'ALTER TABLE bar_position ADD COLUMN can_store_wine_direct TINYINT(1) NOT NULL DEFAULT 1 COMMENT ''存酒免审直入柜（1 直入柜 0 须审核）'' AFTER can_cash', 'SELECT 1');
PREPARE st1 FROM @s1; EXECUTE st1; DEALLOCATE PREPARE st1;

-- 2) can_audit_wine：1=可在「管理审批 → 存酒」审核他人存酒入库（首次加列时为已有 can_admin=1 的老店长岗位自动回填 1，重复执行绝不覆写后续人工配置）
SET @c2 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_position' AND COLUMN_NAME = 'can_audit_wine');
SET @s2 := IF(@c2 = 0, 'ALTER TABLE bar_position ADD COLUMN can_audit_wine TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''存酒入库审批（1 可审核他人存酒 0 不可）'' AFTER can_store_wine_direct', 'SELECT 1');
PREPARE st2 FROM @s2; EXECUTE st2; DEALLOCATE PREPARE st2;

SET @s3 := IF(@c2 = 0, 'UPDATE bar_position SET can_audit_wine = 1 WHERE can_admin = 1 AND deleted = 0', 'SELECT 1');
PREPARE st3 FROM @s3; EXECUTE st3; DEALLOCATE PREPARE st3;

-- 3) 首次升级一次性迁移老门店全店开关 bar_wine_setting.audit_required = 1：
--    将其非审批岗位（can_audit_wine=0）迁移为 can_store_wine_direct=0，并清零旧全店开关，彻底消除“幽灵死锁”
SET @c3 := (SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_wine_setting' AND COLUMN_NAME = 'audit_required');
SET @s4 := IF(@c1 = 0 AND @c3 > 0, 'UPDATE bar_position p INNER JOIN bar_wine_setting s ON s.tenant_id = p.tenant_id AND s.deleted = 0 AND s.audit_required = 1 SET p.can_store_wine_direct = 0 WHERE p.deleted = 0 AND p.can_audit_wine = 0', 'SELECT 1');
PREPARE st4 FROM @s4; EXECUTE st4; DEALLOCATE PREPARE st4;

SET @s5 := IF(@c1 = 0 AND @c3 > 0, 'UPDATE bar_wine_setting SET audit_required = 0 WHERE deleted = 0 AND audit_required = 1', 'SELECT 1');
PREPARE st5 FROM @s5; EXECUTE st5; DEALLOCATE PREPARE st5;
