package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.service.sms.BarSmsGateway;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 1 加固短信验证码服务（Helium P1-#5 + P2-#15/#18 全清）：
 * - 严格场景白名单（防任意 scene 绕过限频）；
 * - Redis 可用时 100% 走 Redis + Lua 原子核验消费（杜绝多节点本地缓存重放与旧码复用），仅 Redis 不可用时降级有界内存；
 * - 同号冷却、按场景隔离的手机号日上限（防解锁轰炸挤占扣卡/取酒额度）、IP 日上限均使用原子 Lua INCR+EXPIRE 并带本地降级。
 */
@Service
public class BarSmsCodeService {

    public static final String SCENE_MEMBER_PAY = "member_pay";
    public static final String SCENE_WINE_TAKE = "wine_take";
    public static final String SCENE_SHOP_REGISTER = "shop_register";
    public static final String SCENE_LOGIN_UNLOCK = "login_unlock";
    public static final String SCENE_AGENT_LOGIN = "agent_login";
    public static final String SCENE_SMS_LOGIN = "sms_login";
    public static final String SCENE_STAFF_REGISTER = "staff_register";

    private static final Set<String> ALLOWED_SCENES = Set.of(
            SCENE_MEMBER_PAY, SCENE_WINE_TAKE, SCENE_SHOP_REGISTER, SCENE_LOGIN_UNLOCK,
            SCENE_AGENT_LOGIN, SCENE_SMS_LOGIN, SCENE_STAFF_REGISTER);

    private static final long TTL_MS = 5 * 60 * 1000L;
    private static final long TTL_SEC = 300L;
    private static final int MAX_ATTEMPTS = 5;
    private static final int PHONE_DAILY_CAP = 15;
    private static final int IP_DAILY_CAP = 50;
    private static final int LOCAL_MAX = 4096;
    private static final SecureRandom RNG = new SecureRandom();

    /** Lua 原子核验：1=成功已消费，0=无效/错码（自动累计错次达上限即销毁） */
    private static final DefaultRedisScript<Long> VERIFY_LUA = new DefaultRedisScript<>(
            "local saved = redis.call('GET', KEYS[1]) "
                    + "if not saved then return 0 end "
                    + "if saved == ARGV[1] then redis.call('DEL', KEYS[1], KEYS[2]); return 1 end "
                    + "local att = redis.call('INCR', KEYS[2]) "
                    + "if att == 1 or redis.call('TTL', KEYS[2]) < 0 then redis.call('EXPIRE', KEYS[2], tonumber(ARGV[3])) end "
                    + "if att >= tonumber(ARGV[2]) then redis.call('DEL', KEYS[1], KEYS[2]) end "
                    + "return 0",
            Long.class);

