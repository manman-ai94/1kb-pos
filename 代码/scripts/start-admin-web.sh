#!/bin/bash
# 启动后台网页（端口 5180）。要先启动后端。
CODE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="/opt/homebrew/bin:$PATH"
cd "$CODE_DIR/admin-web"
# 只让这台电脑自己访问
exec node node_modules/vite/bin/vite.js --mode env.local --port 5180 --strictPort --host 127.0.0.1
