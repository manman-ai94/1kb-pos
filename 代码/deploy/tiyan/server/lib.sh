# 服务器上几个脚本共用的：在数据库容器里用应用自己的账号执行 SQL。
# 密码用的是容器自己的环境变量（MYSQL_PASSWORD），不写在这里、不出现在命令行上、不打印。不要直接运行这个文件。
C=onekb-pos-mysql
# Q "一句 SQL"：执行并把结果打出来（不带表头）
Q() { sudo docker exec "$C" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" -N -B "$MYSQL_DATABASE" -e "$1"' sh "$1" < /dev/null; }
# RUN 文件：把一个 .sql 文件整份执行
RUN() { sudo docker exec -i "$C" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --default-character-set=utf8mb4 -u"$MYSQL_USER" "$MYSQL_DATABASE"' < "$1"; }
need_db() {
  local s
  s="$(sudo docker inspect -f '{{.State.Health.Status}}' "$C" 2>/dev/null || true)"
  if [ "$s" != "healthy" ]; then echo "数据库容器还没准备好（现在是：${s:-没在跑}）。先 sudo docker compose up -d onekb-pos-mysql，等它变成 healthy" >&2; exit 1; fi
}
