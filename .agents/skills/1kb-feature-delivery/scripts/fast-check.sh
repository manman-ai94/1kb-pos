#!/bin/bash
# 1Kb 静音极速校验器（0-Token 省流版）：成功只回 1 行摘要，失败只回关键报错，砍掉 95% 终端刷屏日志税。
# 用法：
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --build          # 重编重启后端
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe             # 样式门禁 + vue-tsc
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --mp             # 小程序打包 + 体积/语法检查
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh v63-member       # 跑指定单测（可传多个简称或路径，all 跑全量）
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
CODE="$ROOT/代码"
LOG="${TMPDIR:-/tmp}/1kb-fast-$$.log"
trap 'rm -f "$LOG"' EXIT
T0=$(date +%s)
elapsed() { echo "$(( $(date +%s) - T0 ))s"; }

if [ $# -eq 0 ]; then
  echo "用法: fast-check.sh [--build] [--fe] [--mp] [测试简称如 v63-member 或 all]"
  exit 2
fi

for arg in "$@"; do
  T0=$(date +%s)
  case "$arg" in
    --build)
      if (cd "$CODE" && bash scripts/restart-backend.sh --build) >"$LOG" 2>&1; then
        MIG=$(grep '^执行了：' "$LOG" | tr '\n' ' ' || true)
        echo "OK [build] 后端重编启动成功 ($(elapsed)) ${MIG}"
      else
        echo "FAIL [build] 后端编译或启动失败 ($(elapsed))："
        tail -n 25 "$LOG"
        exit 1
      fi
      ;;
    --fe)
      if python3 "$ROOT/界面稿/6.3-全端升级方案/make_v63_css.py" --check >"$LOG" 2>&1 \
         && (cd "$CODE/app" && node node_modules/vue-tsc/bin/vue-tsc.js --noEmit) >>"$LOG" 2>&1; then
        echo "OK [fe] 样式门禁 + vue-tsc 0 错 ($(elapsed))"
      else
        echo "FAIL [fe] 样式或类型检查未过 ($(elapsed))："
        tail -n 20 "$LOG"
        exit 1
      fi
      ;;
    --mp)
      if (cd "$CODE/app" && node node_modules/@dcloudio/vite-plugin-uni/bin/uni.js build -p mp-weixin) >"$LOG" 2>&1; then
        KB=$(python3 -c "import os; print(sum(os.path.getsize(os.path.join(d,f)) for d,_,fs in os.walk('$CODE/app/dist/build/mp-weixin') for f in fs)//1024)")
        if [ "$KB" -ge 1024 ]; then echo "FAIL [mp] 主包超 1MB (${KB} KB)"; exit 1; fi
        if grep -rlE '\?\?|\?\.[a-zA-Z_(\[]' "$CODE/app/dist/build/mp-weixin" --include='*.js' >"$LOG.es" 2>/dev/null && [ -s "$LOG.es" ]; then
          echo "FAIL [mp] 包内残留 ?? 或 ?.: $(head -n 3 "$LOG.es")"; rm -f "$LOG.es"; exit 1
        fi
        rm -f "$LOG.es"
        echo "OK [mp] 小程序主包 ${KB} KB · 0 禁用语法 ($(elapsed))"
      else
        echo "FAIL [mp] 小程序编译失败 ($(elapsed))："
        tail -n 20 "$LOG"
        exit 1
      fi
      ;;
    all)
      (cd "$CODE" && node --test tests/) >"$LOG" 2>&1
      RC=$?
      SUM=$(grep -E '^ℹ (tests|pass|fail)' "$LOG" | tr '\n' ' ' | sed 's/ℹ //g')
      if [ $RC -eq 0 ] && grep -q '^ℹ fail 0' "$LOG"; then
        echo "OK [test:all] ${SUM}($(elapsed))"
      else
        echo "FAIL [test:all] ${SUM}($(elapsed))："
        grep -E -A 12 '^✖ ' "$LOG" | head -n 45
        exit 1
      fi
      ;;
    *)
      TARGET="$arg"
      [[ "$TARGET" != tests/* ]] && [[ "$TARGET" != *.mjs ]] && TARGET="tests/${TARGET}.test.mjs"
      [[ "$TARGET" != tests/* ]] && TARGET="tests/$TARGET"
      (cd "$CODE" && node --test "$TARGET") >"$LOG" 2>&1
      RC=$?
      SUM=$(grep -E '^ℹ (tests|pass|fail)' "$LOG" | tr '\n' ' ' | sed 's/ℹ //g')
      if [ $RC -eq 0 ] && grep -q '^ℹ fail 0' "$LOG"; then
        echo "OK [test:$arg] ${SUM}($(elapsed))"
      else
        echo "FAIL [test:$arg] ${SUM}($(elapsed))："
        grep -E -A 14 '^✖ ' "$LOG" | head -n 45
        exit 1
      fi
      ;;
  esac
done
