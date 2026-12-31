#!/usr/bin/env python3
"""
1Kb · Google Drive / NotebookLM 全量原地覆盖同步脚本（永久固定 File ID，绝不新建重复副本）

用法：
  # 同步全部 7 份 Google Docs（01~06）到最新版本并原地覆盖：
  python3 代码/scripts/sync-notebooklm-drive.py --version v0.9.12 --desc "本次更新摘要"

  # 仅原地覆盖指定文档（例如仅更新总纲 01 和工作流手册 06）：
  python3 代码/scripts/sync-notebooklm-drive.py --version v0.9.11 --only 01 06

  # 仅在本地生成检查，不上传：
  python3 代码/scripts/sync-notebooklm-drive.py --version v0.9.11 --dry-run
"""
import argparse
import datetime
import glob
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../.."))
MANIFEST_PATH = os.path.join(REPO_ROOT, "文档/notebooklm-drive-manifest.json")
FORBIDDEN = (".env", "账号", "留言", "secret", "private.key")


def is_safe(rel: str) -> bool:
    low = os.path.basename(rel).lower()
    return not any(tok in low for tok in FORBIDDEN)


def expand_files(entry: dict) -> list[str]:
    if entry.get("singleFile"):
        p = os.path.join(REPO_ROOT, entry["singleFile"])
        return [entry["singleFile"]] if os.path.isfile(p) and is_safe(entry["singleFile"]) else []
    found = []
    seen = set()
    for pat in entry.get("globs", []):
        matches = sorted(glob.glob(os.path.join(REPO_ROOT, pat), recursive=True))
        for m in matches:
            if not os.path.isfile(m):
                continue
            rel = os.path.relpath(m, REPO_ROOT)
            if rel not in seen and is_safe(rel):
                seen.add(rel)
                found.append(rel)
    if entry.get("split"):
        part, total = entry["split"]
        # 按文件体积均衡分桶（大文件优先放入当前总字节最小的桶），桶内恢复字典序，避免前桶聚集超大 Service 文件触发 Google Docs 上限
        buckets: list[list[str]] = [[] for _ in range(total)]
        bucket_sizes = [0] * total
        sized = sorted(found, key=lambda r: (-os.path.getsize(os.path.join(REPO_ROOT, r)), r))
        for r in sized:
            idx = min(range(total), key=lambda i: (bucket_sizes[i], i))
            buckets[idx].append(r)
            bucket_sizes[idx] += os.path.getsize(os.path.join(REPO_ROOT, r))
        found = sorted(buckets[part - 1])
    return found


def compact_code(text: str, strip_styles: bool = False, deep: bool = False, ultra: bool = False, strip_class: bool = False, rel: str = "") -> str:
    import re
    if strip_styles:
        text = re.sub(r"<style\b[^>]*>.*?</style>", "<style>/* omitted for size */</style>", text, flags=re.S | re.I)
        text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
        if deep:
            text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
            text = re.sub(r'\s+style="[^"]*"', "", text)
            text = re.sub(r"\s+data-qa=\"[^\"]*\"", "", text)
        if strip_class and rel.endswith(".vue"):
            text = re.sub(r'\s+class="[^"]*"', "", text)
    out_lines = []
    for raw in text.splitlines():
        s = raw.strip()
        if not s or s.startswith("//") or (s.startswith("<!--") and s.endswith("-->")):
            continue
        if ultra:
            if rel.endswith(".java") and (s.startswith("import ") or s.startswith("package ")):
                continue
            if "//" in s and "://" not in s and '"' not in s.split("//", 1)[1]:
                s = s.split("//", 1)[0].rstrip()
                if not s:
                    continue
        if deep:
            s = re.sub(r"\s{2,}", " ", s)
        if ultra:
            s = re.sub(r"\s*([,;{}()\[\]])\s*", r"\1", s)
        out_lines.append(s)
    return "\n".join(out_lines) + "\n"


