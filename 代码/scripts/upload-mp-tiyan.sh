#!/bin/bash
# 把连体验环境的小程序包传到微信（开发版；设过体验版以后，后台那一行"体验版"的标会自己跟到新版本上）。
# 用法（在 代码/ 里）：bash scripts/upload-mp-tiyan.sh <版本号> "<备注>"
#   例：bash scripts/upload-mp-tiyan.sh 0.6.0 "商家端 6.3 看板和桌台 连体验环境"
# 它做的事：重新打体验包（build-mp-tiyan.sh 自带核对）→ 跟本机走查过的那份包逐个文件比（只许 config.js、project.config.json 不一样）
#           → 模拟器里用不存在的假账号试连不连得上体验环境 → 关掉那个窗口、等端口放掉 → 上传 → 认输出里的"✔ upload"。
# 每次上传前先问用户（或者用户已经明说了这一次可以传）。上传失败时 cli 的退出码也是 0，所以只认"✔ upload"。
set -uo pipefail
cd "$(dirname "$0")/.."
VER="${1:-}"; DESC="${2:-}"
[ -n "$VER" ] && [ -n "$DESC" ] || { echo "用法：bash scripts/upload-mp-tiyan.sh <版本号> \"<备注>\""; exit 2; }
CLI=/Applications/wechatwebdevtools.app/Contents/MacOS/cli
P="$PWD/app/dist/tiyan/mp-weixin"; L="$PWD/app/dist/build/mp-weixin"
TMP="${TMPDIR:-/tmp}/1kb-upload-$VER"; mkdir -p "$TMP"
OUT="$PWD/../文档/整改/过程记录/上传回执"; mkdir -p "$OUT"
wait_s() { local n=0; until [ $n -ge "$1" ]; do sleep 1; n=$((n+1)); done; }

echo "== 1. 开发者工具登录着没有"
"$CLI" islogin 2>&1 | grep -q '✔ islogin' || { echo "开发者工具没登录，先在开发者工具里扫码登录"; exit 1; }

echo "== 2. 打体验包"
bash scripts/build-mp-tiyan.sh > "$TMP/build.log" 2>&1 || { tail -5 "$TMP/build.log"; echo "体验包没打成"; exit 1; }
grep -E '包的大小|核对过了' "$TMP/build.log"

echo "== 3. 跟本机走查过的那份包逐个文件比"
python3 - "$L" "$P" <<'PY' || exit 1
import os, hashlib, sys
def tree(r):
    d = {}
    for dp, _, fs in os.walk(r):
        for f in fs:
            p = os.path.join(dp, f); d[os.path.relpath(p, r)] = hashlib.md5(open(p, 'rb').read()).hexdigest()
    return d
A, B = tree(sys.argv[1]), tree(sys.argv[2])
diff = sorted(set(A) ^ set(B)) + sorted(k for k in A if k in B and A[k] != B[k])
print(len(A), '个文件对', len(B), '个，不一样的：', diff)
sys.exit(0 if set(diff) <= {'project.config.json', 'utils/config.js'} else 1)
PY

echo "== 4. 模拟器里用假账号试连得上体验环境（另开端口 9421）"
"$CLI" close --project "$P" > /dev/null 2>&1; wait_s 4
"$CLI" auto --project "$P" --auto-port 9421 2>&1 | grep -E '✔ auto|✖' | tail -1
n=0; until nc -z 127.0.0.1 9421 2>/dev/null || [ $n -ge 60 ]; do sleep 2; n=$((n+1)); done
node "../文档/整改/过程记录/换正式AppID-2026-12-07/脚本/check-tiyan-mp.mjs" "$OUT/体验包-$VER-假账号登录.png" > "$TMP/conn.log" 2>&1
grep -E '直接发请求|登录页上的提示' "$TMP/conn.log"
grep -q '账号或密码不正确' "$TMP/conn.log" || { echo "连不上体验环境（或者域名没放行），不传"; "$CLI" close --project "$P" > /dev/null 2>&1; exit 1; }

echo "== 5. 关掉那个窗口，等端口放掉再传（紧跟着传会卡住）"
"$CLI" close --project "$P" 2>&1 | tail -1
n=0; until ! nc -z 127.0.0.1 9421 2>/dev/null || [ $n -ge 20 ]; do sleep 2; n=$((n+1)); done; wait_s 10

echo "== 6. 上传 $VER"
# 回执要用 --info-output、路径不带中文（-i 是二维码的输出，带中文路径会报"二维码输出路径无效"）
"$CLI" upload --project "$P" -v "$VER" -d "$DESC" --info-output "$TMP/receipt.json" > "$TMP/upload.log" 2>&1
if grep -q '✔ upload' "$TMP/upload.log"; then
  cp "$TMP/receipt.json" "$OUT/上传回执-$VER.json" 2>/dev/null
  echo "✔ 传上去了：${VER}　$(TZ=Asia/Shanghai date '+北京时间 %m-%d %H:%M:%S')　$(tr -d '\n ' < "$TMP/receipt.json" | cut -c1-80)"
else
  grep -E '✖|message' "$TMP/upload.log" | head -5; echo "没传上去"; exit 1
fi
