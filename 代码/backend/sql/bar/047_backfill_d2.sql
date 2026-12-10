-- 整改 D 核对后补的老数据。045 已经在本机库跑过（改它不会重跑），所以另起这一个；正式上线时跟着 040–046 跑一次。
-- 只补没补过的，跑几遍结果都一样。
-- 直接写 SQL，不经过底座的"只看本店"和"已删除"过滤：所有店的老数据一起补；JOIN 都带上"两边店铺编号相等"，照着写别的补数据脚本也不会串店。
-- 补老数据的脚本要在老后端停掉之后跑，免得补完的行又被老代码按老写法写回去：restart-backend.sh 先停老后端、再跑建表脚本、再起新的。

-- 1. 用着预设优惠、还没存样子的单，进行中、已结清的都补（045 第 4 步只补了进行中的）。
--    已结清的老单以后反结账、再加单退单时也按存下的样子重算，"谁能取消、换掉它"也按存下的岗位名单查。
--    补的是那条优惠现在的样子（用的那一刻是什么样已经查不到了）；删掉的优惠表里还在，照样取得到。
--    键名跟 BarOrderDO.PromoRule 的字段名一样
UPDATE bar_order o JOIN bar_promo p ON p.id = o.promo_id AND p.tenant_id = o.tenant_id
SET o.promo_rule = JSON_OBJECT('type', p.type, 'rate', p.rate, 'scope', p.scope, 'threshold', p.threshold,
                               'reduce', p.reduce, 'days', p.days, 'startTime', p.start_time, 'endTime', p.end_time,
                               'positionIds', p.position_ids)
WHERE o.promo_id IS NOT NULL AND o.promo_rule IS NULL;

-- 2. 按优惠送的赠送记录：优惠名用送的那一刻的。原因里写着"优惠：生日赠饮"（老代码就是这么写的），
--    045 第 2 步补的是优惠现在的名字，优惠后来改过名的会对不上。原因不是这样写的不动
UPDATE bar_order_adjust
SET promo_name = LEFT(TRIM(SUBSTRING(reason, 4)), 12)
WHERE type = 2 AND promo_id IS NOT NULL AND reason LIKE '优惠：_%'
  AND (promo_name IS NULL OR promo_name <> LEFT(TRIM(SUBSTRING(reason, 4)), 12));

-- 3. 退掉按优惠送的那杯的退单（from_gift = 1、ref_id 指向那条赠送）：抄上那条赠送的优惠名。
--    整改 B 时代的这种退单没有；D 写的照抄了赠送上存的名字，第 2 步改过名的跟着改。
--    今日订单、交班单的明细里这一行后面才写得出优惠名。退单记录不写 promo_id（用了几次从赠送记录数）
UPDATE bar_order_adjust v JOIN bar_order_adjust g ON g.id = v.ref_id AND g.tenant_id = v.tenant_id
SET v.promo_name = g.promo_name
WHERE v.type = 1 AND v.from_gift = b'1' AND g.promo_id IS NOT NULL AND g.promo_name IS NOT NULL
  AND (v.promo_name IS NULL OR v.promo_name <> g.promo_name);
