package cn.iocoder.yudao.module.bar.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 1.3.2 云打印失败/滞留任务定时自动补打任务（指数退避 15s / 45s / 120s，最多自动重试 3 次）：
 * - UUID 锁值 + 90s TTL + Lua 校验删锁（防超时误删他节点锁）；
 * - Redis 异常 Fail-Closed（多节点绝不并发扫）；
 * - 锁收口在 runSweepOnce 内部，定时任务与平台手动触发统一串行安全。
 */
@Component
@Slf4j
public class BarPrinterRetryJob {

    private static final String LOCK_KEY = "bar:job:printer-retry";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    private BarPrinterService printerService;
    @Resource
    private StringRedisTemplate redis;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 25_000L)
    public void sweep() {
        runSweepOnce(LocalDateTime.now(), false);
    }

    /** 串行安全自动补打扫描（定时任务恒传 includeMock=false；非生产环境平台手工联调可按需传 true） */
    public int runSweepOnce(LocalDateTime now, boolean includeMock) {
        String token = tryLock();
        if (token == null) {
            return 0;
        }
        try {
            return printerService.autoRetryFailedJobs(now, includeMock);
        } finally {
            unlock(token);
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
            log.warn("[BarPrinterRetryJob] 获取分布式锁异常（Fail-Closed 跳过本轮）: {}", e.getMessage());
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
}
