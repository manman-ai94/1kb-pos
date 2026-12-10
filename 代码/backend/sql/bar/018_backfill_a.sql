-- 整改 A：补老数据。每一句都"只补空的"，跑几遍结果都一样。
--
-- 为什么单独一个文件、联调时才放进 sql/bar/：
--   013–017 跑完以后、新代码接上之前，老代码还会在本机库里收款、结清（比如手点演示店），写下的行没有营业日、没有结清记录。
--   所以这个文件写好时先放在 sql/bar-later/（migrate-db.sh 只认 sql/bar/*.sql，放在那里不会被执行），
--   2026-11-30 联调时挪进了 sql/bar/，restart-backend.sh 在新代码起来之前跑了它一次；正式上线时跟着 013–017 跑一次。
--
-- 直接写 SQL，不经过底座的"只看本店"和"已删除"过滤：所有店的老数据一起补。
-- 营业日的老规矩：那一刻往前推 6 小时的日期（跟 BarBizDayService.CUT_HOUR 一致）。

-- 1. 门店设置：以前建过岗位的店（含已删的岗位），记成"岗位补过了"，以后不会再自动补三个岗位
INSERT INTO bar_shop_setting (float_amount, positions_seeded, tenant_id)
SELECT 0, b'1', p.tenant_id
FROM bar_position p
WHERE NOT EXISTS (SELECT 1 FROM bar_shop_setting s WHERE s.tenant_id = p.tenant_id)
GROUP BY p.tenant_id;

-- 2. 班：营业日 = 开班那一刻往前推 6 小时的日期
UPDATE bar_shift SET biz_date = DATE(opened_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

-- 3. 有班次的跟着班；没班次的（1f 之前的老数据）按老规矩。收款只补已到账的
UPDATE bar_payment x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL AND x.status = 1;
UPDATE bar_payment SET biz_date = DATE(paid_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL AND status = 1;

UPDATE bar_refund x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL;
UPDATE bar_refund SET biz_date = DATE(refunded_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

UPDATE bar_order_adjust x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL;
UPDATE bar_order_adjust SET biz_date = DATE(operated_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

UPDATE bar_cash_expense x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL;
UPDATE bar_cash_expense SET biz_date = DATE(spent_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

-- 4. 每一轮下单、存酒记录原来没有班次：按"落在哪一班的开班到交班之间"补班次和营业日，对不上的按老规矩补营业日、班次留空。
--    这是老数据的近似，不影响以后。（有班次、没营业日的照理没有，有的话跟着那一班）
UPDATE bar_order_batch x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL;
UPDATE bar_order_batch x
JOIN bar_shift s ON s.tenant_id = x.tenant_id AND s.deleted = 0
  AND x.ordered_at >= s.opened_at AND (s.closed_at IS NULL OR x.ordered_at < s.closed_at)
SET x.shift_id = s.id, x.biz_date = s.biz_date
WHERE x.biz_date IS NULL AND x.shift_id IS NULL;
UPDATE bar_order_batch SET biz_date = DATE(ordered_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

UPDATE bar_wine_log x JOIN bar_shift s ON s.id = x.shift_id AND s.tenant_id = x.tenant_id
SET x.biz_date = s.biz_date
WHERE x.biz_date IS NULL;
UPDATE bar_wine_log x
JOIN bar_shift s ON s.tenant_id = x.tenant_id AND s.deleted = 0
  AND x.operated_at >= s.opened_at AND (s.closed_at IS NULL OR x.operated_at < s.closed_at)
SET x.shift_id = s.id, x.biz_date = s.biz_date
WHERE x.biz_date IS NULL AND x.shift_id IS NULL;
UPDATE bar_wine_log SET biz_date = DATE(operated_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

-- 5. 零散开销：补记的是那天中午，往前推 6 小时还是那一天
UPDATE bar_ledger_expense SET biz_date = DATE(spent_at - INTERVAL 6 HOUR) WHERE biz_date IS NULL;

-- 6. 老的已结清单都算已清台（以前收齐就空桌）。新代码结清了还占着桌的单 open_key 不是空，不会被误标
UPDATE bar_order SET cleared_at = closed_at WHERE status = 1 AND open_key IS NULL AND cleared_at IS NULL;

-- 7. 结清记录：每张已结账、还没有结清记录的单，照单上现在的样子补一条（老单结清后改不了，现在的就是当时的）。
--    打折让掉 = 合计 − 打折后；减免让掉 = 打折后 − 减免后；抹零让掉 = 减免后 − 应收（跟 BarPayService 的算法一致：先乘后加 50 再整除 100）。
--    提成规则按结清那一刻；班次、营业日跟着结清那一班，没班次的按老规矩；谁结清的不知道，留空。
INSERT INTO bar_order_settle (order_id, type, ref_id, table_no, guests, opened_by,
  total_amount, discount_rate, reduce_amount, wipe_zero, rate_off, reduce_off, wipe_off, pay_amount,
  discount_by, promo_id, promo_name, items, rule_at, shift_id, biz_date, operated_by, operated_at, tenant_id)
SELECT t.id, 1, NULL, t.table_no, t.guests, t.opened_by,
  t.total_amount, t.discount_rate, t.reduce_amount, t.wipe_zero,
  t.total_amount - t.after_rate, t.after_rate - t.after_reduce, t.after_reduce - t.pay, t.pay,
  t.discount_by, t.promo_id, t.promo_name,
  COALESCE((SELECT JSON_ARRAYAGG(JSON_OBJECT(
      'itemId', i.id, 'productId', i.product_id, 'productName', i.product_name, 'orderedBy', i.ordered_by,
      'chargeQty', i.quantity - i.void_quantity - i.gift_quantity,
      'amount', i.unit_price * (i.quantity - i.void_quantity - i.gift_quantity)))
    FROM bar_order_item i WHERE i.order_id = t.id AND i.deleted = 0), JSON_ARRAY()),
  t.closed_at, t.closed_shift_id, COALESCE(s.biz_date, DATE(t.closed_at - INTERVAL 6 HOUR)), NULL, t.closed_at, t.tenant_id
FROM (
  SELECT o.*, r.after_rate, r.after_reduce,
    COALESCE(o.pay_amount, IF(o.wipe_zero = b'1', r.after_reduce - r.after_reduce MOD 100, r.after_reduce)) AS pay
  FROM bar_order o
  JOIN (
    SELECT id AS rid,
      (total_amount * discount_rate + 50) DIV 100 AS after_rate,
      GREATEST(0, (total_amount * discount_rate + 50) DIV 100 - reduce_amount) AS after_reduce
    FROM bar_order WHERE status = 1
  ) r ON r.rid = o.id
  WHERE o.status = 1
    AND NOT EXISTS (SELECT 1 FROM bar_order_settle x WHERE x.order_id = o.id AND x.type = 1)
) t
LEFT JOIN bar_shift s ON s.id = t.closed_shift_id AND s.tenant_id = t.tenant_id;

-- 8. 结清之后才退的老退款，挂到那张单最后一条结清记录上
UPDATE bar_refund r
JOIN (SELECT order_id, MAX(id) AS last_id FROM bar_order_settle WHERE type = 1 GROUP BY order_id) s ON s.order_id = r.order_id
SET r.settle_id = s.last_id
WHERE r.after_settle = 1 AND r.settle_id IS NULL;
