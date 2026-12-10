-- 6.2 终极重画（2026-12-10）：照 Gemini 原型对细节时补的两个记号。
-- 一轮点单是不是客人扫码自己点的：桌台详情里这一行的规格后面写"· 客人扫码"（原型就是这么写的）。
ALTER TABLE `bar_order_batch`
  ADD COLUMN `self_order` bit(1) NOT NULL DEFAULT b'0' COMMENT '客人扫码自己点的这一轮' AFTER `backfill`;
-- 桌台的默认低消（原型里包厢 V1 空着的时候写"低消 ¥2,000"，开台时默认带上，开台的人可以改）。单位：分，0 是没有。
ALTER TABLE `bar_table`
  ADD COLUMN `min_spend` int NOT NULL DEFAULT 0 COMMENT '默认低消，单位：分。0 是没有' AFTER `seats`;
