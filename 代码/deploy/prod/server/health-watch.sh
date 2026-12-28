#!/usr/bin/env bash
# ==============================================================================
# 1Kb 酒吧收银系统 · 生产环境 1 分钟全链路巡检与去重告警脚本
# 检查项：
#   1) 4 大核心容器存活与健康态（MySQL / Redis / API / Caddy）
#   2) 公网 HTTPS 入口 200 探针
#   3) 磁盘使用率预警（默认 >= 80%）
#   4) TLS 证书剩余有效期预警（默认 < 14 天，带 timeout 防挂起）
#   5) 近 5 分钟后端日志 ERROR / OOM / 短信发送失败突增预警
#   6) 最新数据库备份新鲜度预警（超 36 小时无新备份立即告警）
# 建议 root crontab（每分钟运行）：
#   * * * * * /opt/1kb-prod/server/health-watch.sh >> /opt/1kb-prod/logs/health-watch.log 2>&1
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROD_DIR="${PROD_DIR:-$(cd "$SCRIPT_DIR/.." && pwd)}"
ENV_FILE="${ENV_FILE:-$PROD_DIR/.env}"
BACKUP_DIR="${BACKUP_DIR:-$PROD_DIR/backup}"
LOG_DIR="${LOG_DIR:-$PROD_DIR/logs}"
STATE_DIR="$LOG_DIR/.watch-state"
COOLDOWN_SEC="${ALERT_COOLDOWN_SEC:-900}"

mkdir -p "$STATE_DIR"

# 防每分钟 cron 重入堆积（flock 由内核在退出时自动释放）
if command -v flock >/dev/null 2>&1; then
  exec 201>"$STATE_DIR/.health-watch.lock"
  if ! flock -n 201; then
    exit 0
  fi
fi

if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
fi

DOMAIN="${BARPOS_DOMAIN:-}"
DISK_WARN="${DISK_WARN_PCT:-80}"
CERT_WARN="${CERT_WARN_DAYS:-14}"
ERR_THRESH="${ERROR_SPIKE_THRESHOLD:-20}"
BACKUP_MAX_AGE_HOURS="${BACKUP_MAX_AGE_HOURS:-36}"

log() {
  echo "[$(date '+%Y-%m-%d %H:%M:%S')] [health-watch] $*"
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
  curl -fsS --max-time 8 -H "Content-Type: application/json" -d "$payload" "$ALERT_WEBHOOK_URL" >/dev/null 2>&1 || true
}

# 去重告警：同类 key 在冷却期内不重复刷屏；恢复后发一次恢复通知
report_issue() {
  local key="$1"
  local msg="$2"
  local state_file="$STATE_DIR/${key}.alert"
  local now
  now="$(date +%s)"
  local last=0
  if [ -f "$state_file" ]; then
    last="$(cat "$state_file" 2>/dev/null || echo 0)"
  fi
  log "ALERT [$key] $msg"
  if [ $(( now - last )) -ge "$COOLDOWN_SEC" ]; then
    echo "$now" > "$state_file"
    notify_webhook "【1Kb生产告警 · ${key}】" "主机=$(hostname) 域名=${DOMAIN:-local}"$'\n'"${msg}"
  fi
}

clear_issue() {
  local key="$1"
  local msg="$2"
  local state_file="$STATE_DIR/${key}.alert"
  if [ -f "$state_file" ]; then
    rm -f "$state_file"
    log "RECOVERED [$key] $msg"
    notify_webhook "【1Kb生产已恢复 · ${key}】" "主机=$(hostname) 域名=${DOMAIN:-local}"$'\n'"${msg}"
  fi
}

# 1. 容器存活与健康检查
CONTAINERS=(onekb-prod-mysql onekb-prod-redis onekb-prod-api onekb-prod-caddy)
BAD_CONTAINERS=()
for c in "${CONTAINERS[@]}"; do
  status="$(docker inspect -f '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$c" 2>/dev/null || echo "missing|none")"
  run_st="${status%%|*}"
  hlth="${status##*|}"
  if [ "$run_st" != "running" ] || { [ "$hlth" != "none" ] && [ "$hlth" != "healthy" ]; }; then
    BAD_CONTAINERS+=("${c}(${run_st}/${hlth})")
  fi
done
if [ "${#BAD_CONTAINERS[@]}" -gt 0 ]; then
  report_issue "containers" "核心容器异常：${BAD_CONTAINERS[*]}"
else
  clear_issue "containers" "4 个生产核心容器已全部恢复运行与健康"
fi

