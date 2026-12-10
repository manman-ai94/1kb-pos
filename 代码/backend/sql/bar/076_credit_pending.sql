-- 6.2（2026-12-10，Gemini 验收第 3 项）：签单没回款的单，不算单数、不算业绩和提成，回款那天才算。
-- 签单那一刻照旧记一条结清记录（今日订单里看得到这张单），但标上 credit_pending：按天、按班算单数、业绩、提成、优惠的地方都不看它。
-- 回款那天再记一条不带这个标记的结清记录（营业日、班次是回款那天的），从这一条起才算数。原来那条带标记的留着不动。
ALTER TABLE `bar_order_settle`
  ADD COLUMN `credit_pending` bit(1) NOT NULL DEFAULT b'0' COMMENT '签单那一刻记的、钱还没回来：不算单数、业绩、提成。回款时另记一条不带这个标记的' AFTER `min_diff`;
