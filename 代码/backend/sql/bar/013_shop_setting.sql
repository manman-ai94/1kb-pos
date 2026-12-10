-- 整改 A：门店设置。核心的一张表，不属于任何增值模块（交班是免费的核心，关掉记账也得能用）。
-- 每家店最多一行。这一行平时不存在也没关系：读的时候没有就当默认值（备用金 0、岗位没补过）；
-- 只有店主保存设置、第一次补岗位时才插这一行，收银的事务里从来不插。

CREATE TABLE IF NOT EXISTS `bar_shop_setting` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `float_amount` int NOT NULL DEFAULT 0 COMMENT '固定备用金，单位：分。自动开班直接用它；手动开班时先填好它',
  `positions_seeded` bit(1) NOT NULL DEFAULT b'0' COMMENT '新店自带的三个岗位补过没有。只补一次，店主删光了不再补回来',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '门店设置（每家店一行）';
