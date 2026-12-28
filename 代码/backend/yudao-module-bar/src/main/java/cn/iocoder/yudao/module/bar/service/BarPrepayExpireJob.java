package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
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
import java.util.concurrent.TimeUnit;

/**
 * 0.9.6 #4 先付后出票「未结订单」超时自动取消定时任务（v1.3.3 分布式锁加固）：
 * - 每 30 秒跨租户扫描已过期的 prepay_pending 批次，逐租户切上下文锁单执行原子取消（遇正在付款/已收款自动跳过）；
 * - UUID 分布式锁 + 90s TTL + Lua 原子删锁 + Redis 异常 Fail-Closed（多实例绝不并发撞锁），65s 时间预算防超锁 TTL。
 */
@Component
@Slf4j
public class BarPrepayExpireJob {

    private static final String LOCK_KEY = "bar:job:prepay-expire";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderService orderService;
    @Resource
    private StringRedisTemplate redis;

    /** 跨轮续扫游标：单次最多扫 10 页（500 条），若积压超 500 条则下轮从断点继续，扫完一轮自动归零，彻底防尾部饥饿 */
    private volatile long lastAfterId = 0L;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 15_000L)
    public void sweep() {
        String token = tryLock();
        if (token == null) {
            return;
        }
        try {
            doSweep();
        } finally {
            unlock(token);
        }
    }

    private void doSweep() {
        long afterId = this.lastAfterId;
        LocalDateTime now = LocalDateTime.now();
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(65L);
        // 0.9.6 P1-1 + 0.9.8 Helium 审计加固：按 id 游标分页且跨轮续扫，遇脏行告警且防游标停滞空转
        for (int page = 0; page < 10; page++) {
            if (System.nanoTime() >= deadlineNanos) {
                this.lastAfterId = afterId;
                log.warn("[BarPrepayExpireJob] 本轮扫描接近分布式锁预算上限，保留游标 afterId={} 留待下轮", afterId);
                return;
            }
            final long cursor = afterId;
            List<Map<String, Object>> rows;
            try {
                rows = TenantUtils.executeIgnore(() -> batchMapper.selectExpiredPrepayBatches(now, cursor, 50));
            } catch (Exception e) {
                log.warn("[BarPrepayExpireJob] 查询到期未结批次失败: {}", e.getMessage());
                return;
            }
            if (rows == null || rows.isEmpty()) {
                this.lastAfterId = 0L;
                return;
            }
            for (Map<String, Object> r : rows) {
                if (System.nanoTime() >= deadlineNanos) {
                    this.lastAfterId = afterId;
                    return;
                }
                Long batchId = toLong(r.get("id"));
                Long tenantId = toLong(r.get("tenant_id"));
                if (batchId != null && batchId > afterId) {
                    afterId = batchId;
                }
                if (batchId == null || tenantId == null) {
                    log.warn("[BarPrepayExpireJob] 跳过异常到期批次行: {}", r);
                    continue;
                }
                try {
                    TenantUtils.execute(tenantId, () -> orderService.cancelPrepayBatchIfExpired(batchId));
                } catch (Exception e) {
                    log.warn("[BarPrepayExpireJob] 取消超时未结批次失败 tenant={} batch={}: {}", tenantId, batchId, e.getMessage());
                }
            }
            if (rows.size() < 50) {
                this.lastAfterId = 0L;
                return;
            }
            if (afterId <= cursor) {
                log.warn("[BarPrepayExpireJob] 游标未推进，提前结束本轮 cursor={}", cursor);
                this.lastAfterId = 0L;
                return;
            }
            this.lastAfterId = afterId;
        }
    }

    private String tryLock() {
        String token = UUID.randomUUID().toString();
        try {
            if (redis == null) {
                return token;
            }
            Boolean ok = redis.opsForValue().setIfAbsent(LOCK_KEY, token, Duration.ofSeconds(90));
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            log.warn("[BarPrepayExpireJob] 获取分布式锁异常（Fail-Closed 跳过本轮）: {}", e.getMessage());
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
        try {
            return Long.valueOf(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
