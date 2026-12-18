#!/usr/bin/env python3
"""
1Kb · Gemini Helium (xhigh 最高档) 自动化审计与架构闭门会工具

用法：
  # 1. 审当前工作区改动（自动打包 git diff + 所有改动文件的完整带行号源码，零上下文盲区）
  python3 代码/scripts/helium-audit.py

  # 2. 审指定提交区间（如最近一次提交）
  python3 代码/scripts/helium-audit.py --diff HEAD~1..HEAD

  # 3. 附带上下游关联文件一起深度审计
  python3 代码/scripts/helium-audit.py --diff HEAD~1..HEAD --extra 代码/app/src/v62/live/enter.ts

  # 4. 指定文件全量深审
  python3 代码/scripts/helium-audit.py --files 代码/app/src/v62/Shell.vue

  # 5. Neon × Helium 闭门架构研讨（同样默认 xhigh 最高档）
  python3 代码/scripts/helium-audit.py --meeting "设计存酒入库审核与商品套餐拆分方案" --files ...
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile
import time

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../.."))
GEMINI_BIN = os.path.expanduser("~/.local/bin/gemini-api")
DEFAULT_MODEL = "gemini-4-helium"
DEFAULT_LEVEL = "xhigh"

AUDIT_SYSTEM = (
    "你是 1Kb 酒吧收银系统（Java Spring Boot + MySQL + uni-app 微信小程序/H5）的严苛红队代码审计员。"
    "严禁瞎编、严禁凑数、严禁废话。你同时拿到了精准 git diff 与每个改动文件的完整带行号源码（无上下文盲区）。"
    "请重点核查：1) 算钱分单位/并发锁/定时任务/幂等/权限与多租户隔离；"
    "2) 微信小程序编译禁区（@click.self、SVG、??/?.、条件编译 #ifdef/#ifndef、安全区、状态残留、防连点、wx.showModal 按钮文案严禁超过 4 字）；"
    "3) 本次改动是否引入任何新 Bug 或副作用。"
    "严格按结构输出：【1) 结论（通过 / 需返工）】【2) 问题清单（按 P0/P1/P2，写明 文件:行号 + 复现路径 + 修复方案；无真问题直接写无）】。"
)

MEETING_SYSTEM = (
    "你是 1Kb 酒吧收银系统的红队架构参谋，正在与主程 Neon 开内部闭门会。"
    "项目红线：后端全用整数分算账、先锁行再查幂等 ridKeeper、签单不计实收、存酒关模块也须只读可取、面向 3-15 人暗场清吧单手快节奏操作。"
    "请直接挑刺、给出最容易踩坑的并发/资金/权限边界、最精简改表与暗场单手流程，用简洁大白话直击要害。"
)


def is_safe_path(rel_path: str) -> bool:
    base = os.path.basename(rel_path)
    if base.startswith(".env"):
        return False
    if "账号" in base or "留言" in base:
        return False
    return True


def git_output(args):
    p = subprocess.run(["git", "-C", REPO_ROOT] + args, capture_output=True, text=True)
    return p.stdout


def number_file(rel_path: str) -> str:
    full = rel_path if os.path.isabs(rel_path) else os.path.join(REPO_ROOT, rel_path)
    if not os.path.isfile(full):
        return ""
    if not is_safe_path(full):
        raise SystemExit(f"安全门禁拦截：禁止打包机密文件 {rel_path}")
    lines = open(full, encoding="utf-8", errors="ignore").readlines()
    rel = os.path.relpath(full, REPO_ROOT)
    body = "".join(f"{i:4d}: {ln}" for i, ln in enumerate(lines, 1))
    return f"\n===== FULL FILE (WITH LINE NUMBERS): {rel} =====\n{body}\n"


def main():
    ap = argparse.ArgumentParser(description="1Kb Gemini Helium (xhigh) 审计与闭门会脚本")
    ap.add_argument("--diff", nargs="?", const="WORKTREE", default=None, help="审 diff（默认工作区，或传如 HEAD~1..HEAD）")
    ap.add_argument("--files", nargs="*", default=[], help="指定完整源码文件列表")
    ap.add_argument("--extra", nargs="*", default=[], help="附加的上下游关联完整源码文件")
    ap.add_argument("--meeting", type=str, default=None, help="闭门架构研讨议题")
    ap.add_argument("--level", type=str, default=DEFAULT_LEVEL, choices=["minimal", "low", "medium", "high", "xhigh"])
    ap.add_argument("--model", type=str, default=DEFAULT_MODEL)
    ap.add_argument("--prompt", type=str, default="", help="自定义补充要求")
    ap.add_argument("--no-full", action="store_true", help="仅传 git diff（不附加完整源码，适合超大跨文件改动防超窗）")
    args = ap.parse_args()

    if not os.path.exists(GEMINI_BIN):
        raise SystemExit(f"未找到 {GEMINI_BIN}，请先安装 gemini-api CLI")

    sections = []
    full_files = []

    if args.meeting:
        system = MEETING_SYSTEM
        prompt = f"【内部闭门会议题】\n{args.meeting}\n" + (f"\n补充说明：{args.prompt}" if args.prompt else "")
        full_files.extend(args.files + args.extra)
    else:
        system = AUDIT_SYSTEM
        diff_mode = args.diff if args.diff is not None else ("WORKTREE" if not args.files else None)
        if diff_mode == "WORKTREE":
            diff_txt = git_output(["diff", "HEAD"])
            changed = [x.strip() for x in git_output(["diff", "--name-only", "HEAD"]).splitlines() if x.strip()]
            if diff_txt.strip():
                sections.append("===== GIT DIFF (WORKTREE vs HEAD) =====\n" + diff_txt)
            if not args.no_full:
                full_files.extend(changed)
        elif diff_mode:
            diff_txt = git_output(["diff", diff_mode])
            changed = [x.strip() for x in git_output(["diff", "--name-only", diff_mode]).splitlines() if x.strip()]
            if diff_txt.strip():
                sections.append(f"===== GIT DIFF ({diff_mode}) =====\n" + diff_txt)
            if not args.no_full:
                full_files.extend(changed)
        full_files.extend(args.files + args.extra)
        prompt = args.prompt or "请结合附件中的精准 git diff 和每个改动文件的完整带行号源码，执行最高强度代码审计与闭环核验。"

    seen = set()
    code_exts = (".java", ".vue", ".ts", ".js", ".mjs", ".sql", ".py", ".sh", ".css", ".json", ".yaml", ".yml", ".pos")
    for f in full_files:
        if f in seen:
            continue
        seen.add(f)
        if not is_safe_path(f):
            continue
        if args.diff is not None and not f.endswith(code_exts) and f not in args.files and f not in args.extra:
            continue
        txt = number_file(f)
        if txt:
            sections.append(txt)

    if not sections and not args.meeting:
        raise SystemExit("没有检测到待审改动或源码文件。")

    payload = "\n".join(sections)
    est_in = int(len(payload) / 3.0)
    if args.level == "xhigh" and est_in > 50_000:
        sys.stderr.write(f"[Helium 提示] 预估输入 ~{est_in:,} tokens 较大，若触及 xhigh 65536 思考上限将自动降档 high 重试。\n")

    tmp_in = None
    if sections:
        fd, tmp_in = tempfile.mkstemp(prefix="helium_audit_", suffix=".txt")
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(payload)

    def run_once(level: str):
        cmd = [
            GEMINI_BIN, "generate",
            "-m", args.model,
            "--stream=false",
            "-o", "json",
            "--body", json.dumps({"generation_config": {"thinking_level": level}}),
            "--system", system,
        ]
        if tmp_in:
            cmd.extend(["-i", tmp_in])
        cmd.append(prompt)
        t0 = time.time()
        p = subprocess.run(cmd, capture_output=True, text=True)
        elapsed = time.time() - t0
        if p.returncode != 0:
            sys.stderr.write(p.stderr or p.stdout)
            raise SystemExit(p.returncode)
        data = json.loads(p.stdout)
        texts = []
        for step in data.get("steps", []):
            if step.get("type") == "model_output":
                for item in step.get("content", []):
                    if isinstance(item, dict) and "text" in item:
                        texts.append(item["text"])
        return data, texts, elapsed

    try:
        used_level = args.level
        data, texts, elapsed = run_once(used_level)
        usage = data.get("usage") or {}
        out_tok = usage.get("total_output_tokens") or 0
        thk_tok = usage.get("total_thought_tokens") or 0
        if used_level == "xhigh" and (out_tok == 0 or not "".join(texts).strip()) and thk_tok >= 60_000:
            sys.stderr.write(f"[Helium 自动防溢出] xhigh 思考耗尽 {thk_tok:,} tokens 导致输出为空，自动降档 high 重试...\n")
            used_level = "high"
            data, texts, elapsed = run_once(used_level)
    finally:
        if tmp_in and os.path.exists(tmp_in):
            os.remove(tmp_in)

    usage = data.get("usage") or {}
    in_tok = usage.get("total_input_tokens") or 0
    out_tok = usage.get("total_output_tokens") or 0
    thk_tok = usage.get("total_thought_tokens") or 0
    est_usd = (in_tok * 1.50 + (out_tok + thk_tok) * 7.50) / 1_000_000.0

    print(f"[Helium {used_level}] elapsed={elapsed:.1f}s | in={in_tok:,} out={out_tok:,} thought={thk_tok:,} | est=${est_usd:.4f} (~¥{est_usd*7.2:.2f})")
    print("=" * 60)
    for t in texts:
        print(t)


if __name__ == "__main__":
    main()
