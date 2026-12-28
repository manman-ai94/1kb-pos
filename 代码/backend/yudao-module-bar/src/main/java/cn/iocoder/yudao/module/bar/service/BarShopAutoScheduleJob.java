package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.mysql.tenant.TenantMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 1.1.0 Batch 1：门店自动化定时任务（每分钟触发，带分布式防重锁 + 单租户隔离）：
 * 1) 定时自动清台（auto_clear_enabled + auto_clear_time）：仅清已结清未清台（pending_clear）桌台；
 * 2) 定时自动日结（auto_daily_close_enabled + auto_daily_close_time）：仅对【无未结在桌单且无待审盘点单】的开放班次安全日结；有未结单时写日志提醒绝不强关脏账；
 * 3) 存酒自动到期提醒（smsConfig.wineExpireRemind + remindDays + remindHour）：每日整点按配置提前天数自动发送模拟/通道提醒短信并落 bar_sms_log，单瓶当日幂等防重。
 */
@Component
@Slf4j
public class BarShopAutoScheduleJob {

    private static final String LOCK_KEY = "bar:job:shop-auto-schedule";
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    private static final DateTimeFormatter HHMM_FMT = DateTimeFormatter.ofPattern("HH:mm");

    @Resource
    private TenantMapper tenantMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarSmsDispatchService smsDispatchService;
    @Resource
    private StringRedisTemplate redis;

    @Scheduled(cron = "0 * * * * ?")
    public void tick() {
        runOnce(LocalDateTime.now());
    }

    public int runOnce(LocalDateTime now) {
        int handled = 0;
        List<TenantDO> tenants = TenantUtils.executeIgnore(() -> tenantMapper.selectList(
                new LambdaQueryWrapperX<TenantDO>()
                        .eq(TenantDO::getStatus, 0)
                        .and(w -> w.isNull(TenantDO::getExpireTime).or().gt(TenantDO::getExpireTime, now))));
        String hhmm = now.format(HHMM_FMT);
        int hour = now.getHour();
        int minute = now.getMinute();
        for (TenantDO tenant : tenants) {
            if (tenant == null || tenant.getId() == null) continue;
            // Helium P1-4：按租户独立加 120s 锁，防多租户总耗时超单锁 TTL 致并发重跑
            String key = LOCK_KEY + ":" + tenant.getId();
            String token = tryLock(key);
            if (token == null) continue;
            try {
                handled += TenantUtils.execute(tenant.getId(), () -> runForTenant(now, hhmm, hour, minute));
            } catch (Exception e) {
                log.warn("[BarShopAutoJob] 门店定时巡检跳过 tenantId={} err={}", tenant.getId(), e.getMessage());
            } finally {
                unlock(key, token);
            }
        }
        return handled;
    }

