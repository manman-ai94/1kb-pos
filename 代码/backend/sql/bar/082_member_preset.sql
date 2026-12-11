-- 0.6.6（2026-12-11，"更多 → 门店管理 → 提成与充卡档"）：会员充卡的快捷档位。金额一律是分。
-- 只是充值面板上的快捷按钮（点一下把本金、赠送填好），不改充值本身怎么算钱；规矩见 BarMemberPresetService。
-- 一家店最多 6 档（服务里管）；从没存过的店没有行，接口回默认四档（200、500、1000、2000 元，赠送 0）。
-- 店主保存是整表替换：老的几行标成删除、插新的几行，所以本金不设唯一键（"同一家店本金不重复"由服务在保存时查）。
CREATE TABLE IF NOT EXISTS `bar_member_preset` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `principal` int NOT NULL COMMENT '本金，单位：分（大于 0）',
  `gift` int NOT NULL DEFAULT 0 COMMENT '赠送，单位：分（0 是不送）',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会员充卡快捷档位';
