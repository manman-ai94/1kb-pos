#!/usr/bin/env bash
# 1Kb · 核心 diff 裁剪、游标追踪与按域分块脚本（SOP v1.3.0）
#
# 用途：
#   从 <base>..HEAD（默认 <最近 v* tag>..HEAD，或 --since <sha>）中，精准抽取涉及
#   「后端核心(黑名单制) / 前端钱与防重 / SQL 迁移 / 测试断言变更(M/D)」的核心变更，
#   自动剔除前端纯模板、CSS、文档、图片及任何机密文件，供切片异步 Carbon (High)
#   与发版前增量总审使用。
#
# 用法：
#   bash 代码/scripts/core-diff.sh --stat [base_ref]                      # 查看裁剪统计、游标未审增量与告警
#   bash 代码/scripts/core-diff.sh [base_ref]                             # 输出完整函数上下文(-W)分块核心 diff 到 stdout
#   bash 代码/scripts/core-diff.sh --since <sha> [--stat]                 # 仅审某提交之后的增量
#   bash 代码/scripts/core-diff.sh --mark [--model Carbon-High]           # 将当前 HEAD 写入游标 文档/交接单/.l3-audited-upto
#   bash 代码/scripts/core-diff.sh --chunk 800 --out /tmp/l3-chunks       # 按业务域切成 <=800 行的多个文件到指定目录
#   bash 代码/scripts/core-diff.sh --out /tmp/l3.diff [base_ref]          # 导出合并后的核心 diff 到指定文件
#   bash 代码/scripts/core-diff.sh --u3 [base_ref]                        # 回退 -U3 上下文（默认 -W 完整函数上下文）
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
MARK_MODE=0
MARK_MODEL="Carbon-High"
CONTEXT_FLAG="-W"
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
      MARK_MODE=1
      shift
      ;;
    --model)
      MARK_MODEL="${2:-}"
      [[ -n "$MARK_MODEL" ]] || { echo "ERROR: --model 需要指定模型名" >&2; exit 2; }
      shift 2
      ;;
    --u3)
      CONTEXT_FLAG="-U3"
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
      sed -n '2,24p' "$0" | sed 's/^# \{0,1\}//'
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
    # porcelain v1: XY PATH (或 XY OLD -> NEW)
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

check_tracked_clean

# 处理 --mark：记录已审到的 HEAD 游标
if [[ "$MARK_MODE" -eq 1 ]]; then
  HEAD_SHA="$(git rev-parse HEAD)"
  SHORT_SHA="$(git rev-parse --short HEAD)"
  TODAY="$(date +%Y-%m-%d)"
  mkdir -p "$(dirname "$CURSOR_REL")"
  printf '%s %s %s\n' "$HEAD_SHA" "$TODAY" "$MARK_MODEL" > "$CURSOR_REL"
  echo "OK: 已更新 L3 审计游标 $CURSOR_REL -> ${SHORT_SHA} ${TODAY} ${MARK_MODEL}"
  exit 0
