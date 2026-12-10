-- 整改简报以后（2026-12-01，用户定的第 5 件）：清台以后，单上没出品的轮次从吧台待办里拿掉，待办只算还占着桌的单（不改出品数）。
-- 例外：已结清没清台的桌上客人再点，旧单清台、在这张桌接一张新单（BarOrderService.takeOver）。客人还坐着，
-- 旧单上没出品的那几轮不能跟着消失：记下旧单接到了哪张新单，待办顺着它找到还占着桌的那一张就照算（BarOrderService.pendingOwners）。
-- 只加一栏，老数据不补（空着）：以前接过新单的旧单，没出品的轮次跟清了台的一样不再显示（用户定的"老单上的一起不再显示"）。

ALTER TABLE `bar_order`
  ADD COLUMN `next_order_id` bigint NULL COMMENT '已结清没清台的桌上再点、接了一张新单：接的是哪张。待办顺着它找到还占着桌的那一张' AFTER `merged_into`,
  ADD KEY `idx_tenant_next_order` (`tenant_id`, `next_order_id`);
