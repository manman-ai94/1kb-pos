#!/bin/bash
# 一条命令过门禁，过了再自动找 Gemini 验收（0.6.0-Prep 加的）。每做完一段跑一次。
# 用法（在 代码/ 里）：
#   bash scripts/qa-gate.sh "<这一段改了什么，一两句>" [拼图的完整路径 ...]
#   bash scripts/qa-gate.sh --no-gemini "<…>"      只过门禁，不找 Gemini
#   bash scripts/qa-gate.sh --no-walk "<…>"        不跑模拟器走查（没开开发者工具时）
# 门禁依次是：样式门禁（make_v63_css.py --check）→ 类型检查 → 编小程序包（官方分包 2 MB / 总包 20 MB、0 禁用语法/DOM）
#             → 后端全量自动测试 → （可选）模拟器整套走查 → 跟 v0.5.5 比改了哪些文件。
# 哪一步不过就停，不找 Gemini。结果和 Gemini 的回话存到 文档/整改/过程记录/qa/ 下，文件名带时间。
set -uo pipefail
cd "$(dirname "$0")/.."
GEMINI=1; WALK=1
while [ "${1:-}" = "--no-gemini" ] || [ "${1:-}" = "--no-walk" ]; do [ "$1" = "--no-gemini" ] && GEMINI=0; [ "$1" = "--no-walk" ] && WALK=0; shift; done
WHAT="${1:-}"; [ -n "$WHAT" ] || { echo "用法：bash scripts/qa-gate.sh \"<这一段改了什么>\" [拼图路径 ...]"; exit 2; }
shift; PICS=("$@")
ROOT="$(cd .. && pwd)"
STAMP=$(TZ=Asia/Shanghai date '+%Y%m%d-%H%M')
OUT="$ROOT/文档/整改/过程记录/qa"; mkdir -p "$OUT"
LOG="$OUT/qa-$STAMP.md"
TMP="${TMPDIR:-/tmp}/1kb-qa-$$"; mkdir -p "$TMP"
say() { echo "$@" | tee -a "$LOG"; }
fail() { say ""; say "**门禁没过：$1**（没有找 Gemini）"; exit 1; }
say "# 门禁 $STAMP"; say ""; say "这一段：$WHAT"; say ""

say "## 1. 样式门禁"
python3 "$ROOT/界面稿/6.3-全端升级方案/make_v63_css.py" --check > "$TMP/css.log" 2>&1; RC=$?
tail -3 "$TMP/css.log" | tee -a "$LOG"; [ $RC = 0 ] || fail "样式门禁"

say ""; say "## 2. 类型检查"
( cd app && node node_modules/vue-tsc/bin/vue-tsc.js --noEmit ) > "$TMP/tsc.log" 2>&1 || { tail -8 "$TMP/tsc.log" | tee -a "$LOG"; fail "类型检查"; }
say "0 错"

say ""; say "## 3. 小程序包"
( cd app && node node_modules/@dcloudio/vite-plugin-uni/bin/uni.js build -p mp-weixin ) > "$TMP/mp.log" 2>&1 || { tail -8 "$TMP/mp.log" | tee -a "$LOG"; fail "小程序没编过"; }
MP_CHECK=$(python3 - <<'PY'
import json, os, re, sys
out = 'app/dist/build/mp-weixin'
aj = json.load(open(os.path.join(out, 'app.json'), encoding='utf-8')) if os.path.exists(os.path.join(out, 'app.json')) else {}
sub_roots = [str(sp.get('root', '')).strip('/') for sp in aj.get('subPackages', aj.get('subpackages', [])) if sp.get('root')]
total = main_bytes = 0
sub_bytes = {r: 0 for r in sub_roots}
new_syntax, dom_hits = [], []
for dp, _, fs in os.walk(out):
    rel_dir = os.path.relpath(dp, out)
    hit_sub = next((sr for sr in sub_roots if rel_dir == sr or rel_dir.startswith(sr + '/')), None)
    for f in fs:
        p = os.path.join(dp, f)
        b = os.path.getsize(p)
        total += b
        if hit_sub: sub_bytes[hit_sub] += b
        else: main_bytes += b
        if f.endswith('.js'):
            t = open(p, encoding='utf-8', errors='ignore').read()
            rel = os.path.relpath(p, out)
            if len(re.findall(r'\?\?', t)) + len(re.findall(r'\?\.(?!\d)', t)): new_syntax.append(rel)
            if rel != 'common/vendor.js' and re.search(r'\bdocument\.|\bnew\s+Image\s*\(', t): dom_hits.append(rel)
subs = ' + '.join(f'{k} {v/1024:.0f}KB' for k, v in sub_bytes.items())
print(f'主包 {main_bytes/1024/1024:.2f} MB / 总 {total/1024/1024:.2f} MB' + (f'（{subs}）' if subs else ''))
problems = []
if main_bytes > 2 * 1024 * 1024: problems.append(f'主包超过 2 MB（{main_bytes/1024/1024:.2f} MB）')
for sr, sb in sub_bytes.items():
    if sb > 2 * 1024 * 1024: problems.append(f'分包 {sr} 超过 2 MB（{sb/1024/1024:.2f} MB）')
if total > 20 * 1024 * 1024: problems.append(f'总包超过 20 MB（{total/1024/1024:.2f} MB）')
if new_syntax: problems.append('包里有 ?? 或 ?.：' + ', '.join(new_syntax[:3]))
if dom_hits: problems.append('残留浏览器 DOM 写法：' + ', '.join(dom_hits[:3]))
if problems:
    sys.stderr.write('；'.join(problems) + '\n')
    sys.exit(1)
PY
) || fail "小程序包门禁未过"
SIZE=$(python3 -c "import os; print(sum(os.path.getsize(os.path.join(d,f)) for d,_,fs in os.walk('app/dist/build/mp-weixin') for f in fs))")
say "$MP_CHECK（单包上限 2 MB / 总包上限 20 MB）"

