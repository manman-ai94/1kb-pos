#!/bin/bash
# 构建后端。改了 backend/ 里的代码之后要重新跑。
. "$(dirname "$0")/env.sh"
cd "$CODE_DIR/backend"
mvn -s "$CODE_DIR/maven-settings.xml" -B -q -pl yudao-server -am package -DskipTests
