#!/usr/bin/env bash
# 一键启动「1Kb 小程序发布版同源实时网页工作台」并在 Google Chrome 打开
# 零二次复刻：网页里跑的就是 代码/app/ 真代码，改完 1 秒热刷新，老板确认后直接打小程序包发版。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PORT="${1:-5190}"
ROUTE="${2:-live}"
URL="http://localhost:${PORT}/studio.html?route=${ROUTE}"

# 1. 如果 5190 还没起，在后台启动 uni-app H5 热更新服务（端口定义在 manifest.json:99）
if ! curl -sf "http://localhost:${PORT}/studio.html" >/dev/null 2>&1; then
  echo "正在启动小程序同源 H5 实时工作台（端口 ${PORT}）..."
  nohup bash -c "cd '${ROOT}/代码/app' && npm run dev:h5" >/tmp/1kb-web-studio.log 2>&1 &
  for i in $(seq 1 40); do
    if curl -sf "http://localhost:${PORT}/studio.html" >/dev/null 2>&1; then
      break
    fi
    sleep 0.5
  done
fi

if ! curl -sf "http://localhost:${PORT}/studio.html" >/dev/null 2>&1; then
  echo "启动超时，请检查日志：/tmp/1kb-web-studio.log"
  exit 1
fi

echo "LIVE_STUDIO_READY: ${URL}"
open -a "Google Chrome" "${URL}"
