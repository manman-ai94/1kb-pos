-- 体验环境建库时用：底座的建库脚本（ruoyi-vue-pro.sql）自带一批演示数据，里面的账号密码、密钥都是公开的。
-- 这个文件在后端第一次启动之前跑一次，把它们清掉。只在刚导入的空库上跑（init-db.sh 调它），不要在用着的库上跑。
-- 平台管理员（admin）的密码不在这里改：后端起来以后由 setup-tiyan.mjs 走底座自己的改密码接口换成随机的，那时候外面还进不来。
-- 对应 代码/说明.md "上线之前必须做的事"里库这一头的几条。

-- 1. 平台那一条：底座里叫"芋道源码"，改成"平台"；联系人、手机号、网址是模板作者的，清掉
UPDATE system_tenant SET name = '平台', contact_name = '平台', contact_mobile = '', websites = '' WHERE id = 1;

-- 2. 示例店铺、示例套餐：都删掉（"店铺"套餐由 setup-tiyan.mjs 建）
DELETE FROM system_tenant WHERE id <> 1;
DELETE FROM system_tenant_package;

-- 3. 示例账号：底座带了 28 个，密码是公开的，其中好几个是超级管理员。只留 admin（编号 1）
DELETE FROM system_user_role WHERE user_id <> 1;
DELETE FROM system_user_post WHERE user_id <> 1;
DELETE FROM system_users WHERE id <> 1;
UPDATE system_users SET nickname = '平台管理员', email = '', mobile = '', remark = NULL WHERE id = 1;

-- 4. 自助注册关掉；底座"新建用户的初始密码"是公开的默认值，换成随机的（我们建账号的接口不用它）
UPDATE infra_config SET value = 'false' WHERE config_key = 'system.user.register-enabled';
UPDATE infra_config SET value = SUBSTRING(SHA2(RANDOM_BYTES(32), 256), 1, 16) WHERE config_key = 'system.user.init-password';

-- 5. 第三方应用（OAuth2 客户端）：只留底座登录要用的 default，它的口令是公开的默认值，换成随机的（登录、换凭证都不看这个口令）
DELETE FROM system_oauth2_client WHERE id <> 1;
UPDATE system_oauth2_client SET secret = SUBSTRING(SHA2(RANDOM_BYTES(32), 256), 1, 32) WHERE id = 1;

-- 6. 文件存储：底座默认用模板作者的七牛云演示空间，另外还带了一串云存储的示例密钥。只留"存在数据库里"那一条并设成默认
--    （存酒照片不走这里，走我们自己的 bar_photo）
DELETE FROM infra_file_config WHERE id <> 4;
UPDATE infra_file_config SET master = b'1' WHERE id = 4;

-- 7. 短信渠道、发信邮箱、第三方登录：示例的密钥清掉、渠道停用（短信登录、找回密码的接口本来就关着）
UPDATE system_sms_channel SET status = 1, api_key = '', api_secret = '', callback_url = NULL;
UPDATE system_mail_account SET password = '';
DELETE FROM system_social_client;
