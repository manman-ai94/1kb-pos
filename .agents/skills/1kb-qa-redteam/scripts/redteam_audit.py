"""
1Kb 酒吧收银系统 · Ultra 三路并行红蓝对抗独立验收工作流（run_workflow）

用法：
  run_workflow(
      ScriptPath="/Users/man/酒吧收银系统/.agents/skills/1kb-qa-redteam/scripts/redteam_audit.py",
      Description="1Kb 三路并行红蓝对抗验收",
      Args={
          "summary": "本轮改动一句话说明",
          "base_ref": "HEAD~1",
          "screenshots": ["/Users/man/酒吧收银系统/界面稿/.../拼图/...png"]
      }
  )
"""

import json
import subprocess

ROOT = WORKSPACES[0] if WORKSPACES else "/Users/man/酒吧收银系统"
summary = args.get("summary", "未提供本轮改动摘要")
base_ref = args.get("base_ref", "HEAD~1")
screenshots = args.get("screenshots", [])


def run_git(cmd):
    try:
        return subprocess.check_output(
            ["git", "-C", ROOT, *cmd],
            stderr=subprocess.STDOUT,
            text=True,
        ).strip()
    except Exception as exc:
        return f"(git 命令执行失败: {exc})"


phase("收集变更基线与待审清单")
diff_stat = run_git(
    ["diff", f"{base_ref}..HEAD", "--stat", "--", ".", ":(exclude)界面稿", ":(exclude)文档/整改/过程记录"]
)
dirty_files = run_git(["status", "--short", "--", "代码"])
log(f"验收目标: {summary}")
log(f"对比基线: {base_ref}..HEAD")
log(f"截图数量: {len(screenshots)}")

FINDING_SCHEMA = {
    "type": "object",
    "properties": {
        "track": {"type": "string"},
        "verdict": {"type": "string", "enum": ["通过", "不通过"]},
        "checked_items": {
            "type": "array",
            "items": {"type": "string"},
        },
        "findings": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "severity": {"type": "string", "enum": ["P0", "P1", "P2"]},
                    "location": {"type": "string"},
                    "issue": {"type": "string"},
                    "fix": {"type": "string"},
                },
                "required": ["severity", "location", "issue", "fix"],
            },
        },
    },
    "required": ["track", "verdict", "checked_items", "findings"],
}

COMMON_CONTEXT = f"""
项目根目录：{ROOT}
本轮改动摘要：{summary}

变更统计（git diff {base_ref}..HEAD --stat）：
{diff_stat or "(无已提交变更)"}

未提交改动（git status --short -- 代码）：
{dirty_files or "(工作区干净)"}

严格纪律：
1. 你是只读红蓝对抗验收官，严禁修改任何文件；
2. 严禁编造：没亲眼读过的源码、没亲眼看过的截图必须明说未核对；
3. 发现任何 P0 或 P1 漏洞必须判 "不通过" 并给出精准文件路径、行号和可执行修复方案；
4. 完成后必须调用 finish 工具返回符合 JSON Schema 的结构化结论。
"""

screenshot_block = "\n".join(f"- {p}" for p in screenshots) if screenshots else "- （本轮未提供截图）"

