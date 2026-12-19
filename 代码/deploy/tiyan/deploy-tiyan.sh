#!/bin/bash
# 把本机现在这份后端程序包更新到体验环境（pos.1kb2027.com）。照 说明.md"更新体验环境的程序"那几步做的，合成一条命令。
# 用法（在 代码/ 里）：bash deploy/tiyan/deploy-tiyan.sh            有人在用就停下
#                      bash deploy/tiyan/deploy-tiyan.sh --force    看到有人在用也照样更新（确认过是自己人、说好了再用）
# 前提：本机全量测试刚跑过、是绿的；程序包是现在这份代码编的（bash scripts/restart-backend.sh --build 以后）。
# 它做的事：核对程序包 → 看最近 30 分钟有没有人在用 → 服务器上备份数据库 → 切 6 MB 一块并行传、缺的补传、核对校验码
#           → 有新的建表脚本就传上去 → 停后端、跑建表脚本、换包（旧的留成 .prev）、启动、等它起来 → 跑三个自查。
# 不打印密码；服务器上除了 /opt/1kb-pos/ 什么都不碰。连服务器的次数尽量少（连太勤会被断开）。
set -uo pipefail
cd "$(dirname "$0")/../.."
FORCE=0; [ "${1:-}" = "--force" ] && FORCE=1
JAR="$PWD/backend/yudao-server/target/yudao-server.jar"
KEY=(-i "$HOME/.ssh/1kb_tiyan_ed25519" -o IdentitiesOnly=yes -o "UserKnownHostsFile=$HOME/.ssh/1kb_tiyan_known_hosts" -o ConnectTimeout=20)
HOST=ubuntu@162.14.75.217
R=/opt/1kb-pos
TMP="${TMPDIR:-/tmp}/1kb-deploy-$$"; mkdir -p "$TMP/part"
sv() { ssh "${KEY[@]}" "$HOST" "$@"; }

echo "== 1. 程序包是不是现在这份代码编的"
[ -f "$JAR" ] || { echo "没有程序包，先 bash scripts/restart-backend.sh --build"; exit 1; }
# 大程序包的修改时间是打包插件写死的 1980 年，不能拿它比新旧（0.6.0 第一次真用这个脚本时发现的）。
# 改成：源文件不比收银模块自己的那个小包新，而且大程序包里装的收银模块跟那个小包一模一样
MOD=$(ls backend/yudao-module-bar/target/yudao-module-bar-*.jar 2>/dev/null | grep -v sources | head -1)
[ -n "$MOD" ] || { echo "没有收银模块的包，先 bash scripts/restart-backend.sh --build"; exit 1; }
NEWER=$(find backend/yudao-module-bar/src/main -newer "$MOD" -type f | wc -l | tr -d ' ')
[ "$NEWER" = "0" ] || { echo "有 $NEWER 个源文件比程序包新，先重新编译"; exit 1; }
IN=$(unzip -p "$JAR" "BOOT-INF/lib/$(basename "$MOD")" | shasum -a 256 | cut -c1-64)
[ "$IN" = "$(shasum -a 256 "$MOD" | cut -c1-64)" ] || { echo "大程序包里的收银模块不是刚编的那一份，先重新编译"; exit 1; }
SUM=$(shasum -a 256 "$JAR" | cut -c1-64); echo "程序包校验码开头 ${SUM:0:16}"

echo "== 2. 体验环境最近 30 分钟有没有人在用；现在是哪个包；建表脚本到哪"
cat > "$TMP/look.sh" <<'EOF'
cd /opt/1kb-pos && set -a && . ./.env && set +a
q() { sudo docker exec -e MYSQL_PWD="$BARPOS_DB_PASSWORD" onekb-pos-mysql mysql -u"$BARPOS_DB_USER" "$BARPOS_DB_NAME" -N -e "$1" 2>/dev/null; }
echo "USED=$(q "select (select count(*) from system_login_log where create_time > now() - interval 30 minute) + (select count(*) from bar_order where update_time > now() - interval 30 minute) + (select count(*) from bar_payment where create_time > now() - interval 30 minute)")"
echo "NOW=$(sha256sum app/yudao-server.jar | cut -c1-64)"
ls sql/bar | tr '\n' ' '
EOF
sv 'bash -s' < "$TMP/look.sh" > "$TMP/look.out" 2>/dev/null || { echo "连不上服务器"; exit 1; }
USED=$(grep '^USED=' "$TMP/look.out" | cut -d= -f2); NOW=$(grep '^NOW=' "$TMP/look.out" | cut -d= -f2)
echo "最近 30 分钟的登录、动过的单、收款加起来：${USED:-?} 条；服务器上现在的包 ${NOW:0:16}"
[ "$NOW" = "$SUM" ] && { echo "服务器上已经是这一版了，不用更新"; exit 0; }
if [ "${USED:-1}" != "0" ] && [ $FORCE = 0 ]; then echo "有人在用（或者查不出来），先不更新。确认过可以断一下，再带 --force 跑"; exit 3; fi

