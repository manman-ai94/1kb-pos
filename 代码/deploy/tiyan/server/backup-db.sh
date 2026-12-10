#!/bin/bash
# 把体验环境的库整份备份到 backup/ 里（压缩的 .sql.gz）。跑新的建表脚本、更新程序之前先跑一次。参数跟本机的 backup-db.sh 一样
# （存酒照片在库里，--hex-blob 让它按十六进制写出来，不会被字符集转换弄坏）。
set -euo pipefail
cd "$(dirname "$0")"
. ./lib.sh
need_db
FILE="backup/barpos-$(date +%Y%m%d-%H%M%S).sql.gz"
umask 077
sudo docker exec "$C" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump -u"$MYSQL_USER" --single-transaction --no-tablespaces --routines --triggers --hex-blob --default-character-set=utf8mb4 "$MYSQL_DATABASE"' < /dev/null | gzip > "$FILE"
gzip -t "$FILE"
echo "备份好了：$FILE（$(du -h "$FILE" | cut -f1)）"