fi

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
      return
      ;;
  esac

  # 2. 后端核心（黑名单制）
  case "$f" in
    代码/backend/yudao-module-bar/src/main/java/*)
      case "$f" in
        *Test*.java)
          echo "ignore"
          return
          ;;
      esac
      if [[ "$EXCLUDE_VO" -eq 1 ]]; then
        case "$f" in
          */vo/*VO.java|*/vo/*/*VO.java)
            echo "ignore"
            return
            ;;
        esac
      fi
      echo "backend"
      return
      ;;
    代码/backend/yudao-server/*application*.yml|代码/backend/yudao-server/*application*.yaml)
      echo "backend"
      return
      ;;
    代码/backend/yudao-framework/*tenant*|代码/backend/yudao-framework/*security*)
      case "$f" in
        */src/test/*|*Test*.java|*.md|*.txt)
          echo "ignore"
          return
          ;;
      esac
      echo "backend"
      return
      ;;
    代码/backend/*)
      # 后端其余非测试/非编译/非文档变更，标为未归类后端文件打印 WARN
      case "$f" in
        */src/test/*|*Test*.java|*/target/*|*.md|*.txt|*.gitignore)
          echo "ignore"
          return
          ;;
      esac
      echo "unclassified_backend"
      return
      ;;
  esac

  # 3. 前端钱与防重（默认纳入，排除 .vue/.css/测试）
  case "$f" in
    代码/app/src/v62/live/*.ts|代码/app/src/v62/live/*/*.ts|\
    代码/app/src/v62/logic/*.ts|代码/app/src/v62/logic/*/*.ts|\
    代码/app/src/api/bar.ts|代码/app/src/api/bar/*.ts|代码/app/src/api/bar/*/*.ts|\
    代码/app/src/sub-shop/*.ts|代码/app/src/sub-shop/*/*.ts|代码/app/src/sub-shop/*/*/*.ts|代码/app/src/sub-shop/*/*/*/*.ts)
      case "$f" in
        *.test.ts|*.spec.ts)
          echo "ignore"
          return
          ;;
      esac
      echo "fe"
      return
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
    *pay*|*settle*|*groupon*|*voucher*|*refund*|*checkout*|*cashcall*|*cash_call*|*coupon*|*money*)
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
  echo "ERROR: 无效的基准提交或标签: $BASE_REF" >&2
  exit 2
fi

RANGE_SPEC="${BASE_REF}..HEAD"

# 按给定 range 收集分段文件与统计（供主统计与游标未审增量复用）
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

# 根据 --only 确定实际输出集合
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

# 打印告警到 stderr（未归类后端文件 & 测试条数减少）
if [[ ${#UNCLASSIFIED_BACKEND_FILES[@]} -gt 0 ]]; then
  for uf in "${UNCLASSIFIED_BACKEND_FILES[@]}"; do
    echo "WARN 未归类后端文件: $uf" >&2
  done
fi
if [[ ${#TEST_REDUCTION_WARNS[@]} -gt 0 ]]; then
  for tw in "${TEST_REDUCTION_WARNS[@]}"; do
    echo "$tw" >&2
  done
fi

# 计算游标之后未审增量（仅未指定 --since 且游标存在时）
print_cursor_hint() {
  if [[ -n "$SINCE_REF" ]]; then return 0; fi
  if [[ ! -f "$CURSOR_REL" ]]; then return 0; fi
  local cursor_line cursor_sha cursor_date cursor_model
  cursor_line="$(head -n 1 "$CURSOR_REL" | tr -d '\r')"
  if [[ -z "$cursor_line" ]]; then return 0; fi
  read -r cursor_sha cursor_date cursor_model <<< "$cursor_line"
  if ! git rev-parse --verify "${cursor_sha}^{commit}" >/dev/null 2>&1; then
    echo "WARN 游标提示: $CURSOR_REL 指向无效提交 ($cursor_sha)"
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
  echo "=== 1Kb 核心 diff 裁剪统计 ($RANGE_SPEC, ctx=$CONTEXT_FLAG) ==="
  echo "全量变更 : ${#ALL_FILES[@]} 个文件，+${TOTAL_ADD} / -${TOTAL_DEL}（共 ${TOTAL_LINES} 行）"
  echo "核心变更 : ${#CORE_FILES[@]} 个文件，+${CORE_ADD} / -${CORE_DEL}（共 ${CORE_LINES} 行，减负 ${SAVED_PCT}%）"
  echo "  ├─ 后端核心       : ${#SELECTED_BACKEND[@]} 文件 (+${BE_ADD}/-${BE_DEL})"
  echo "  ├─ 前端钱与防重   : ${#SELECTED_FE[@]} 文件 (+${FE_ADD}/-${FE_DEL})"
  echo "  ├─ SQL 迁移       : ${#SELECTED_SQL[@]} 文件 (+${SQL_ADD}/-${SQL_DEL})"
  echo "  └─ 测试断言变更   : ${#SELECTED_TEST[@]} 文件 (+${TST_ADD}/-${TST_DEL})"
  if [[ ${#UNCLASSIFIED_BACKEND_FILES[@]} -gt 0 ]]; then
    echo "WARN 未归类后端文件 (${#UNCLASSIFIED_BACKEND_FILES[@]} 个):"
    for uf in "${UNCLASSIFIED_BACKEND_FILES[@]}"; do
      echo "  ! $uf"
    done
  fi
  if [[ ${#TEST_REDUCTION_WARNS[@]} -gt 0 ]]; then
    for tw in "${TEST_REDUCTION_WARNS[@]}"; do
      echo "  ! $tw"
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

# 非 stat 模式：未命中核心时返回退出码 10
if [[ ${#CORE_FILES[@]} -eq 0 ]]; then
  echo "# [core-diff] ${RANGE_SPEC} 未命中核心变更（0 文件），退出码 10。" >&2
  exit 10
fi

# 输出带分段标题的完整 diff
emit_sectioned_diff() {
  if [[ ${#SELECTED_BACKEND[@]} -gt 0 ]]; then
    echo "======================================================================"
    echo "### [SECTION 1/4] 后端核心 (${#SELECTED_BACKEND[@]} 文件, +${BE_ADD}/-${BE_DEL}, $RANGE_SPEC)"
    echo "======================================================================"
    git -c core.quotepath=false diff "$CONTEXT_FLAG" "$RANGE_SPEC" -- "${SELECTED_BACKEND[@]}"
  fi
  if [[ ${#SELECTED_FE[@]} -gt 0 ]]; then
    echo "======================================================================"
    echo "### [SECTION 2/4] 前端钱与防重 (${#SELECTED_FE[@]} 文件, +${FE_ADD}/-${FE_DEL}, $RANGE_SPEC)"
    echo "======================================================================"
    git -c core.quotepath=false diff "$CONTEXT_FLAG" "$RANGE_SPEC" -- "${SELECTED_FE[@]}"
  fi
  if [[ ${#SELECTED_SQL[@]} -gt 0 ]]; then
    echo "======================================================================"
    echo "### [SECTION 3/4] SQL 迁移 (${#SELECTED_SQL[@]} 文件, +${SQL_ADD}/-${SQL_DEL}, $RANGE_SPEC)"
    echo "======================================================================"
    git -c core.quotepath=false diff "$CONTEXT_FLAG" "$RANGE_SPEC" -- "${SELECTED_SQL[@]}"
  fi
  if [[ ${#SELECTED_TEST[@]} -gt 0 ]]; then
    echo "======================================================================"
    echo "### [SECTION 4/4] 测试断言变更 (${#SELECTED_TEST[@]} 文件, +${TST_ADD}/-${TST_DEL}, $RANGE_SPEC)"
    echo "======================================================================"
    git -c core.quotepath=false diff "$CONTEXT_FLAG" "$RANGE_SPEC" -- "${SELECTED_TEST[@]}"
  fi
}

# 按业务域分块输出（--chunk N --out <dir>）
emit_chunked_diff() {
  local out_dir="$1"
  local limit="$2"
  mkdir -p "$out_dir"
  rm -f "$out_dir"/*.diff "$out_dir"/00-INDEX.md

  local index_file="$out_dir/00-INDEX.md"
  {
    echo "# 1Kb 核心 diff 按业务域分块索引"
    echo ""
    echo "- 范围：\`$RANGE_SPEC\`（上下文：\`$CONTEXT_FLAG\`，单块上限：\`${limit}\` 行）"
    echo "- 核心文件总计：${#CORE_FILES[@]} 文件（+${CORE_ADD}/-${CORE_DEL}）"
    echo ""
    echo "| 分块文件 | 业务域 | 实际行数 | 包含文件 |"
    echo "| --- | --- | --- | --- |"
  } > "$index_file"

  local domains=("order" "pay" "credit" "member" "shift" "perm" "other")
  local domain_idx=0
  local total_chunks=0
  local d f section_tag

  for d in "${domains[@]}"; do
    domain_idx=$((domain_idx + 1))
    local d_entries=()
    if [[ ${#SELECTED_BACKEND[@]} -gt 0 ]]; then
      for f in "${SELECTED_BACKEND[@]}"; do
        if [[ "$(classify_domain "$f")" == "$d" ]]; then d_entries+=("后端核心|$f"); fi
      done
    fi
    if [[ ${#SELECTED_FE[@]} -gt 0 ]]; then
      for f in "${SELECTED_FE[@]}"; do
        if [[ "$(classify_domain "$f")" == "$d" ]]; then d_entries+=("前端钱与防重|$f"); fi
      done
    fi
    if [[ ${#SELECTED_SQL[@]} -gt 0 ]]; then
      for f in "${SELECTED_SQL[@]}"; do
        if [[ "$(classify_domain "$f")" == "$d" ]]; then d_entries+=("SQL 迁移|$f"); fi
      done
    fi
    if [[ ${#SELECTED_TEST[@]} -gt 0 ]]; then
      for f in "${SELECTED_TEST[@]}"; do
        if [[ "$(classify_domain "$f")" == "$d" ]]; then d_entries+=("测试断言变更|$f"); fi
      done
    fi

    if [[ ${#d_entries[@]} -eq 0 ]]; then continue; fi

    local part=1
    local cur_lines=0
    local cur_files=""
    local chunk_name=""
    local chunk_path=""
    local entry f_diff f_lines

    flush_chunk_index() {
      if [[ -n "$chunk_name" && "$cur_lines" -gt 0 ]]; then
        local note=""
        if [[ "$cur_lines" -gt "$limit" ]]; then note=" (单文件超限)"; fi
        echo "| \`$chunk_name\` | $d | ${cur_lines}${note} | ${cur_files} |" >> "$index_file"
      fi
    }

    open_new_chunk() {
      chunk_name="$(printf '%02d-%s-part%d.diff' "$domain_idx" "$d" "$part")"
      chunk_path="$out_dir/$chunk_name"
      : > "$chunk_path"
      cur_lines=0
      cur_files=""
      total_chunks=$((total_chunks + 1))
    }

    open_new_chunk

    for entry in "${d_entries[@]}"; do
      section_tag="${entry%%|*}"
      f="${entry#*|}"
      f_diff="$(printf '### [%s | 域:%s] %s\n' "$section_tag" "$d" "$f"; git -c core.quotepath=false diff "$CONTEXT_FLAG" "$RANGE_SPEC" -- "$f")"
      f_lines="$(printf '%s\n' "$f_diff" | wc -l | tr -d ' ')"

      if [[ "$cur_lines" -gt 0 && $((cur_lines + f_lines)) -gt "$limit" ]]; then
        flush_chunk_index
        part=$((part + 1))
        open_new_chunk
      fi

      printf '%s\n' "$f_diff" >> "$chunk_path"
      cur_lines=$((cur_lines + f_lines))
      if [[ -z "$cur_files" ]]; then
        cur_files="\`$f\`"
      else
        cur_files="${cur_files}, \`$f\`"
      fi
    done

    flush_chunk_index
  done

  echo "OK: 已按业务域导出 ${total_chunks} 个分块（上限 ${limit} 行/块）至 ${out_dir}（索引：${index_file}）" >&2
}

if [[ "$CHUNK_LIMIT" -gt 0 ]]; then
  emit_chunked_diff "$OUT_PATH" "$CHUNK_LIMIT"
elif [[ -n "$OUT_PATH" ]]; then
  mkdir -p "$(dirname "$OUT_PATH")"
  emit_sectioned_diff > "$OUT_PATH"
  echo "OK: 已导出 ${#CORE_FILES[@]} 个核心文件（+${CORE_ADD}/-${CORE_DEL}，减负 ${SAVED_PCT}%，ctx=${CONTEXT_FLAG}）至 ${OUT_PATH}" >&2
else
  emit_sectioned_diff
fi
