#!/usr/bin/env bash
# 1Kb · 发版前 L3 核心 diff 自动裁剪脚本（SOP v1.2.0）
#
# 用途：
#   从 <base>..HEAD（或当前工作区）中，只抽取真正涉及「资金 / 并发锁 / 权限 / 状态机 / SQL 迁移 / 后端接口」
#   的核心生产变更，自动剔除前端纯 UI 模板、CSS、测试代码、文档、图片及任何机密文件，
#   供发版前 Helium (High) + Carbon (High) 并行单轮背对背总审使用，大幅降低等待时间与 Token 消耗。
#
# 用法：
#   bash 代码/scripts/core-diff.sh --stat [base_ref]         # 查看裁剪前后体积与命中文件
#   bash 代码/scripts/core-diff.sh [base_ref]                # 输出裁剪后的核心 diff 到 stdout
#   bash 代码/scripts/core-diff.sh --out /tmp/l3.diff v1.7.0 # 导出到指定文件
#   bash 代码/scripts/core-diff.sh --with-fe-logic [base]    # 额外纳入 v62/logic/ 与 api/bar/ 契约变更
#
# 参数说明：
#   base_ref 默认自动取最近的 v* 标签（如 v1.7.0）；若 HEAD 即最新标签且工作区干净，则自动对比上一个 v* 标签。

set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

MODE="diff"
OUT_FILE=""
WITH_FE_LOGIC=0
BASE_REF=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --stat)
      MODE="stat"
      shift
      ;;
    --out)
      OUT_FILE="${2:-}"
      [[ -n "$OUT_FILE" ]] || { echo "ERROR: --out 需要指定文件路径" >&2; exit 2; }
      shift 2
      ;;
    --with-fe-logic)
      WITH_FE_LOGIC=1
      shift
      ;;
    -h|--help)
      sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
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

# 自动推断 base_ref
if [[ -z "$BASE_REF" ]]; then
  if [[ -n "$(git status --porcelain)" ]]; then
    BASE_REF="HEAD"
  else
    LATEST_TAG="$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)"
    if [[ -n "$LATEST_TAG" && "$(git rev-parse "$LATEST_TAG^{commit}")" == "$(git rev-parse HEAD)" ]]; then
      BASE_REF="$(git describe --tags --abbrev=0 --match 'v*' HEAD~1 2>/dev/null || echo 'HEAD~1')"
    elif [[ -n "$LATEST_TAG" ]]; then
      BASE_REF="$LATEST_TAG"
    else
      BASE_REF="HEAD~1"
    fi
  fi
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

