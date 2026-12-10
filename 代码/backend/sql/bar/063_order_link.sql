-- 6.2 终极重画（2026-12-09）：联台。两张在座的桌互相指着（朋友分坐两桌、最后一起结），各记各的单，结账时可以合在一起结。
-- 只记一栏"联着哪张单"。算不算数在读的时候看：两张单都还占着桌、而且互相指着才算；一边清了台、并走了、撤了，另一边的指针自动不算（不会有孤儿联台）。
ALTER TABLE `bar_order`
  ADD COLUMN `linked_order_id` bigint NULL COMMENT '联台：联着哪张单。两张单都占着桌、互相指着才算数' AFTER `next_order_id`,
  ADD KEY `idx_tenant_linked` (`tenant_id`, `linked_order_id`);
