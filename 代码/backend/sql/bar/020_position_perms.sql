-- 整改 B：岗位上能设的从 6 样变成 10 样。"看全店的数"拆成"看营业数"和"看账和提成"，
-- 再加"每班赠送上限""建优惠""后台管理"。

ALTER TABLE `bar_position`
  ADD COLUMN `gift_cap` int NULL COMMENT '每班最多送多少，单位：分。空着是不限（接口上用 giftLimited 表示限不限）。按原价算，每人各算各的，预设优惠送的不算' AFTER `can_gift`,
  ADD COLUMN `can_see_sales` bit(1) NOT NULL DEFAULT b'0' COMMENT '看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单' AFTER `can_shift`,
  ADD COLUMN `can_see_books` bit(1) NOT NULL DEFAULT b'0' COMMENT '看账和提成：记账、房租工资、全员的提成' AFTER `can_see_sales`,
  ADD COLUMN `can_promo` bit(1) NOT NULL DEFAULT b'0' COMMENT '建优惠：建、改、停用、删预设优惠，不能超过自己的权限' AFTER `can_see_books`,
  ADD COLUMN `can_admin` bit(1) NOT NULL DEFAULT b'0' COMMENT '后台管理：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限' AFTER `can_promo`,
  MODIFY COLUMN `can_see_shop` bit(1) NOT NULL DEFAULT b'0' COMMENT '已拆成 can_see_sales 和 can_see_books（2026-11-30），代码不再读写，收尾时删掉';

-- 原来开着"看全店的数"的，只开"看营业数"；"看账和提成"一律先关（房租工资和全员提成默认只给店主）
UPDATE `bar_position` SET `can_see_sales` = `can_see_shop`;

-- 叫"店长"的岗位，照新店自带的样子开上"后台管理"和"建优惠"（Claude 定）
UPDATE `bar_position` SET `can_admin` = b'1', `can_promo` = b'1' WHERE `name` = '店长' AND `deleted` = b'0';
