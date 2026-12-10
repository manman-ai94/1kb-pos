-- 整改 E：存酒。
-- 1. 每一瓶多记几样：从哪张单上存的（结账页、已结清的桌上点"存酒"）、那张单的桌号、最近一张照片、
--    取酒时手机号连着报错几次（到 5 次店员取不了）、存酒时的操作编号和"这一次存的第几瓶"（防重复）。
-- 2. 余量改成"大概剩几成"：100 没开封，10、20……90 是剩几成，0 是取完。老数据里的 75、67、33、25（几分之几）
--    在 bar-later/053_backfill_e.sql 里换成最近的几成（联调时才挪进来），记录里的老数照留。
-- 3. 记录多两种：5 编辑（店主改资料、改余量）、6 撤销取酒；取酒记录多存"取之前还剩多少"，撤销时照它回。
-- 4. 存酒模块的设置：新存的酒默认存几天（店主在店铺后台设）。每家店最多一行，只在店主保存时插；
--    读的时候不插（平台进店只能看），没有这一行就按 90 天算（BarWineService.defaultDays）。
-- 只改结构、不动数据。不用"AFTER 某一栏"，免得依赖别的步骤加的栏。

ALTER TABLE `bar_wine`
  ADD COLUMN `order_id` bigint NULL COMMENT '从哪张单上存的（结账页、已结清的桌上点的"存酒"）。从存酒页直接存的是空',
  ADD COLUMN `table_no` varchar(20) NULL COMMENT '那张单当时的桌号，详情里写"A3 · 11-29"。不是从单上存的是空',
  ADD COLUMN `photo_url` varchar(255) NULL COMMENT '最近一张照片的地址（列表、详情用）。没拍过是空',
  ADD COLUMN `phone_miss` tinyint NOT NULL DEFAULT 0 COMMENT '取酒时手机号连着报错几次。报对了、店主改了手机号就清零；到 5 次店员取不了，要店主来',
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '存酒时前端带的操作编号（防重复）。同一次存几瓶，几瓶是同一个编号',
  ADD COLUMN `bottle_no` smallint NULL COMMENT '同一次存的第几瓶，从 1 起（跟操作编号一起防重复）',
  MODIFY COLUMN `remain` int NOT NULL COMMENT '还剩多少，百分数：100 没开封；10、20……90 是大概剩几成；0 是取完。整改 E 之前的老数据里有 75、67、33、25（大概剩几分之几），记录里还留着',
  ADD KEY `idx_tenant_order` (`tenant_id`, `order_id`, `product_id`),
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`, `bottle_no`);

ALTER TABLE `bar_wine_log`
  ADD COLUMN `photo_url` varchar(255) NULL COMMENT '这一次拍的照片。没拍是空',
  ADD COLUMN `undone_by` bigint NULL COMMENT '取酒记录：这次取酒被谁撤销了。没撤销是空',
  ADD COLUMN `undone_at` datetime NULL COMMENT '取酒记录：什么时候撤销的。没撤销是空',
  ADD COLUMN `remain_before` tinyint NULL COMMENT '取酒记录：取之前还剩多少，百分数。撤销时照它回；整改 E 之前的老记录是空（用前一条记录的"做完还剩多少"）',
  MODIFY COLUMN `type` tinyint NOT NULL COMMENT '类型：1 存入 2 取酒 3 延期 4 作废 5 编辑 6 撤销取酒',
  MODIFY COLUMN `note` varchar(200) NULL COMMENT '补充：延期到哪天、为什么作废、编辑改了哪几样（手机号只写尾号）、撤销的是哪一次取酒';

CREATE TABLE IF NOT EXISTS `bar_wine_setting` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `default_days` int NOT NULL DEFAULT 90 COMMENT '新存的酒默认存几天：30、60、90、180 选一个',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '存酒的设置（每家店一行）';
