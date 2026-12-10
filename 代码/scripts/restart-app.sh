#!/bin/bash
# 重启商家端的网页版（端口 5190）：停掉旧的，在后台启动新的，等它能打开了再返回。
# 改了 app/src/pages.json（加页面）之后要用这个，普通改页面不用重启，会自动刷新。
# 新的进程脱离当前终端运行；日志在 logs/app.log。
set -uo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
CODE_DIR="$(cd "$DIR/.." && pwd)"

PIDS=$(lsof -ti tcp:5190 -sTCP:LISTEN 2>/dev/null || true)
if [ -n "$PIDS" ]; then
  kill $PIDS 2>/dev/null || true
  for _ in $(seq 1 20); do
    lsof -ti tcp:5190 -sTCP:LISTEN >/dev/null 2>&1 || break
    sleep 1
  done
fi

mkdir -p "$CODE_DIR/logs"
nohup bash "$DIR/start-app.sh" > "$CODE_DIR/logs/app.log" 2>&1 < /dev/null &
disown

for i in $(seq 1 90); do
  if curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:5190/" | grep -q 200; then
    echo "商家端网页版起来了（等了 ${i} 秒）"
    exit 0
  fi
  sleep 1
done
echo "商家端网页版 90 秒内没起来，看 logs/app.log" >&2
exit 1
