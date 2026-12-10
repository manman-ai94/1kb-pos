-- 整改 A：交班的留痕。
-- 1. 备用金、实点现金每改一次记一条，交班单上写明谁几点从多少改成多少。只增不改。
-- 2. 现金支出：人人能记、要选类别、只能删自己记的（店主除外）；删了不真删，划掉留痕。

CREATE TABLE IF NOT EXISTS `bar_shift_change_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `shift_id` bigint NOT NULL COMMENT '哪一班',
  `field` tinyint NOT NULL COMMENT '改的是什么：1 备用金 2 实点现金',
  `stage` tinyint NOT NULL COMMENT '什么时候改的：1 开班时（填的跟固定备用金不一样）2 营业中店主改 3 交班后店主改',
  `from_amount` int NOT NULL COMMENT '从多少，单位：分。开班那一行的"从"是固定备用金',
  `to_amount` int NOT NULL COMMENT '改成多少，单位：分',
  `changed_by` bigint NOT NULL COMMENT '谁改的',
  `changed_at` datetime NOT NULL COMMENT '几点改的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_shift` (`tenant_id`, `shift_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '备用金、实点现金的改动记录（只增不改）';

-- 现金支出的类别跟记账的零散开销同一套。老数据都算"其他"。
-- 删掉的不用底座的 deleted（那个一删就查不到了），记下谁几点删的，页面上划线显示，不算进应有现金。
ALTER TABLE `bar_cash_expense`
  ADD COLUMN `category` tinyint NOT NULL DEFAULT 4 COMMENT '类别：1 进货 2 冰块水果 3 维修 4 其他（跟记账的零散开销同一套）' AFTER `amount`,
  MODIFY COLUMN `note` varchar(50) NULL COMMENT '补一句说明，可以不填',
  ADD COLUMN `removed_by` bigint NULL COMMENT '谁删的。删了不真删，划掉留痕' AFTER `biz_date`,
  ADD COLUMN `removed_at` datetime NULL COMMENT '什么时候删的。没删的是空' AFTER `removed_by`;
