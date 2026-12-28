#!/usr/bin/env bash
# ==============================================================================
# 1Kb 酒吧收银系统 · 生产库每日自动加密备份 + PITR Binlog 位点 + 异地上传 + 30天滚动清理
# 建议 root crontab（每天凌晨 04:30，避开夜间打烊高峰）：
#   30 4 * * * /opt/1kb-prod/server/cron-backup.sh >> /opt/1kb-prod/logs/backup.log 2>&1
# ==============================================================================
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROD_DIR="${PROD_DIR:-$(cd "$SCRIPT_DIR/.." && pwd)}"
ENV_FILE="${ENV_FILE:-$PROD_DIR/.env}"
BACKUP_DIR="${BACKUP_DIR:-$PROD_DIR/backup}"
LOG_DIR="${LOG_DIR:-$PROD_DIR/logs}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-onekb-prod-mysql}"
KEEP_DAYS="${BACKUP_KEEP_DAYS:-30}"
KEEP_PLAIN="${BACKUP_KEEP_PLAIN:-false}"

mkdir -p "$BACKUP_DIR" "$LOG_DIR"
chmod 700 "$BACKUP_DIR"

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
  KEEP_DAYS="${BACKUP_KEEP_DAYS:-$KEEP_DAYS}"
  KEEP_PLAIN="${BACKUP_KEEP_PLAIN:-$KEEP_PLAIN}"
fi

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] [cron-backup] $*"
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

LOCK_FILE="$LOG_DIR/.cron-backup.lock"
FALLBACK_LOCK_DIR="$LOG_DIR/.cron-backup.lockdir"
USED_FALLBACK_LOCK=0
TMP_GZ=""
TMP_ENC=""

cleanup() {
  local rc=$?
  rm -f "${TMP_GZ:-}" "${TMP_ENC:-}"
  if [ "$USED_FALLBACK_LOCK" -eq 1 ]; then
    rm -rf "$FALLBACK_LOCK_DIR" 2>/dev/null || true
  fi
  if [ "$rc" -ne 0 ]; then
    log "ERROR: 生产库自动备份失败（exit=$rc）"
    notify_webhook "【1Kb生产告警】数据库自动备份失败" "主机=$(hostname) 域名=${BARPOS_DOMAIN:-unknown} 退出码=${rc}，请立即检查 /opt/1kb-prod/logs/backup.log"
  fi
}
trap cleanup EXIT

# 使用 flock 文件描述符锁（进程异常终止/重启由内核自动释放）；无 flock 时退回带 PID/超时检查的目录锁
if command -v flock >/dev/null 2>&1; then
  exec 200>"$LOCK_FILE"
  if ! flock -n 200; then
    log "ERROR: 检测到已有备份任务持锁运行中，请排查是否发生卡死"
    notify_webhook "【1Kb生产告警】数据库备份锁冲突" "主机=$(hostname) 域名=${BARPOS_DOMAIN:-unknown}：定时备份触发时发现前一次备份尚未结束，请立即检查"
    trap - EXIT
    exit 1
  fi
else
  if ! mkdir "$FALLBACK_LOCK_DIR" 2>/dev/null; then
    OLD_PID="$(cat "$FALLBACK_LOCK_DIR/pid" 2>/dev/null || true)"
    if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
      log "ERROR: 备份进程 PID=$OLD_PID 仍在运行"
      notify_webhook "【1Kb生产告警】数据库备份锁冲突" "主机=$(hostname) PID=${OLD_PID} 仍在运行"
      trap - EXIT
      exit 1
    fi
    log "WARN: 清理已失活的残留备份锁目录（旧 PID=${OLD_PID:-unknown}）"
    rm -rf "$FALLBACK_LOCK_DIR"
    mkdir "$FALLBACK_LOCK_DIR"
  fi
  echo "$$" > "$FALLBACK_LOCK_DIR/pid"
  USED_FALLBACK_LOCK=1
fi

# 检查 MySQL 容器运行态
if [ "$(docker inspect -f '{{.State.Running}}' "$MYSQL_CONTAINER" 2>/dev/null || echo false)" != "true" ]; then
  log "ERROR: 容器 $MYSQL_CONTAINER 未运行"
  exit 1
fi

TS="$(date '+%Y%m%d-%H%M%S')"
BASE_NAME="barpos-prod-${TS}.sql.gz"
FINAL_GZ="$BACKUP_DIR/$BASE_NAME"
TMP_GZ="$BACKUP_DIR/.${BASE_NAME}.tmp"

log "开始导出生产库（容器=$MYSQL_CONTAINER，含 PITR Binlog 位点）..."
# 容器内使用 root 凭据导出，避免普通用户缺少 SHOW_ROUTINE / REPLICATION CLIENT 导致 MySQL 8.4 导出或 --source-data=2 失败
docker exec "$MYSQL_CONTAINER" sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --source-data=2 --set-gtid-purged=OFF --routines --triggers --hex-blob --default-character-set=utf8mb4 "$MYSQL_DATABASE"' \
  < /dev/null | gzip -c > "$TMP_GZ"

