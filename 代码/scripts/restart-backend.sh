#!/bin/bash
# 重启后端（端口 48080）：停掉旧的，跑数据库的建表脚本（跑过的不会重复），在后台启动新的，等它能用了再返回。
# 用法：bash scripts/restart-backend.sh          只重启
#       bash scripts/restart-backend.sh --build  先构建再重启（改了 backend/ 里的代码之后用这个）
# 新的后端脱离当前终端运行，关掉终端也不会停；日志在 logs/backend.log。
#
# 为什么先停旧的再跑建表脚本（整改 D 核对时改的顺序）：建表脚本里有补老数据的（比如 045、047），
# 补的时候老代码要是还在接请求，补完的单又会被老代码按老写法写回去（比如把满减写回减免），新代码起来以后就是双重优惠。
# 所以从停掉旧的到新的起来之间，后端是停着的（构建在停之前做完，停的这一会儿只有跑建表脚本和启动）。
# 建表脚本出错时后端是停着的：看上面的报错，修好再跑一遍这个脚本。
set -uo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
. "$DIR/env.sh"

if [ "${1:-}" = "--build" ]; then
  echo "构建后端……"
  bash "$DIR/build-locked.sh" || { echo "构建失败，后端没有重启" >&2; exit 1; }
fi

PIDS=$(lsof -ti tcp:48080 -sTCP:LISTEN 2>/dev/null || true)
if [ -n "$PIDS" ]; then
  kill $PIDS 2>/dev/null || true
  for _ in $(seq 1 30); do
    lsof -ti tcp:48080 -sTCP:LISTEN >/dev/null 2>&1 || break
    sleep 1
  done
fi

bash "$DIR/migrate-db.sh" || { echo "建表脚本出错，后端已经停了、没有重启：看上面的报错，修好再重启" >&2; exit 1; }

mkdir -p "$CODE_DIR/logs"
nohup bash "$DIR/start-backend.sh" > "$CODE_DIR/logs/backend.log" 2>&1 < /dev/null &
disown

for i in $(seq 1 150); do
  if curl -s -o /dev/null "http://127.0.0.1:48080/admin-api/system/tenant/get-id-by-name?name=x"; then
    echo "后端起来了（等了 ${i} 秒）"
    exit 0
  fi
  sleep 1
done
echo "后端 150 秒内没起来，看 logs/backend.log" >&2
exit 1
