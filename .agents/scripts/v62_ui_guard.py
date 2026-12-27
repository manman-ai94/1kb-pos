#!/usr/bin/env python3
"""
1Kb 酒吧收银系统 · Antigravity PostToolUse 前端 v62 样式与小程序红线守卫（0-Token 毫秒级）

触发条件：仅当 edit_file / write_file 成功修改了 代码/app/src/v62/ 或 sub-shop/ 下的 .vue / .ts 文件时运行；
检查项：
1. 跑 make_v63_css.py --check（核验缺失类名 / 禁写 <svg> / 禁写 <Transition> / 必带 virtualHost: true / @ts-nocheck 漏导核心符号）
2. 全部通过返回 {}（零干扰）；有新冒出违规时通过 overwriteResult 即时告警，不等到打包才翻车。
"""

import json
import os
import subprocess
import sys


def emit(payload: dict) -> None:
    sys.stdout.write(json.dumps(payload, ensure_ascii=False) + "\n")
    sys.exit(0)


def main() -> None:
    try:
        data = json.load(sys.stdin)
    except Exception:
        emit({})

    if data.get("error"):
        emit({})

    tool_call = data.get("toolCall") or {}
    name = tool_call.get("name") or ""
    if name not in ("edit_file", "write_file"):
        emit({})

    args = tool_call.get("args") or {}
    path = str(args.get("Path") or "")
    norm = "/" + path.replace("\\", "/").lstrip("/")
    if not any(seg in norm for seg in ("/代码/app/src/v62/", "/代码/app/src/sub-shop/", "/代码/app/src/sub-report/")) or not norm.endswith((".vue", ".ts")):
        emit({})

    # hooks.json 所在目录是 <repo>/.agents，上一级即为仓库根
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    checker = os.path.join(repo_root, "界面稿", "6.3-全端升级方案", "make_v63_css.py")
    if not os.path.isfile(checker):
        emit({})

    try:
        proc = subprocess.run(
            ["python3", checker, "--check"],
            cwd=repo_root,
            capture_output=True,
            text=True,
            timeout=10,
        )
    except Exception:
        emit({})

    if proc.returncode == 0:
        emit({})

    out = ((proc.stdout or "") + "\n" + (proc.stderr or "")).strip()
    lines = [ln for ln in out.splitlines() if ln.strip()][:12]
    summary = "\n".join(lines)
    emit({
        "overwriteResult": (
            f"已写入 {os.path.basename(norm)}，但 1Kb 0-Token 样式/小程序门禁发现新违规（请立刻修复）：\n"
            f"{summary}"
        )
    })


if __name__ == "__main__":
    main()
