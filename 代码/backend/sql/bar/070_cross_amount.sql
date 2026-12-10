-- 6.2 终极重画（2026-12-09）：邻桌送的酒不算进受赠那一桌的低消进度（交接文档："受赠桌入 ¥0 邻桌赠饮行，不计入受赠桌低消"）。
-- 单上记下"邻桌送的酒一共多少钱"，算低消补差时先从合计里拿掉。
ALTER TABLE `bar_order`
  ADD COLUMN `cross_amount` int NOT NULL DEFAULT 0 COMMENT '邻桌送的酒一共多少钱（原价，分）。已经含在合计里；算低消时拿掉' AFTER `credit_amount`;
