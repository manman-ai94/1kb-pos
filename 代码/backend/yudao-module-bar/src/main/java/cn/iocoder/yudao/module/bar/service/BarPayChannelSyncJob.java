package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayChannelTxnMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 1.0.0 Batch 1（Helium P2-#16 分布式锁加固）：
 * 支付通道超时主动查单与关单补偿定时任务。
 * - UUID 锁值 + 120s TTL + Lua 校验删锁（防超时误删他节点锁）；
 * - Redis 异常 Fail-Closed（多节点绝不并发扫）；
 * - 锁收口在 runSweepOnce 内部，手动触发同样串行安全。
 */
@Component
@Slf4j
public class BarPayChannelSyncJob {

    private static final String LOCK_KEY = "bar:job:pay-channel-sync";
    private static final long MAX_SWEEP_BUDGET_NANOS = Duration.ofSeconds(90).toNanos();
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    private BarPayChannelTxnMapper txnMapper;
    @Resource
    private BarPayChannelService channelService;
    @Resource
    private StringRedisTemplate redis;

    private volatile long lastAfterId = 0L;
    private volatile long lastRefundAfterId = 0L;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 20_000L)
    public void sweep() {
        runSweepOnce(LocalDateTime.now());
    }

    /** 串行安全补偿扫描（支付待查单 + Opus P1-1 处理中退款查单对账，定时任务与平台手动触发统一走锁；90s 预算硬停防超 120s 锁 TTL） */
    public int runSweepOnce(LocalDateTime cutoff) {
        String token = tryLock();
        if (token == null) {
            return 0;
        }
        long deadlineNanos = System.nanoTime() + MAX_SWEEP_BUDGET_NANOS;
        try {
            int handled = sweepPendingPayments(cutoff, deadlineNanos);
            if (System.nanoTime() < deadlineNanos) {
                handled += sweepPendingRefunds(cutoff, deadlineNanos);
            }
            return handled;
        } finally {
            unlock(token);
        }
    }

    private int sweepPendingPayments(LocalDateTime cutoff, long deadlineNanos) {
        int handled = 0;
        long afterId = this.lastAfterId;
        for (int page = 0; page < 2; page++) {
            if (System.nanoTime() >= deadlineNanos) {
                this.lastAfterId = afterId;
                log.warn("[BarPayChannelSyncJob] 待查单补偿达到 90s 预算上限，提前让锁留待下轮续扫 afterId={}", afterId);
                return handled;
            }
            final long cursor = afterId;
            List<Map<String, Object>> rows;
            try {
                rows = TenantUtils.executeIgnore(() -> txnMapper.selectPendingForSync(cutoff, cursor, 50));
            } catch (Exception e) {
                log.warn("[BarPayChannelSyncJob] 查待补偿流水失败: {}", e.getMessage());
                return handled;
            }
            if (rows == null || rows.isEmpty()) {
                this.lastAfterId = 0L;
                return handled;
            }
            for (Map<String, Object> r : rows) {
                if (System.nanoTime() >= deadlineNanos) {
                    this.lastAfterId = afterId;
                    log.warn("[BarPayChannelSyncJob] 待查单补偿达到 90s 预算上限，提前让锁留待下轮续扫 afterId={}", afterId);
                    return handled;
                }
                Long txnId = toLong(r.get("id"));
                Long tenantId = toLong(r.get("tenant_id"));
                if (txnId != null && txnId > afterId) {
                    afterId = txnId;
                }
                if (txnId == null || tenantId == null) {
                    continue;
                }
                try {
                    TenantUtils.execute(tenantId, () -> channelService.compensatePendingTxn(tenantId, txnId));
                    handled++;
                } catch (Exception e) {
                    log.warn("[BarPayChannelSyncJob] 补偿失败 tenant={} txnId={}: {}", tenantId, txnId, e.getMessage());
                }
            }
            if (rows.size() < 50 || afterId <= cursor) {
                this.lastAfterId = 0L;
                return handled;
            }
            this.lastAfterId = afterId;
        }
        return handled;
    }

    private int sweepPendingRefunds(LocalDateTime cutoff, long deadlineNanos) {
        int handled = 0;
        long afterId = this.lastRefundAfterId;
        for (int page = 0; page < 2; page++) {
            if (System.nanoTime() >= deadlineNanos) {
                this.lastRefundAfterId = afterId;
                log.warn("[BarPayChannelSyncJob] 退款对账达到 90s 预算上限，提前让锁留待下轮续扫 afterId={}", afterId);
                return handled;
            }
            final long cursor = afterId;
            List<Map<String, Object>> rows;
            try {
                rows = TenantUtils.executeIgnore(() -> txnMapper.selectPendingRefundsForSync(cutoff, cursor, 50));
            } catch (Exception e) {
                log.warn("[BarPayChannelSyncJob] 查待对账退款流水失败: {}", e.getMessage());
                return handled;
            }
            if (rows == null || rows.isEmpty()) {
                this.lastRefundAfterId = 0L;
                return handled;
            }
            for (Map<String, Object> r : rows) {
                if (System.nanoTime() >= deadlineNanos) {
                    this.lastRefundAfterId = afterId;
                    log.warn("[BarPayChannelSyncJob] 退款对账达到 90s 预算上限，提前让锁留待下轮续扫 afterId={}", afterId);
                    return handled;
                }
                Long txnId = toLong(r.get("id"));
                Long tenantId = toLong(r.get("tenant_id"));
                if (txnId != null && txnId > afterId) {
                    afterId = txnId;
                }
                if (txnId == null || tenantId == null) {
                    continue;
                }
                try {
                    TenantUtils.execute(tenantId, () -> channelService.compensatePendingRefund(tenantId, txnId));
                    handled++;
                } catch (Exception e) {
                    log.warn("[BarPayChannelSyncJob] 退款对账失败 tenant={} txnId={}: {}", tenantId, txnId, e.getMessage());
                }
            }
            if (rows.size() < 50 || afterId <= cursor) {
                this.lastRefundAfterId = 0L;
                return handled;
            }
            this.lastRefundAfterId = afterId;
        }
        return handled;
    }

    private String tryLock() {
        String token = UUID.randomUUID().toString();
        try {
            if (redis == null) {
                return token;
            }
            Boolean ok = redis.opsForValue().setIfAbsent(LOCK_KEY, token, Duration.ofSeconds(120));
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            log.warn("[BarPayChannelSyncJob] 获取分布式锁异常（Fail-Closed 跳过本轮）: {}", e.getMessage());
            return null;
        }
    }

    private void unlock(String token) {
        try {
            if (redis != null && token != null) {
                redis.execute(UNLOCK_LUA, List.of(LOCK_KEY), token);
            }
        } catch (Exception ignored) {
        }
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

}
