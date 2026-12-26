#!/bin/bash
# 启动电脑管理总控与商家导表后台（端口 5180）。要先启动后端（48080）。
CODE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="/opt/homebrew/bin:$PATH"
cd "$CODE_DIR/admin-web"
# 只让这台电脑自己访问
exec npm run dev
