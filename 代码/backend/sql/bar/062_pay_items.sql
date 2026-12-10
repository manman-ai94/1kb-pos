-- 6.2 终极重画（2026-12-09）：按品分账。几个人各付各的：勾几样酒先付掉，付过的留在桌上标"已付"，剩下的接着喝、接着结。
-- 钱的算法不变（应收 − 已收 = 还差），按品分账就是"收一笔正好等于这几样酒的钱"，另外把这几行标成已付给人看。
ALTER TABLE `bar_order_item`
  ADD COLUMN `paid_mark` bit(1) NOT NULL DEFAULT b'0' COMMENT '按品分账付过了（只是给人看的标记，钱照旧按整张单算）' AFTER `rushed_at`;
ALTER TABLE `bar_payment`
  ADD COLUMN `mark_items` varchar(500) NULL COMMENT '按品分账：这一笔付的是哪几行明细（编号，逗号隔开）。到账以后把这几行标成已付' AFTER `request_id`;