say ""; say "## 4. 后端全量自动测试"
node --test tests/ > "$TMP/test.log" 2>&1
grep -E '^ℹ (tests|pass|fail)' "$TMP/test.log" | tee -a "$LOG"
grep -q '^ℹ fail 0' "$TMP/test.log" || { grep -E '^✖' "$TMP/test.log" | head -10 | tee -a "$LOG"; fail "自动测试有不过的"; }

if [ $WALK = 1 ]; then
  say ""; say "## 5. 模拟器整套走查"
  S="$ROOT/界面稿/6.2-终极重画/小程序里/脚本"
  n=0; until [ $n -ge 8 ]; do sleep 1; n=$((n+1)); done   # 刚编完包，等模拟器重新加载
  node "$S/真数据-删店.mjs" "$TMP/shop.json" > /dev/null 2>&1
  node "$S/真数据-建店.mjs" "$TMP/shop.json" > /dev/null 2>&1
  node "$S/真数据-点一遍.mjs" "$TMP/shop.json" > "$TMP/walk.log" 2>&1
  node "$S/真数据-删店.mjs" "$TMP/shop.json" > /dev/null 2>&1
  say "对 $(grep -c '^对  ' "$TMP/walk.log") 条，不对 $(grep -c '^不对' "$TMP/walk.log") 条"
  grep -E '^不对|Error:' "$TMP/walk.log" | head -10 | tee -a "$LOG"
  { grep -q '^不对\|Error:' "$TMP/walk.log" || ! grep -q '^对 [0-9]* 条' "$TMP/walk.log"; } && fail "模拟器走查有不对的（或者没走完）"
fi

say ""; say "## 6. 跟 v0.5.5 比改了哪些文件"
git -C "$ROOT" diff v0.5.5..HEAD --stat -- . ':(exclude)界面稿' ':(exclude)文档/整改/过程记录' | tail -40 > "$TMP/diff.txt"
git -C "$ROOT" status --short -- 代码 | head -20 > "$TMP/dirty.txt"
tail -1 "$TMP/diff.txt" | tee -a "$LOG"
[ -s "$TMP/dirty.txt" ] && say "（还有没提交的改动 $(wc -l < "$TMP/dirty.txt" | tr -d ' ') 个文件，Gemini 看的是磁盘上现在的文件）"

say ""; say "**门禁全过。**"
[ $GEMINI = 1 ] || exit 0

say ""; say "## 7. Gemini 验收"
PICTXT=""; for p in "${PICS[@]:-}"; do [ -n "$p" ] && PICTXT="$PICTXT
- $p"; done
PROMPT="你是 1Kb 项目的验收官（见根目录 GEMINI.md）。这是一次只读验收：只读文件，不要改任何文件。用中文回答，逐项标【通过】或【不通过】，不通过的写清在哪个文件、要改成什么；最后一行给总结论（通过 / 不通过）。

这一段做的是：$WHAT

本机门禁结果：$(grep -E '^ℹ (tests|pass|fail)' "$TMP/test.log" | tr '\n' ' ')；小程序主包 $((SIZE / 1024)) KB；类型检查 0 错。

跟 v0.5.5 比改动的文件（git diff v0.5.5..HEAD --stat，不含界面稿和过程记录）：
$(cat "$TMP/diff.txt")

还没提交的改动（有的话，你看到的磁盘上的文件已经包含它们）：
$(cat "$TMP/dirty.txt")

模拟器实拍拼图（没有就是这一段没有界面改动）：${PICTXT:-
- 无}

请对着上面列出的源码文件和拼图核对：钱和权限上有没有破红线、有没有并发和边界漏洞、界面跟母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html 和同目录的 preview_*.png）有没有出入。"
( cd "$ROOT" && agy -p "$PROMPT" --mode plan --print-timeout 9m ) > "$TMP/gemini.txt" 2>&1
cat "$TMP/gemini.txt" >> "$LOG"
tail -25 "$TMP/gemini.txt"
echo; echo "全文存在：$LOG"
