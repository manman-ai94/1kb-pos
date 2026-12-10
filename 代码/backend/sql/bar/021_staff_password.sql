-- 整改 B：首次登录改密码。店主或管后台的人建账号、给别人重设密码以后置 1，员工自己改过密码以后清成 0。
-- 已经有的员工补 0，不逼着改（Claude 定）。

ALTER TABLE `bar_staff`
  ADD COLUMN `must_change_pwd` bit(1) NOT NULL DEFAULT b'0' COMMENT '下次登录先改密码：店主或店长建账号、重设密码后是 1，员工自己改过之后是 0' AFTER `position_id`;
