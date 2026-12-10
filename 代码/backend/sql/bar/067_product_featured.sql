-- 6.2 终极重画（2026-12-09）：老板看板"一键置顶推荐酒款"。置顶的酒在客人酒单里排最前、标"主理人推荐"。
ALTER TABLE `bar_product`
  ADD COLUMN `featured` bit(1) NOT NULL DEFAULT b'0' COMMENT '置顶到客人酒单（主理人推荐）' AFTER `is_new`;
