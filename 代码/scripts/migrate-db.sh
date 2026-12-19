#!/bin/bash
# 把 backend/sql/bar/ 里还没执行过的建表脚本按文件名顺序执行一遍。执行过的记在 bar_schema_migration 表里，不会重复执行。
set -euo pipefail
export LC_COLLATE=C
. "$(dirname "$0")/env.sh"
export MYSQL_PWD="$BARPOS_DB_PASSWORD"
Q() { mysql -u"$BARPOS_DB_USER" -N -B "$BARPOS_DB_NAME" -e "$1"; }
Q "CREATE TABLE IF NOT EXISTS bar_schema_migration (name varchar(128) NOT NULL PRIMARY KEY, applied_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP) COMMENT = '执行过的建表脚本'"
for f in "$CODE_DIR"/backend/sql/bar/*.sql; do
  name="$(basename "$f")"
  if [ -n "$(Q "select name from bar_schema_migration where name = '$name'")" ]; then continue; fi
  mysql -u"$BARPOS_DB_USER" "$BARPOS_DB_NAME" < "$f"
  Q "insert into bar_schema_migration (name) values ('$name')"
  echo "执行了：$name"
done
echo "数据库结构是最新的"
