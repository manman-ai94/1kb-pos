package cn.iocoder.yudao.module.bar.service.paychannel;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模拟通道的"探头"（0.6.9，只给本机的自动测试用）：数模拟通道的退款、关单各被调了几次、调的时候是不是在数据库事务里，
 * 还能安排"下一次对某一笔退款失败 / 没回话 / 慢一点，下一次关单说已经付了 / 没回话"，好测那些平常碰不到的岔路。
 *
 * 只在本机开发（配置 local）起作用，别的环境（体验环境 tiyan、正式环境）它是个空壳：
 * - 不是 local：called 什么都不记，take 永远回空（模拟通道照平常的走），plan 直接抛错；
 * - 能往里安排、能读数的接口只有 BarPayChannelMockDebugController，那个类带着 @Profile("local")，别的环境里根本不存在；
 * - 这里的安排只影响模拟通道（BarPayChannelMock），真通道不认识这个类。
 * 名单 PROBE_PROFILES 只许有 local 一个，tests/v69-pay-safety.test.mjs 守着（往里加名字 = 在那个环境开了一个能让退款"失败"的口子）。
 *
 * 都按支付流水号（P 开头那个）记：几个测试文件同时跑，各看各的流水，互不干扰。只留最近 5000 个流水号的数。
 */
@Component
public class BarPayChannelMockProbe {

    /** 只有启用了这套配置，探头才起作用 */
    static final String[] PROBE_PROFILES = {"local"};
    private static final int KEEP = 5000;
    /** 安排"慢一点"最多慢多久 */
    public static final int DELAY_MAX_MS = 5000;

    @Resource
    private Environment environment;

    private boolean on;

    private final Map<String, Stats> stats = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Stats> eldest) {
            return size() > KEEP;
        }
    };
    private final Map<String, Deque<Plan>> plans = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Plan>> eldest) {
            return size() > KEEP;
        }
    };

    @PostConstruct
    public void init() {
        on = environment.acceptsProfiles(Profiles.of(PROBE_PROFILES));
    }

    public boolean isOn() {
        return on;
    }

    /** 模拟通道的某个方法被调了一次。op：create、refund、close、query；payNo：支付流水号 */
    synchronized void called(String op, String payNo) {
        if (!on || payNo == null) {
            return;
        }
        Stats s = stats.computeIfAbsent(payNo, k -> new Stats());
        switch (op) {
            case "create" -> s.createCalls++;
            case "refund" -> s.refundCalls++;
            case "close" -> s.closeCalls++;
            case "query" -> s.queryCalls++;
            default -> {
            }
        }
        // 调通道时这条线程上有没有开着的数据库事务：有就记一次（规矩是一次都不能有）
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            s.inTxCalls++;
        }
    }

    /** 这一次调用有没有安排。有就取走一条（安排了几次就能取几次）；没有回空，模拟通道照平常的走 */
    synchronized Plan take(String op, String payNo) {
        if (!on || payNo == null) {
            return null;
        }
        Deque<Plan> queue = plans.get(op + ":" + payNo);
        return queue == null ? null : queue.poll();
    }

    /**
     * 安排：对 payNo 这一笔，接下来 times 次 op（refund、close）照 mode 来。
     * refund 的 mode：fail 通道明确说没退成；unknown 通道没回话；delay 慢 delayMs 毫秒再照常退成。
     * close 的 mode：paid 通道说已经付了；unknown 通道没回话；delay 慢一点再照常关掉
     */
    public synchronized void plan(String op, String payNo, String mode, int times, int delayMs) {
        if (!on) {
            throw new IllegalStateException("模拟通道的探头只在本机开发（local）能用");
        }
        Deque<Plan> queue = plans.computeIfAbsent(op + ":" + payNo, k -> new ArrayDeque<>());
        for (int i = 0; i < Math.max(1, Math.min(times, 20)); i++) {
            queue.add(new Plan(mode, Math.max(0, Math.min(delayMs, DELAY_MAX_MS))));
        }
    }

    /** payNo 这一笔到现在的数（没调过都是 0） */
    public synchronized Stats stats(String payNo) {
        Stats s = stats.get(payNo);
        Stats copy = new Stats();
        if (s != null) {
            copy.createCalls = s.createCalls;
            copy.refundCalls = s.refundCalls;
            copy.closeCalls = s.closeCalls;
            copy.queryCalls = s.queryCalls;
            copy.inTxCalls = s.inTxCalls;
        }
        return copy;
    }

    record Plan(String mode, int delayMs) {
    }

    @Data
    public static class Stats {
        private int createCalls;
        private int refundCalls;
        private int closeCalls;
        private int queryCalls;
        /** 调通道的那一刻线程上开着数据库事务的次数。应该永远是 0 */
        private int inTxCalls;
    }

}
