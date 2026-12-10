#!/bin/bash
# 排队构建后端：几个人同时改后端时，一次只让一个人构建，免得互相踩。
# 用法：bash scripts/build-locked.sh   （跟 build-backend.sh 一样，只是多了排队）
LOCK=/tmp/barpos-build.lock
for _ in $(seq 1 120); do
  if mkdir "$LOCK" 2>/dev/null; then
    trap 'rmdir "$LOCK" 2>/dev/null' EXIT
    bash "$(dirname "$0")/build-backend.sh"
    exit $?
  fi
  # 锁放了超过 15 分钟，当它是没收拾的旧锁
  if [ -n "$(find "$LOCK" -maxdepth 0 -mmin +15 2>/dev/null)" ]; then rmdir "$LOCK" 2>/dev/null; fi
  sleep 10
done
echo "排了 20 分钟还没轮到构建" >&2
exit 1
