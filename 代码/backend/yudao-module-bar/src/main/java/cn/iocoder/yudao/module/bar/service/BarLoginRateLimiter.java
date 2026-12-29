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
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.AUTH_SHOP_LOOKUP_LOCKED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SMS_RATE_LIMITED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.STAFF_APPLY_RATE_LIMITED;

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
    private static final String KEY_SHOP_LOOKUP_BAD = "bar:auth:lookup:bad:";
    private static final String KEY_SHOP_LOOKUP_ALL = "bar:auth:lookup:all:";
    private static final String KEY_STAFF_REG_IP = "bar:auth:staff-reg:ip:";
    private static final String KEY_STAFF_REG_TENANT_MIN = "bar:auth:staff-reg:tm:";
    private static final String KEY_STAFF_REG_TENANT_HOUR = "bar:auth:staff-reg:th:";
    private static final String KEY_STAFF_REG_UNVERIFIED_MOBILE = "bar:auth:staff-reg:um:";
    private static final String KEY_WX_PHONE_IP = "bar:auth:wx-phone:ip:";
    private static final String KEY_PICK_TOKEN = "bar:auth:pick:";
    private static final String KEY_FIRST_PWD_TOKEN = "bar:auth:first-pwd:";
    private static final int FALLBACK_MAX = 4096;
    private static final int SHOP_LOOKUP_MAX_BAD_PER_IP = 10;
    private static final int SHOP_LOOKUP_MAX_ALL_PER_IP = 60;
    private static final int STAFF_REG_MAX_PER_IP = 30;
    private static final int STAFF_REG_MAX_PER_TENANT_MIN = 5;
    private static final int STAFF_REG_MAX_PER_TENANT_HOUR = 20;
    private static final int STAFF_REG_UNVERIFIED_MAX_PER_MOBILE_DAY = 3;
    private static final int WX_PHONE_MAX_PER_IP = 30;
    private static final long PICK_TOKEN_TTL_SEC = 120L;
    private static final long FIRST_PWD_TTL_SEC = 900L;
    private static final java.security.SecureRandom TOKEN_RNG = new java.security.SecureRandom();

    /** 原子读取并删除一次性多店选店 token，防并发重放 */
    private static final DefaultRedisScript<String> CONSUME_PICK_LUA = new DefaultRedisScript<>(
            "local v = redis.call('GET', KEYS[1]) "
                    + "if v then redis.call('DEL', KEYS[1]) end "
                    + "return v",
            String.class);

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
    private final Map<String, LocalPickEntry> localPickStore = new ConcurrentHashMap<>();

    private static final class LocalCounter {
        int count;
        long expireAt;
    }

    private static final class LocalPickEntry {
        final String payload;
        final long expireAt;

        LocalPickEntry(String payload, long expireAt) {
            this.payload = payload;
            this.expireAt = expireAt;
        }
    }

    public void checkAllowed(String username, String ip) {
        checkAllowed(0L, username, ip);
    }

    public void checkAllowed(Long tenantId, String username, String ip) {
        String ipKey = ipKey(ip);
        if (getCount(ipKey) >= maxFailPerIp) {
            throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
        }
        if (getCount(pairKey(tenantId, username, ip)) >= maxFailPerPair
                || (tenantId != null && tenantId > 0 && getCount(pairKey(0L, username, ip)) >= maxFailPerPair)) {
            throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
        }
    }

    public void checkAllowedForTenants(java.util.Collection<Long> tenantIds, String username, String ip) {
        if (getCount(ipKey(ip)) >= maxFailPerIp || getCount(pairKey(0L, username, ip)) >= maxFailPerPair) {
            throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
        }
        if (tenantIds != null) {
            for (Long tid : tenantIds) {
                if (tid != null && getCount(pairKey(tid, username, ip)) >= maxFailPerPair) {
                    throw exception(AUTH_LOGIN_LOCKED, lockMinutes);
                }
            }
        }
    }

    public void recordFailure(String username, String ip) {
        recordFailure(0L, username, ip);
    }

    public void recordFailure(Long tenantId, String username, String ip) {
        long pairCount = increment(pairKey(tenantId, username, ip));
        long ipCount = increment(ipKey(ip));
        if (pairCount == maxFailPerPair) {
            log.warn("[登录限流] tenantId={} 账号={} 来源IP={} 连续失败 {} 次，触发 {} 分钟保护锁",
                    tenantId, maskUser(username), ip, pairCount, lockMinutes);
        }
        if (ipCount == maxFailPerIp) {
            log.warn("[登录限流] 来源IP={} 累计失败 {} 次，触发 {} 分钟 IP 级防撞库锁", ip, ipCount, lockMinutes);
        }
    }

    public void recordFailureForTenants(java.util.Collection<Long> tenantIds, String username, String ip) {
        long ipCount = increment(ipKey(ip));
        if (ipCount == maxFailPerIp) {
            log.warn("[登录限流] 来源IP={} 累计失败 {} 次，触发 {} 分钟 IP 级防撞库锁", ip, ipCount, lockMinutes);
        }
        if (tenantIds == null || tenantIds.isEmpty()) {
            increment(pairKey(0L, username, ip));
            return;
        }
        for (Long tid : tenantIds) {
            if (tid != null) {
                long c = increment(pairKey(tid, username, ip));
                if (c == maxFailPerPair) {
                    log.warn("[登录限流] tenantId={} 账号={} 来源IP={} 连续失败 {} 次，触发 {} 分钟保护锁",
                            tid, maskUser(username), ip, c, lockMinutes);
                }
            }
        }
    }

    public void clearOnSuccess(String username, String ip) {
        clearOnSuccess(0L, username, ip);
    }

    public void clearOnSuccess(Long tenantId, String username, String ip) {
        delete(pairKey(tenantId, username, ip));
        if (tenantId != null && tenantId > 0) {
            delete(pairKey(0L, username, ip));
        }
    }

    /** 严禁删除全局 ipKey(ip)，防止攻击者用自己账号短信解锁无限清零全平台 IP 60 次防撞库锁 */
    public void unlock(String username, String ip) {
        delete(pairKey(0L, username, ip));
    }

    /** 1.3.0 Slice 6B L3 加固：仅解目标租户下该账号的 username/mobile 锁桶，绝不解他店锁，也绝不清除全局 IP 撞库锁 */
    public void unlockForTenant(Long tenantId, java.util.Collection<String> keys, String ip) {
        if (keys == null) return;
        for (String k : keys) {
            if (k == null || k.isBlank()) continue;
            if (tenantId != null && tenantId > 0) {
                delete(pairKey(tenantId, k, ip));
            }
            delete(pairKey(0L, k, ip));
        }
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

    /** 1.3.0 Slice 6B：公开查企业号 IP 限流（高频错码 10 次或总频次 60 次锁 15 分钟，防枚举扫库） */
    public void checkShopLookupAllowed(String ip) {
        String addr = cleanIp(ip);
        if (getCount(KEY_SHOP_LOOKUP_BAD + addr) >= SHOP_LOOKUP_MAX_BAD_PER_IP
                || getCount(KEY_SHOP_LOOKUP_ALL + addr) >= SHOP_LOOKUP_MAX_ALL_PER_IP) {
            throw exception(AUTH_SHOP_LOOKUP_LOCKED, lockMinutes);
        }
    }

    public void recordShopLookup(String ip, boolean badCode) {
        String addr = cleanIp(ip);
        increment(KEY_SHOP_LOOKUP_ALL + addr);
        if (badCode) {
            long n = increment(KEY_SHOP_LOOKUP_BAD + addr);
            if (n == SHOP_LOOKUP_MAX_BAD_PER_IP) {
                log.warn("[企业号防枚举] 来源IP={} 错码累计 {} 次，触发 {} 分钟保护锁", addr, n, lockMinutes);
            }
        }
    }

    /** 1.3.0 Slice 6B：公开员工注册提交全局 IP 限流（15 分钟最多 30 次） */
    public void checkAndRecordStaffRegister(String ip) {
        String addr = cleanIp(ip);
        if (increment(KEY_STAFF_REG_IP + addr) > STAFF_REG_MAX_PER_IP) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
    }

    /** 1.4.0 #15 (Carbon P1-6)：只读前置频控检查（在销毁一次性短信验证码前先行拦截超限请求，避免真员工验证码被白白烧掉） */
    public void checkStaffRegisterTenantAllowed(Long tenantId, String ip, String mobile, boolean smsVerified) {
        long tid = tenantId == null ? 0L : tenantId;
        String addr = cleanIp(ip);
        String minKey = KEY_STAFF_REG_TENANT_MIN + tid + ":" + addr;
        String hourKey = KEY_STAFF_REG_TENANT_HOUR + tid + ":" + addr;
        if (getCount(minKey) >= STAFF_REG_MAX_PER_TENANT_MIN || getCount(hourKey) >= STAFF_REG_MAX_PER_TENANT_HOUR) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
        String cleanMob = mobile == null ? "" : mobile.trim();
        String mobKey = KEY_STAFF_REG_UNVERIFIED_MOBILE + tid + ":" + cleanMob;
        if (!smsVerified && getCount(mobKey) >= STAFF_REG_UNVERIFIED_MAX_PER_MOBILE_DAY) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
    }

    /**
     * 1.4.0 #15 (K7 + Helium P0-4 / P2-3)：门店维度员工注册双重频控：
     * 1) (ip + tenantId) 每分钟 ≤ 5 次、每小时 ≤ 20 次；
     * 2) 免短信注册 (mobile + tenantId) 24 小时 ≤ 3 次（防刷池与撞库枚举）。
     * 严格按 分钟桶 -> 小时桶 -> 手机号桶 顺序递增，前桶超限立刻拦截，绝不误扣后续桶配额。
     */
    public void checkAndRecordStaffRegisterTenant(Long tenantId, String ip, String mobile, boolean smsVerified) {
        long tid = tenantId == null ? 0L : tenantId;
        String addr = cleanIp(ip);
        String minKey = KEY_STAFF_REG_TENANT_MIN + tid + ":" + addr;
        String hourKey = KEY_STAFF_REG_TENANT_HOUR + tid + ":" + addr;
        String cleanMob = mobile == null ? "" : mobile.trim();
        String mobKey = KEY_STAFF_REG_UNVERIFIED_MOBILE + tid + ":" + cleanMob;
        if (getCount(hourKey) >= STAFF_REG_MAX_PER_TENANT_HOUR
                || (!smsVerified && getCount(mobKey) >= STAFF_REG_UNVERIFIED_MAX_PER_MOBILE_DAY)) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
        if (increment(minKey, 60L) > STAFF_REG_MAX_PER_TENANT_MIN) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
        if (increment(hourKey, 3600L) > STAFF_REG_MAX_PER_TENANT_HOUR) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
        if (!smsVerified && increment(mobKey, 86400L) > STAFF_REG_UNVERIFIED_MAX_PER_MOBILE_DAY) {
            throw exception(STAFF_APPLY_RATE_LIMITED);
        }
    }

    /** 1.3.0 Slice 6B L3 加固：微信一键手机号登录前置 IP 限流（15 分钟最多 30 次，防消耗微信服务端配额） */
    public void checkAndRecordWxPhoneLogin(String ip) {
        String addr = cleanIp(ip);
        if (increment(KEY_WX_PHONE_IP + addr) > WX_PHONE_MAX_PER_IP) {
            throw exception(SMS_RATE_LIMITED);
        }
    }

    /** 1.3.0 Slice 6B L3 加固：授予已验手机登录且 mustChangePwd=true 的会话一次性免旧密首次设密资格（15 分钟有效） */
    public void grantFirstPwdWithoutOld(String accessToken, Long userId) {
        if (accessToken == null || accessToken.isBlank() || userId == null) return;
        String key = KEY_FIRST_PWD_TOKEN + sha256Hex(accessToken.trim());
        String val = String.valueOf(userId);
        try {
            if (redis != null) {
                redis.opsForValue().set(key, val, java.time.Duration.ofSeconds(FIRST_PWD_TTL_SEC));
                return;
            }
        } catch (Exception ignored) {
        }
        pruneLocalPickStore();
        localPickStore.put(key, new LocalPickEntry(val, System.currentTimeMillis() + FIRST_PWD_TTL_SEC * 1000L));
    }

    /** 原子校验并消费一次性免旧密首设资格 */
    public boolean consumeFirstPwdWithoutOld(String accessToken, Long userId) {
        if (accessToken == null || accessToken.isBlank() || userId == null) return false;
        String key = KEY_FIRST_PWD_TOKEN + sha256Hex(accessToken.trim());
        String expected = String.valueOf(userId);
        try {
            if (redis != null) {
                String got = redis.execute(CONSUME_PICK_LUA, List.of(key));
                return expected.equals(got);
            }
        } catch (Exception ignored) {
        }
        LocalPickEntry entry = localPickStore.remove(key);
        return entry != null && entry.expireAt >= System.currentTimeMillis() && expected.equals(entry.payload);
    }

    /** 1.3.0 Slice 6B：多店验证码/微信登录一次性选店凭证（120 秒有效，消费即毁防重放） */
    public String issuePickToken(String payload) {
        byte[] bytes = new byte[24];
        TOKEN_RNG.nextBytes(bytes);
        String token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String key = KEY_PICK_TOKEN + token;
        try {
            if (redis != null) {
                redis.opsForValue().set(key, payload, java.time.Duration.ofSeconds(PICK_TOKEN_TTL_SEC));
                return token;
            }
        } catch (Exception ignored) {
        }
        pruneLocalPickStore();
        localPickStore.put(key, new LocalPickEntry(payload, System.currentTimeMillis() + PICK_TOKEN_TTL_SEC * 1000L));
        return token;
    }

    private void pruneLocalPickStore() {
        long now = System.currentTimeMillis();
        if (localPickStore.size() >= FALLBACK_MAX) {
            localPickStore.entrySet().removeIf(e -> e.getValue().expireAt < now);
            if (localPickStore.size() >= FALLBACK_MAX) {
                // 仅淘汰最早过期的 1/4，绝不 clear() 误杀活跃用户凭证
                int drop = FALLBACK_MAX / 4;
                localPickStore.entrySet().stream()
                        .sorted(java.util.Comparator.comparingLong(e -> e.getValue().expireAt))
                        .limit(drop)
                        .map(Map.Entry::getKey)
                        .toList()
                        .forEach(localPickStore::remove);
            }
        }
    }

    private static String sha256Hex(String raw) {
        try {
            byte[] dig = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(raw.hashCode());
        }
    }

    public String consumePickToken(String token) {
        if (token == null || token.isBlank() || token.length() > 80) {
            return null;
        }
        String key = KEY_PICK_TOKEN + token.trim();
        try {
            if (redis != null) {
                return redis.execute(CONSUME_PICK_LUA, List.of(key));
            }
        } catch (Exception ignored) {
        }
        LocalPickEntry entry = localPickStore.remove(key);
        if (entry == null || entry.expireAt < System.currentTimeMillis()) {
            return null;
        }
        return entry.payload;
    }

    private static String cleanIp(String ip) {
        return ip == null || ip.isBlank() ? "unknown" : ip.trim();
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
        return increment(key, Math.max(60L, lockMinutes * 60L));
    }

    private long increment(String key, long ttlSec) {
        long safeTtl = Math.max(1L, ttlSec);
        try {
            if (redis != null) {
                Long n = redis.execute(INCR_EXPIRE_SCRIPT, List.of(key), String.valueOf(safeTtl));
                return n == null ? 1L : n;
            }
        } catch (Exception ignored) {
        }
        long now = System.currentTimeMillis();
        if (fallback.size() >= FALLBACK_MAX) {
            pruneFallbackCounters(now);
        }
        LocalCounter c = fallback.compute(key, (k, old) -> {
            if (old == null || old.expireAt < now) {
                LocalCounter nc = new LocalCounter();
                nc.count = 1;
                nc.expireAt = now + safeTtl * 1000L;
                return nc;
            }
            old.count++;
            return old;
        });
        return c.count;
    }

    /** Helium P2-4：Redis 降级淘汰策略与 localPickStore 对齐——先清过期，再仅淘汰最早过期的 1/4，严禁 clear() 一键清零所有限流锁 */
    private void pruneFallbackCounters(long now) {
        fallback.entrySet().removeIf(e -> e.getValue().expireAt < now);
        if (fallback.size() < FALLBACK_MAX) {
            return;
        }
        int toEvict = Math.max(1, FALLBACK_MAX / 4);
        fallback.entrySet().stream()
                .sorted(java.util.Comparator.comparingLong(e -> e.getValue().expireAt))
                .limit(toEvict)
                .map(java.util.Map.Entry::getKey)
                .toList()
                .forEach(fallback::remove);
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

    private static String pairKey(Long tenantId, String username, String ip) {
        long tid = tenantId == null ? 0L : tenantId;
        String u = username == null ? "" : username.trim().toLowerCase();
        String addr = ip == null || ip.isBlank() ? "unknown" : ip.trim();
        return KEY_PAIR + tid + ":" + u + ":" + addr;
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
