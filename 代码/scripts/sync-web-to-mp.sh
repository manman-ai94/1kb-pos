#!/usr/bin/env bash
# 一键将网页实时工作台确认好的 UI/交互改动同步打包并发布到微信小程序体验版
# 底层原理：网页工作台与微信小程序 100% 共用同一份源码（代码/app/src/v62/），零人工二次复刻。
#
# 用法：
#   1. 仅本地校验打包与体验包同源一致性（不上传微信）：
#      bash 代码/scripts/sync-web-to-mp.sh --check-only
#   2. 一键校验 + 打包 + 连通性抽检 + 上传微信体验版（须老板确认后执行）：
#      bash 代码/scripts/sync-web-to-mp.sh <版本号> "<更新说明>"
#      例：bash 代码/scripts/sync-web-to-mp.sh 0.6.10 "看板5渠道配色与桌台区域状态联动"
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

CHECK_ONLY=0
if [ "${1:-}" = "--check-only" ]; then
  CHECK_ONLY=1
  shift
fi

VER="${1:-}"
DESC="${2:-}"

if [ "$CHECK_ONLY" -eq 0 ] && { [ -z "$VER" ] || [ -z "$DESC" ]; }; then
  echo "用法："
  echo "  仅本地预检打包（不上传）：bash 代码/scripts/sync-web-to-mp.sh --check-only"
  echo "  一键同步上传微信体验版：  bash 代码/scripts/sync-web-to-mp.sh <版本号> \"<更新说明>\""
  exit 2
fi

echo "=== [1/3] 网页工作台与小程序同源硬门禁（CSS 检查 + TypeScript 0 错 + 打本机小程序包） ==="
bash "$ROOT/.agents/skills/1kb-feature-delivery/scripts/fast-check.sh" --fe --mp

if [ "$CHECK_ONLY" -eq 1 ]; then
  echo "=== [2/3] 试打体验版小程序包（连 pos.1kb2027.com）并核对零差异 ==="
  bash "$ROOT/代码/scripts/build-mp-tiyan.sh"
  python3 - "$ROOT/代码/app/dist/build/mp-weixin" "$ROOT/代码/app/dist/tiyan/mp-weixin" <<'PY'
import os, hashlib, sys
def tree(r):
    d = {}
    for dp, _, fs in os.walk(r):
        for f in fs:
            p = os.path.join(dp, f)
            d[os.path.relpath(p, r)] = hashlib.md5(open(p, 'rb').read()).hexdigest()
    return d
A, B = tree(sys.argv[1]), tree(sys.argv[2])
diff = sorted(set(A) ^ set(B)) + sorted(k for k in A if k in B and A[k] != B[k])
print(f"文件总数校验：{len(A)} vs {len(B)}，差异文件：{diff}")
if not (set(diff) <= {'project.config.json', 'utils/config.js'}):
    print("FAIL：体验包与本机包存在意外差异！", file=sys.stderr)
    sys.exit(1)
print("OK [sync-check] 网页同源源码 -> 微信小程序体验包 100% 校验通过，可随时一键上传！")
PY
  echo "=== [3/3] --check-only 模式完成（未上传微信） ==="
  exit 0
fi

echo "=== [2/3] 同步打包体验版并上传微信（版本号：${VER}） ==="
bash "$ROOT/代码/scripts/upload-mp-tiyan.sh" "$VER" "$DESC"

echo "=== [3/3] 一键同步完成！微信体验版已更新为 ${VER} ==="
