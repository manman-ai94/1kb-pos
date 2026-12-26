#!/bin/bash
# [草稿 - 需用户当面确认且已在服务器挂载 Caddy /admin 路由后再执行]
# 一键将 v1.2.0 电脑管理总控与商家导表后台（代码/admin-web）编译为 /admin/ 静态包并同步到体验服 /opt/1kb-pos/admin
# 性质：纯前端静态产物同步（仅更新 /opt/1kb-pos/admin，不动后端进程、不动数据库、不动小程序体验版）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ADMIN_WEB="$ROOT/admin-web"
KEY=(-i "$HOME/.ssh/1kb_tiyan_ed25519" -o IdentitiesOnly=yes -o "UserKnownHostsFile=$HOME/.ssh/1kb_tiyan_known_hosts" -o ConnectTimeout=20)
HOST="ubuntu@162.14.75.217"

echo "== 1. 本地门禁校验（vue-tsc 类型检查 + /admin/ 子路径生产构建）"
(
  cd "$ADMIN_WEB"
  npm run typecheck
  VITE_BASE_PATH=/admin/ VITE_API_PREFIX=/admin-api npm run build
)

echo "== 2. 同步静态产物到 /opt/1kb-pos/admin（保留挂载目录 inode，清理 macOS 隐藏文件）"
COPYFILE_DISABLE=1 tar -C "$ADMIN_WEB/dist" -czf - . | ssh "${KEY[@]}" "$HOST" '
set -e
mkdir -p /opt/1kb-pos/admin
find /opt/1kb-pos/admin -mindepth 1 -maxdepth 1 -exec rm -rf {} +
tar -xzf - -C /opt/1kb-pos/admin
find /opt/1kb-pos/admin -name "._*" -delete
'

echo "== 3. 核验 HTTPS 200（需已按 Caddyfile.pos.admin-draft 生效路由）"
CODE=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 15 "https://pos.1kb2027.com/admin/")
[ "$CODE" = "200" ] || { echo "FAIL: /admin/ 返回 $CODE（请先核对服务器 Caddyfile 与静态容器/目录挂载）"; exit 1; }
echo "OK: 电脑管理后台已同步 -> https://pos.1kb2027.com/admin/"
