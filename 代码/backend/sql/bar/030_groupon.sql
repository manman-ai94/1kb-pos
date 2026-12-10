-- 整改 C：团购项目。老板在店铺后台（酒单页的"团购"）建好，点单页点套餐、结账页"团购核销"记券时选。
-- 两种：套餐（平台上卖的"双人特调 99 元"，到店换几杯酒）和代金券（"58 代 100"：客人花 58 买、到店抵 100）。
-- 每一条只属于一个平台；同一个套餐在美团、抖音都卖的，建两条。团购是免费核心，不属于任何增值模块。
-- 停用：点单页、结账面板里都选不到，已经点在单上的套餐照常收券、结清。删除：标记删除，旧单、旧收款上抄着名字，照样显示。

CREATE TABLE IF NOT EXISTS `bar_groupon` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `platform` tinyint NOT NULL COMMENT '平台：1 美团（含大众点评） 2 抖音',
  `type` tinyint NOT NULL COMMENT '类型：1 套餐 2 代金券。建好以后不能改',
  `name` varchar(16) NOT NULL COMMENT '名称，比如"双人特调"。同一个平台里不重名',
  `price` int NOT NULL COMMENT '套餐：团购价；代金券：售价（客人买券花的钱）。单位：分',
  `face` int NULL COMMENT '代金券的券面（一张能抵多少），单位：分。套餐是空',
  `contents` json NULL COMMENT '套餐里有什么，一行一组：[{qty, productIds:[…], names:[…], specs:[{group, option}]}]。productIds 只有一款就是固定的，几款就是任选；names 是保存时的酒名；specs 只有固定的那一组能填，空就是默认规格。代金券是空',
  `enabled` bit(1) NOT NULL DEFAULT b'1' COMMENT '启用着没有',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '团购项目（套餐、代金券）';