    private int runForTenant(LocalDateTime now, String hhmm, int hour, int minute) {
        int ops = 0;
        BarShopSettingDO st = shopSettingService.get();
        if (st.getId() == null || Boolean.TRUE.equals(st.getFrozen())) {
            return 0;
        }
        // 1) 定时自动清台
        if (Boolean.TRUE.equals(st.getAutoClearEnabled()) && hhmm.equals(StrUtil.trim(st.getAutoClearTime()))) {
            List<BarOrderDO> clearable = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID)
                    .isNotNull(BarOrderDO::getOpenKey));
            if (!clearable.isEmpty()) {
                try {
                    List<Long> tids = clearable.stream().map(BarOrderDO::getTableId)
                            .filter(id -> id != null && id > 0).distinct().toList();
                    if (!tids.isEmpty()) {
                        orderService.clearTablesBatch(tids);
                        ops++;
                    }
                } catch (Exception e) {
                    log.warn("[BarShopAutoJob] 定时自动清台失败 err={}", e.getMessage());
                }
            }
        }
        // 2) 定时自动日结（Helium P1-4：拦截未结单、待审退换/存酒单，且仅当无现金待盘（cashExpected==0）才自动结班，绝不伪造0差异盲盘）
        if (Boolean.TRUE.equals(st.getAutoDailyCloseEnabled()) && hhmm.equals(StrUtil.trim(st.getAutoDailyCloseTime()))) {
            BarShiftDO openShift = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                    .eq(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN).last("LIMIT 1"));
            if (openShift != null) {
                long openOrders = orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN));
                long pendingApprovals = voidRequestMapper.selectCount(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING));
                long pendingWines = wineMapper.selectCount(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_PENDING_AUDIT));
                if (openOrders > 0 || pendingApprovals > 0 || pendingWines > 0) {
                    log.info("[BarShopAutoJob] 门店存在未结单({})/待审批({})/待审存酒({})，跳过定时自动日结避免脏账",
                            openOrders, pendingApprovals, pendingWines);
                } else {
                    try {
                        BarShiftDO.Report rpt = shiftService.report(openShift);
                        int expected = rpt == null ? 0 : rpt.getCashExpected();
                        if (expected != 0) {
                            log.info("[BarShopAutoJob] 本班应有现金 {} 分需人工盲盘实点，跳过自动日结", expected);
                        } else {
                            shiftService.close(openShift.getId(), 0);
                            ops++;
                        }
                    } catch (Exception e) {
                        log.warn("[BarShopAutoJob] 定时自动日结跳过 shiftId={} err={}", openShift.getId(), e.getMessage());
                    }
                }
            }
        }
        // 3) 存酒到期定时提醒（每日整点触发；Helium P1-4 & P2-10：采用自然营业日 + dedup_key 唯一键幂等防重）
        BarShopSettingService.SmsConfigDTO smsCfg = BarShopSettingService.parseSmsConfig(st.getSmsConfigJson());
        if (minute == 0 && Boolean.TRUE.equals(smsCfg.getWineExpireRemind())
                && smsCfg.getRemindHour() != null && smsCfg.getRemindHour() == hour) {
            Set<Integer> daySet = parseDaySet(smsCfg.getRemindDays());
            if (!daySet.isEmpty()) {
                LocalDate today = BarBizDayService.naturalDate(now);
                LocalDateTime dayStart = now.toLocalDate().atStartOfDay();
                List<BarWineDO> stored = wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_STORED)
                        .isNotNull(BarWineDO::getExpireAt));
                for (BarWineDO w : stored) {
                    if (w.getExpireAt() == null || w.getCustomerPhone() == null || !w.getCustomerPhone().matches("1\\d{10}")) {
                        continue;
                    }
                    long leftDays = ChronoUnit.DAYS.between(today, w.getExpireAt());
                    if (daySet.contains((int) leftDays) && !smsDispatchService.alreadyRemindedToday(w.getId(), dayStart)) {
                        String dedupKey = "wine_exp:" + w.getId() + ":" + today;
                        String msg = "您寄存的「" + StrUtil.nullToEmpty(w.getProductName()) + "」还有 " + leftDays + " 天到期，请合理安排时间到店品鉴。";
                        smsDispatchService.dispatch(BarSmsDispatchService.TYPE_WINE_EXPIRE_REMIND,
                                w.getCustomerPhone(), msg, w.getId(), false, dedupKey);
                        ops++;
                    }
                }
            }
        }
        return ops;
    }

    private static Set<Integer> parseDaySet(String raw) {
        Set<Integer> out = new HashSet<>();
        if (raw == null || raw.isBlank()) return out;
        for (String tok : raw.split(",")) {
            try {
                int v = Integer.parseInt(tok.trim());
                if (v >= 1 && v <= 60) out.add(v);
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private String tryLock(String key) {
        String token = UUID.randomUUID().toString();
        if (redis == null) return token;
        try {
            Boolean ok = redis.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(120));
            return Boolean.TRUE.equals(ok) ? token : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void unlock(String key, String token) {
        if (redis == null || token == null) return;
        try {
            redis.execute(UNLOCK_LUA, List.of(key), token);
        } catch (Exception ignored) {}
    }
}
