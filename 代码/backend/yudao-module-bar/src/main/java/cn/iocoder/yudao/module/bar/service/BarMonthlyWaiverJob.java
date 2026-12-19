package cn.iocoder.yudao.module.bar.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * 1.0.0 Batch 2（4C）：次月 3 号 06:30 延迟结算上月真实通道净流水免单任务。
 * - 延迟到次月 3 号执行，给跨月退款与通道对账留足缓冲；
 * - UUID 分布式锁 + 300s TTL + Lua 原子删锁 + Redis 异常 Fail-Closed（多节点绝不重复发免单）。
 */
@Slf4j
@Component
public class BarMonthlyWaiverJob {

    private static final String LOCK_KEY = "bar:job:monthly-waiver";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    private BarSubscriptionService subscriptionService;
    @Resource
    private StringRedisTemplate redis;

    /** 每月 3 号至 6 号 06:30 连续考核上一个自然月（Opus P2-2：防 3 号单次 Redis 抖动漏跑致达标店 4 号断服；库内 uk_tenant_waiver_once 保严格幂等） */
    @Scheduled(cron = "0 30 6 3-6 * ?")
    public void runMonthly() {
        YearMonth prevMonth = YearMonth.from(LocalDate.now()).minusMonths(1);
        runForMonth(prevMonth, false);
    }

    public int runForMonth(YearMonth billingMonth, boolean includeMock) {
        String token = tryLock();
        if (token == null) {
            return 0;
        }
        try {
            int handled = subscriptionService.evaluateAllShopsForMonth(billingMonth, includeMock);
            log.info("[BarMonthlyWaiverJob] 月度真实通道免单考核完成 month={} handled={}", billingMonth, handled);
            return handled;
        } finally {
            unlock(token);
        }
    }

    private String tryLock() {
        String token = UUID.randomUUID().toString();
        try {
            if (redis == null) return token;
            Boolean ok = redis.opsForValue().setIfAbsent(LOCK_KEY, token, Duration.ofSeconds(300));
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            log.warn("[BarMonthlyWaiverJob] 获取分布式锁异常（Fail-Closed 跳过）: {}", e.getMessage());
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
