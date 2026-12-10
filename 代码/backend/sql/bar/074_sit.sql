-- 6.2（2026-12-10，Gemini 验收第 7 项）：搭台的低消按整桌算。
-- 同一张桌上搭台的几张单是"同一拨"：记同一个 sit_id（就是主单的编号）。第一次搭台时才写，没搭过台的单是空。
-- 低消看这一拨所有单加起来的消费（已经结清离桌的子单也算）；没达标时，差的那一截补在最后结的那一张上。
ALTER TABLE `bar_order`
  ADD COLUMN `sit_id` bigint NULL COMMENT '搭台：同一拨的几张单记同一个编号（主单的编号）。没搭过台是空' AFTER `sub_no`,
  ADD KEY `idx_tenant_sit` (`tenant_id`, `sit_id`);