    private static final DefaultRedisScript<Long> INCR_EXPIRE_LUA = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);

    /** 原子写入新码并清空旧码残留错次，防 DEL 抖动继承旧错次 */
    private static final DefaultRedisScript<Long> SAVE_CODE_LUA = new DefaultRedisScript<>(
            "redis.call('SET', KEYS[1], ARGV[1], 'EX', tonumber(ARGV[2])) "
                    + "redis.call('DEL', KEYS[2]) "
                    + "return 1",
            Long.class);

    /** 1.3.1 P0-3 硬守卫：全局模拟短信码（含公开登录/解锁/注册场景）严格仅允许纯 local 单配置开启，严禁 tiyan/prod 或组合配置开启 */
    static final String[] SMS_MOCK_PROFILES = {"local"};
    /** 1.3.1 P0-1 收银台演示模拟码：仅限已登录收银员的 member_pay / wine_take 场景，严格仅允许纯 local 或纯 tiyan 开启，严禁 prod 或组合配置开启 */
    static final String[] CASHIER_DEMO_MOCK_PROFILES = {"local", "tiyan"};

    @Value("${bar.sms.mock-enabled:false}")
    private boolean mockEnabled;

    @Value("${bar.sms.cashier-demo-mock:${bar.fake-pay:false}}")
    private boolean cashierDemoMock;

    @Value("${bar.sms.send-interval-sec:60}")
    private int sendIntervalSec;

    /** 1.3.2 L3 加固：已登录店内收银场景（member_pay / wine_take）按门店日配额限流，不与公网匿名单 IP 50 条桶混用导致真店晚高峰全店熔断 */
    @Value("${bar.sms.shop-daily-cap:600}")
    private int shopDailyCap;

    @Resource
    private Environment environment;
    @Resource
    private StringRedisTemplate redis;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarSmsDispatchService smsDispatchService;
    @Resource
    private BarSmsGateway smsGateway;

    @PostConstruct
    void checkSmsMockProfile() {
        String[] active = environment.getActiveProfiles();
        if (mockEnabled) {
            boolean onlyLocal = active.length > 0 && Arrays.stream(active)
                    .allMatch(p -> p != null && Arrays.asList(SMS_MOCK_PROFILES).contains(p.trim()));
            if (!onlyLocal) {
                throw new IllegalStateException(
                        "bar.sms.mock-enabled 仅允许在纯本机开发（local）开启，严禁在体验（tiyan）、生产或组合配置下回传公开明文模拟验证码");
            }
        }
        if (cashierDemoMock) {
            boolean onlyAllowed = active.length > 0 && Arrays.stream(active)
                    .allMatch(p -> p != null && Arrays.asList(CASHIER_DEMO_MOCK_PROFILES).contains(p.trim()));
            if (!onlyAllowed) {
                throw new IllegalStateException(
                        "bar.sms.cashier-demo-mock 仅允许在纯 local 或纯 tiyan 环境开启，严禁在生产或组合配置下开启");
            }
        }
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSendAt = new ConcurrentHashMap<>();
    private final Map<String, DayCount> localDaily = new ConcurrentHashMap<>();

    public record SendResult(int expiresIn, String mockCode) {}

    private static final class Entry {
        final String code;
        final long expireAt;
        int attempts;

        Entry(String code, long expireAt) {
            this.code = code;
            this.expireAt = expireAt;
        }
    }

    private static final class DayCount {
        int count;
        long expireAt;
    }

    public boolean isMockEnabled() {
        return mockEnabled;
    }

    /** 已登录收银员的会员扣卡 / 取酒演示模拟码开关（纯 local 或纯 tiyan 体验服有效，生产恒为 false） */
    public boolean isCashierMockEnabled() {
        return mockEnabled || cashierDemoMock;
    }

    public SendResult send(String scene, String phone) {
        return send(scene, phone, null);
    }

    public SendResult send(String scene, String phone, String clientIp) {
        String ph = normalizePhone(phone);
        String sc = normalizeScene(scene);
        long now = System.currentTimeMillis();
        String key = keyOf(sc, ph);
        boolean isCashierScene = SCENE_MEMBER_PAY.equals(sc) || SCENE_WINE_TAKE.equals(sc);
        boolean useMock = mockEnabled || (cashierDemoMock && isCashierScene);
        if (!useMock && !smsGateway.isLiveConfigured()) {
            throw exception(SMS_CHANNEL_NOT_READY);
        }
        if (!mockEnabled) {
            enforceRateLimit(sc, ph, clientIp, isCashierScene, now);
        }
        String code = String.format("%06d", RNG.nextInt(1_000_000));

        BarSmsGateway.SendResult gwRes;
        if (useMock) {
            gwRes = BarSmsGateway.SendResult.mockOk();
            saveCode(key, code, now);
        } else {
            gwRes = smsGateway.sendOtp(sc, ph, code);
            if (!gwRes.ok()) {
                // 网关偶发超时/失败释放 60s 冷却方便立即重发（日配额保留防死循环刷网关）
                releaseCooldown(sc, ph);
                recordCashierVerifyLog(sc, ph, gwRes);
                throw exception(SMS_SEND_FAILED);
            }
            saveCode(key, code, now);
        }
        recordCashierVerifyLog(sc, ph, gwRes);
        return new SendResult((int) TTL_SEC, useMock ? code : null);
    }

    /** Helium P0-1：严禁将 6 位明文 OTP 写入 bar_sms_log，落库摘要一律强制脱敏为 ******，并真实记录通道名与成功/失败状态 */
    private void recordCashierVerifyLog(String sc, String ph, BarSmsGateway.SendResult gwRes) {
        if (SCENE_MEMBER_PAY.equals(sc)) {
            smsDispatchService.dispatchVerifyAudit(BarSmsDispatchService.TYPE_MEMBER_PAY_CODE, ph,
                    "您的会员消费验证码为 ******，5 分钟内有效，请勿泄露给他人。", gwRes);
        } else if (SCENE_WINE_TAKE.equals(sc)) {
            smsDispatchService.dispatchVerifyAudit(BarSmsDispatchService.TYPE_WINE_TAKE_CODE, ph,
                    "您的取酒验证码为 ******，5 分钟内有效，请凭码向服务员取酒。", gwRes);
        }
    }

    public void verify(String scene, String phone, String code) {
        String ph = normalizePhone(phone);
        String sc = normalizeScene(scene);
        String input = code == null ? "" : code.trim();
        if (!input.matches("\\d{6}")) {
            throw exception(SMS_CODE_INVALID);
        }
        String key = keyOf(sc, ph);
        // Redis 可用时独占 Redis 原子 Lua 核验（杜绝多节点缓存重放与旧码生效）
        if (redis != null) {
            try {
                Long ok = redis.execute(VERIFY_LUA,
                        List.of("bar:sms:code:" + key, "bar:sms:att:" + key),
                        input, String.valueOf(MAX_ATTEMPTS), String.valueOf(TTL_SEC));
                if (Long.valueOf(1L).equals(ok)) {
                    store.remove(key);
                    return;
                }
                throw exception(SMS_CODE_INVALID);
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                throw se;
            } catch (Exception ignored) {
                // 仅 Redis 故障时降级本机内存
            }
        }
        verifyLocal(key, input);
    }

    private void verifyLocal(String key, String input) {
        Entry entry = store.get(key);
        long now = System.currentTimeMillis();
        if (entry == null || entry.expireAt < now) {
            if (entry != null) store.remove(key, entry);
            throw exception(SMS_CODE_INVALID);
        }
        synchronized (entry) {
            if (entry.attempts >= MAX_ATTEMPTS) {
                store.remove(key, entry);
                throw exception(SMS_CODE_INVALID);
            }
            if (!MessageDigest.isEqual(
                    entry.code.getBytes(StandardCharsets.UTF_8),
                    input.getBytes(StandardCharsets.UTF_8))) {
                entry.attempts++;
                if (entry.attempts >= MAX_ATTEMPTS) {
                    store.remove(key, entry);
                }
                throw exception(SMS_CODE_INVALID);
            }
            if (!store.remove(key, entry)) {
                throw exception(SMS_CODE_INVALID);
            }
        }
    }

    private void enforceRateLimit(String scene, String phone, String clientIp, boolean isCashierScene, long now) {
        String cdKey = "bar:sms:cd:" + scene + ":" + phone;
        if (sendIntervalSec > 0) {
            boolean usedRedis = false;
            if (redis != null) {
                try {
                    Boolean ok = redis.opsForValue().setIfAbsent(cdKey, "1", Duration.ofSeconds(sendIntervalSec));
                    usedRedis = true;
                    if (Boolean.FALSE.equals(ok)) {
                        throw exception(SMS_RATE_LIMITED);
                    }
                } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                    throw se;
                } catch (Exception ignored) {
                }
            }
            if (!usedRedis) {
                Long prev = lastSendAt.get(cdKey);
                if (prev != null && now - prev < sendIntervalSec * 1000L) {
                    throw exception(SMS_RATE_LIMITED);
                }
                lastSendAt.put(cdKey, now);
            }
        }
        String day = LocalDate.now().toString();
        // 按场景隔离手机号日配额（防外部解锁场景刷爆门店收银扣卡/取酒短信额度）
        bumpDailyCap("bar:sms:day:ph:" + day + ":" + scene + ":" + phone, PHONE_DAILY_CAP, now);
        if (isCashierScene) {
            // 已登录收银员共享店内 Wi-Fi NAT 出口，改按门店租户日配额限流，避免满 50 单全店熔断
            Long tid = TenantContextHolder.getTenantId();
            int cap = Math.max(50, Math.min(5000, shopDailyCap));
            if (tid != null && tid > 0) {
                bumpDailyCap("bar:sms:day:shop:" + day + ":" + tid, cap, now);
            }
        } else if (clientIp != null && !clientIp.isBlank()) {
            bumpDailyCap("bar:sms:day:ip:" + day + ":" + clientIp.trim(), IP_DAILY_CAP, now);
        }
    }

    private void releaseCooldown(String scene, String phone) {
        String cdKey = "bar:sms:cd:" + scene + ":" + phone;
        lastSendAt.remove(cdKey);
        if (redis != null) {
            try {
                redis.delete(cdKey);
            } catch (Exception ignored) {
            }
        }
    }

    private void bumpDailyCap(String key, int cap, long now) {
        long ttlSec = 25 * 3600L;
        if (redis != null) {
            try {
                Long n = redis.execute(INCR_EXPIRE_LUA, List.of(key), String.valueOf(ttlSec));
                if (n != null && n > cap) {
                    throw exception(SMS_RATE_LIMITED);
                }
                return;
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                throw se;
            } catch (Exception ignored) {
            }
        }
        if (localDaily.size() >= LOCAL_MAX) {
            localDaily.entrySet().removeIf(e -> e.getValue().expireAt < now);
            if (localDaily.size() >= LOCAL_MAX) localDaily.clear();
        }
        DayCount dc = localDaily.compute(key, (k, old) -> {
            if (old == null || old.expireAt < now) {
                DayCount nd = new DayCount();
                nd.count = 1;
                nd.expireAt = now + ttlSec * 1000L;
                return nd;
            }
            old.count++;
            return old;
        });
        if (dc.count > cap) {
            throw exception(SMS_RATE_LIMITED);
        }
    }

    private void saveCode(String key, String code, long now) {
        if (redis != null) {
            try {
                redis.execute(SAVE_CODE_LUA,
                        List.of("bar:sms:code:" + key, "bar:sms:att:" + key),
                        code, String.valueOf(TTL_SEC));
                store.remove(key);
                return;
            } catch (Exception ignored) {
            }
        }
        if (store.size() >= LOCAL_MAX) {
            store.entrySet().removeIf(e -> e.getValue().expireAt < now);
            lastSendAt.entrySet().removeIf(e -> now - e.getValue() > TTL_MS);
        }
        store.put(key, new Entry(code, now + TTL_MS));
    }

    private static String normalizePhone(String phone) {
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }
        return ph;
    }

    private static String normalizeScene(String scene) {
        String sc = scene == null ? "" : scene.trim().toLowerCase();
        if (sc.isEmpty()) {
            return SCENE_MEMBER_PAY;
        }
        if (!ALLOWED_SCENES.contains(sc)) {
            throw exception(SMS_SCENE_INVALID);
        }
        return sc;
    }

    private static String keyOf(String scene, String phone) {
        if (SCENE_SHOP_REGISTER.equals(scene) || SCENE_LOGIN_UNLOCK.equals(scene)
                || SCENE_AGENT_LOGIN.equals(scene) || SCENE_SMS_LOGIN.equals(scene)
                || SCENE_STAFF_REGISTER.equals(scene)) {
            return "0:" + scene + ":" + phone;
        }
        Long tid = TenantContextHolder.getTenantId();
        return (tid == null ? 0L : tid) + ":" + scene + ":" + phone;
    }

}