tracks = [
    {
        "track": "财务、权限与并发红线官",
        "role": "Finance & Concurrency Auditor",
        "prompt": f"""{COMMON_CONTEXT}

你的专属审查范围（财务、权限与并发红线）：
1. 先读 {ROOT}/GEMINI.md 第 4 节（核心业务与财务红线）；
2. 逐一阅读本次变更涉及的后端 Java Service / Controller / SQL 文件与测试文件；
3. 重点核查：
   - 所有金额是否严格用整数“分”算账，前端是否违规覆盖后端应收/实收/合计；
   - 写接口是否先锁单/锁行再查 ridKeeper 防重，@BarRetryOnDeadlock 是否严守单事务只写库；
   - 会员充卡计本金业绩（不含赠金、撤回冲减）、扣卡消费不算业绩/提成、混付单结清后退款归零；
   - 签单隔离、盲盘交班公式、预订只锁今晚、搭台单结不误清整桌、转并撤台清联台指针；
   - 新表是否有 tenant_id 及多租户隔离测试，权限是否严格走 BarPermService / can_cash / can_see_books。
""",
    },
    {
        "track": "小程序跨端与工程门禁官",
        "role": "MiniProgram & Frontend Auditor",
        "prompt": f"""{COMMON_CONTEXT}

你的专属审查范围（小程序跨端、全机型适配与工程门禁）：
1. 先读 {ROOT}/GEMINI.md 第 3 节与 {ROOT}/文档/工程规矩.md 前端相关条目；
2. 逐一阅读本次变更涉及的 Vue 组件、v62 逻辑文件、样式脚本与 api/bar 文件；
3. 重点核查：
   - 组件是否全部声明 virtualHost: true，是否出现禁用语法（内嵌 <svg>、<Transition>、uni.showModal）；
   - 真数据专属元素是否包在 v-if="live.on" 内，是否破坏原型演示基线；
   - 顶行是否动态对齐 --cap-top / --cap-h / --cap-right，底栏与所有底部抽屉（含 scroll-view 抽屉）是否保护 --safe-b / k64-sheet-pad；
   - 权限不足时是否干净隐藏敏感列（提成/现金/账本）而非显示虚假 ¥0；
   - 是否存在并发请求乱序（如亮码/切时间段/切桌台）、重名 key 串台、或 N+1 轮询风暴。
""",
    },
    {
        "track": "6.3 视觉像素对照官",
        "role": "Visual Pixel Auditor",
        "prompt": f"""{COMMON_CONTEXT}

待审实拍拼图路径：
{screenshot_block}

参考母本基准图目录：{ROOT}/界面稿/6.3-全端升级方案/（preview_*.png）

你的专属审查范围（6.3 视觉像素还原与全机型实拍审图）：
1. 若提供了实拍拼图，必须亲自用 read_file 逐张查看每一张拼图，并与对应 preview_*.png 基准图核对；
2. 重点核查 4 档分辨率（窄矮屏、iPhone 15 Pro、Pro Max、安卓窄长屏）下：
   - 90/8/2 色彩纪律（哑光黑曜石 #060609 / 拉丝铂金银 / 绯烟红 #C4253D，无网吧荧光感）；
   - 顶行与微信右上角胶囊是否 0px 水平对齐、绝不撞胶囊；
   - 主副金额、图标与文字基线是否齐平，窄屏是否自动缩放与省略截断、小标绝不折行串列；
   - 脉搏卡弹性高度是否长屏无留黑、矮屏不压扁裁字；底部安全区是否避让 Home 横条。
3. 若本轮明确为纯后端/纯重构且未提供截图，请在 checked_items 中注明“本轮无界面改动，未审图”并判“通过”。
""",
    },
]

phase("三路并发红蓝对抗审查")
results = await parallel(
    tracks,
    lambda t: agent(
        t["prompt"],
        schema=FINDING_SCHEMA,
        role=t["role"],
        type_name="research",
        model="flash",
    ),
)

phase("汇总三路红蓝验收结论")
all_p0 = []
all_p1 = []
all_p2 = []
overall_pass = True

for r in results:
    verdict = r.get("verdict", "不通过")
    if verdict != "通过":
        overall_pass = False
    log(f"【{r.get('track')}】结论：{verdict}（核查 {len(r.get('checked_items', []))} 项，发现 {len(r.get('findings', []))} 条）")
    for f in r.get("findings", []):
        entry = f"[{r.get('track')}] {f['location']} — {f['issue']} -> 建议：{f['fix']}"
        sev = f.get("severity", "P2")
        if sev == "P0":
            all_p0.append(entry)
            overall_pass = False
        elif sev == "P1":
            all_p1.append(entry)
            overall_pass = False
        else:
            all_p2.append(entry)

final_report = {
    "summary": summary,
    "overall_verdict": "通过" if overall_pass else "不通过",
    "p0_count": len(all_p0),
    "p1_count": len(all_p1),
    "p2_count": len(all_p2),
    "p0": all_p0,
    "p1": all_p1,
    "p2": all_p2,
    "tracks": results,
}

print(json.dumps(final_report, ensure_ascii=False, indent=2))
