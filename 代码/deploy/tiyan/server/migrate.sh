#!/bin/bash
# 把 sql/bar/ 里还没执行过的建表脚本按文件名顺序执行一遍。执行过的记在 bar_schema_migration 表里，不会重复执行。
# 跟本机的 代码/scripts/migrate-db.sh 是同一套做法。以后更新程序带了新的建表脚本：先 bash backup-db.sh，再把新脚本传到 sql/bar/，再跑这个。
set -euo pipefail
export LC_COLLATE=C
cd "$(dirname "$0")"
. ./lib.sh
need_db
Q "CREATE TABLE IF NOT EXISTS bar_schema_migration (name varchar(128) NOT NULL PRIMARY KEY, applied_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP) COMMENT = '执行过的建表脚本'"
n=0
for f in sql/bar/*.sql; do
  name="$(basename "$f")"
  case "$name" in *[!A-Za-z0-9_.-]*) echo "文件名里有怪字符，不执行：$name" >&2; exit 1;; esac
  if [ -n "$(Q "select name from bar_schema_migration where name = '$name'")" ]; then continue; fi
  RUN "$f"
  Q "insert into bar_schema_migration (name) values ('$name')"
  echo "执行了：$name"
  n=$((n+1))
done
echo "数据库结构是最新的（这次执行了 $n 个，一共记了 $(Q 'select count(*) from bar_schema_migration') 个）"
