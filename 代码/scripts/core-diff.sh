#!/usr/bin/env bash
# 1Kb · 核心 diff 裁剪、游标追踪与按域分块脚本（SOP v1.3.0）
#
# 用途：
#   从 <base>..HEAD（默认 <最近 v* tag>..HEAD，或 --since <sha>）中，精准抽取涉及
#   「后端核心(黑名单制) / 前端钱与防重 / SQL 迁移 / 测试断言变更(M/D)」的核心变更，
#   默认上下带 15 行上下文（-U15），仅对后端加锁方法精确展开完整方法体，
#   并在 --chunk N 模式下将超大文件/超大 hunk 真正切开至严格 <= N 行/块。
#
# 用法：
#   bash 代码/scripts/core-diff.sh --stat [base_ref]                      # 查看裁剪统计、游标未审增量与送审行数
#   bash 代码/scripts/core-diff.sh [base_ref]                             # 输出默认上下文（-U15 + 加锁方法完整函数）核心 diff
#   bash 代码/scripts/core-diff.sh --since <sha> [--stat]                 # 仅审某提交之后的增量
#   bash 代码/scripts/core-diff.sh --mark <sha> [--model Carbon-High]     # 显式标记已审到的提交 SHA 并写入游标 文档/交接单/.l3-audited-upto
#   bash 代码/scripts/core-diff.sh --chunk 800 --out /tmp/l3-chunks       # 按业务域真正切分（每块严格 <=800 行）输出到指定目录
#   bash 代码/scripts/core-diff.sh --out /tmp/l3.diff [base_ref]          # 导出合并后的核心 diff 到指定文件
#   bash 代码/scripts/core-diff.sh --u3 [base_ref]                        # 回退 -U3 上下文（不展开加锁方法）
#   bash 代码/scripts/core-diff.sh --full-context [base_ref]              # 强制全文件 -W 上下文
#   bash 代码/scripts/core-diff.sh --only backend|fe|sql|test [base_ref]  # 仅输出指定分段（默认 all）
#   bash 代码/scripts/core-diff.sh --exclude-vo [base_ref]                # 可选排除纯 VO 类（*/vo/*VO.java）
#
# 退出码：
#   0  - 命中核心变更并成功输出（或 --mark 成功）
#   10 - 未命中任何核心变更（便于脚本自动化跳过 L3）
#   2  - 参数错误、无效提交或工作区存在未提交的已跟踪改动

set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

CURSOR_REL="文档/交接单/.l3-audited-upto"
MODE="diff"
OUT_PATH=""
BASE_REF=""
SINCE_REF=""
MARK_REF=""
MARK_MODEL="Carbon-High"
CTX_MODE="smart15"   # smart15 (-U15 + 加锁方法完整函数) | u3 (-U3) | full (-W)
CHUNK_LIMIT=0
EXCLUDE_VO=0
ONLY_SECTION="all"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --stat)
      MODE="stat"
      shift
      ;;
    --out)
      OUT_PATH="${2:-}"
      [[ -n "$OUT_PATH" ]] || { echo "ERROR: --out 需要指定文件或目录路径" >&2; exit 2; }
      shift 2
      ;;
    --since)
      SINCE_REF="${2:-}"
      [[ -n "$SINCE_REF" ]] || { echo "ERROR: --since 需要指定提交 SHA 或引用" >&2; exit 2; }
      shift 2
      ;;
    --mark)
      if [[ $# -lt 2 || "${2:-}" == -* || -z "${2:-}" ]]; then
        echo "ERROR: --mark 必须显式指定审到的提交 SHA（不能默认用最新 HEAD），例如: core-diff.sh --mark <sha> [--model Carbon-High]" >&2
        exit 2
      fi
      MARK_REF="$2"
      shift 2
      ;;
    --model)
      MARK_MODEL="${2:-}"
      [[ -n "$MARK_MODEL" ]] || { echo "ERROR: --model 需要指定模型名" >&2; exit 2; }
      shift 2
      ;;
    --u3)
      CTX_MODE="u3"
      shift
      ;;
    -W|--full-context)
      CTX_MODE="full"
      shift
      ;;
    --chunk)
      CHUNK_LIMIT="${2:-}"
      [[ "$CHUNK_LIMIT" =~ ^[1-9][0-9]*$ ]] || { echo "ERROR: --chunk 需要正整数行数（如 800）" >&2; exit 2; }
      shift 2
      ;;
    --only)
      ONLY_SECTION="${2:-}"
      case "$ONLY_SECTION" in
        all|backend|fe|sql|test) ;;
        *) echo "ERROR: --only 仅支持 all|backend|fe|sql|test" >&2; exit 2 ;;
      esac
      shift 2
      ;;
    --exclude-vo)
      EXCLUDE_VO=1
      shift
      ;;
    --with-fe-logic)
      # SOP v1.3.0 起前端钱/防重已默认纳入，保留旧开关向下兼容
      shift
      ;;
    -h|--help)
      sed -n '2,26p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    -*)
      echo "ERROR: 未知参数: $1" >&2
      exit 2
      ;;
    *)
      if [[ -z "$BASE_REF" ]]; then
        BASE_REF="$1"
      else
        echo "ERROR: 多余参数: $1" >&2
        exit 2
      fi
      shift
      ;;
  esac
done

if [[ -n "$SINCE_REF" && -n "$BASE_REF" ]]; then
  echo "ERROR: --since 与位置参数 [base_ref] 不能同时指定" >&2
  exit 2
fi

if [[ "$CHUNK_LIMIT" -gt 0 && -z "$OUT_PATH" ]]; then
  echo "ERROR: --chunk 需要配合 --out <输出目录> 使用" >&2
  exit 2
fi

# 检查已跟踪文件是否存在未提交改动（忽略未跟踪文件 ?? 及游标文件本身）
check_tracked_clean() {
  local dirty_lines=""
  local line path
  while IFS= read -r line; do
    if [[ -z "$line" ]]; then continue; fi
    path="${line#???}"
    if [[ "$path" == *" -> "* ]]; then
      path="${path##* -> }"
    fi
    if [[ "$path" == "$CURSOR_REL" ]]; then continue; fi
    dirty_lines+="${line}"$'\n'
  done < <(git -c core.quotepath=false status --porcelain --untracked-files=no)

  if [[ -n "$dirty_lines" ]]; then
    echo "ERROR: 工作区存在未提交的已跟踪改动，请先 git commit 后再运行 core-diff.sh（未跟踪文件会被自动忽略）：" >&2
    printf '%s' "$dirty_lines" >&2
    exit 2
  fi
}

