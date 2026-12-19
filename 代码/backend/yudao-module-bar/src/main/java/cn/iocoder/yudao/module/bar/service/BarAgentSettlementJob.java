package cn.iocoder.yudao.module.bar.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 1.0.0 Batch 3（6A）：每日 06:15 T+1 代理分润日账结算任务（UUID 分布式锁 + Lua 原子释放 + Fail-Closed）。
 */
@Slf4j
@Component
public class BarAgentSettlementJob {

    private static final String LOCK_KEY = "bar:job:agent-daily-settle";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    private BarAgentService agentService;
    @Resource
    private StringRedisTemplate redis;

    /** 每日 06:15 自动回扫近 7 个历史营业日（补齐漏日 + 修正仍在冻结期的迟到回调/退款） */
    @Scheduled(cron = "0 15 6 * * ?")
    public void runDaily() {
        String token = tryLock();
        if (token == null) {
            return;
        }
        try {
            LocalDate today = BarAgentService.bizDateOf(LocalDateTime.now());
            for (int d = 7; d >= 1; d--) {
                LocalDate day = today.minusDays(d);
                BarAgentService.SettleDayResult r = agentService.settleDay(day, false);
                if (r.getCreatedRows() > 0 || r.getUpdatedRows() > 0) {
                    log.info("[BarAgentSettlementJob] T+1 代理日账补偿完成 bizDate={} created={} updated={} commFen={}",
                            day, r.getCreatedRows(), r.getUpdatedRows(), r.getTotalCommissionFen());
                }
            }
        } finally {
            unlock(token);
        }
    }

    public BarAgentService.SettleDayResult runForDate(LocalDate bizDate, boolean includeMock) {
        String token = tryLock();
        if (token == null) {
            return new BarAgentService.SettleDayResult();
        }
        try {
            BarAgentService.SettleDayResult r = agentService.settleDay(bizDate, includeMock);
            log.info("[BarAgentSettlementJob] T+1 代理日账结算完成 bizDate={} created={} skipped={} commFen={}",
                    bizDate, r.getCreatedRows(), r.getSkippedRows(), r.getTotalCommissionFen());
            return r;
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
            log.warn("[BarAgentSettlementJob] 获取分布式锁异常（Fail-Closed 跳过）: {}", e.getMessage());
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
