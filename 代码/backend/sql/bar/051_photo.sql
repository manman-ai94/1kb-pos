-- 整改 E：照片。核心的一张表，不属于哪个模块；现在只有存酒用（存、取、编辑时拍一张留底）。
-- 为什么不走底座的上传：本机底座的"主存储"是模板作者的七牛演示桶（客人的照片会落到第三方），
-- 底座的下载地址不用登录、不分店，同一天同名的文件还会互相顶掉，底座那三张文件表也不带店铺编号。
-- 所以照片存进我们自己的这张表（本机 MySQL，带店铺编号）：一张最多 4 MB，只收按内容认出来是 JPG、PNG、WEBP 的；
-- 看图的地址带 32 位随机串（不用登录，小程序、App 的图片组件发不了登录凭证），别家店拿不到也猜不出。
-- 备份靠数据库备份（backup-db.sh 按十六进制导出二进制，restore-check.sh 连照片内容一起比）。
-- 以后接正式图片存储（要花钱，先问用户）只改 BarPhotoService 一处。

CREATE TABLE IF NOT EXISTS `bar_photo` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `biz` varchar(20) NOT NULL COMMENT '用在哪：wine 存酒。以后小票留底等再加',
  `ref_id` bigint NULL COMMENT '挂在哪条记录上（存酒是 bar_wine_log 的编号）。传了没用上的是空；挂上以后不再变',
  `mime` varchar(30) NOT NULL COMMENT '类型：image/jpeg、image/png、image/webp（按文件内容认出来的，不信前端说的）',
  `size` int NOT NULL COMMENT '字节数',
  `content` mediumblob NOT NULL COMMENT '照片本身',
  `token` char(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '随机串（32 位十六进制），看图的地址里要带，对不上一律 404',
  `uploaded_by` bigint NOT NULL COMMENT '谁传的',
  `creator` varchar(64) NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '店铺编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant_ref` (`tenant_id`, `biz`, `ref_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '照片（存酒留底等）';