# 处理 --mark <sha>：必须显式指定审到的提交，解析后写入游标文件（游标文件定下来提交进 git）
if [[ -n "$MARK_REF" ]]; then
  if ! git rev-parse --verify "${MARK_REF}^{commit}" >/dev/null 2>&1; then
    echo "ERROR: --mark 指定的提交无效: ${MARK_REF}" >&2
    exit 2
  fi
  TARGET_SHA="$(git rev-parse "${MARK_REF}^{commit}")"
  SHORT_SHA="$(git rev-parse --short "$TARGET_SHA")"
  if ! git merge-base --is-ancestor "$TARGET_SHA" HEAD 2>/dev/null; then
    echo "WARN: ${SHORT_SHA} 不是当前 HEAD 的祖先提交，请确认分支无误" >&2
  fi
  TODAY="$(date +%Y-%m-%d)"
  mkdir -p "$(dirname "$CURSOR_REL")"
  printf '%s %s %s\n' "$TARGET_SHA" "$TODAY" "$MARK_MODEL" > "$CURSOR_REL"
  echo "OK: 已更新 L3 审计游标 ${CURSOR_REL} -> ${SHORT_SHA} ${TODAY} ${MARK_MODEL}（请随审计记录提交进 git）"
  exit 0
fi

check_tracked_clean

# 安全过滤：严禁输出任何机密文件
is_forbidden() {
  local f="$1"
  local low
  low="$(printf '%s' "$f" | tr '[:upper:]' '[:lower:]')"
  case "$low" in
    *.env*|*账号*|*留言*|*secret*|*private.key*|*.pem|*.p12|*.key)
      return 0
      ;;
  esac
  return 1
}