# 2. 公网 HTTPS 存活探针（探测公开发现端点，不触发写操作；避免 curl 失败重复拼出 000000）
if [ -n "$DOMAIN" ]; then
  HTTP_CODE="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 8 "https://${DOMAIN}/admin-api/bar/mcp" 2>/dev/null || true)"
  [ -n "$HTTP_CODE" ] || HTTP_CODE="000"
  if [ "$HTTP_CODE" != "200" ]; then
    report_issue "https" "https://${DOMAIN}/admin-api/bar/mcp 探测失败（HTTP ${HTTP_CODE}）"
  else
    clear_issue "https" "https://${DOMAIN} 探测恢复 HTTP 200"
  fi
fi

# 3. 磁盘使用率检查
DISK_PCT="$(df -P "$PROD_DIR" | awk 'NR==2 {gsub("%","",$5); print $5}')"
if [ "${DISK_PCT:-0}" -ge "$DISK_WARN" ]; then
  report_issue "disk" "磁盘使用率达 ${DISK_PCT}%（阈值 ${DISK_WARN}%），路径=${PROD_DIR}"
else
  clear_issue "disk" "磁盘使用率恢复至 ${DISK_PCT}%"
fi

# 4. TLS 证书到期检查（加 timeout 6 防 443 握手挂死）
if [ -n "$DOMAIN" ] && command -v openssl >/dev/null 2>&1; then
  TLS_CMD=(openssl s_client -servername "$DOMAIN" -connect "${DOMAIN}:443")
  if command -v timeout >/dev/null 2>&1; then
    TLS_CMD=(timeout 6 "${TLS_CMD[@]}")
  fi
  END_DATE="$("${TLS_CMD[@]}" </dev/null 2>/dev/null | openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2 || true)"
  if [ -n "$END_DATE" ]; then
    END_EPOCH="$(date -d "$END_DATE" +%s 2>/dev/null || date -j -f "%b %e %T %Y %Z" "$END_DATE" +%s 2>/dev/null || echo 0)"
    if [ "$END_EPOCH" -gt 0 ]; then
      DAYS_LEFT=$(( (END_EPOCH - $(date +%s)) / 86400 ))
      if [ "$DAYS_LEFT" -lt "$CERT_WARN" ]; then
        report_issue "tls-cert" "HTTPS 证书剩余仅 ${DAYS_LEFT} 天（到期：${END_DATE}，阈值 ${CERT_WARN} 天）"
      else
        clear_issue "tls-cert" "HTTPS 证书续签正常（剩余 ${DAYS_LEFT} 天）"
      fi
    fi
  fi
fi

# 5. 近 5 分钟后端日志异常突增检测
if [ "$(docker inspect -f '{{.State.Running}}' onekb-prod-api 2>/dev/null || echo false)" = "true" ]; then
  ERR_CNT="$(docker logs --since 5m onekb-prod-api 2>&1 | grep -cE ' ERROR |OutOfMemoryError|SMS_SEND_FAILED|拒发' || true)"
  if [ "${ERR_CNT:-0}" -ge "$ERR_THRESH" ]; then
    report_issue "error-spike" "近 5 分钟后端 ERROR/OOM/短信拒发日志达 ${ERR_CNT} 条（阈值 ${ERR_THRESH} 条），请立即检查 docker logs onekb-prod-api"
  else
    clear_issue "error-spike" "近 5 分钟后端异常日志恢复正常（${ERR_CNT} 条）"
  fi
fi

# 6. 数据库自动备份新鲜度检查（一旦 backup 目录已有备份，若超过 BACKUP_MAX_AGE_HOURS 小时未产出新备份立即告警）
if [ -d "$BACKUP_DIR" ] && [[ "$BACKUP_MAX_AGE_HOURS" =~ ^[0-9]+$ ]] && [ "$BACKUP_MAX_AGE_HOURS" -gt 0 ]; then
  LATEST_BK="$(ls -1t "$BACKUP_DIR"/barpos-prod-*.sql.gz "$BACKUP_DIR"/barpos-prod-*.sql.gz.enc 2>/dev/null | head -1 || true)"
  if [ -n "$LATEST_BK" ]; then
    BK_MTIME="$(stat -c %Y "$LATEST_BK" 2>/dev/null || stat -f %m "$LATEST_BK" 2>/dev/null || echo 0)"
    BK_AGE_H=$(( ($(date +%s) - BK_MTIME) / 3600 ))
    if [ "$BK_MTIME" -le 0 ] || [ "$BK_AGE_H" -gt "$BACKUP_MAX_AGE_HOURS" ]; then
      report_issue "backup-stale" "最新数据库备份已滞后 ${BK_AGE_H} 小时（阈值 ${BACKUP_MAX_AGE_HOURS} 小时，文件=$(basename "$LATEST_BK")），请检查 cron-backup.sh"
    else
      clear_issue "backup-stale" "数据库自动备份已恢复更新（最新：$(basename "$LATEST_BK")）"
    fi
  fi
fi
