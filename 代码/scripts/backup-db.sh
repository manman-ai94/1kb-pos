#!/bin/bash
# 备份数据库：导出一份压缩文件，放到项目文件夹的 数据库备份/ 里，文件名带日期和时间。只保留最近 30 份。
# 存酒照片存在库里（bar_photo，整改 E 起）：--hex-blob 让照片这种二进制的栏按十六进制写出来，不经过字符集转换，
# 恢复出来一个字节都不差（restore-check.sh 会比照片内容）。备份文件会跟着照片变大。
set -euo pipefail
. "$(dirname "$0")/env.sh"
DIR="$CODE_DIR/../数据库备份"
mkdir -p "$DIR"
FILE="$DIR/$BARPOS_DB_NAME-$(date +%Y%m%d-%H%M%S).sql.gz"
MYSQL_PWD="$BARPOS_DB_PASSWORD" mysqldump -u"$BARPOS_DB_USER" --single-transaction --no-tablespaces --routines --triggers --hex-blob --default-character-set=utf8mb4 "$BARPOS_DB_NAME" | gzip > "$FILE"
chmod 600 "$FILE"
# 只保留最近 30 份
ls -1t "$DIR"/*.sql.gz 2>/dev/null | tail -n +31 | while read -r old; do rm -f "$old"; done
echo "备份好了：$(basename "$FILE")（$(du -h "$FILE" | cut -f1)）"
