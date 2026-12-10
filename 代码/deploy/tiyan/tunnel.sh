#!/bin/bash
# 在这台电脑上开一条到体验环境后端的加密通道（走 SSH），带着体验环境的三个变量去跑后面给的命令，跑完把通道关掉。
# 体验环境的后端对外只放了小程序要用的接口；建店、开通模块这些平台才能做的事，都从这条通道进去做。
# 用法（在 代码/ 里）：
#   bash deploy/tiyan/tunnel.sh node deploy/tiyan/setup-tiyan.mjs      第一次建平台账号、建演示店
#   bash deploy/tiyan/tunnel.sh node scripts/seed-demo.mjs             给二楼酒馆灌演示数据
# 不要用它跑自动测试（node --test tests/）：测试会建店删店、直接改本机的库，只能对着本机跑。
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
CODE="$(cd "$HERE/../.." && pwd)"
HOST=ubuntu@162.14.75.217
PORT=48081
SSH=(ssh -i "$HOME/.ssh/1kb_tiyan_ed25519" -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 -o ServerAliveInterval=15 -o UserKnownHostsFile="$HOME/.ssh/1kb_tiyan_known_hosts")
case "${1:-}" in *--test*|"") echo "用法：bash deploy/tiyan/tunnel.sh <要跑的命令>（不能拿它跑自动测试）" >&2; exit 1;; esac
for a in "$@"; do case "$a" in --test|tests|tests/*) echo "不能对着体验环境跑自动测试" >&2; exit 1;; esac; done
if nc -z 127.0.0.1 "$PORT" 2>/dev/null; then echo "本机的 $PORT 端口已经有东西占着（上一条通道没关？）" >&2; exit 1; fi
IP="$("${SSH[@]}" "$HOST" 'bash /opt/1kb-pos/api-ip.sh' < /dev/null)"
case "$IP" in ''|*[!0-9.]*) echo "找不到后端容器的地址（后端起来了吗？）" >&2; exit 1;; esac
"${SSH[@]}" -N -o ExitOnForwardFailure=yes -L "127.0.0.1:$PORT:$IP:48080" "$HOST" < /dev/null &
TUN=$!
trap 'kill "$TUN" 2>/dev/null || true' EXIT
up=0
for _ in $(seq 1 40); do if nc -z 127.0.0.1 "$PORT" 2>/dev/null; then up=1; break; fi; sleep 0.5; done
[ "$up" = 1 ] || { echo "通道没开起来" >&2; exit 1; }
export BARPOS_API="http://127.0.0.1:$PORT/admin-api"
export BARPOS_ENV_FILE="$CODE/.env.tiyan"
export BARPOS_ACCOUNTS="$CODE/体验环境账号.md"
cd "$CODE"
"$@"
