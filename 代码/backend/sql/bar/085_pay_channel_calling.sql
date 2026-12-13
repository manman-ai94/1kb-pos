-- 0.6.9（2026-12-12）：支付通道流水加一栏"正在调通道，到几点为止"。规矩见 BarPayChannelService 开头"原路退款"。
-- 退款流水登记以后、调通道的这一小会儿，别人（另一个店员同时点、同一个人连点）不能再拿同一条流水去调通道：
-- 登记时写上"到几点为止"（现在往后 60 秒），调完清空。进程中途死了，过了这个点别人才能接手（带同一个退款流水号再问通道）。
-- 只是一个记号，不参加算钱。
ALTER TABLE `bar_pay_channel_txn`
  ADD COLUMN `calling_until` datetime NULL COMMENT '退款：正在调通道，到这个时刻之前别人不要再调；调完清空' AFTER `request_id`;