echo "== 3. 新的建表脚本"
NEWSQL=()
for f in backend/sql/bar/*.sql; do grep -q " $(basename "$f") " <(echo " $(tail -1 "$TMP/look.out") ") || NEWSQL+=("$f"); done
echo "要传 ${#NEWSQL[@]} 个：$(for f in "${NEWSQL[@]:-}"; do [ -n "$f" ] && basename "$f"; done | tr '\n' ' ')"

echo "== 4. 服务器上备份数据库"
sv "cd $R && bash backup-db.sh 2>&1 | tail -1 && mkdir -p app/part && rm -f app/part/p_*" || { echo "备份没成，不更新"; exit 1; }

echo "== 5. 传程序包（6 MB 一块，6 条连接一起传）"
( cd "$TMP/part" && split -b 6m "$JAR" p_ )
KEYSTR="${KEY[*]}"
( cd "$TMP/part" && ls | xargs -P 6 -I{} bash -c "for i in 1 2 3; do scp -q $KEYSTR {} $HOST:$R/app/part/ && exit 0; done; exit 1" ) 2>/dev/null
for round in 1 2 3; do
  HAVE=$(sv "ls $R/app/part"); MISS=""
  for f in $(ls "$TMP/part"); do echo "$HAVE" | grep -qx "$f" || MISS="$MISS $f"; done
  [ -z "$MISS" ] && break
  echo "补传：$MISS"; for f in $MISS; do scp -q "${KEY[@]}" "$TMP/part/$f" "$HOST:$R/app/part/"; done
done
[ ${#NEWSQL[@]} -gt 0 ] && [ -n "${NEWSQL[0]:-}" ] && scp -q "${KEY[@]}" "${NEWSQL[@]}" "$HOST:$R/sql/bar/"

echo "== 6. 核对校验码、停后端、跑建表脚本、换包、启动"
cat > "$TMP/swap.sh" <<EOF
set -eo pipefail
cd $R
cat app/part/p_* > app/yudao-server.jar.new
[ "\$(sha256sum app/yudao-server.jar.new | cut -c1-64)" = "$SUM" ] || { echo "新包校验码不对，不换"; exit 1; }
sudo docker compose stop onekb-pos-api 2>&1 | tail -1
bash migrate.sh 2>&1 | tail -6
cp app/yudao-server.jar app/yudao-server.jar.prev
mv app/yudao-server.jar.new app/yudao-server.jar
sudo docker compose start onekb-pos-api 2>&1 | tail -1
for i in \$(seq 1 40); do sleep 3; sudo docker logs --since 3m onekb-pos-api 2>&1 | grep -q 'Started YudaoServerApplication' && break; done
sudo docker logs --since 3m onekb-pos-api 2>&1 | grep -o 'Started YudaoServerApplication in [0-9.]* second' | tail -1
echo "日志里的报错行数：\$(sudo docker logs --since 3m onekb-pos-api 2>&1 | grep -c ' ERROR ' || true)"
echo "换上去的：\$(sha256sum app/yudao-server.jar | cut -c1-16)　留着回滚的：\$(sha256sum app/yudao-server.jar.prev | cut -c1-16)"
rm -f app/part/p_*
EOF
sv 'bash -s' < "$TMP/swap.sh" | tee "$TMP/swap.out"
grep -q 'Started YudaoServerApplication' "$TMP/swap.out" || { echo "后端没起来！要退回去：服务器上把 yudao-server.jar.prev 拷回 yudao-server.jar 再 restart（跑过新建表脚本的话数据库也要从刚才的备份恢复）"; exit 1; }

echo "== 7. 三个自查"
FAIL=0
bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-tiyan.mjs 2>&1 | tail -1 | grep -q '全部都对' && echo "走通道的自查：全部都对" || { echo "走通道的自查没全对"; FAIL=1; }
node deploy/tiyan/check-outside.mjs 2>&1 | tail -1 | grep -q '全部都对' && echo "从外面的自查：全部都对" || { echo "从外面的自查没全对"; FAIL=1; }
bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-v62.mjs 2>&1 | tail -1 | grep -q '全部都对' && echo "6.2 接口的自查：全部都对" || { echo "6.2 接口的自查没全对"; FAIL=1; }
[ $FAIL = 0 ] && echo "✔ 体验环境更新好了：${SUM:0:16}　$(TZ=Asia/Shanghai date '+北京时间 %m-%d %H:%M:%S')" || { echo "更新了，但自查没全对，去看一下"; exit 1; }
rm -rf "$TMP/part"
