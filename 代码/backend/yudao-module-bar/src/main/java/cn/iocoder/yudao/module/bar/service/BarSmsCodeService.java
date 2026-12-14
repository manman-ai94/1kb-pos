package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 0.7.1 / 0.7.4 短信验证码服务（会员卡扣款、取酒核验共用）：
 * - 按租户 + 场景 + 手机号严格隔离，5 分钟有效，最多连续错 5 次作废；
 * - 核验通过时采用 ConcurrentHashMap.remove(key, entry) 原子消费，杜绝并发双消费（P1-5）；
 * - P0-8：mockCode 受 bar.sms.mock-enabled（默认跟随 bar.fake-pay，生产默认 false）硬开关控制，生产环境绝不下发测试码；
 * - 生产环境下按手机号限频（默认 60 秒 1 条），防止接入真短信通道后被恶意刷费。
 */
@Service
public class BarSmsCodeService {

    private static final long TTL_MS = 5 * 60 * 1000L;
    private static final int MAX_ATTEMPTS = 5;
    private static final SecureRandom RNG = new SecureRandom();

    /** 默认跟随 bar.fake-pay（仅 local/tiyan 为 true，生产默认 false 绝不返回 mockCode） */
    @Value("${bar.sms.mock-enabled:${bar.fake-pay:false}}")
    private boolean mockEnabled;

    /** 生产环境同手机号发送间隔（秒）；mock 体验模式下免等待便于测试 */
    @Value("${bar.sms.send-interval-sec:60}")
    private int sendIntervalSec;

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSendAt = new ConcurrentHashMap<>();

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

    public boolean isMockEnabled() {
        return mockEnabled;
    }

    public SendResult send(String scene, String phone) {
        String ph = normalizePhone(phone);
        String sc = normalizeScene(scene);
        long now = System.currentTimeMillis();
        String key = keyOf(sc, ph);
        if (!mockEnabled && sendIntervalSec > 0) {
            Long prev = lastSendAt.get(key);
            if (prev != null && now - prev < sendIntervalSec * 1000L) {
                throw exception(SMS_RATE_LIMITED);
            }
        }
        String code = String.format("%06d", RNG.nextInt(1_000_000));
        store.put(key, new Entry(code, now + TTL_MS));
        lastSendAt.put(key, now);
        if (store.size() > 2000) {
            store.entrySet().removeIf(e -> e.getValue().expireAt < now);
            lastSendAt.entrySet().removeIf(e -> now - e.getValue() > TTL_MS);
        }
        return new SendResult((int) (TTL_MS / 1000), mockEnabled ? code : null);
    }

    public void verify(String scene, String phone, String code) {
        String ph = normalizePhone(phone);
        String sc = normalizeScene(scene);
        String input = code == null ? "" : code.trim();
        if (!input.matches("\\d{6}")) {
            throw exception(SMS_CODE_INVALID);
        }
        String key = keyOf(sc, ph);
        Entry entry = store.get(key);
        long now = System.currentTimeMillis();
        if (entry == null || entry.expireAt < now) {
            if (entry != null) {
                store.remove(key, entry);
            }
            throw exception(SMS_CODE_INVALID);
        }
        synchronized (entry) {
            if (entry.attempts >= MAX_ATTEMPTS) {
                store.remove(key, entry);
                throw exception(SMS_CODE_INVALID);
            }
            if (!entry.code.equals(input)) {
                entry.attempts++;
                if (entry.attempts >= MAX_ATTEMPTS) {
                    store.remove(key, entry);
                }
                throw exception(SMS_CODE_INVALID);
            }
            // 原子摘除：并发拿到同一 Entry 的第二个请求返回 false，杜绝一码双用
            if (!store.remove(key, entry)) {
                throw exception(SMS_CODE_INVALID);
            }
        }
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
        return sc.isEmpty() ? "member_pay" : sc;
    }

    private static String keyOf(String scene, String phone) {
        Long tid = TenantContextHolder.getTenantId();
        return (tid == null ? 0L : tid) + ":" + scene + ":" + phone;
    }

}
