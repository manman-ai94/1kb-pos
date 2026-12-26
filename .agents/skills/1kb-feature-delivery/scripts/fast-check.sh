#!/bin/bash
# 1Kb 静音极速校验器（0-Token 省流版）：成功只回 1 行摘要，失败只回关键报错，砍掉 95% 终端刷屏日志税。
# 用法：
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --build          # 重编重启后端
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe             # 样式门禁(v62+sub-shop) + vue-tsc
#   bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --mp             # 小程序打包 + 微信分包2MB/语法/DOM检查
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
        if ! python3 - "$CODE/app/dist/build/mp-weixin" <<'PY'
import json, os, re, sys
out = sys.argv[1]
app_json = os.path.join(out, 'app.json')
sub_roots = []
if os.path.exists(app_json):
    aj = json.load(open(app_json, encoding='utf-8'))
    sub_roots = [str(sp.get('root', '')).strip('/') for sp in aj.get('subPackages', aj.get('subpackages', [])) if sp.get('root')]
total = main_bytes = 0
sub_bytes = {r: 0 for r in sub_roots}
new_syntax = []
dom_hits = []
for root, _, names in os.walk(out):
    rel_dir = os.path.relpath(root, out)
    hit_sub = next((sr for sr in sub_roots if rel_dir == sr or rel_dir.startswith(sr + '/')), None)
    for name in names:
        p = os.path.join(root, name)
        b = os.path.getsize(p)
        total += b
        if hit_sub:
            sub_bytes[hit_sub] += b
        else:
            main_bytes += b
        if name.endswith('.js'):
            t = open(p, encoding='utf-8', errors='ignore').read()
            rel = os.path.relpath(p, out)
            if len(re.findall(r'\?\?', t)) + len(re.findall(r'\?\.(?!\d)', t)):
                new_syntax.append(rel)
            if rel != 'common/vendor.js' and re.search(r'\bdocument\.|\bnew\s+Image\s*\(', t):
                dom_hits.append(rel)
problems = []
if main_bytes > 2 * 1024 * 1024:
    problems.append(f'主包超 2 MB ({main_bytes/1024/1024:.2f} MB)')
for sr, sb in sub_bytes.items():
    if sb > 2 * 1024 * 1024:
        problems.append(f'分包 {sr} 超 2 MB ({sb/1024/1024:.2f} MB)')
if total > 20 * 1024 * 1024:
    problems.append(f'总包超 20 MB ({total/1024/1024:.2f} MB)')
if new_syntax:
    problems.append('残留 ?? 或 ?.: ' + ', '.join(new_syntax[:3]))
if dom_hits:
    problems.append('残留浏览器 DOM: ' + ', '.join(dom_hits[:3]))
if problems:
    print('FAIL [mp] ' + '；'.join(problems))
    sys.exit(1)
subs = ' + '.join(f'{sr} {sb/1024:.0f}KB' for sr, sb in sub_bytes.items())
print(f'主包 {main_bytes/1024/1024:.2f}MB / 总 {total/1024/1024:.2f}MB' + (f' ({subs})' if subs else ''))
PY
        then
          exit 1
        fi
        echo "OK [mp] 分包 2MB/总 20MB · 0 禁用语法/DOM ($(elapsed))"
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
