#!/bin/bash
# 检查备份能不能恢复：把最新一份备份恢复到一个临时库里，逐张表对比行数；存酒照片（bar_photo）再比内容，
# 对完把临时库删掉。不会动正式的库。备份之后库里又有新数据时，对不上是正常的，所以要紧跟在备份后面跑。
set -euo pipefail
. "$(dirname "$0")/env.sh"
DIR="$CODE_DIR/../数据库备份"
FILE="$(ls -1t "$DIR"/*.sql.gz 2>/dev/null | head -1 || true)"
if [ -z "$FILE" ]; then echo "还没有备份，先跑 backup-db.sh" >&2; exit 1; fi
TMP="${BARPOS_DB_NAME}_restore_check"
# 本机的 root 没设密码、只能本机连，用它来建和删临时库
mysql -uroot -e "DROP DATABASE IF EXISTS \`$TMP\`; CREATE DATABASE \`$TMP\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
gunzip -c "$FILE" | mysql -uroot "$TMP"
count() { # 逐张表数行数，输出"表名 行数"
  for t in $(mysql -uroot -N -B -e "select table_name from information_schema.tables where table_schema='$1' and table_type='BASE TABLE' order by 1"); do
    echo "$t $(mysql -uroot -N -B -e "select count(*) from \`$1\`.\`$t\`")"
  done
}
# 照片存在库里（整改 E 起）：只比行数的话，照片内容导坏了也看不出来。
# 再比照片的条数、总字节数、每张的 CRC32 加起来的和（删掉的也算），输出"条数 总字节数 CRC32 合计"；库里没有照片表就什么都不输出
photos() {
  if [ -n "$(mysql -uroot -N -B -e "select 1 from information_schema.tables where table_schema='$1' and table_name='bar_photo'")" ]; then
    mysql -uroot -N -B -e "select count(*), coalesce(sum(length(content)), 0), coalesce(sum(crc32(content)), 0) from \`$1\`.bar_photo"
  fi
}
A="$(count "$BARPOS_DB_NAME")"
B="$(count "$TMP")"
PA="$(photos "$BARPOS_DB_NAME")"
PB="$(photos "$TMP")"
mysql -uroot -e "DROP DATABASE \`$TMP\`;"
TABLES=$(echo "$A" | wc -l | tr -d ' ')
ROWS=$(echo "$A" | awk '{s+=$2} END {print s}')
OK=1
if [ "$A" != "$B" ]; then
  OK=0
  echo "恢复检查没通过：下面这些表的行数对不上（左边正式库，右边恢复出来的）" >&2
  diff <(echo "$A") <(echo "$B") >&2 || true
fi
if [ "$PA" != "$PB" ]; then
  OK=0
  said() { if [ -n "$1" ]; then echo "$1" | awk '{printf "%s 张、%s 字节、CRC32 合计 %s", $1, $2, $3}'; else echo "没有照片表"; fi; }
  echo "恢复检查没通过：存酒照片的内容对不上" >&2
  echo "  正式库：$(said "$PA")" >&2
  echo "  恢复的：$(said "$PB")" >&2
fi
if [ "$OK" = 0 ]; then exit 1; fi
if [ -n "$PA" ]; then
  PHOTO="；存酒照片 $(echo "$PA" | awk '{ if ($2 >= 1048576) printf "%d 张、%.1f MB", $1, $2 / 1048576; else printf "%d 张、%.1f KB", $1, $2 / 1024 }')，内容一致（条数、总字节数、CRC32 合计都对上了）"
else
  PHOTO="；库里还没有照片表，没比照片"
fi
echo "恢复检查通过：$(basename "$FILE")，$TABLES 张表、$ROWS 行，恢复出来和正式库逐表一致$PHOTO"
