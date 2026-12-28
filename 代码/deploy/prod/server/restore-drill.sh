#!/usr/bin/env bash
# ==============================================================================
# 1Kb 酒吧收银系统 · 生产备份月度灾难恢复演练脚本（零影响在线生产库）
# 原理：校验备份新鲜度与 SHA256 -> 解密/解压（明文临时文件仅放 0700 备份目录）->
#       拉起断网一次性 MySQL 8.4 容器 -> 全量导入 -> 核验真实核心表结构、照片 CRC32、账本非负不变量 ->
#       销毁临时容器并回报演练结果。
# 建议 root crontab（每月 1 日凌晨 05:30）：
#   30 5 1 * * /opt/1kb-prod/server/restore-drill.sh >> /opt/1kb-prod/logs/restore-drill.log 2>&1
# 用法：
#   /opt/1kb-prod/server/restore-drill.sh [可选指定备份文件路径]
# ==============================================================================
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROD_DIR="${PROD_DIR:-$(cd "$SCRIPT_DIR/.." && pwd)}"
ENV_FILE="${ENV_FILE:-$PROD_DIR/.env}"
BACKUP_DIR="${BACKUP_DIR:-$PROD_DIR/backup}"
LOG_DIR="${LOG_DIR:-$PROD_DIR/logs}"
MYSQL_IMAGE="mysql@sha256:dda33f32f0a2dce4cdbf3ffc3ea4db2a99d8f3fa4f22ad41986995f5b9fa46e5"

mkdir -p "$BACKUP_DIR" "$LOG_DIR"
chmod 700 "$BACKUP_DIR"

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
fi

MAX_AGE_HOURS="${BACKUP_MAX_AGE_HOURS:-36}"

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] [restore-drill] $*"
}

json_escape() {
  local s="$1"
  s="${s//\\/\\\\}"
  s="${s//\"/\\\"}"
  s="${s//$'\n'/\\n}"
  s="${s//$'\r'/}"
  printf '%s' "$s"
}

notify_webhook() {
  local title="$1"
  local body="$2"
  [ -n "${ALERT_WEBHOOK_URL:-}" ] || return 0
  local esc
  esc="$(json_escape "${title}"$'\n'"${body}")"
  local payload
  if [[ "$ALERT_WEBHOOK_URL" == *"open.feishu.cn"* ]] || [[ "$ALERT_WEBHOOK_URL" == *"open.larksuite.com"* ]]; then
    payload="{\"msg_type\":\"text\",\"content\":{\"text\":\"${esc}\"}}"
  else
    payload="{\"msgtype\":\"text\",\"text\":{\"content\":\"${esc}\"}}"
  fi
  curl -fsS --max-time 10 -H "Content-Type: application/json" -d "$payload" "$ALERT_WEBHOOK_URL" >/dev/null 2>&1 || true
}

TARGET_FILE="${1:-}"
MANUAL_SPECIFIED=0
if [ -n "$TARGET_FILE" ]; then
  MANUAL_SPECIFIED=1
else
  TARGET_FILE="$(ls -1t "$BACKUP_DIR"/barpos-prod-*.sql.gz "$BACKUP_DIR"/barpos-prod-*.sql.gz.enc 2>/dev/null | head -1 || true)"
fi
if [ -z "$TARGET_FILE" ] || [ ! -f "$TARGET_FILE" ]; then
  log "ERROR: 未找到可演练的备份文件（目录：$BACKUP_DIR）"
  notify_webhook "【1Kb生产告警】月度恢复演练失败" "未找到任何备份文件，目录=$BACKUP_DIR"
  exit 1
fi

DRILL_CONTAINER="onekb-restore-drill-$$"
TMP_DEC=""
START_TS="$(date +%s)"

