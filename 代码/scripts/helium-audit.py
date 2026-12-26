#!/usr/bin/env python3
"""
1Kb · Gemini Decision 2 自动分级闸 + Helium 自动化审计与闭门会工具

用法：
  # 1. 自动分级（先跑 gemini-decision-2 0输出Token 判 L1/L2/L3，再自动匹配 medium/high/xhigh）
  python3 代码/scripts/helium-audit.py
  python3 代码/scripts/helium-audit.py --diff HEAD~1..HEAD

  # 2. 仅跑 0输出Token 风险分流预判（不调用 Helium，~1s，零写废话）
  python3 代码/scripts/helium-audit.py --decide-only --diff HEAD~1..HEAD

  # 3. 附带上下游关联文件一起深度审计，或显式强制思考档位
  python3 代码/scripts/helium-audit.py --diff HEAD~1..HEAD --extra 代码/app/src/v62/live/enter.ts
  python3 代码/scripts/helium-audit.py --level xhigh --diff HEAD~1..HEAD

  # 4. Neon × Helium 闭门架构研讨（默认 xhigh 最高档）
  python3 代码/scripts/helium-audit.py --meeting "设计真支付回调与孤儿单对账方案" --files ...

  # 5. 第三层背对背零上下文异构终审兜底（Opus 5.5 遇 429 时一键切换，绝不附带 Helium 报告）
  python3 代码/scripts/helium-audit.py --l3-carbon --diff HEAD~1..HEAD

  # 6. 本机离线自测（0 API 调用）
  python3 代码/scripts/helium-audit.py --selftest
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
CARBON_FALLBACK_MODEL = "gemini-4-carbon"
DECIDE_MODEL = "gemini-decision-2"
DECIDE_MAX_BYTES = 28_000
DOC_EXTS = (".md", ".txt", ".rst")

# 命中即强升 L3（确定性规则兜底，绝不漏掉核心资金/锁/权限/改表）
L3_PATH_KEYWORDS = (
    "sql/bar/",
    "BarPay",
    "BarOrder",
    "BarPerm",
    "BarShift",
    "BarSettle",
    "BarMinSpend",
    "BarMember",
    "BarVoid",
    "BarWine",
    "BarRefund",
    "BarCredit",
    "BarGuestService",
    "paychannel",
)

DECIDE_QUESTIONS = {
    "touches_money": {
        "type": "noul",
        "instructions": "Does this diff touch money calculations (cents/amount), payment, refund, credit/sign-bill, minimum spend, discounts, deposits, revenue totals, or commissions?",
    },
    "touches_concurrency": {
        "type": "noul",
        "instructions": "Does this diff touch database row locks (FOR UPDATE), transaction boundaries, retry/deadlock logic, scheduled jobs, or idempotency keys (ridKeeper/requestId)?",
    },
    "touches_permissions": {
        "type": "noul",
        "instructions": "Does this diff touch authentication, role/permission checks (BarPermService/PreAuthorize), or multi-tenant isolation (tenant_id)?",
    },
    "touches_sql_or_state": {
        "type": "noul",
        "instructions": "Does this diff modify SQL schema/migrations or core table/order/wine/booking state transitions (open, settle, clear, cancel, reopen, swap)?",
    },
    "has_new_module_or_refactor": {
        "type": "noul",
        "instructions": "Does this diff introduce a major new module/feature or broad multi-file refactor rather than a small targeted fix?",
    },
    "touches_mp_ui_risk": {
        "type": "noul",
        "instructions": "Does this diff touch WeChat Mini Program / Uni-app risks such as showModal button text (>4 Chinese chars), SVG, Transition, optional chaining/nullish syntax, safe-area/capsule padding, @ts-nocheck files, or sub-shop/v62 boundaries?",
    },
    "touches_logic_or_events": {
        "type": "noul",
        "instructions": "Does this diff modify runtime logic, reactive state, event handlers, form submission, modals, or API calls (rather than pure static copy/CSS/docs)?",
    },
    "touches_multi_entry": {
        "type": "noul",
        "instructions": "Does this change likely have sibling entry points (e.g., multiple approval/void/verify/checkout entries) that could be missed if not synced?",
    },
}

TIER_TO_LEVEL = {
    "L1": "medium",
    "L2": "high",
    "L3": "xhigh",
}

AUDIT_SYSTEM = (
    "你是 1Kb 酒吧收银系统（Java Spring Boot + MySQL + uni-app 微信小程序/H5，主目录 v62/ 与 sub-shop/）的严苛红队代码审计员。"
    "严禁瞎编、严禁凑数、严禁废话。你同时拿到了精准 git diff 与每个改动文件的完整带行号源码（无上下文盲区）。"
    "请重点核查：1) 算钱分单位/并发锁序/定时任务/幂等 ridKeeper/权限与多租户隔离；"
    "2) 微信小程序编译与分包禁区（@click.self、SVG、??/?.、条件编译、安全区、状态残留、防连点、wx.showModal 按钮严禁超过 4 字、v62↔sub-shop 边界与 @ts-nocheck 符号导入）；"
    "3) 本次改动是否引入任何新 Bug、漏改同类入口或副作用。"
    "反附和原则：每条 P0/P1 必须附可证伪的最小复现路径或验证命令（供主程先红后绿证伪）；无真问题直接写无。"
    "严格按结构输出：【1) 结论（通过 / 需返工）】【2) 问题清单（按 P0/P1/P2，写明 文件:行号 + 复现路径 + 验证方法 + 修复方案；无真问题直接写无）】。"
)

L3_CARBON_SYSTEM = (
    "你是 1Kb 酒吧收银系统的独立 L3 钱袋子异构红队审计官（零历史上下文、背对背只读模式，未参考任何前序模型审计结论）。"
    "严禁凑数、严禁抠像素/文案风格。你只专注猎杀致命与高危漏洞："
    "1) 跨服务漏锁、FOR UPDATE 间隙锁放大、锁序反转死锁、REPEATABLE READ 旧快照；"
    "2) 整数分算账失衡、折扣/抹零/低消/退款/签单/存酒/提成口径穿透、非收款路径漏释放状态；"
    "3) 越权绕过、多租户 tenant_id 漏隔离、幂等 ridKeeper 置前、风控账本漏留痕。"
    "反附和原则：每条 P0/P1 必须附 文件:行号 + 可证伪的并发/资金复现路径 + 最小修复方案；无真问题直接写【通过】。"
    "输出格式：【1) 结论（通过 / 需返工）】【2) 问题清单（P0/P1/高危P2，无真问题直接写无）】。"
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


def classify_tier(changed_files: list[str], probs: dict[str, float]) -> tuple[str, list[str]]:
    reasons = []
    for f in changed_files:
        for kw in L3_PATH_KEYWORDS:
            if kw in f:
                reasons.append(f"path:{kw}({f})")
                break
    for k in ("touches_money", "touches_concurrency", "touches_permissions", "touches_sql_or_state", "has_new_module_or_refactor"):
        if probs.get(k, 0.0) >= 0.55:
            reasons.append(f"{k}={probs[k]:.2f}")
    if reasons:
        return "L3", reasons

    l2_reasons = []
    for k in ("touches_mp_ui_risk", "touches_logic_or_events", "touches_multi_entry"):
        if probs.get(k, 0.0) >= 0.50:
            l2_reasons.append(f"{k}={probs[k]:.2f}")
    if len(changed_files) >= 3:
        l2_reasons.append(f"files={len(changed_files)}")
    if l2_reasons:
        return "L2", l2_reasons

    return "L1", ["static_or_docs_small"]


def _risk_rank(path: str) -> int:
    if any(kw in path for kw in L3_PATH_KEYWORDS):
        return 0
    if path.endswith(".java") or "/live/" in path or "/logic/" in path or "/api/" in path:
        return 1
    if path.endswith((".vue", ".ts", ".js", ".mjs", ".py", ".sh", ".yml", ".yaml")):
        return 2
    if path.endswith(DOC_EXTS):
        return 4
    return 3


def filter_and_prioritize_diff(diff_txt: str, changed_files: list[str]) -> tuple[str, list[str], bool]:
    """剔除纯文档噪声防止误报 L3，并将高危代码 diff 排在最前面再供 Decision-2 截断评估。"""
    non_doc_files = [f for f in changed_files if not f.endswith(DOC_EXTS)]
    if changed_files and not non_doc_files:
        return "", [], True

    if "diff --git " not in diff_txt:
        return diff_txt, non_doc_files or changed_files, False

    chunks = []
    parts = diff_txt.split("diff --git ")
    for p in parts[1:]:
        header = p.splitlines()[0] if p else ""
        # 解析 b/<path>
        toks = header.split(" b/", 1)
        rel = toks[1].strip() if len(toks) == 2 else header
        if rel.endswith(DOC_EXTS):
            continue
        chunks.append((_risk_rank(rel), rel, "diff --git " + p))

    if not chunks:
        return "", non_doc_files, not non_doc_files

    chunks.sort(key=lambda item: (item[0], item[1]))
    ordered_diff = "".join(c[2] for c in chunks)
    ordered_files = sorted(non_doc_files or [c[1] for c in chunks], key=lambda f: (_risk_rank(f), f))
    return ordered_diff, ordered_files, False


def run_decision_triage(diff_txt: str, changed_files: list[str]) -> tuple[str, str, list[str], dict[str, float], int]:
    filtered_diff, code_files, is_docs_only = filter_and_prioritize_diff(diff_txt, changed_files)
    if is_docs_only:
        sys.stderr.write("[Decision-2 0输出预判] 纯文档改动短路 => tier=L1 (medium) | in=0 out=0\n")
        return "L1", TIER_TO_LEVEL["L1"], ["docs_only_shortcircuit"], {}, 0

    sample = f"Changed non-doc files ({len(code_files)}):\n" + "\n".join(code_files[:60]) + "\n\n" + filtered_diff
    encoded = sample.encode("utf-8")
    if len(encoded) > DECIDE_MAX_BYTES:
        sample = encoded[:DECIDE_MAX_BYTES].decode("utf-8", errors="ignore") + "\n...[truncated after risk-priority sort]..."

    body = json.dumps({"questions": DECIDE_QUESTIONS}, ensure_ascii=False)
    cmd = [GEMINI_BIN, "decide", "-m", DECIDE_MODEL, "--stdin", "-o", "json", "--body", body]
    t0 = time.time()
    try:
        p = subprocess.run(cmd, input=sample, capture_output=True, text=True, timeout=30)
        elapsed = time.time() - t0
        if p.returncode != 0:
            raise RuntimeError((p.stderr or p.stdout).strip()[:300])
        data = json.loads(p.stdout)
        answers = data.get("answers") or {}
        probs = {k: float(v.get("noul", 0.0)) for k, v in answers.items() if isinstance(v, dict)}
        in_tok = int((data.get("usage") or {}).get("total_input_tokens") or 0)
        tier, reasons = classify_tier(code_files, probs)
        sys.stderr.write(
            f"[Decision-2 0输出预判] {elapsed:.2f}s | in={in_tok:,} out=0 | tier={tier} ({TIER_TO_LEVEL[tier]}) | reasons={', '.join(reasons)}\n"
        )
        return tier, TIER_TO_LEVEL[tier], reasons, probs, in_tok
    except Exception as exc:
        tier, reasons = classify_tier(code_files, {})
        fallback_tier = "L3" if tier == "L3" else "L2"
        sys.stderr.write(f"[Decision-2 降级提示] 调用失败（{exc}），保守按 {fallback_tier} ({TIER_TO_LEVEL[fallback_tier]}) 继续。\n")
        return fallback_tier, TIER_TO_LEVEL[fallback_tier], reasons + ["decide_fallback"], {}, 0


def run_selftest() -> None:
    assert not is_safe_path("代码/.env.tiyan")
    assert not is_safe_path("代码/体验环境账号.md")
    assert not is_safe_path("代码/给何吉的留言.txt")
    assert is_safe_path("代码/app/src/sub-shop/ShopGoods.vue")
    assert classify_tier(["代码/app/src/v62/views/Home.vue"], {"touches_logic_or_events": 0.1})[0] == "L1"
    assert classify_tier(["a.vue", "b.vue", "c.vue"], {})[0] == "L2"
    assert classify_tier(["a.vue"], {"touches_mp_ui_risk": 0.8})[0] == "L2"
    assert classify_tier(["代码/backend/sql/bar/127.sql"], {})[0] == "L3"
    assert classify_tier(["a.java"], {"touches_money": 0.9})[0] == "L3"
    assert TIER_TO_LEVEL["L1"] == "medium" and TIER_TO_LEVEL["L2"] == "high" and TIER_TO_LEVEL["L3"] == "xhigh"
    assert "sub-shop/" in AUDIT_SYSTEM and "反附和原则" in AUDIT_SYSTEM
    # 纯文档短路 & 高危优先排序验证
    _, doc_files, is_docs = filter_and_prioritize_diff("diff --git a/GEMINI.md b/GEMINI.md\n+showModal", ["GEMINI.md"])
    assert is_docs and doc_files == []
    sample_diff = (
        "diff --git a/a.md b/a.md\n+doc\n"
        "diff --git a/代码/app/src/styles/k63.css b/代码/app/src/styles/k63.css\n+.x{}\n"
        "diff --git a/代码/backend/sql/bar/127.sql b/代码/backend/sql/bar/127.sql\n+ALTER TABLE\n"
    )
    fdiff, ffiles, is_docs2 = filter_and_prioritize_diff(sample_diff, ["a.md", "代码/app/src/styles/k63.css", "代码/backend/sql/bar/127.sql"])
    assert not is_docs2 and "a.md" not in fdiff and fdiff.startswith("diff --git a/代码/backend/sql/bar/127.sql")
    assert ffiles[0] == "代码/backend/sql/bar/127.sql"
    assert CARBON_FALLBACK_MODEL == "gemini-4-carbon" and "背对背" in L3_CARBON_SYSTEM
    print("✅ helium-audit.py selftest passed")


def main():
    ap = argparse.ArgumentParser(description="1Kb Decision-2 自动分流 + Gemini Helium 审计与闭门会脚本")
    ap.add_argument("--diff", nargs="?", const="WORKTREE", default=None, help="审 diff（默认工作区，或传如 HEAD~1..HEAD）")
    ap.add_argument("--files", nargs="*", default=[], help="指定完整源码文件列表")
    ap.add_argument("--extra", nargs="*", default=[], help="附加的上下游关联完整源码文件")
    ap.add_argument("--meeting", type=str, default=None, help="闭门架构研讨议题")
    ap.add_argument("--level", type=str, default="auto", choices=["auto", "minimal", "low", "medium", "high", "xhigh"])
    ap.add_argument("--model", type=str, default=DEFAULT_MODEL)
    ap.add_argument("--prompt", type=str, default="", help="自定义补充要求")
    ap.add_argument("--no-full", action="store_true", help="仅传 git diff（不附加完整源码，适合超大跨文件改动防超窗）")
    ap.add_argument("--decide-only", action="store_true", help="仅运行 gemini-decision-2 0输出Token 风险分流并退出")
    ap.add_argument("--l3-carbon", action="store_true", help="运行第三层背对背零上下文 Gemini Carbon (High) 异构只读 diff 终审")
    ap.add_argument("--selftest", action="store_true", help="运行本机离线自测（0 API 调用）")
    args = ap.parse_args()

    if args.selftest:
        run_selftest()
        return

    if not os.path.exists(GEMINI_BIN):
        raise SystemExit(f"未找到 {GEMINI_BIN}，请先安装 gemini-api CLI")

    sections = []
    full_files = []
    changed = []
    diff_txt = ""

    if args.meeting:
        system = MEETING_SYSTEM
        prompt = f"【内部闭门会议题】\n{args.meeting}\n" + (f"\n补充说明：{args.prompt}" if args.prompt else "")
        full_files.extend(args.files + args.extra)
    else:
        system = L3_CARBON_SYSTEM if args.l3_carbon else AUDIT_SYSTEM
        if args.l3_carbon:
            args.model = CARBON_FALLBACK_MODEL
            args.level = "high"
            args.no_full = True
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
        prompt = args.prompt or "请结合附件中的精准 git diff 和每个改动文件的完整带行号源码，执行严格代码审计与闭环核验。"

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

    tier = None
    tier_reasons = []
    probs = {}
    if args.decide_only:
        triage_txt = diff_txt or "\n".join(sections)
        triage_files = changed or args.files
        tier, level, tier_reasons, probs, in_tok = run_decision_triage(triage_txt, triage_files)
        print(json.dumps({
            "tier": tier,
            "recommended_helium_level": level,
            "need_l3_back_to_back_redteam": tier == "L3",
            "reasons": tier_reasons,
            "probabilities": probs,
            "decide_input_tokens": in_tok,
            "decide_output_tokens": 0,
        }, ensure_ascii=False, indent=2))
        return

    if args.level == "auto":
        if args.meeting:
            used_level = "xhigh"
            tier = "L3-MEETING"
        else:
            triage_txt = diff_txt or "\n".join(sections)
            triage_files = changed or args.files
            tier, used_level, tier_reasons, probs, _ = run_decision_triage(triage_txt, triage_files)
    else:
        used_level = args.level
        if args.l3_carbon:
            tier = "L3-CARBON"

    payload = "\n".join(sections)
    est_in = int(len(payload) / 3.0)
    if used_level == "xhigh" and est_in > 50_000:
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

    tier_tag = f" | tier={tier}" if tier else ""
    print(f"[Helium {used_level}{tier_tag}] elapsed={elapsed:.1f}s | in={in_tok:,} out={out_tok:,} thought={thk_tok:,} | est=${est_usd:.4f} (~¥{est_usd*7.2:.2f})")
    if tier == "L3" and not args.l3_carbon:
        print("[第三层提示] 本次命中 L3 红线：清零 Helium 问题后，发版前请单独触发 1 轮背对背只读 diff 终审（Opus 5.5；若 429 直接运行：python3 代码/scripts/helium-audit.py --l3-carbon --diff <区间>）。")
    print("=" * 60)
    for t in texts:
        print(t)


if __name__ == "__main__":
    main()
