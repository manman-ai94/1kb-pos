-- 整改 E（核对后补）：存酒、取酒的防重复改稳，照片防有人乱传。
-- 1. bar_wine.request_sig：存酒那一次请求的"签名"（除了操作编号以外填的每一样：酒、余量、几瓶、哪张单、客人（沿用的记沿用的哪一瓶，
--    现填的记填的称呼和手机号）、酒柜格子、存多久、照片，取 SHA-256 写成 64 位十六进制），同一次存的几瓶一样。
--    同一个操作编号又来了只跟它比：存进去那一刻就定下、以后不会变，存进去以后被取过、被店主改过，原样重发照样认得出；
--    比的时候也不用去读沿用来的那一瓶的完整手机号（以前要读，店员能拿"同一个编号换着手机号重发"去试号码）。
--    这一栏加上之前存的几瓶是空：同一个编号再来一律报"操作编号重复了"（只有本机的测试数据会碰上）。
-- 2. bar_wine_log.request_id：取酒时前端带的操作编号（防重复）。同一家店里一个编号只落下一条取酒记录：
--    回包丢了再点一次，后端认出取过了原样回成功，不会多取一次。存入、延期等别的记录是空，唯一索引不管空值。
-- 3. bar_photo：按"谁传的、挂没挂上、什么时候传的"查的索引（BarPhotoService 限一个人一天里传了没挂上的张数）。
-- 只改结构、不动数据。不用"AFTER 某一栏"，免得依赖别的步骤加的栏。

ALTER TABLE `bar_wine`
  ADD COLUMN `request_sig` char(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '存酒那一次请求的签名（SHA-256 十六进制），同一个操作编号再来只跟它比。加这一栏之前存的是空';

ALTER TABLE `bar_wine_log`
  ADD COLUMN `request_id` varchar(36) NULL COMMENT '取酒时前端带的操作编号（防重复）。别的记录是空',
  ADD UNIQUE KEY `uk_tenant_request` (`tenant_id`, `request_id`);

ALTER TABLE `bar_photo`
  ADD KEY `idx_tenant_uploader` (`tenant_id`, `uploaded_by`, `ref_id`, `create_time`);