cleanup() {
  local rc=$?
  docker rm -f "$DRILL_CONTAINER" >/dev/null 2>&1 || true
  rm -f "${TMP_DEC:-}"
  if [ "$rc" -ne 0 ]; then
    log "ERROR: 灾难恢复演练失败（exit=$rc，文件=$(basename "$TARGET_FILE")）"
    notify_webhook "【1Kb生产告警】备份恢复演练未通过" "文件=$(basename "$TARGET_FILE") 退出码=${rc}，请立即排查 /opt/1kb-prod/logs/restore-drill.log"
  fi
}
trap cleanup EXIT

log "开始灾难恢复演练，目标文件：$(basename "$TARGET_FILE")"

# 0. 备份新鲜度校验（定时演练严禁拿多日前停备旧包报绿灯；手工指定历史包演练时跳过）
if [ "$MANUAL_SPECIFIED" -eq 0 ] && [[ "$MAX_AGE_HOURS" =~ ^[0-9]+$ ]] && [ "$MAX_AGE_HOURS" -gt 0 ]; then
  FILE_MTIME="$(stat -c %Y "$TARGET_FILE" 2>/dev/null || stat -f %m "$TARGET_FILE" 2>/dev/null || echo 0)"
  AGE_HOURS=$(( (START_TS - FILE_MTIME) / 3600 ))
  if [ "$FILE_MTIME" -le 0 ] || [ "$AGE_HOURS" -gt "$MAX_AGE_HOURS" ]; then
    log "ERROR: 最新备份已过期（距今 ${AGE_HOURS} 小时，阈值 ${MAX_AGE_HOURS} 小时），请检查每日自动备份是否停摆！"
    exit 1
  fi
  log "备份新鲜度通过（距今 ${AGE_HOURS} 小时 <= ${MAX_AGE_HOURS} 小时）"
fi

# 1. SHA-256 校验（若存在同名 .sha256）
if [ -f "${TARGET_FILE}.sha256" ]; then
  SHA_CHECK="sha256sum -c"
  command -v sha256sum >/dev/null 2>&1 || SHA_CHECK="shasum -a 256 -c"
  (cd "$(dirname "$TARGET_FILE")" && $SHA_CHECK "$(basename "$TARGET_FILE").sha256")
  log "SHA-256 校验通过"
fi

# 2. 若为加密备份则先解密到 0700 的备份目录（严禁写进业务容器挂载的 logs 目录）
GZ_FILE="$TARGET_FILE"
if [[ "$TARGET_FILE" == *.enc ]]; then
  if [ -z "${BACKUP_ENC_PASSPHRASE:-}" ]; then
    log "ERROR: 备份文件已加密但 .env 中未提供 BACKUP_ENC_PASSPHRASE"
    exit 1
  fi
  TMP_DEC="$(mktemp "$BACKUP_DIR/.drill-dec.XXXXXX.sql.gz")"
  export BACKUP_ENC_PASSPHRASE
  openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -salt \
    -pass env:BACKUP_ENC_PASSPHRASE \
    -in "$TARGET_FILE" -out "$TMP_DEC"
  GZ_FILE="$TMP_DEC"
  log "AES-256-CBC 解密通过"
fi

gzip -t "$GZ_FILE"
log "gzip 压缩完整性校验通过"

# 3. 拉起完全断网的一次性 MySQL 8.4 临时容器（--network none；密码经环境变量透传不暴露于 ps 命令行）
DRILL_PASS="$(openssl rand -hex 16)"
DRILL_DB="barpos_drill"
export MYSQL_ROOT_PASSWORD="$DRILL_PASS"
export MYSQL_PWD="$DRILL_PASS"

docker run -d --rm \
  --name "$DRILL_CONTAINER" \
  --network none \
  --memory 1024m \
  -e MYSQL_ROOT_PASSWORD \
  -e "MYSQL_DATABASE=$DRILL_DB" \
  -e "TZ=Asia/Shanghai" \
  "$MYSQL_IMAGE" \
  --lower-case-table-names=1 \
  --character-set-server=utf8mb4 \
  --collation-server=utf8mb4_0900_ai_ci \
  --skip-log-bin >/dev/null