def pack_doc(entry: dict, version: str, desc: str, out_dir: str) -> tuple[str, str]:
    name = entry["nameTemplate"].format(version=version)
    out_path = os.path.join(out_dir, name + ".txt")
    rels = [r for r in expand_files(entry) if "BossDashboardOrig.vue" not in r]
    def render(compact: bool, strip_styles: bool = False, deep: bool = False, ultra: bool = False, strip_class: bool = False) -> str:
        chunks = []
        if entry.get("singleFile") and rels:
            content = open(os.path.join(REPO_ROOT, rels[0]), encoding="utf-8", errors="ignore").read()
            chunks.append(content if content.endswith("\n") else content + "\n")
        else:
            title = entry["title"].format(version=version)
            chunks.append(f"{title}\n\n> 版本：{version}（{desc}）\n> 包含文件数：{len(rels)}\n\n## 文件目录\n")
            for r in rels:
                chunks.append(f"- `{r}`\n")
            chunks.append("\n---\n")
            for r in rels:
                body = open(os.path.join(REPO_ROOT, r), encoding="utf-8", errors="ignore").read()
                if compact:
                    body = compact_code(body, strip_styles=strip_styles, deep=deep, ultra=ultra, strip_class=strip_class, rel=r)
                chunks.append(f"\n===== FILE: {r} =====\n")
                chunks.append(body if body.endswith("\n") else body + "\n")
        return "".join(chunks)

    LIMIT = 1_420_000
    text = render(False)
    # Google Docs 单文转换有 ~1.5MB 硬上限；超限时逐级保语义紧凑化（去空行注释 → 去 style 块 → 去行内静态样式 → 去 Java import/尾注释与标点空白 → 去 Vue 静态 class），保住固定 File ID 原地覆盖
    for opts in (
        (True, False, False, False, False),
        (True, True, False, False, False),
        (True, True, True, False, False),
        (True, True, True, True, False),
        (True, True, True, True, True),
    ):
        if len(text.encode("utf-8")) <= LIMIT:
            break
        text = render(*opts)
    with open(out_path, "w", encoding="utf-8") as out:
        out.write(text)
    return name, out_path


def run_cli(cmd: list[str], retries: int = 6) -> None:
    waits = [15, 25, 40, 60, 65]
    for attempt in range(1, retries + 1):
        p = subprocess.run(cmd, capture_output=True, text=True)
        if p.returncode == 0:
            return
        err = (p.stdout + "\n" + p.stderr).strip()
        if ("RATE_LIMIT_EXCEEDED" in err or "rateLimitExceeded" in err or "429" in err) and attempt < retries:
            sec = waits[min(attempt - 1, len(waits) - 1)]
            print(f"  [API 限流] 等待 {sec} 秒后自动重试（第 {attempt}/{retries} 次）...", flush=True)
            time.sleep(sec)
            continue
        raise SystemExit(f"同步命令失败：{' '.join(cmd)}\n{err}")


def sync_doc_via_gdocs(fid: str, local_path: str, name: str, tmp_dir: str) -> None:
    txt = open(local_path, encoding="utf-8", errors="ignore").read()
    ops_path = os.path.join(tmp_dir, f"ops_{fid}.json")
    with open(ops_path, "w", encoding="utf-8") as f:
        json.dump([{"op": "append", "text": txt}], f, ensure_ascii=False)
    run_cli(["gdocs", "mutate", "batch", fid, "-f", ops_path, "--replace-all", "--auto-fit-tables=false"])
    run_cli(["gdocs", "mutate", "rename", fid, name])


def is_cli_logged_in(bin_name: str) -> bool:
    if shutil.which(bin_name) is None:
        return False
    p = subprocess.run([bin_name, "auth", "status"], capture_output=True, text=True)
    return p.returncode == 0 and "Logged in" in (p.stdout + p.stderr)


