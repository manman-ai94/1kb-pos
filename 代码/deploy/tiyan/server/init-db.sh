#!/bin/bash
# 体验环境第一次建库，只跑一次：导入底座的建库脚本 → 清掉底座自带的演示账号和示例密钥 → 跑酒吧自己的建表脚本。
# 要在后端第一次启动之前跑。库里已经有表就不做（免得把用着的库冲掉）。在服务器的 /opt/1kb-pos 里：bash init-db.sh
set -euo pipefail
cd "$(dirname "$0")"
. ./lib.sh
need_db
n="$(Q "select count(*) from information_schema.tables where table_schema = database()")"
if [ "$n" != "0" ]; then echo "库里已经有 $n 张表了，不是空库，不做。" >&2; exit 1; fi
for f in sql/base/ruoyi-vue-pro.sql sql/base/quartz.sql clean-base.sql; do [ -f "$f" ] || { echo "缺文件：$f" >&2; exit 1; }; done
# 库的默认排序规则跟本机开发库对齐（utf8mb4_unicode_ci）：酒吧自己的表建的时候没写排序规则，跟着库走；底座的表自己写明了，也是这个
Q "ALTER DATABASE CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
echo "导入底座的建库脚本……"
RUN sql/base/ruoyi-vue-pro.sql
RUN sql/base/quartz.sql
echo "底座的表：$(Q "select count(*) from information_schema.tables where table_schema = database()") 张"
echo "清掉底座自带的演示账号和示例密钥……"
RUN clean-base.sql
bash ./migrate.sh
echo "—— 建完以后核对一下 ——"
echo "一共 $(Q "select count(*) from information_schema.tables where table_schema = database()") 张表，其中酒吧自己的 $(Q "select count(*) from information_schema.tables where table_schema = database() and table_name like 'bar\_%'") 张"
echo "店铺（应该只有平台）：$(Q "select group_concat(concat(id, ' ', name)) from system_tenant")"
echo "账号（应该只有 admin）：$(Q "select group_concat(concat(id, ' ', username, ' ', nickname)) from system_users")"
echo "套餐（应该是 0）：$(Q "select count(*) from system_tenant_package")"
echo "自助注册（应该是 false）：$(Q "select value from infra_config where config_key = 'system.user.register-enabled'")"
echo "第三方应用（应该只有 default）：$(Q "select group_concat(client_id) from system_oauth2_client")"
echo "默认的文件存储（应该是 数据库）：$(Q "select group_concat(name) from infra_file_config where master = 1")，一共 $(Q "select count(*) from infra_file_config") 条"
echo "还开着的短信渠道（应该是 0）：$(Q "select count(*) from system_sms_channel where status = 0")；第三方登录（应该是 0）：$(Q "select count(*) from system_social_client")"
echo "库的默认排序规则：$(Q "select @@collation_database")；时区：$(Q "select @@time_zone")；现在：$(Q "select now()")"
