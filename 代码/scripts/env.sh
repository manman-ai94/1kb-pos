# 各个脚本共用：找到工具的位置，读本机的数据库密码。不要直接运行这个文件。
CODE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")/.." && pwd)"
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
export PATH="$JAVA_HOME/bin:/opt/homebrew/opt/mysql@8.4/bin:/opt/homebrew/bin:$PATH"
if [ ! -f "$CODE_DIR/.env.local" ]; then
  echo "找不到 $CODE_DIR/.env.local（里面放数据库账号和密码）" >&2
  exit 1
fi
set -a
. "$CODE_DIR/.env.local"
set +a
