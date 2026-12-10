#!/bin/bash
# 启动后端（端口 48080）。要先跑过 start-services.sh，并且构建过一次（build-backend.sh）。
. "$(dirname "$0")/env.sh"
JAR="$CODE_DIR/backend/yudao-server/target/yudao-server.jar"
if [ ! -f "$JAR" ]; then
  echo "还没构建过后端，先跑 scripts/build-backend.sh" >&2
  exit 1
fi
cd "$CODE_DIR/backend"
# 只让这台电脑自己访问。要用手机、平板连过来测试时，把 127.0.0.1 改成 0.0.0.0
# 模拟"客人已经扫码付了"只在本机开：代码/.env.local 里写了 BAR_FAKE_PAY=true 才开，没写就是关的（这里不写死）。
# 正式的服务器上不要设 BAR_FAKE_PAY；后端发现开着而启用的配置不是本机的 local、也不是体验环境的 tiyan，会拒绝启动。
exec java -Xms256m -Xmx1g -jar "$JAR" --spring.profiles.active=local --server.address=127.0.0.1 --bar.fake-pay="${BAR_FAKE_PAY:-false}"
