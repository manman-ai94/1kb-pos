#!/bin/bash
# 一键把本机当前前端 UI 编译为静态 H5 并同步到 https://pos.1kb2027.com/preview/
# 用法（在仓库任意目录）：bash 代码/deploy/tiyan/sync-preview.sh
# 性质：纯前端静态预览同步（只更新 /opt/1kb-pos/preview 静态目录，不碰后端、不重启 API、不动数据库、不发微信体验版）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
APP="$ROOT/app"
KEY=(-i "$HOME/.ssh/1kb_tiyan_ed25519" -o IdentitiesOnly=yes -o "UserKnownHostsFile=$HOME/.ssh/1kb_tiyan_known_hosts" -o ConnectTimeout=20)
HOST="ubuntu@162.14.75.217"

echo "== 1. 编译纯前端 H5 预览包 (base=/preview/, api=/admin-api)"
( cd "$APP" && VITE_API_BASE=/admin-api npx uni build --base /preview/ )

echo "== 2. 同步静态文件到 /opt/1kb-pos/preview（保留挂载目录 inode，不动后端与数据库）"
COPYFILE_DISABLE=1 tar -C "$APP/dist/build/h5" -czf - . | ssh "${KEY[@]}" "$HOST" '
set -e
mkdir -p /opt/1kb-pos/preview
find /opt/1kb-pos/preview -mindepth 1 -maxdepth 1 -exec rm -rf {} +
tar -xzf - -C /opt/1kb-pos/preview
find /opt/1kb-pos/preview -name "._*" -delete
'

echo "== 3. 核验 HTTPS 200"
CODE=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 15 "https://pos.1kb2027.com/preview/")
[ "$CODE" = "200" ] || { echo "FAIL: preview 返回 $CODE"; exit 1; }
echo "OK: 预览已同步 -> https://pos.1kb2027.com/preview/#/pages/live62/index"
