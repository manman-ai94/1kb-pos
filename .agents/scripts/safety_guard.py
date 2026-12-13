#!/usr/bin/env python3
"""
1Kb 酒吧收银系统 · Antigravity PreToolUse 安全红线守卫（毫秒级）

硬拦截以下高危误操作（其余一切正常放行）：
1. 读取、篡改、打印或强制暂存 5 个机密账号文件（.env.local / .env.tiyan / *账号.md / 给何吉的留言.txt）
2. 对体验环境 pos.1kb2027.com 运行自动化测试
3. 执行破坏性 Git 命令（git push --force / git reset --hard）或删除数据库备份目录
"""

import json
import re
import sys

SECRET_PATH_RE = re.compile(
    r"(^|/)(\.env\.local|\.env\.tiyan(\.local)?|[^/]*账号\.md|给何吉的留言\.txt)$"
)
SECRET_CMD_RE = re.compile(
    r"(\.env\.local|\.env\.tiyan|本机测试账号\.md|体验环境账号\.md|给何吉的留言\.txt)"
)
SECRET_LEAK_VERBS_RE = re.compile(
    r"\b(cat|head|tail|less|more|sed|awk|grep|rg|git\s+add|cp|mv|rm|echo|python3?)\b"
)
DESTRUCTIVE_GIT_RE = re.compile(
    r"\bgit\s+(push\b[^\n]*(\s--force\b|\s-f\b)|reset\s+--hard\b)"
)
DESTRUCTIVE_RM_RE = re.compile(
    r"\brm\s+-[a-zA-Z]*r[a-zA-Z]*f[a-zA-Z]*\s+(/($|\s)|~|\"?[^\"'\s]*(数据库备份|备份))"
)
TIYAN_TEST_RE = re.compile(
    r"(node\s+--test[^\n]*pos\.1kb2027\.com|pos\.1kb2027\.com[^\n]*node\s+--test)"
)


def emit(decision: str, reason: str = "") -> None:
    payload = {"decision": decision}
    if reason:
        payload["reason"] = reason
    sys.stdout.write(json.dumps(payload, ensure_ascii=False) + "\n")
    sys.exit(0)


def main() -> None:
    try:
        data = json.load(sys.stdin)
    except Exception:
        emit("allow")

    tool_call = data.get("toolCall") or {}
    name = tool_call.get("name") or ""
    args = tool_call.get("args") or {}

    if name in ("read_file", "write_file", "edit_file"):
        path = str(args.get("Path") or "")
        if path and SECRET_PATH_RE.search(path):
            emit(
                "deny",
                f"1Kb 安全门禁拦截：禁止直接读写机密账号文件 ({path})。请遵守 GEMINI.md / CLAUDE.md 保密红线。",
            )
        emit("allow")

    if name == "run_command":
        cmd = str(args.get("CommandLine") or "")
        if SECRET_CMD_RE.search(cmd) and SECRET_LEAK_VERBS_RE.search(cmd):
            emit(
                "deny",
                "1Kb 安全门禁拦截：禁止在终端命令中读取、修改、删除或暂存机密账号文件。",
            )
        if TIYAN_TEST_RE.search(cmd):
            emit(
                "deny",
                "1Kb 安全门禁拦截：严禁对着体验环境 pos.1kb2027.com 运行自动化测试。",
            )
        if DESTRUCTIVE_GIT_RE.search(cmd):
            emit(
                "deny",
                "1Kb 安全门禁拦截：禁止未经老板明确指令执行 git push --force 或 git reset --hard。",
            )
        if DESTRUCTIVE_RM_RE.search(cmd):
            emit(
                "deny",
                "1Kb 安全门禁拦截：禁止 rm -rf 删除系统目录或数据库/代码备份目录。",
            )
        emit("allow")

    emit("allow")


if __name__ == "__main__":
    main()
