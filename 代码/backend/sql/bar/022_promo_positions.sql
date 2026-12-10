-- 整改 B：每条预设优惠勾上哪些岗位能用。
-- 存具体的岗位编号，不存"空着 = 全部"：新加的岗位默认什么都没开（1f-29），不能一建出来就能点所有的优惠（Claude 定）。
-- 空着或 [] 是只有店主能用；没分岗位的人一律不能用；店主都能用。

ALTER TABLE `bar_promo`
  ADD COLUMN `position_ids` json NULL COMMENT '哪些岗位能用：存岗位编号。空着或 [] 是只有店主能用；没分岗位的人一律不能用；店主都能用。新加的岗位不会自动加进来' AFTER `enabled`;

-- 已经有的优惠：补成这家店当时所有的岗位（用户定的"新建时默认全部岗位都勾上"，老优惠照这个补）
UPDATE `bar_promo` p
SET p.`position_ids` = (
  SELECT COALESCE(JSON_ARRAYAGG(pos.`id`), JSON_ARRAY())
  FROM `bar_position` pos
  WHERE pos.`tenant_id` = p.`tenant_id` AND pos.`deleted` = b'0'
)
WHERE p.`deleted` = b'0';