def main():
    ap = argparse.ArgumentParser(description="1Kb Google Drive / NotebookLM 固定 ID 原地覆盖同步工具")
    ap.add_argument("--version", required=True, help="版本号，如 v0.9.11")
    ap.add_argument("--desc", default="", help="本次更新说明")
    ap.add_argument("--only", nargs="*", default=[], help="仅同步指定 key（如 00 01 06）")
    ap.add_argument("--pdf", default="", help="可选：若提供最新本地 PDF 路径，则同时原地覆盖 00 图册内容并重命名")
    ap.add_argument("--dry-run", action="store_true", help="仅打包校验，不上传 Drive")
    args = ap.parse_args()

    gdrive_ok = is_cli_logged_in("gdrive")
    gdocs_ok = is_cli_logged_in("gdocs")
    if not args.dry_run and not gdrive_ok and not gdocs_ok:
        raise SystemExit("未检测到已登录的 gdrive 或 gdocs 命令，请先完成 gdocs auth login 或 gdrive auth login 授权。")
    has_gdrive = gdrive_ok
    mode = "gdrive" if gdrive_ok else "gdocs"
    if not args.dry_run:
        print(f"[引擎] 使用已登录的 {mode} 模式执行固定 ID 原地覆盖同步", flush=True)

    manifest = json.load(open(MANIFEST_PATH, encoding="utf-8"))
    today = datetime.date.today().isoformat()
    desc = args.desc.strip() or f"{today} 全量原地覆盖同步"
    only = set(args.only)

    with tempfile.TemporaryDirectory(prefix="1kb_nlm_") as tmp:
        for entry in manifest["files"]:
            if only and entry["key"] not in only:
                continue
            if entry.get("type") == "application/pdf":
                name = entry["nameTemplate"].format(version=args.version)
                fid = entry["id"]
                if args.pdf and os.path.isfile(args.pdf):
                    kb = os.path.getsize(args.pdf) / 1024
                    print(f"[{entry['key']}] PDF 就绪：{name} ({kb:.1f} KB)", flush=True)
                    if not args.dry_run:
                        if has_gdrive:
                            run_cli(["gdrive", "mutate", "update", fid, args.pdf])
                            run_cli(["gdrive", "mutate", "rename", fid, name])
                        else:
                            print(f"[{entry['key']}] gdocs 模式不支持上传二进制 PDF，仅刷新命名", flush=True)
                            run_cli(["gdocs", "mutate", "rename", fid, name])
                        print(f"[{entry['key']}] 已原地覆盖并刷名 Google Drive ID={fid}", flush=True)
                        time.sleep(2)
                else:
                    print(f"[{entry['key']}] 同步刷版本号命名：{name}", flush=True)
                    if not args.dry_run:
                        run_cli([mode, "mutate", "rename", fid, name])
                        print(f"[{entry['key']}] 已原地刷新命名 Google Drive ID={fid}", flush=True)
                        time.sleep(1)
                continue
            if entry.get("type") != "document":
                continue
            name, local_path = pack_doc(entry, args.version, desc, tmp)
            kb = os.path.getsize(local_path) / 1024
            print(f"[{entry['key']}] 打包完成：{name} ({kb:.1f} KB)", flush=True)
            if args.dry_run:
                continue
            fid = entry["id"]
            if has_gdrive:
                run_cli(["gdrive", "mutate", "update", fid, local_path])
                run_cli(["gdrive", "mutate", "rename", fid, name])
            else:
                sync_doc_via_gdocs(fid, local_path, name, tmp)
            print(f"[{entry['key']}] 已原地覆盖 Google Drive ID={fid}", flush=True)
            time.sleep(2)

    if not args.dry_run:
        manifest["version"] = args.version
        manifest["updatedAt"] = today
        with open(MANIFEST_PATH, "w", encoding="utf-8") as f:
            json.dump(manifest, f, ensure_ascii=False, indent=2)
            f.write("\n")
        print(f"全部同步完成！Manifest 已更新至 {args.version}")


if __name__ == "__main__":
    main()
