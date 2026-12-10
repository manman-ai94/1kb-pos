-- 6.2 终极重画（2026-12-09）：客人扫码自己点单（先付后出）。
-- 空台上客人扫码点的第一单，系统替他开台：这张单标成"客人自己开的"，没有负责员工时桌台上显示"待认领"，店员认领以后业绩归他。
ALTER TABLE `bar_order`
  ADD COLUMN `self_opened` bit(1) NOT NULL DEFAULT b'0' COMMENT '客人扫码自己开的桌（还没人认领时桌台上显示待认领）' AFTER `sub_no`;
