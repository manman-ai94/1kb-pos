#!/bin/bash
# 启动商家端的网页版（端口 5190），开发时在浏览器里看。要先启动后端。
# 只让这台电脑自己访问。要用手机、平板连过来测试时，把 127.0.0.1 改成 0.0.0.0，并改 app/.env.development 里后端的地址
CODE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="/opt/homebrew/bin:$PATH"
cd "$CODE_DIR/app"
exec node node_modules/@dcloudio/vite-plugin-uni/bin/uni.js --host 127.0.0.1 --port 5190
