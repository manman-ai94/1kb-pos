-- 整改 C：补老数据。只补空的，跑几遍结果都一样。
--
-- 为什么单独一个文件、联调时才放进 sql/bar/（跟 018_backfill_a.sql 同一个道理）：
--   030–033 跑完以后、收券的新代码（/bar/pay/groupon）接上之前，老代码还会用 /bar/pay/pay 收 method = 4 的团购券，
--   写下的行没有团购那几栏。所以这个文件写好时先放在 sql/bar-later/（migrate-db.sh 只认 sql/bar/*.sql，放在那里不会被执行），
--   2026-12-01 联调时挪进了 sql/bar/，restart-backend.sh 在新代码起来之前跑了它一次；正式上线时跟着 030–033 跑一次。
--
-- 直接写 SQL，不经过底座的"只看本店"和"已删除"过滤：所有店的老数据一起补。

-- 以前记的团购券（一笔填一个金额）都算"手填、平台未记"。
-- 一分没退过的算还有效（以后能整张退）；退过一部分的（1e-20 那时允许）、退完了的，当成已经退过，不能再退。
-- 老的都没有券码，唯一索引管不着。
UPDATE bar_payment
   SET groupon_type = 3,
       coupon_active = CASE WHEN status = 1 AND refunded_amount = 0 THEN 1 ELSE NULL END
 WHERE method = 4 AND groupon_type IS NULL;
