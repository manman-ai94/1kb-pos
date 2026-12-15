-- 0.9.0 Phase 4（2026-12-15 · 幂等可重入版）：
-- #11 老板看板自定义模块显隐配置（NULL=全部模块默认展示；JSON字符串数组=老板勾选的模块key列表）
SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bar_shop_setting' AND COLUMN_NAME = 'dashboard_cards') = 0,
  'ALTER TABLE `bar_shop_setting` ADD COLUMN `dashboard_cards` text NULL COMMENT ''0.9.0 #11 看板勾选显示的模块列表JSON（空=全部显示）'' AFTER `auto_clear_after_pay`', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
