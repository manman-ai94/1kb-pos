package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineRemindLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineRemindLogMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 存酒到期唤醒（0.6.0-Batch1，老板看板上的那一条）。单独一个服务，不往 BarWineService 里加。
 *
 * - 名单：还在存着、留了手机号、7 天之内到期或者已经过期的酒，按手机号把同一位客人的几瓶并成一行。
 *   一位客人归哪一段看他名下最急的那一瓶：已经过期的归"已过期"，3 天之内到期归"3 天内"，再往后归"7 天内"；
 *   3 天之内联系过的（打过电话、发过短信、复制过话术）一律归"已唤醒"，不再催（防打扰）。
 * - 联系：记一条（谁、几点、怎么联系的）。发短信要有短信通道（BarWakeSmsHook），现在没有，报"短信还没开通"；
 *   3 天之内发过短信的不再发。打电话、复制话术是店里人自己动手，随时能记。
 * - 批量续期：一次给几瓶延 7 / 15 / 30 / 60 天，每一瓶照单瓶延期的规矩（BarWineService.extend：过期的从今天算起，留一条存取记录）。
 *   一个事务里按编号从小到大一瓶瓶延，有一瓶不成全都不成。谁能延照旧：只有店主（控制器里拦）。
 * - "今天"是营业日（BarBizDayService.today）。手机号只给能看营业数的人（控制器里拦）。
 */
@Service
public class BarWineWakeService {

    /** 联系过以后几天之内不再催 */
    public static final int COOLDOWN_DAYS = 3;
    private static final Set<Integer> EXTEND_DAYS = Set.of(7, 15, 30, 60);

    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarWineRemindLogMapper remindMapper;
    @Resource
    private BarWineService wineService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private ApplicationContext applicationContext;

    public List<Guest> wakeList() {
        LocalDate today = bizDayService.today();
        List<BarWineDO> wines = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                .le(BarWineDO::getExpireAt, today.plusDays(7))
                .orderByAsc(BarWineDO::getExpireAt).orderByAsc(BarWineDO::getId));
        Map<String, Guest> byPhone = new LinkedHashMap<>();
        for (BarWineDO w : wines) {
            String phone = w.getCustomerPhone() == null ? "" : w.getCustomerPhone().trim();
            if (phone.isEmpty()) {
                continue;
            }
            Guest g = byPhone.computeIfAbsent(phone, k -> {
                Guest x = new Guest();
                x.setPhone(k);
                x.setName(w.getCustomerName());
                x.setWines(new ArrayList<>());
                return x;
            });
            Bottle b = new Bottle();
            b.setId(w.getId());
            b.setProductName(w.getProductName());
            b.setLocker(w.getLocker());
            b.setRemain(w.getRemain());
            b.setExpireAt(w.getExpireAt());
            b.setDaysLeft((int) ChronoUnit.DAYS.between(today, w.getExpireAt()));
            g.getWines().add(b);
        }
        if (byPhone.isEmpty()) {
            return List.of();
        }
        // 每位客人最近一次是什么时候联系的
        Map<String, LocalDateTime> last = new HashMap<>();
        remindMapper.selectList(new LambdaQueryWrapperX<BarWineRemindLogDO>()
                        .in(BarWineRemindLogDO::getPhone, byPhone.keySet())
                        .ge(BarWineRemindLogDO::getRemindedAt, LocalDateTime.now().minusDays(COOLDOWN_DAYS)))
                .forEach(r -> last.merge(r.getPhone(), r.getRemindedAt(), (a, b) -> a.isAfter(b) ? a : b));
        for (Guest g : byPhone.values()) {
            int min = g.getWines().stream().mapToInt(Bottle::getDaysLeft).min().orElse(0);
            g.setDaysLeft(min);
            g.setLastRemindAt(last.get(g.getPhone()));
            g.setSegment(g.getLastRemindAt() != null ? "woke" : min < 0 ? "expired" : min <= 3 ? "d3" : "d7");
        }
        return new ArrayList<>(byPhone.values());
    }

    /** 记一次联系。channel：1 打电话 2 发短信 3 复制话术。回发没发出短信 */
    public boolean mark(String phone, Integer channel, String shopName) {
        String ph = phone == null ? "" : phone.trim();
        if (channel == null || channel < BarWineRemindLogDO.CHANNEL_CALL || channel > BarWineRemindLogDO.CHANNEL_COPY) {
            throw exception(WAKE_CHANNEL_INVALID);
        }
        Guest guest = wakeList().stream().filter(g -> g.getPhone().equals(ph)).findFirst().orElse(null);
        if (guest == null) {
            throw exception(WAKE_GUEST_NOT_EXISTS);
        }
        BarWakeSmsHook sms = null;
        if (channel == BarWineRemindLogDO.CHANNEL_SMS) {
            sms = applicationContext.getBeansOfType(BarWakeSmsHook.class).values().stream().findFirst().orElse(null);
            if (sms == null) {
                throw exception(WAKE_SMS_OFF);
            }
            boolean sent = remindMapper.selectCount(new LambdaQueryWrapperX<BarWineRemindLogDO>()
                    .eq(BarWineRemindLogDO::getPhone, ph).eq(BarWineRemindLogDO::getChannel, BarWineRemindLogDO.CHANNEL_SMS)
                    .ge(BarWineRemindLogDO::getRemindedAt, LocalDateTime.now().minusDays(COOLDOWN_DAYS))) > 0;
            if (sent) {
                throw exception(WAKE_COOLDOWN, COOLDOWN_DAYS);
            }
        }
        BarWineRemindLogDO row = new BarWineRemindLogDO();
        row.setPhone(ph);
        row.setChannel(channel);
        row.setWineCount(guest.getWines().size());
        row.setRemindedBy(SecurityFrameworkUtils.getLoginUserId());
        row.setRemindedAt(LocalDateTime.now());
        remindMapper.insert(row);
        // 短信在记完（这一条自己就是一次提交）以后再发：发出去的收不回来，不放在事务里
        if (sms != null) {
            sms.send(ph, guest.getName(), String.join("、", guest.getWines().stream().map(Bottle::getProductName).distinct().toList()), shopName);
            return true;
        }
        return false;
    }

    /** 批量续期：ids 这几瓶各延 days 天（7、15、30、60）。回延了几瓶 */
    public int extendBatch(Collection<Long> ids, Integer days) {
        return extendBatch(ids, days, null);
    }

    /** 1.0.9 P1-2：批量续期支持可选 requestId 幂等保护（按 id ASC 锁后校验重放，防弱网重试双延） */
    public int extendBatch(Collection<Long> ids, Integer days, String requestId) {
        if (days == null || !EXTEND_DAYS.contains(days)) {
            throw exception(WAKE_DAYS_INVALID);
        }
        List<Long> sorted = ids == null ? List.of() : ids.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sorted.isEmpty() || sorted.size() > 100) {
            throw exception(WAKE_IDS_INVALID);
        }
        return wineService.extendBatch(sorted, days, requestId);
    }

    @Data
    public static class Guest {
        private String phone;
        private String name;
        /** d3 三天内 d7 七天内 expired 已过期 woke 已唤醒（3 天之内联系过） */
        private String segment;
        /** 名下最急的那一瓶还有几天到期，过期了是负数 */
        private int daysLeft;
        private LocalDateTime lastRemindAt;
        private List<Bottle> wines;
    }

    @Data
    public static class Bottle {
        private Long id;
        private String productName;
        private String locker;
        /** 还剩多少，百分数 */
        private Integer remain;
        private LocalDate expireAt;
        private int daysLeft;
    }

}