# 1. 完整性与非空校验
gzip -t "$TMP_GZ"
SIZE_BYTES="$(wc -c < "$TMP_GZ" | tr -d ' ')"
if [ "$SIZE_BYTES" -lt 1024 ]; then
  log "ERROR: 备份文件异常偏小（${SIZE_BYTES} bytes），疑似导出失败"
  exit 1
fi
mv "$TMP_GZ" "$FINAL_GZ"
TMP_GZ=""

# 2. 生成 SHA-256 校验文件
SHA_CMD="sha256sum"
command -v sha256sum >/dev/null 2>&1 || SHA_CMD="shasum -a 256"
(cd "$BACKUP_DIR" && $SHA_CMD "$BASE_NAME" > "${BASE_NAME}.sha256")

UPLOAD_FILE="$FINAL_GZ"
UPLOAD_SHA="${FINAL_GZ}.sha256"

# 3. 可选 AES-256-CBC 加密（推荐用于异地对象存储上传；开启后默认清除本地明文包）
if [ -n "${BACKUP_ENC_PASSPHRASE:-}" ]; then
  ENC_NAME="${BASE_NAME}.enc"
  FINAL_ENC="$BACKUP_DIR/$ENC_NAME"
  TMP_ENC="$BACKUP_DIR/.${ENC_NAME}.tmp"
  export BACKUP_ENC_PASSPHRASE
  openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt \
    -pass env:BACKUP_ENC_PASSPHRASE \
    -in "$FINAL_GZ" -out "$TMP_ENC"
  mv "$TMP_ENC" "$FINAL_ENC"
  TMP_ENC=""
  (cd "$BACKUP_DIR" && $SHA_CMD "$ENC_NAME" > "${ENC_NAME}.sha256")
  UPLOAD_FILE="$FINAL_ENC"
  UPLOAD_SHA="${FINAL_ENC}.sha256"
  if [ "$KEEP_PLAIN" != "true" ]; then
    rm -f "$FINAL_GZ" "${FINAL_GZ}.sha256"
  fi
  log "已生成加密备份：${ENC_NAME}（$(du -h "$FINAL_ENC" | cut -f1)，保留明文=${KEEP_PLAIN}）"
fi

# 4. 可选异地同步（COS / OSS / S3 / rsync）
if [ -n "${OFFSITE_SYNC_CMD:-}" ]; then
  log "开始同步至异地存储：$(basename "$UPLOAD_FILE")"
  BACKUP_UPLOAD_FILE="$UPLOAD_FILE" BACKUP_UPLOAD_SHA="$UPLOAD_SHA" bash -c "$OFFSITE_SYNC_CMD"
  log "异地同步完成"
else
  log "WARN: 未配置 OFFSITE_SYNC_CMD，本次仅保留服务器本地备份（上线真店前强烈建议配置异地对象存储）"
fi

# 5. 安全滚动清理（Bash 3.2+ 兼容，同时覆盖 .sql.gz 与仅保留 .sql.gz.enc 场景，始终至少保留最新 3 份）
if [[ "$KEEP_DAYS" =~ ^[0-9]+$ ]] && [ "$KEEP_DAYS" -ge 3 ]; then
  ALL_BACKUPS=()
  while IFS= read -r f; do
    [ -n "$f" ] && ALL_BACKUPS+=("$f")
  done < <(ls -1t "$BACKUP_DIR"/barpos-prod-*.sql.gz "$BACKUP_DIR"/barpos-prod-*.sql.gz.enc 2>/dev/null || true)

  SEEN_BASES=()
  if [ "${#ALL_BACKUPS[@]}" -gt 0 ]; then
    for f in "${ALL_BACKUPS[@]}"; do
      base="${f%.enc}"
      dup=0
      for s in "${SEEN_BASES[@]:-}"; do
        if [ "$s" = "$base" ]; then
          dup=1
          break
        fi
      done
      if [ "$dup" -eq 0 ]; then
        SEEN_BASES+=("$base")
      fi
    done
  fi

  if [ "${#SEEN_BASES[@]}" -gt 3 ]; then
    idx=0
    for base in "${SEEN_BASES[@]}"; do
      idx=$((idx + 1))
      if [ "$idx" -le 3 ]; then
        continue
      fi
      probe="$base"
      [ -f "$probe" ] || probe="${base}.enc"
      if [ -f "$probe" ] && find "$probe" -mtime +"$KEEP_DAYS" -print -quit 2>/dev/null | grep -q .; then
        rm -f "$base" "${base}.sha256" "${base}.enc" "${base}.enc.sha256"
        log "已滚动清理过期备份：$(basename "$base")"
      fi
    done
  fi
fi

log "OK: 生产库备份完成 -> $(basename "$UPLOAD_FILE")（$(du -h "$UPLOAD_FILE" | cut -f1)）"
