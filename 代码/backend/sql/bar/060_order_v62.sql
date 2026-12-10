-- 6.2 终极重画（2026-12-09）：开台时指定负责员工、记熟客尾号；桌子"待买单"；一样酒"挂起、叫起、催单"。
-- 负责员工：这张桌的业绩归谁。有了它，这张单上之后点的每一样酒都记在他名下（不管是谁帮忙点的、客人自己扫码点的）；没有就照旧记在点单的人名下。
-- 熟客尾号：客人手机后 4 位和称呼，开台时填，桌台上写"林先生 · 第 3 次来"（第几次按这个尾号结清过的单数加一）。
ALTER TABLE `bar_order`
  ADD COLUMN `staff_id` bigint NULL COMMENT '负责员工：这张桌的业绩归谁。空着就是谁点的归谁' AFTER `opened_by`,
  ADD COLUMN `customer_tail` varchar(4) NULL COMMENT '熟客手机尾号（4 位）' AFTER `staff_id`,
  ADD COLUMN `customer_name` varchar(32) NULL COMMENT '熟客称呼' AFTER `customer_tail`,
  ADD COLUMN `precheck` bit(1) NOT NULL DEFAULT b'0' COMMENT '待买单：客人叫了买单、还没付' AFTER `customer_name`,
  ADD KEY `idx_tenant_tail` (`tenant_id`, `customer_tail`);

ALTER TABLE `bar_order_item`
  ADD COLUMN `held` bit(1) NOT NULL DEFAULT b'0' COMMENT '挂起：先下单、晚点再叫吧台做（叫起以后是 0）' AFTER `ordered_by`,
  ADD COLUMN `rushed_at` datetime NULL COMMENT '催单的时间。没催过是空' AFTER `held`;
