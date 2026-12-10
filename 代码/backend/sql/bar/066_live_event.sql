-- 6.2 终极重画（2026-12-09）：顶部实时任务（客人扫码过来的事，店员在桌台页顶上看到、认领）。
-- kind：call 呼叫服务（加冰、纸巾……）、wine 申请取存酒、qr_known 熟桌扫码加单（只提示）、qr_empty 空台扫码开的桌（待认领）、gift 跨桌赠酒要送。
-- 要人跑腿的（call、wine、gift）点"我来送 / 我来取"认领，记下是谁；只提示的点"查看"就算看过。
CREATE TABLE IF NOT EXISTS `bar_live_event` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `kind` varchar(16) NOT NULL COMMENT 'call、wine、qr_known、qr_empty、gift',
  `table_no` varchar(32) NOT NULL DEFAULT '' COMMENT '哪张桌',
  `order_id` bigint NULL COMMENT '哪张单',
  `ref_id` bigint NULL COMMENT '相关的编号：wine 是哪一瓶存酒，qr_known 是哪一行明细',
  `title` varchar(100) NOT NULL COMMENT '第一行字',
  `sub` varchar(200) NULL COMMENT '第二行字',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '0 等人处理 1 处理了',
  `handled_by` bigint NULL COMMENT '谁认领、谁看的',
  `handled_at` datetime NULL COMMENT '几点',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_status` (`tenant_id`, `status`, `id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '顶部实时任务（客人扫码过来的事）';
