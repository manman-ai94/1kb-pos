#!/bin/bash
# 1Kb 本机一键快速 CI 体检脚本（不依赖微信开发者工具，适合每次提交前 30 秒速查）
# 完整发版门禁运行：bash .agents/skills/1kb-feature-delivery/scripts/fast-check.sh --fe --mp all && python3 代码/scripts/helium-audit.py
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
export PATH="/opt/homebrew/bin:/usr/local/bin:$HOME/.local/bin:$PATH"
cd "$ROOT"

echo "=== [1/4] 机密文件防泄露检查 ==="
if git ls-files | grep -E '^(代码/\.env\.(local|tiyan)|代码/给何吉的留言\.txt)$|(^|/)(\.env\.tiyan\.local|[^/]*账号\.md|给何吉的留言\.txt)$|\.(pem|key|p12|jks)$'; then
  echo "❌ 拦截：发现机密账号文件已进入 Git 索引！"
  exit 1
fi
echo "✅ 通过"

echo "=== [2/4] 6.3 样式门禁 (make_v63_css.py --check) ==="
python3 界面稿/6.3-全端升级方案/make_v63_css.py --check

echo "=== [3/4] 前端类型检查 (vue-tsc) ==="
( cd 代码/app && node node_modules/vue-tsc/bin/vue-tsc.js --noEmit )
echo "✅ 0 错"

echo "=== [4/4] Antigravity 插件与安全钩子自检 ==="
agy plugin validate --strict "$ROOT/.agents/plugins/1kb-mcp-arsenal"
python3 - <<'PY'
import json, subprocess, pathlib
root = pathlib.Path('.agents')
assert '1kb-safety-guard' in json.loads((root / 'hooks.json').read_text())
for expected, payload in [
    ('deny', {'toolCall': {'name': 'read_file', 'args': {'Path': '代码/.env.tiyan'}}}),
    ('deny', {'toolCall': {'name': 'run_command', 'args': {'CommandLine': 'git push --force'}}}),
    ('allow', {'toolCall': {'name': 'read_file', 'args': {'Path': 'GEMINI.md'}}}),
]:
    out = subprocess.check_output(['python3', './scripts/safety_guard.py'], cwd=str(root), input=json.dumps(payload), text=True)
    assert json.loads(out)['decision'] == expected
print('✅ 安全钩子校验通过')
PY

echo ""
echo "🎉 本机快速 CI 全部通过！"
