-- 整改 E：补老数据。每一句都"只补没补过的"，跑几遍结果都一样（第二遍改到 0 行）。
--
-- 为什么单独一个文件、联调时才放进 sql/bar/（照整改 A 的 018）：
--   050–052 跑完以后、新代码接上之前，老代码还会在本机库里记零散开销（不写 record_date）、存老的几分之几。
--   所以这个文件写好时先放在 sql/bar-later/（migrate-db.sh 只认 sql/bar/*.sql，放在那里不会被执行），
--   联调时挪进 sql/bar/，restart-backend.sh 先停老后端、再跑它，前后写下的一起补上；正式上线时跟着 050–052 跑一次。
--
-- 直接写 SQL，不经过底座的"只看本店"和"已删除"过滤：所有店的老数据一起补（每一句只看自己这一行，不会串店）。

-- 1. 还存着的酒：余量换成最近的几成（75→80、67→70、33→30、25→30；50 本来就是整成，不动）。
--    只改 bar_wine，记录（bar_wine_log）里的老数照留，界面上照认"剩余约 3/4"这样的说法。
--    换完夹在 10 到 90 之间：开过的酒只有这九档。老代码只写得出 75、67、50、33、25，夹不夹结果一样；
--    万一有人用 SQL 写过 96、3 这种数，不夹会变成 100（像没开封）或 0（存着却是空瓶，取不了）。
UPDATE bar_wine SET remain = LEAST(90, GREATEST(10, ROUND(remain / 10) * 10))
 WHERE status = 0 AND remain NOT IN (0, 100) AND MOD(remain, 10) <> 0;

-- 2. 零散开销：补"哪个营业日动手记的"，按创建时间往前推 6 小时的日期（老数据的近似，早上 6 点切，
--    跟 BarBizDayService.CUT_HOUR 一致）。补记以前的那几笔，记的那天就是创建那天
UPDATE bar_ledger_expense SET record_date = DATE(create_time - INTERVAL 6 HOUR)
 WHERE record_date IS NULL;
