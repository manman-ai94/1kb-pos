-- 0.7.0（阶段一）：开台备注与预订备注落库（多台手机实时同步，支持预订改信息与已开台编辑开台信息）
ALTER TABLE `bar_order`
  ADD COLUMN `remark` varchar(200) NULL COMMENT '开台备注' AFTER `customer_name`;

ALTER TABLE `bar_reservation`
  ADD COLUMN `remark` varchar(200) NULL COMMENT '预订备注' AFTER `min_spend`;