# 分类判定：返回 sql / backend / fe / unclassified_backend / ignore
classify_file() {
  local f="$1"
  if is_forbidden "$f"; then echo "ignore"; return 0; fi

  # 1. SQL 迁移
  case "$f" in
    代码/backend/sql/*.sql|代码/backend/sql/*/*.sql|代码/backend/sql/*/*/*.sql)
      echo "sql"
      return 0
      ;;
  esac

  # 2. 后端核心（黑名单制）
  case "$f" in
    代码/backend/yudao-module-bar/src/main/java/*)
      case "$f" in
        *Test*.java)
          echo "ignore"
          return 0
          ;;
      esac
      if [[ "$EXCLUDE_VO" -eq 1 ]]; then
        case "$f" in
          */vo/*VO.java|*/vo/*/*VO.java)
            echo "ignore"
            return 0
            ;;
        esac
      fi
      echo "backend"
      return 0
      ;;
    代码/backend/yudao-server/*application*.yml|代码/backend/yudao-server/*application*.yaml)
      echo "backend"
      return 0
      ;;
    代码/backend/yudao-framework/*tenant*|代码/backend/yudao-framework/*security*)
      case "$f" in
        */src/test/*|*Test*.java|*.md|*.txt)
          echo "ignore"
          return 0
          ;;
      esac
      echo "backend"
      return 0
      ;;
    代码/backend/*)
      case "$f" in
        */src/test/*|*Test*.java|*/target/*|*.md|*.txt|*.gitignore)
          echo "ignore"
          return 0
          ;;
      esac
      echo "unclassified_backend"
      return 0
      ;;
  esac

  # 3. 前端钱与防重（默认纳入，含 utils/rid.ts 与 utils/request.ts；排除 .vue/.css/测试）
  case "$f" in
    代码/app/src/v62/live/*.ts|代码/app/src/v62/live/*/*.ts|\
    代码/app/src/v62/logic/*.ts|代码/app/src/v62/logic/*/*.ts|\
    代码/app/src/api/bar.ts|代码/app/src/api/bar/*.ts|代码/app/src/api/bar/*/*.ts|\
    代码/app/src/sub-shop/*.ts|代码/app/src/sub-shop/*/*.ts|代码/app/src/sub-shop/*/*/*.ts|代码/app/src/sub-shop/*/*/*/*.ts|\
    代码/app/src/utils/rid.ts|代码/app/src/utils/request.ts)
      case "$f" in
        *.test.ts|*.spec.ts)
          echo "ignore"
          return 0
          ;;
      esac
      echo "fe"
      return 0
      ;;
  esac

  echo "ignore"
}

# 判断测试文件变更（仅限 代码/tests/ 下的 M/D 文件）
is_test_assertion_file() {
  local f="$1"
  if is_forbidden "$f"; then return 1; fi
  case "$f" in
    代码/tests/*)
      return 0
      ;;
  esac
  return 1
}

# 业务域归类（用于 --chunk 拆分）：order / pay / credit / member / shift / perm / other
classify_domain() {
  local f="$1"
  local low
  low="$(printf '%s' "$f" | tr '[:upper:]' '[:lower:]')"
  case "$low" in
    *credit*|*signer*|*credittab*)
      echo "credit"
      ;;
    *pay*|*settle*|*groupon*|*voucher*|*refund*|*checkout*|*cashcall*|*cash_call*|*coupon*|*money*|*/utils/rid.ts|*/utils/request.ts)
      echo "pay"
      ;;
    *member*|*wine*|*wake*|*customer*|*opengift*)
      echo "member"
      ;;
    *shift*|*ledger*|*bizday*|*daily*|*close*|*stats*|*perf*|*report*|*digest*|*board*|*stock*)
      echo "shift"
      ;;
    *perm*|*staff*|*auth*|*role*|*security*|*tenant*|*guard*|*visit*|*shop*|*platform*|*/admin/module/*|*barmoduleservice*|*onboarding*|*agent*|*application*)
      echo "perm"
      ;;
    *order*|*table*|*minspend*|*adjust*|*guest*|*reserve*|*output*|*promo*|*live*|*approval*|*printer*|*floor*|*catalog*|*product*)
      echo "order"
      ;;
    *)
      echo "other"
      ;;
  esac
}

# 推断基准引用：--since > 位置参数 > 默认 <最近 v* tag>..HEAD
if [[ -n "$SINCE_REF" ]]; then
  BASE_REF="$SINCE_REF"
elif [[ -z "$BASE_REF" ]]; then
  LATEST_TAG="$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)"
  if [[ -n "$LATEST_TAG" && "$(git rev-parse "${LATEST_TAG}^{commit}")" == "$(git rev-parse HEAD)" ]]; then
    BASE_REF="$(git describe --tags --abbrev=0 --match 'v*' HEAD~1 2>/dev/null || true)"
    [[ -n "$BASE_REF" ]] || BASE_REF="HEAD~1"
  elif [[ -n "$LATEST_TAG" ]]; then
    BASE_REF="$LATEST_TAG"
  else
    BASE_REF="HEAD~1"
  fi
fi

if ! git rev-parse --verify "${BASE_REF}^{commit}" >/dev/null 2>&1; then
  echo "ERROR: 无效的基准提交或标签: ${BASE_REF}" >&2
  exit 2
fi

RANGE_SPEC="${BASE_REF}..HEAD"

count_numstat_for_files() {
  local range="$1"
  shift
  if [[ $# -eq 0 ]]; then
    echo "0 0"
    return
  fi
  git -c core.quotepath=false diff --numstat "$range" -- "$@" | awk '
    $1 ~ /^[0-9]+$/ { add += $1; del += $2 }
    END { printf "%d %d\n", add + 0, del + 0 }
  '
}

count_active_tests_in_blob() {
  local ref="$1"
  local file="$2"
  local content
  if ! content="$(git show "${ref}:${file}" 2>/dev/null)"; then
    echo "0"
    return
  fi
  printf '%s\n' "$content" | awk '
    /^[[:space:]]*(await[[:space:]]+[A-Za-z0-9_]+\.)?(test|it)[[:space:]]*\(/ { c++ }
    END { print c + 0 }
  '
}

ALL_FILES=()
while IFS= read -r line; do
  if [[ -n "$line" ]]; then ALL_FILES+=("$line"); fi
done < <(git -c core.quotepath=false diff --name-only "$RANGE_SPEC")

MD_TEST_FILES=()
while IFS= read -r line; do
  if [[ -n "$line" ]] && is_test_assertion_file "$line"; then
    MD_TEST_FILES+=("$line")
  fi
done < <(git -c core.quotepath=false diff --name-only --diff-filter=MD "$RANGE_SPEC")

BACKEND_FILES=()
FE_FILES=()
SQL_FILES=()
UNCLASSIFIED_BACKEND_FILES=()

if [[ ${#ALL_FILES[@]} -gt 0 ]]; then
  for f in "${ALL_FILES[@]}"; do
    cls="$(classify_file "$f")"
    case "$cls" in
      backend) BACKEND_FILES+=("$f") ;;
      fe) FE_FILES+=("$f") ;;
      sql) SQL_FILES+=("$f") ;;
      unclassified_backend) UNCLASSIFIED_BACKEND_FILES+=("$f") ;;
    esac
  done
fi

# 检查测试断言条数是否减少
TEST_REDUCTION_WARNS=()
if [[ ${#MD_TEST_FILES[@]} -gt 0 ]]; then
  for tf in "${MD_TEST_FILES[@]}"; do
    before_cnt="$(count_active_tests_in_blob "$BASE_REF" "$tf")"
    after_cnt="$(count_active_tests_in_blob "HEAD" "$tf")"
    if [[ "$after_cnt" -lt "$before_cnt" ]]; then
      TEST_REDUCTION_WARNS+=("WARN 测试条数减少: ${tf} (${before_cnt} -> ${after_cnt})")
    fi
  done
fi

SELECTED_BACKEND=()
SELECTED_FE=()
SELECTED_SQL=()
SELECTED_TEST=()
if [[ "$ONLY_SECTION" == "all" || "$ONLY_SECTION" == "backend" ]]; then
  if [[ ${#BACKEND_FILES[@]} -gt 0 ]]; then SELECTED_BACKEND=("${BACKEND_FILES[@]}"); fi
fi
if [[ "$ONLY_SECTION" == "all" || "$ONLY_SECTION" == "fe" ]]; then
  if [[ ${#FE_FILES[@]} -gt 0 ]]; then SELECTED_FE=("${FE_FILES[@]}"); fi
fi
if [[ "$ONLY_SECTION" == "all" || "$ONLY_SECTION" == "sql" ]]; then
  if [[ ${#SQL_FILES[@]} -gt 0 ]]; then SELECTED_SQL=("${SQL_FILES[@]}"); fi
fi
if [[ "$ONLY_SECTION" == "all" || "$ONLY_SECTION" == "test" ]]; then
  if [[ ${#MD_TEST_FILES[@]} -gt 0 ]]; then SELECTED_TEST=("${MD_TEST_FILES[@]}"); fi
fi

CORE_FILES=()
if [[ ${#SELECTED_BACKEND[@]} -gt 0 ]]; then CORE_FILES+=("${SELECTED_BACKEND[@]}"); fi
if [[ ${#SELECTED_FE[@]} -gt 0 ]]; then CORE_FILES+=("${SELECTED_FE[@]}"); fi
if [[ ${#SELECTED_SQL[@]} -gt 0 ]]; then CORE_FILES+=("${SELECTED_SQL[@]}"); fi
if [[ ${#SELECTED_TEST[@]} -gt 0 ]]; then CORE_FILES+=("${SELECTED_TEST[@]}"); fi

read -r TOTAL_ADD TOTAL_DEL < <(
  git -c core.quotepath=false diff --numstat "$RANGE_SPEC" | awk '
    $1 ~ /^[0-9]+$/ { add += $1; del += $2 }
    END { printf "%d %d\n", add + 0, del + 0 }
  '
)
TOTAL_LINES=$((TOTAL_ADD + TOTAL_DEL))

if [[ ${#CORE_FILES[@]} -gt 0 ]]; then
  read -r CORE_ADD CORE_DEL < <(count_numstat_for_files "$RANGE_SPEC" "${CORE_FILES[@]}")
else
  CORE_ADD=0
  CORE_DEL=0
fi
CORE_LINES=$((CORE_ADD + CORE_DEL))

read -r BE_ADD BE_DEL < <( [[ ${#SELECTED_BACKEND[@]} -gt 0 ]] && count_numstat_for_files "$RANGE_SPEC" "${SELECTED_BACKEND[@]}" || echo "0 0" )
read -r FE_ADD FE_DEL < <( [[ ${#SELECTED_FE[@]} -gt 0 ]] && count_numstat_for_files "$RANGE_SPEC" "${SELECTED_FE[@]}" || echo "0 0" )
read -r SQL_ADD SQL_DEL < <( [[ ${#SELECTED_SQL[@]} -gt 0 ]] && count_numstat_for_files "$RANGE_SPEC" "${SELECTED_SQL[@]}" || echo "0 0" )
read -r TST_ADD TST_DEL < <( [[ ${#SELECTED_TEST[@]} -gt 0 ]] && count_numstat_for_files "$RANGE_SPEC" "${SELECTED_TEST[@]}" || echo "0 0" )

SAVED_PCT="0.0"
if [[ "$TOTAL_LINES" -gt 0 ]]; then
  SAVED_PCT="$(awk -v t="$TOTAL_LINES" -v c="$CORE_LINES" 'BEGIN { printf "%.1f", (1 - c / t) * 100 }')"
fi

if [[ ${#UNCLASSIFIED_BACKEND_FILES[@]} -gt 0 ]]; then
  for uf in "${UNCLASSIFIED_BACKEND_FILES[@]}"; do
    echo "WARN 未归类后端文件: ${uf}" >&2
  done
fi
if [[ ${#TEST_REDUCTION_WARNS[@]} -gt 0 ]]; then
  for tw in "${TEST_REDUCTION_WARNS[@]}"; do
    echo "${tw}" >&2
  done
fi

# 核心 diff 生成与严格分块引擎（Python 3）：
# - smart15 模式：默认上下 15 行（-U15），仅对后端 Java 加锁方法精确展开完整方法体；
# - u3 / full 模式：原生 -U3 / -W；
# - chunk 模式：按业务域打包，对超限文件/超限 hunk 真正切开至严格 <= CHUNK_LIMIT 行/块。
run_diff_engine() {
  local action="$1"   # count | emit | chunk
  local out_arg="${2:-}"

  local manifest_file
  manifest_file="$(mktemp)"
  trap 'rm -f "$manifest_file"' RETURN

  if [[ ${#SELECTED_BACKEND[@]} -gt 0 ]]; then
    for f in "${SELECTED_BACKEND[@]}"; do
      printf 'backend\t%s\t%s\n' "$(classify_domain "$f")" "$f" >> "$manifest_file"
    done
  fi
  if [[ ${#SELECTED_FE[@]} -gt 0 ]]; then
    for f in "${SELECTED_FE[@]}"; do
      printf 'fe\t%s\t%s\n' "$(classify_domain "$f")" "$f" >> "$manifest_file"
    done
  fi
  if [[ ${#SELECTED_SQL[@]} -gt 0 ]]; then
    for f in "${SELECTED_SQL[@]}"; do
      printf 'sql\t%s\t%s\n' "$(classify_domain "$f")" "$f" >> "$manifest_file"
    done
  fi
  if [[ ${#SELECTED_TEST[@]} -gt 0 ]]; then
    for f in "${SELECTED_TEST[@]}"; do
      printf 'test\t%s\t%s\n' "$(classify_domain "$f")" "$f" >> "$manifest_file"
    done
  fi

  python3 - "$action" "$BASE_REF" "$RANGE_SPEC" "$CTX_MODE" "$CHUNK_LIMIT" "$out_arg" "$manifest_file" <<'PYEOF'
import os
import re
import subprocess
import sys

action, base_ref, range_spec, ctx_mode, chunk_limit_s, out_arg, manifest_path = sys.argv[1:8]
chunk_limit = int(chunk_limit_s)

SECTION_META = {
    "backend": ("SECTION 1/4", "后端核心"),
    "fe":      ("SECTION 2/4", "前端钱与防重"),
    "sql":     ("SECTION 3/4", "SQL 迁移"),
    "test":    ("SECTION 4/4", "测试断言变更"),
}
DOMAINS = ["order", "pay", "credit", "member", "shift", "perm", "other"]

LOCK_RE = re.compile(
    r"(?:"
    r"\bFOR\s+UPDATE\b"
    r"|\bLOCK\s+IN\s+SHARE\s+MODE\b"
    r"|\bFOR\s+SHARE\b"
    r"|\bshiftLock\s*\.\s*(?:hold|holdIfOpen|requireOpen)\b"
    r"|\block[A-Z][A-Za-z0-9_]*\s*\("
    r"|\b[A-Za-z0-9_]*ForUpdate\s*\("
    r"|\bsynchronized\s*\("
    r"|\bsynchronized\s+[A-Za-z0-9_<>\[\]]"
    r"|\bReentrantLock\b"
    r")"
)

HUNK_HDR_RE = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@(.*)$")


def run_git(args):
    p = subprocess.run(
        ["git", "-c", "core.quotepath=false"] + args,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        errors="replace",
    )
    return p.returncode, p.stdout


def git_show_lines(ref, path):
    rc, out = run_git(["show", f"{ref}:{path}"])
    if rc != 0:
        return None
    return out.splitlines()


def strip_java_comments_and_strings(line, in_block_comment):
    """返回 (去除注释和字符串后的代码串, 去除注释但保留字符串的代码串, 新的 in_block_comment)"""
    out_no_str = []
    out_keep_str = []
    i = 0
    n = len(line)
    in_str = False
    in_chr = False
    while i < n:
        c = line[i]
        nxt = line[i + 1] if i + 1 < n else ""
        if in_block_comment:
            if c == "*" and nxt == "/":
                in_block_comment = False
                i += 2
            else:
                i += 1
            continue
        if in_str:
            out_keep_str.append(c)
            if c == "\\" and i + 1 < n:
                out_keep_str.append(nxt)
                i += 2
                continue
            if c == '"':
                in_str = False
            i += 1
            continue
        if in_chr:
            out_keep_str.append(c)
            if c == "\\" and i + 1 < n:
                out_keep_str.append(nxt)
                i += 2
                continue
            if c == "'":
                in_chr = False
            i += 1
            continue
        if c == "/" and nxt == "/":
            break
        if c == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if c == '"':
            in_str = True
            out_keep_str.append(c)
            i += 1
            continue
        if c == "'":
            in_chr = True
            out_keep_str.append(c)
            i += 1
            continue
        out_no_str.append(c)
        out_keep_str.append(c)
        i += 1
    return "".join(out_no_str), "".join(out_keep_str), in_block_comment


def parse_java_methods(lines):
    """
    解析 Java 文件中顶层类内的成员方法范围：
    返回 list of (start_1idx, end_1idx, name, is_lock_method)
    注：忽略内部类声明本身（只把含 '(' 的成员块视为方法），并向前包含紧贴的 @注解。
    """
    methods = []
    depth = 0
    in_blk = False
    method_open_line = None
    method_sig_buf = []
    code_lines_keep_str = []

    # 第一遍：记录每行去注释后的串以及括号深度变化
    no_str_list = []
    keep_str_list = []
    for line in lines:
        ns, ks, in_blk = strip_java_comments_and_strings(line, in_blk)
        no_str_list.append(ns)
        keep_str_list.append(ks)

    n = len(lines)
    depth = 0
    sig_start = None
    in_method = False
    cur_m_start = None
    cur_m_name = ""

    for idx in range(n):
        ns = no_str_list[idx]
        s = ns.strip()
        prev_depth = depth

        if not in_method and depth == 1:
            if sig_start is None and s and not s.startswith("}") and not s.startswith("@"):
                sig_start = idx
            if ";" in ns and "{" not in ns:
                sig_start = None

        opens = ns.count("{")
        closes = ns.count("}")
        new_depth = depth + opens - closes

        if not in_method and prev_depth == 1 and opens > 0:
            # 确认这是方法/构造器而不是字段初始化或内部类
            start_i = sig_start if sig_start is not None else idx
            sig_head = " ".join(no_str_list[k].strip() for k in range(start_i, idx + 1)).split("{")[0]
            # 剔除行内 @Annotation(...) 避免把 Exception.class 误判为 class 声明或把注解名当方法名
            sig_clean = re.sub(r"@[A-Za-z0-9_$.]+(?:\s*\([^)]*\))?", " ", sig_head)
            is_type_decl = bool(re.search(r"(?<!\.)\b(class|interface|enum|record)\b", sig_clean))
            has_paren = "(" in sig_clean
            if has_paren and not is_type_decl:
                # 向前吸收紧贴的 @注解（含多行注解）
                ann_i = start_i
                while ann_i > 0:
                    prev_s = no_str_list[ann_i - 1].strip()
                    if prev_s.startswith("@"):
                        ann_i -= 1
                    else:
                        break
                m_name_match = re.search(r"([A-Za-z0-9_$]+)\s*\(", sig_clean)
                cur_m_name = m_name_match.group(1) if m_name_match else "method"
                cur_m_start = ann_i + 1  # 1-indexed
                if new_depth <= 1:
                    # 单行方法
                    body_code = "\n".join(keep_str_list[cur_m_start - 1 : idx + 1])
                    is_lock = bool(LOCK_RE.search(body_code))
                    methods.append((cur_m_start, idx + 1, cur_m_name, is_lock))
                    sig_start = None
                else:
                    in_method = True
            else:
                sig_start = None
        elif in_method and new_depth <= 1:
            end_1 = idx + 1
            body_code = "\n".join(keep_str_list[cur_m_start - 1 : end_1])
            is_lock = bool(LOCK_RE.search(body_code))
            methods.append((cur_m_start, end_1, cur_m_name, is_lock))
            in_method = False
            sig_start = None

        depth = max(0, new_depth)

    return methods


def parse_git_diff_u0(path):
    """解析 git diff -U0 输出为 (header_lines, hunks)
    每个 hunk: dict(old_start, old_cnt, new_start, new_cnt, body_lines)
    """
    rc, raw = run_git(["diff", "-U0", range_spec, "--", path])
    if rc != 0 or not raw.strip():
        return [], []
    lines = raw.splitlines()
    headers = []
    hunks = []
    cur = None
    for ln in lines:
        m = HUNK_HDR_RE.match(ln)
        if m:
            if cur is not None:
                hunks.append(cur)
            os_i = int(m.group(1))
            oc_i = int(m.group(2)) if m.group(2) is not None else 1
            ns_i = int(m.group(3))
            nc_i = int(m.group(4)) if m.group(4) is not None else 1
            cur = {
                "old_start": os_i,
                "old_cnt": oc_i,
                "new_start": ns_i,
                "new_cnt": nc_i,
                "body": [],
            }
        elif cur is None:
            headers.append(ln)
        else:
            cur["body"].append(ln)
    if cur is not None:
        hunks.append(cur)
    return headers, hunks


def build_smart15_java_diff(path):
    """
    后端 Java 文件默认生成：
    - 非加锁方法：上下各 15 行上下文（-U15）
    - 加锁方法：精确展开该加锁方法的完整方法体（并在 hunk 头标记 [LOCK-METHOD: name]）
    返回 (headers, hunk_blocks, lock_methods_expanded_count)
    """
    new_lines = git_show_lines("HEAD", path)
    if new_lines is None:
        # 被删除文件，直接走原生 -U15
        rc, raw = run_git(["diff", "-U15", range_spec, "--", path])
        return split_raw_diff_to_hunks(raw), 0

    headers, u0_hunks = parse_git_diff_u0(path)
    if not u0_hunks:
        rc, raw = run_git(["diff", "-U15", range_spec, "--", path])
        return split_raw_diff_to_hunks(raw), 0

    methods = parse_java_methods(new_lines)
    n_new = len(new_lines)
    lock_hits = set()

    # 为每个 u0 hunk 计算在 new_lines 中的展示窗口 [win_start, win_end] (1-indexed inclusive)
    windows = []
    for h in u0_hunks:
        ns = h["new_start"]
        nc = h["new_cnt"]
        # 纯删除 hunk 时 nc=0，锚点在 ns（可能为 0）
        change_lo = max(1, ns)
        change_hi = max(change_lo, ns + nc - 1) if nc > 0 else change_lo

        win_lo = max(1, change_lo - 15)
        win_hi = min(n_new, change_hi + 15)
        hit_names = []

        for (ms, me, mname, is_lock) in methods:
            if not is_lock:
                continue
            # hunk 与加锁方法有交集（纯删除时允许紧贴边界）
            if not (change_hi < ms or change_lo > me):
                win_lo = min(win_lo, ms)
                win_hi = max(win_hi, me)
                hit_names.append(mname)
                lock_hits.add((ms, mname))

        windows.append({
            "lo": win_lo,
            "hi": win_hi,
            "hunks": [h],
            "locks": hit_names,
        })

    # 合并重叠或相邻的窗口
    merged = []
    for w in windows:
        if merged and w["lo"] <= merged[-1]["hi"] + 1:
            merged[-1]["hi"] = max(merged[-1]["hi"], w["hi"])
            merged[-1]["hunks"].extend(w["hunks"])
            for ln_name in w["locks"]:
                if ln_name not in merged[-1]["locks"]:
                    merged[-1]["locks"].append(ln_name)
        else:
            merged.append(w)

    hunk_blocks = []
    for w in merged:
        lo = w["lo"]
        hi = w["hi"]
        first_h = w["hunks"][0]
        # 计算 old_start：第一个变更前有 pre_ctx 行上下文
        first_new_anchor = first_h["new_start"] if first_h["new_cnt"] > 0 else (first_h["new_start"] + 1)
        pre_ctx = max(0, first_new_anchor - lo)
        first_old_anchor = first_h["old_start"] if first_h["old_cnt"] > 0 else (first_h["old_start"] + 1)
        old_start = max(1, first_old_anchor - pre_ctx)

        body_out = []
        cur_new = lo
        old_cnt = 0
        new_cnt = 0

        for h in w["hunks"]:
            h_new_anchor = h["new_start"] if h["new_cnt"] > 0 else (h["new_start"] + 1)
            # 输出 hunk 前的上下文行
            while cur_new < h_new_anchor and cur_new <= hi:
                body_out.append(" " + new_lines[cur_new - 1])
                cur_new += 1
                old_cnt += 1
                new_cnt += 1
            # 输出 hunk 变更行
            for bl in h["body"]:
                body_out.append(bl)
                if bl.startswith("-"):
                    old_cnt += 1
                elif bl.startswith("+"):
                    new_cnt += 1
            cur_new = max(cur_new, h_new_anchor + h["new_cnt"])

        # 输出尾部上下文行
        while cur_new <= hi:
            body_out.append(" " + new_lines[cur_new - 1])
            cur_new += 1
            old_cnt += 1
            new_cnt += 1

        if old_cnt == 0:
            old_start = 0
        new_start = lo if new_cnt > 0 else 0
        suffix = f" [LOCK-METHOD: {', '.join(w['locks'])}]" if w["locks"] else ""
        hdr = f"@@ -{old_start},{old_cnt} +{new_start},{new_cnt} @@{suffix}"
        hunk_blocks.append([hdr] + body_out)

    return (headers, hunk_blocks), len(lock_hits)


def split_raw_diff_to_hunks(raw_text):
    if not raw_text.strip():
        return [], []
    lines = raw_text.splitlines()
    headers = []
    hunks = []
    cur = None
    for ln in lines:
        if ln.startswith("@@ "):
            if cur is not None:
                hunks.append(cur)
            cur = [ln]
        elif cur is None:
            headers.append(ln)
        else:
            cur.append(ln)
    if cur is not None:
        hunks.append(cur)
    return headers, hunks


def get_file_diff_parts(sec, path):
    """返回 (headers_list, hunks_list_of_lists, lock_method_count)"""
    if ctx_mode == "u3":
        _, raw = run_git(["diff", "-U3", range_spec, "--", path])
        return split_raw_diff_to_hunks(raw), 0
    if ctx_mode == "full":
        _, raw = run_git(["diff", "-W", range_spec, "--", path])
        return split_raw_diff_to_hunks(raw), 0
    # 默认 smart15：后端 Java 加锁方法展开完整函数，其他一律 -U15
    if sec == "backend" and path.endswith(".java"):
        return build_smart15_java_diff(path)
    _, raw = run_git(["diff", "-U15", range_spec, "--", path])
    return split_raw_diff_to_hunks(raw), 0


def split_oversized_hunk(hunk_lines, max_body_lines):
    """当单个 hunk 行数超过预算时，按安全边界（空行/方法边界/兜底硬切）拆成多个合法子块"""
    if len(hunk_lines) <= max_body_lines:
        return [hunk_lines]
    hdr = hunk_lines[0]
    body = hunk_lines[1:]
    per_slice = max(10, max_body_lines - 1)
    slices = []
    i = 0
    n = len(body)
    while i < n:
        end = min(n, i + per_slice)
        if end < n:
            # 尽量在后 30% 范围内找空行或 Java/TS 方法边界切开，保证可读性
            search_lo = i + int(per_slice * 0.7)
            cut = None
            for k in range(end, search_lo - 1, -1):
                ln = body[k - 1]
                s = ln[1:].strip() if ln else ""
                if s == "" or s == "}" or s.startswith("public ") or s.startswith("private ") or s.startswith("export "):
                    cut = k
                    break
            if cut is not None and cut > i:
                end = cut
        slices.append(body[i:end])
        i = end
    total = len(slices)
    out = []
    for idx, sl in enumerate(slices, 1):
        out.append([f"{hdr} [split {idx}/{total}]"] + sl)
    return out


# 读取 manifest
entries = []
with open(manifest_path, "r", encoding="utf-8") as mf:
    for line in mf:
        line = line.rstrip("\n")
        if not line:
            continue
        sec, dom, fpath = line.split("\t", 2)
        entries.append((sec, dom, fpath))

# 生成各文件 diff
rendered = []
total_lock_methods = 0
for sec, dom, fpath in entries:
    (headers, hunks), lock_cnt = get_file_diff_parts(sec, fpath)
    total_lock_methods += lock_cnt
    rendered.append({
        "sec": sec,
        "dom": dom,
        "path": fpath,
        "headers": headers,
        "hunks": hunks,
        "lock_cnt": lock_cnt,
    })

if action == "count":
    sec_lines = {"backend": 0, "fe": 0, "sql": 0, "test": 0}
    for item in rendered:
        c = len(item["headers"]) + sum(len(h) for h in item["hunks"])
        sec_lines[item["sec"]] += c
    grand = sum(sec_lines.values())
    print(f"{grand} {sec_lines['backend']} {sec_lines['fe']} {sec_lines['sql']} {sec_lines['test']} {total_lock_methods}")
    sys.exit(0)

if action == "emit":
    out_lines = []
    for sec in ["backend", "fe", "sql", "test"]:
        sec_items = [it for it in rendered if it["sec"] == sec]
        if not sec_items:
            continue
        sec_code, sec_title = SECTION_META[sec]
        sec_line_cnt = sum(len(it["headers"]) + sum(len(h) for h in it["hunks"]) for it in sec_items)
        out_lines.append("=" * 70)
        out_lines.append(f"### [{sec_code}] {sec_title} ({len(sec_items)} 文件, 送审 {sec_line_cnt} 行, {range_spec})")
        out_lines.append("=" * 70)
        for it in sec_items:
            out_lines.extend(it["headers"])
            for h in it["hunks"]:
                out_lines.extend(h)
    text = "\n".join(out_lines) + ("\n" if out_lines else "")
    if out_arg:
        os.makedirs(os.path.dirname(os.path.abspath(out_arg)), exist_ok=True)
        with open(out_arg, "w", encoding="utf-8") as wf:
            wf.write(text)
        sys.stderr.write(
            f"OK: 已导出 {len(rendered)} 个核心文件（送审总计 {len(out_lines)} 行，含 {total_lock_methods} 个加锁完整方法，ctx={ctx_mode}）至 {out_arg}\n"
        )
    else:
        sys.stdout.write(text)
    sys.exit(0)

if action == "chunk":
    def run_chunk():
        os.makedirs(out_arg, exist_ok=True)
        for fn in os.listdir(out_arg):
            if fn.endswith(".diff") or fn == "00-INDEX.md":
                os.remove(os.path.join(out_arg, fn))

        index_rows = []
        total_chunks = 0
        grand_chunk_lines = 0
        max_chunk_seen = 0

        for d_idx, dom in enumerate(DOMAINS, 1):
            dom_items = [it for it in rendered if it["dom"] == dom]
            if not dom_items:
                continue

            part = 1
            cur_lines = []
            cur_files = []

            def flush_chunk():
                nonlocal part, cur_lines, cur_files, total_chunks, grand_chunk_lines, max_chunk_seen
                if not cur_lines:
                    return
                cname = f"{d_idx:02d}-{dom}-part{part}.diff"
                cpath = os.path.join(out_arg, cname)
                with open(cpath, "w", encoding="utf-8") as cf:
                    cf.write("\n".join(cur_lines) + "\n")
                nlines = len(cur_lines)
                grand_chunk_lines += nlines
                if nlines > max_chunk_seen:
                    max_chunk_seen = nlines
                total_chunks += 1
                uniq_files = []
                for fp in cur_files:
                    if fp not in uniq_files:
                        uniq_files.append(fp)
                index_rows.append((cname, dom, nlines, ", ".join(f"`{fp}`" for fp in uniq_files)))
                part += 1
                cur_lines = []
                cur_files = []

            for it in dom_items:
                _, sec_title = SECTION_META[it["sec"]]
                file_banner = [f"### [{sec_title} | 域:{dom}] {it['path']}"] + it["headers"]
                banner_len = len(file_banner)
                max_hunk_budget = max(20, chunk_limit - banner_len)

                # 先把该文件所有超过单块预算的 hunk 拆成 <= max_hunk_budget 的子块
                normalized_hunks = []
                if it["hunks"]:
                    for h in it["hunks"]:
                        normalized_hunks.extend(split_oversized_hunk(h, max_hunk_budget))
                else:
                    normalized_hunks = [[]]

                file_header_written_in_chunk = False
                for h in normalized_hunks:
                    needed = len(h) if file_header_written_in_chunk else (banner_len + len(h))
                    if cur_lines and (len(cur_lines) + needed) > chunk_limit:
                        flush_chunk()
                        file_header_written_in_chunk = False
                    if not file_header_written_in_chunk:
                        cur_lines.extend(file_banner)
                        cur_files.append(it["path"])
                        file_header_written_in_chunk = True
                    cur_lines.extend(h)

            flush_chunk()

        index_path = os.path.join(out_arg, "00-INDEX.md")
        with open(index_path, "w", encoding="utf-8") as idxf:
            idxf.write("# 1Kb 核心 diff 按业务域分块索引\n\n")
            idxf.write(f"- 范围：`{range_spec}`（上下文：`{ctx_mode}`，单块硬上限：`{chunk_limit}` 行）\n")
            idxf.write(f"- 核心文件总计：{len(rendered)} 文件，分块数：{total_chunks} 块，送审总行数：{grand_chunk_lines} 行，单块最大：{max_chunk_seen} 行，加锁完整方法：{total_lock_methods} 个\n\n")
            idxf.write("| 分块文件 | 业务域 | 实际行数 | 包含文件 |\n")
            idxf.write("| --- | --- | --- | --- |\n")
            for cname, dom, nlines, flist in index_rows:
                idxf.write(f"| `{cname}` | {dom} | {nlines} | {flist} |\n")

        sys.stderr.write(
            f"OK: 已按业务域真正切分 {total_chunks} 块（硬上限 {chunk_limit} 行，最大块 {max_chunk_seen} 行，送审总计 {grand_chunk_lines} 行）至 {out_arg}（索引：{index_path}）\n"
        )

    run_chunk()
    sys.exit(0)
PYEOF
}

# 计算游标之后未审增量（仅未指定 --since 且游标存在时）
print_cursor_hint() {
  if [[ -n "$SINCE_REF" ]]; then return 0; fi
  if [[ ! -f "$CURSOR_REL" ]]; then return 0; fi
  local cursor_line cursor_sha cursor_date cursor_model
  cursor_line="$(head -n 1 "$CURSOR_REL" | tr -d '\r')"
  if [[ -z "$cursor_line" ]]; then return 0; fi
  read -r cursor_sha cursor_date cursor_model <<< "$cursor_line"
  if ! git rev-parse --verify "${cursor_sha}^{commit}" >/dev/null 2>&1; then
    echo "WARN 游标提示: ${CURSOR_REL} 指向无效提交 (${cursor_sha})"
    return 0
  fi
  local head_sha cursor_full short_sha
  head_sha="$(git rev-parse HEAD)"
  cursor_full="$(git rev-parse "${cursor_sha}^{commit}")"
  short_sha="$(git rev-parse --short "$cursor_full")"
  if [[ "$cursor_full" == "$head_sha" ]]; then
    echo "游标提示 : 游标 (${short_sha} / ${cursor_date:-?} / ${cursor_model:-?}) 之后未审增量 0 行（已对齐 HEAD）"
    return 0
  fi
  local c_range="${cursor_full}..HEAD"
  local c_files=() c_core=() c_f c_cls
  while IFS= read -r c_f; do
    if [[ -n "$c_f" ]]; then c_files+=("$c_f"); fi
  done < <(git -c core.quotepath=false diff --name-only "$c_range")
  if [[ ${#c_files[@]} -gt 0 ]]; then
    for c_f in "${c_files[@]}"; do
      c_cls="$(classify_file "$c_f")"
      case "$c_cls" in
        backend|fe|sql) c_core+=("$c_f") ;;
      esac
    done
  fi
  while IFS= read -r c_f; do
    if [[ -n "$c_f" ]] && is_test_assertion_file "$c_f"; then
      c_core+=("$c_f")
    fi
  done < <(git -c core.quotepath=false diff --name-only --diff-filter=MD "$c_range")

  local c_add=0 c_del=0 c_lines=0
  if [[ ${#c_core[@]} -gt 0 ]]; then
    read -r c_add c_del < <(count_numstat_for_files "$c_range" "${c_core[@]}")
    c_lines=$((c_add + c_del))
  fi
  echo "游标提示 : 游标 (${short_sha} / ${cursor_date:-?} / ${cursor_model:-?}) 之后未审增量 ${c_lines} 行（核心 ${#c_core[@]} 文件，可用 --since ${short_sha} 仅审增量）"
}

if [[ "$MODE" == "stat" ]]; then
  echo "=== 1Kb 核心 diff 裁剪统计 (${RANGE_SPEC}, ctx=${CTX_MODE}) ==="
  echo "全量变更 : ${#ALL_FILES[@]} 个文件，+${TOTAL_ADD} / -${TOTAL_DEL}（共 ${TOTAL_LINES} 行）"
  echo "核心变更 : ${#CORE_FILES[@]} 个文件，+${CORE_ADD} / -${CORE_DEL}（共 ${CORE_LINES} 行，减负 ${SAVED_PCT}%）"
  if [[ ${#CORE_FILES[@]} -gt 0 ]]; then
    read -r SEND_TOTAL SEND_BE SEND_FE SEND_SQL SEND_TST LOCK_METHODS < <(run_diff_engine count)
    echo "送审行数 : 共 ${SEND_TOTAL} 行（含上下文；其中加锁方法完整展开 ${LOCK_METHODS} 个）"
    echo "  ├─ 后端核心       : ${#SELECTED_BACKEND[@]} 文件 (+${BE_ADD}/-${BE_DEL}，送审 ${SEND_BE} 行)"
    echo "  ├─ 前端钱与防重   : ${#SELECTED_FE[@]} 文件 (+${FE_ADD}/-${FE_DEL}，送审 ${SEND_FE} 行)"
    echo "  ├─ SQL 迁移       : ${#SELECTED_SQL[@]} 文件 (+${SQL_ADD}/-${SQL_DEL}，送审 ${SEND_SQL} 行)"
    echo "  └─ 测试断言变更   : ${#SELECTED_TEST[@]} 文件 (+${TST_ADD}/-${TST_DEL}，送审 ${SEND_TST} 行)"
  else
    echo "  ├─ 后端核心       : 0 文件 (+0/-0)"
    echo "  ├─ 前端钱与防重   : 0 文件 (+0/-0)"
    echo "  ├─ SQL 迁移       : 0 文件 (+0/-0)"
    echo "  └─ 测试断言变更   : 0 文件 (+0/-0)"
  fi
  if [[ ${#UNCLASSIFIED_BACKEND_FILES[@]} -gt 0 ]]; then
    echo "WARN 未归类后端文件 (${#UNCLASSIFIED_BACKEND_FILES[@]} 个):"
    for uf in "${UNCLASSIFIED_BACKEND_FILES[@]}"; do
      echo "  ! ${uf}"
    done
  fi
  if [[ ${#TEST_REDUCTION_WARNS[@]} -gt 0 ]]; then
    for tw in "${TEST_REDUCTION_WARNS[@]}"; do
      echo "  ! ${tw}"
    done
  fi
  print_cursor_hint
  if [[ ${#CORE_FILES[@]} -eq 0 ]]; then
    echo "结论     : 未命中核心变更（exit 10），无需启动 Carbon 审计"
    exit 10
  fi
  echo "命中清单 :"
  if [[ ${#SELECTED_BACKEND[@]} -gt 0 ]]; then
    echo "--- [后端核心] ---"
    git -c core.quotepath=false diff --stat "$RANGE_SPEC" -- "${SELECTED_BACKEND[@]}"
  fi
  if [[ ${#SELECTED_FE[@]} -gt 0 ]]; then
    echo "--- [前端钱与防重] ---"
    git -c core.quotepath=false diff --stat "$RANGE_SPEC" -- "${SELECTED_FE[@]}"
  fi
  if [[ ${#SELECTED_SQL[@]} -gt 0 ]]; then
    echo "--- [SQL 迁移] ---"
    git -c core.quotepath=false diff --stat "$RANGE_SPEC" -- "${SELECTED_SQL[@]}"
  fi
  if [[ ${#SELECTED_TEST[@]} -gt 0 ]]; then
    echo "--- [测试断言变更] ---"
    git -c core.quotepath=false diff --stat "$RANGE_SPEC" -- "${SELECTED_TEST[@]}"
  fi
  exit 0
fi

if [[ ${#CORE_FILES[@]} -eq 0 ]]; then
  echo "# [core-diff] ${RANGE_SPEC} 未命中核心变更（0 文件），退出码 10。" >&2
  exit 10
fi

if [[ "$CHUNK_LIMIT" -gt 0 ]]; then
  run_diff_engine chunk "$OUT_PATH"
else
  run_diff_engine emit "$OUT_PATH"
fi
