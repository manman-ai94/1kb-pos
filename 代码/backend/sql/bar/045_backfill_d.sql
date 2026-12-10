-- 整改 D：补老数据。只补没补过的，跑几遍结果都一样。
--
-- 为什么单独一个文件、联调时才放进 sql/bar/（跟 018_backfill_a.sql、034_backfill_c.sql 同一个道理）：
--   D0 跑完 040–044 到 D1–D3 写完之间，本机还跑着 A–C 的老代码，有人点预设优惠时还会把让的钱写进折扣、减免，
--   往 category_ids 里写；在 D0 就补的话，这几个钟头里新写的行就漏了。所以这个文件写好时先放在 sql/bar-later/，
--   2026-12-01 联调时挪进了 sql/bar/，restart-backend.sh 在新代码起来之前跑了它一次；正式上线时跟着 040–044 跑一次。
--   挪进来之前在本机库的副本上跑过三遍：第二、三遍每一句都改到 0 行，几张表的 CHECKSUM 不变。
--
-- 直接写 SQL，不经过底座的"只看本店"和"已删除"过滤：所有店的老数据一起补。
-- 核对后（同一天）给几处 JOIN 加上了"两边店铺编号相等"（编号本来就是本店的，结果不变；本机库跑的是加之前那一版，不会重跑）。
-- 第 4 步只补了进行中的单、第 2 步用的是优惠现在的名字、退掉按优惠送的那杯的退单没补名字：这三处在 047_backfill_d2.sql 里补齐。
--
-- 补完以后：
-- - 用过预设优惠（打折、满减）的单，折扣、减免变成 100、0，让的钱挪到 promo_off，应收不变；进行中的补上那条优惠的样子。
-- - 结清记录：预设优惠让的钱从"打折、减免"挪到"预设优惠"，五样加起来照样 = 合计 − 应收，业绩、提成一分不变。
-- - 老单每样酒的 promo_off 补不出来（SQL 做不了按比例分毫不差地摊），留 0：进行中的老单下一次加单、退单时按存下的样子重算，
--   没动过就结清的，结清时按"摊给每样收钱的普通酒"兜底（BarSettleService.record）。老的结清记录照原来的摊法（预设优惠摊给全桌）。
-- - 手动的打折、减免、抹零：老数据只知道最后动的人（discount_by），三个位置都记给他。manual_floor 留空（不自动降）。
-- - 老的退单都算"出品前退"、"退的是收钱的"，老的赠送没有"送了又退"的冲抵（分不出来）。

-- 1. 优惠的范围：category_ids 搬进 scope，带上分类名（删掉的分类表里还在，名字取得到）
UPDATE bar_promo p
JOIN (SELECT p2.id AS pid,
             JSON_ARRAYAGG(JSON_OBJECT('kind', 1, 'id', c.id, 'name', c.name)) AS s
      FROM bar_promo p2,
           JSON_TABLE(p2.category_ids, '$[*]' COLUMNS (cid BIGINT PATH '$')) j,
           bar_category c
      WHERE c.id = j.cid AND c.tenant_id = p2.tenant_id AND p2.scope IS NULL
      GROUP BY p2.id) x ON x.pid = p.id
SET p.scope = x.s
WHERE p.scope IS NULL;

-- 2. 按优惠送的赠送记录：记下当时的优惠名
UPDATE bar_order_adjust a JOIN bar_promo p ON p.id = a.promo_id AND p.tenant_id = a.tenant_id
SET a.promo_name = p.name
WHERE a.promo_id IS NOT NULL AND a.promo_name IS NULL;

-- 3. 用着预设优惠的单（进行中、已结清都算）：原来让的钱混在折扣、减免里，挪到 promo_off。只算单点部分 N = 合计 − 套餐部分（整改 C）。
--    promo_off 那一项必须写在最前面：MySQL 的 SET 从左往右算，后面的项看到的是前面改过的值
UPDATE bar_order
SET promo_off = LEAST(total_amount - groupon_amount,
                      (total_amount - groupon_amount)
                      - FLOOR(((total_amount - groupon_amount) * discount_rate + 50) / 100) + reduce_amount),
    promo_by = discount_by, discount_rate = 100, reduce_amount = 0
WHERE promo_id IS NOT NULL AND (discount_rate < 100 OR reduce_amount > 0);

-- 4. 进行中、用着预设优惠、还没存样子的单：补上那条优惠的样子（含能用的岗位；删掉的优惠表里还在，照样取得到）。
--    键名跟 BarOrderDO.PromoRule 的字段名一样
UPDATE bar_order o JOIN bar_promo p ON p.id = o.promo_id AND p.tenant_id = o.tenant_id
SET o.promo_rule = JSON_OBJECT('type', p.type, 'rate', p.rate, 'scope', p.scope, 'threshold', p.threshold,
                               'reduce', p.reduce, 'days', p.days, 'startTime', p.start_time, 'endTime', p.end_time,
                               'positionIds', p.position_ids)
WHERE o.status = 0 AND o.promo_id IS NOT NULL AND o.promo_rule IS NULL;

-- 5. 手动的：老数据只知道最后动的人，三个位置都记给他
UPDATE bar_order SET rate_by = discount_by WHERE promo_id IS NULL AND discount_rate < 100 AND rate_by IS NULL;
UPDATE bar_order SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_amount > 0 AND reduce_by IS NULL;
UPDATE bar_order SET wipe_by = discount_by WHERE wipe_zero = b'1' AND wipe_by IS NULL;

-- 6. 结清记录同样拆开（整改 A 的 018 补出来的、A–C 的代码写的，预设优惠让的钱都算进了 rate_off、reduce_off）。
--    反结账记录是结清记录的原样抄件，一起改，两边照样冲得平。promo_off 那一项同样写在最前面
UPDATE bar_order_settle
SET promo_off = rate_off + reduce_off, rate_off = 0, reduce_off = 0,
    discount_rate = 100, reduce_amount = 0, promo_by = discount_by
WHERE promo_id IS NOT NULL AND (rate_off > 0 OR reduce_off > 0);
UPDATE bar_order_settle SET rate_by = discount_by WHERE promo_id IS NULL AND rate_off > 0 AND rate_by IS NULL;
UPDATE bar_order_settle SET reduce_by = discount_by WHERE promo_id IS NULL AND reduce_off > 0 AND reduce_by IS NULL;
UPDATE bar_order_settle SET wipe_by = discount_by WHERE wipe_off > 0 AND wipe_by IS NULL;
