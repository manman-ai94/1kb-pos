package cn.iocoder.yudao.module.bar.service;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.AUTH_LOGIN_LOCKED;

/**
 * 1.0.0 Batch 1（Helium P2-#15 原子 Lua + 有界内存兜底加固）：
 * 登录失败双维限流锁号器（账号+IP / IP 防撞库）。
 */
@Slf4j
@Service
public class BarLoginRateLimiter {

    private static final String KEY_PAIR = "bar:login:fail:pair:";
    private static final String KEY_IP = "bar:login:fail:ip:";
    private static final String KEY_OWN_UNLOCK = "bar:own-unlock:fail:";
    private static final int FALLBACK_MAX = 4096;

    /** 原子 INCR + 补齐 EXPIRE，杜绝进程崩溃产生永不过期死锁键 */
    private static final DefaultRedisScript<Long> INCR_EXPIRE_SCRIPT = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);

    @Value("${bar.auth.login-max-fail-per-pair:5}")
    private int maxFailPerPair;

    @Value("${bar.auth.login-max-fail-per-ip:60}")
    private int maxFailPerIp;

    @Value("${bar.auth.login-lock-minutes:15}")
    private int lockMinutes;

    @Resource
    private StringRedisTemplate redis;

    private final Map<String, LocalCounter> fallback = new ConcurrentHashMap<>();

    private static final class LocalCounter {
        int count;
        long expireAt;
    }

    public void checkAllowed(String username, String ip) {
        String pairKey = pairKey(username, ip);
        String ipKey = ipKey(ip);
        if (getCount(pairKey) >= maxFailPerPair || getCount(ipKey) >= maxFailPerIp) {
            throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
        }
    }

    public void recordFailure(String username, String ip) {
        long pairCount = increment(pairKey(username, ip));
        long ipCount = increment(ipKey(ip));
        if (pairCount == maxFailPerPair) {
            log.warn("[登录限流] 账号={} 来源IP={} 连续失败 {} 次，触发 {} 分钟保护锁", maskUser(username), ip, pairCount, lockMinutes);
        }
        if (ipCount == maxFailPerIp) {
            log.warn("[登录限流] 来源IP={} 累计失败 {} 次，触发 {} 分钟 IP 级防撞库锁", ip, ipCount, lockMinutes);
        }
    }

    public void clearOnSuccess(String username, String ip) {
        delete(pairKey(username, ip));
    }

    public void unlock(String username, String ip) {
        delete(pairKey(username, ip));
        delete(ipKey(ip));
    }

    /** 1.0.1（1A + Helium P1-#6）：公用机切回管理视图二次验密独立限流桶（仅按 tenantId:userId 计错，与登录 IP 桶彻底隔离，换 IP 绕不过且绝不误伤正常登录） */
    public void checkOwnUnlockAllowed(Long tenantId, Long userId) {
        if (getCount(ownUnlockKey(tenantId, userId)) >= maxFailPerPair) {
            throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
        }
    }

    public void recordOwnUnlockFailure(Long tenantId, Long userId) {
        long count = increment(ownUnlockKey(tenantId, userId));
        if (count == maxFailPerPair) {
            log.warn("[公用机验密限流] tenantId={} userId={} 连续失败 {} 次，触发 {} 分钟保护锁", tenantId, userId, count, lockMinutes);
        }
    }

    public void clearOwnUnlockOnSuccess(Long tenantId, Long userId) {
        delete(ownUnlockKey(tenantId, userId));
    }

    private String ownUnlockKey(Long tenantId, Long userId) {
        return KEY_OWN_UNLOCK + (tenantId == null ? 0L : tenantId) + ":" + (userId == null ? 0L : userId);
    }

    private long getCount(String key) {
        try {
            if (redis != null) {
                String v = redis.opsForValue().get(key);
                return v == null ? 0L : Long.parseLong(v);
            }
        } catch (Exception ignored) {
        }
        LocalCounter c = fallback.get(key);
        if (c == null || c.expireAt < System.currentTimeMillis()) {
            if (c != null) fallback.remove(key, c);
            return 0L;
        }
        return c.count;
    }

    private long increment(String key) {
        long ttlSec = Math.max(60L, lockMinutes * 60L);
        try {
            if (redis != null) {
                Long n = redis.execute(INCR_EXPIRE_SCRIPT, List.of(key), String.valueOf(ttlSec));
                return n == null ? 1L : n;
            }
        } catch (Exception ignored) {
        }
        long now = System.currentTimeMillis();
        if (fallback.size() >= FALLBACK_MAX) {
            fallback.entrySet().removeIf(e -> e.getValue().expireAt < now);
            if (fallback.size() >= FALLBACK_MAX) {
                fallback.clear();
            }
        }
        LocalCounter c = fallback.compute(key, (k, old) -> {
            if (old == null || old.expireAt < now) {
                LocalCounter nc = new LocalCounter();
                nc.count = 1;
                nc.expireAt = now + ttlSec * 1000L;
                return nc;
            }
            old.count++;
            return old;
        });
        return c.count;
    }

    private void delete(String key) {
        try {
            if (redis != null) {
                redis.delete(key);
            }
        } catch (Exception ignored) {
        }
        fallback.remove(key);
    }

    private static String pairKey(String username, String ip) {
        String u = username == null ? "" : username.trim().toLowerCase();
        String addr = ip == null || ip.isBlank() ? "unknown" : ip.trim();
        return KEY_PAIR + u + ":" + addr;
    }

    private static String ipKey(String ip) {
        String addr = ip == null || ip.isBlank() ? "unknown" : ip.trim();
        return KEY_IP + addr;
    }

    private static String maskUser(String u) {
        if (u == null || u.length() <= 2) return "***";
        return u.charAt(0) + "***" + u.charAt(u.length() - 1);
    }

}
