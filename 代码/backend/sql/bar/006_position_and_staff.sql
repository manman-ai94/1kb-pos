-- 第 1 批：岗位和权限、员工。
-- 岗位由每家店的老板自己定（店长、调酒师、服务员……），每个岗位能做什么由老板开关。店主不属于任何岗位，什么都能做。

CREATE TABLE IF NOT EXISTS `bar_position` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(20) NOT NULL COMMENT '岗位名',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `can_void` bit(1) NOT NULL DEFAULT b'0' COMMENT '能不能退单',
  `can_gift` bit(1) NOT NULL DEFAULT b'0' COMMENT '能不能赠送',
  `discount_floor` int NOT NULL DEFAULT 100 COMMENT '整单优惠最低能到几折，百分数：100 是不能优惠，90 是最多优惠到 9 折，10 是不限（系统最低就是 1 折）',
  `can_refund` bit(1) NOT NULL DEFAULT b'0' COMMENT '能不能退款',
  `can_shift` bit(1) NOT NULL DEFAULT b'0' COMMENT '能不能开班、交班、记现金支出',
  `can_see_shop` bit(1) NOT NULL DEFAULT b'0' COMMENT '能不能看全店的数（老板版的工作台）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '岗位和它的权限';

-- 员工的账号、名字、手机号、是否停用，都在底座的用户表里；这里只记"他是哪个岗位"。
CREATE TABLE IF NOT EXISTS `bar_staff` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `user_id` bigint NOT NULL COMMENT '底座用户表里的编号',
  `position_id` bigint NULL COMMENT '岗位。空着表示还没分岗位，这时候只能做最基本的事',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_user` (`tenant_id`, `user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '员工在哪个岗位';