log "等待一次性 MySQL 容器就绪..."
READY=0
for _ in $(seq 1 45); do
  if docker exec -e MYSQL_PWD "$DRILL_CONTAINER" mysqladmin ping -h 127.0.0.1 -uroot --silent >/dev/null 2>&1; then
    READY=1
    break
  fi
  sleep 2
done
if [ "$READY" -ne 1 ]; then
  log "ERROR: 一次性演练容器 90s 内未就绪"
  exit 1
fi

# 4. 全量导入备份
log "正在向临时库导入全量备份..."
gunzip -c "$GZ_FILE" | docker exec -i -e MYSQL_PWD "$DRILL_CONTAINER" mysql -uroot "$DRILL_DB"

q() {
  docker exec -e MYSQL_PWD "$DRILL_CONTAINER" mysql -uroot -N -B "$DRILL_DB" -e "$1"
}

# 5. 核心表结构与完整性校验（所有表名均与实体 @TableName 严格对齐）
TOTAL_TABLES="$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DRILL_DB' AND table_type='BASE TABLE'")"
BAR_TABLES="$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DRILL_DB' AND table_type='BASE TABLE' AND table_name LIKE 'bar_%'")"
if [ "${BAR_TABLES:-0}" -lt 15 ]; then
  log "ERROR: bar_* 核心业务表数量不足（实得 ${BAR_TABLES:-0}，期望 >= 15）"
  exit 1
fi

REQUIRED_TABLES=(bar_order bar_order_item bar_payment bar_order_settle bar_member_card bar_wine bar_printer bar_print_job bar_mcp_token)
for tbl in "${REQUIRED_TABLES[@]}"; do
  EXISTS="$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DRILL_DB' AND table_name='$tbl'")"
  if [ "${EXISTS:-0}" -ne 1 ]; then
    log "ERROR: 缺失关键核心表：$tbl"
    exit 1
  fi
done

# 6. 存酒照片 BLOB 完整度（CRC32）
PHOTO_INFO="无 bar_photo 表"
if [ "$(q "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DRILL_DB' AND table_name='bar_photo'")" -eq 1 ]; then
  PHOTO_INFO="$(q "SELECT CONCAT(COUNT(*), ' 张 / ', COALESCE(SUM(LENGTH(content)),0), ' B / CRC32=', COALESCE(SUM(CRC32(content)),0)) FROM bar_photo")"
fi

# 7. 关键账本不变量巡检（表名 bar_member_card，本金列 principal_balance、赠金列 gift_balance）
NEG_MEMBER="$(q "SELECT COUNT(*) FROM bar_member_card WHERE deleted = 0 AND (principal_balance < 0 OR gift_balance < 0)")"
ORDER_CNT="$(q "SELECT COUNT(*) FROM bar_order WHERE deleted = 0")"
SETTLE_CNT="$(q "SELECT COUNT(*) FROM bar_order_settle WHERE deleted = 0")"
ELAPSED=$(( $(date +%s) - START_TS ))

SUMMARY="文件=$(basename "$TARGET_FILE") | 耗时=${ELAPSED}s | 总表数=${TOTAL_TABLES}(bar表=${BAR_TABLES}) | 订单=${ORDER_CNT} | 结算=${SETTLE_CNT} | 照片=[${PHOTO_INFO}] | 会员负余额=${NEG_MEMBER}"
log "演练汇总：$SUMMARY"

if [ "${NEG_MEMBER:-0}" -gt 0 ]; then
  log "ERROR: 账本不变量异常，发现 ${NEG_MEMBER} 条会员负余额记录！"
  exit 1
fi

log "OK: 灾难恢复演练全部通过"
notify_webhook "【1Kb生产演练通过】月度备份恢复校验成功" "$SUMMARY"