# 核心 L3 命中判定（钱 / 锁 / 权限 / 状态机 / SQL 迁移 / 核心后端服务与控制器）
is_core_l3_file() {
  local f="$1"
  is_forbidden "$f" && return 1

  # 1. SQL 迁移必审
  case "$f" in
    代码/backend/sql/bar/*.sql)
      return 0
      ;;
  esac

  # 2. 后端 Java 核心代码（排除单测与纯静态资源）
  case "$f" in
    代码/backend/yudao-module-bar/src/main/java/*)
      case "$f" in
        *Test.java|*Tests.java) return 1 ;;
        */service/*|*/controller/*|*/paychannel/*|*/framework/*|*/security/*|*/job/*|*/dal/*|*/enums/*)
          return 0
          ;;
      esac
      ;;
  esac

  # 3. 可选：前端纯算账/防重逻辑与 API 契约（排除 .vue/.css/测试）
  if [[ "$WITH_FE_LOGIC" -eq 1 ]]; then
    case "$f" in
      代码/app/src/v62/logic/*.ts|代码/app/src/api/bar/*.ts)
        return 0
        ;;
    esac
  fi

  return 1
}

# 构造 diff 参数（工作区有改动且 BASE_REF=HEAD 时看工作区，否则看 BASE_REF..HEAD）
DIFF_ARGS=()
if [[ "$BASE_REF" == "HEAD" && -n "$(git status --porcelain)" ]]; then
  DIFF_ARGS=("HEAD")
  RANGE_LABEL="HEAD..WORKTREE"
else
  DIFF_ARGS=("${BASE_REF}..HEAD")
  RANGE_LABEL="${BASE_REF}..HEAD"
fi

ALL_FILES=()
while IFS= read -r line; do
  [[ -n "$line" ]] && ALL_FILES+=("$line")
done < <(git diff --name-only "${DIFF_ARGS[@]}")

CORE_FILES=()
for f in "${ALL_FILES[@]:-}"; do
  [[ -z "$f" ]] && continue
  if is_core_l3_file "$f"; then
    CORE_FILES+=("$f")
  fi
done

count_lines() {
  if [[ $# -eq 0 ]]; then
    echo "0 0"
    return
  fi
  git diff --numstat "${DIFF_ARGS[@]}" -- "$@" | awk '
    $1 ~ /^[0-9]+$/ { add += $1; del += $2 }
    END { printf "%d %d\n", add + 0, del + 0 }
  '
}

read -r TOTAL_ADD TOTAL_DEL < <(
  git diff --numstat "${DIFF_ARGS[@]}" | awk '
    $1 ~ /^[0-9]+$/ { add += $1; del += $2 }
    END { printf "%d %d\n", add + 0, del + 0 }
  '
)
TOTAL_LINES=$((TOTAL_ADD + TOTAL_DEL))

if [[ ${#CORE_FILES[@]} -gt 0 ]]; then
  read -r CORE_ADD CORE_DEL < <(count_lines "${CORE_FILES[@]}")
else
  CORE_ADD=0
  CORE_DEL=0
fi
CORE_LINES=$((CORE_ADD + CORE_DEL))

SAVED_PCT="0.0"
if [[ "$TOTAL_LINES" -gt 0 ]]; then
  SAVED_PCT="$(awk -v t="$TOTAL_LINES" -v c="$CORE_LINES" 'BEGIN { printf "%.1f", (1 - c / t) * 100 }')"
fi

if [[ "$MODE" == "stat" ]]; then
  echo "=== 1Kb L3 核心 diff 裁剪统计 ($RANGE_LABEL) ==="
  echo "全量变更 : ${#ALL_FILES[@]} 个文件，+${TOTAL_ADD} / -${TOTAL_DEL}（共 ${TOTAL_LINES} 行）"
  echo "核心变更 : ${#CORE_FILES[@]} 个文件，+${CORE_ADD} / -${CORE_DEL}（共 ${CORE_LINES} 行）"
  echo "裁剪减负 : 减少 ${SAVED_PCT}% 行数（已剔除前端纯 UI/CSS/测试/文档/机密文件）"
  if [[ ${#CORE_FILES[@]} -eq 0 ]]; then
    echo "结论     : 未命中 L3 后端核心资金/锁/权限/SQL 变更，无需启动 Carbon 总审（走 L1/L2 单审即可）"
  else
    echo "命中清单 :"
    git diff --stat "${DIFF_ARGS[@]}" -- "${CORE_FILES[@]}"
  fi
  exit 0
fi

if [[ ${#CORE_FILES[@]} -eq 0 ]]; then
  echo "# [core-diff] $RANGE_LABEL 未命中 L3 后端核心变更（0 文件），无需 Carbon 终审。" >&2
  exit 0
fi

if [[ -n "$OUT_FILE" ]]; then
  git diff -U3 "${DIFF_ARGS[@]}" -- "${CORE_FILES[@]}" > "$OUT_FILE"
  echo "OK: 已导出 ${#CORE_FILES[@]} 个核心文件（+${CORE_ADD}/-${CORE_DEL}，减负 ${SAVED_PCT}%）至 $OUT_FILE" >&2
else
  git diff -U3 "${DIFF_ARGS[@]}" -- "${CORE_FILES[@]}"
fi
