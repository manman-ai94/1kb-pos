package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarDailyCloseMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHIFT_BUSY;

/**
 * 营业日：酒吧过了半夜还在营业，一天不按日历切，跟着班与收银日结台账走。
 *
 * 1. "今天"算哪天（1.5.0 #11 + L3+ P0-1 加固）：
 *    - 有进行中的班，就是这一班的营业日；
 *    - 没有进行中的班时，取 max(lastClosedDate + 1, naturalDate(now))：
 *      · 日结完成后若 lastClosedDate + 1 > naturalDate(now)（如凌晨日结提前推进到 D+1），保留 D+1 不倒退；
 *      · 若漏日结或老店长期未日结（lastClosedDate + 1 < naturalDate(now)），不把当晚新班/流水压回旧营业日，
 *        直接对齐 naturalDate(now)，中间缺口日交由 eod-catchup 补齐，看板继续通过 inspectLag() 提示"滞后 N 天"；
 *      · 从未做过日结的店回退为 naturalDate(now)。
 * 2. 一班算哪天：开班/自动开班在单店 EOD 互斥锁（Redis + MySQL GET_LOCK 降级）保护的临界区内计算
 *    max(maxClosed + 1, naturalDate(now)) 并插入 bar_shift（占住 open_key=1），
 *    单连接（0 REQUIRES_NEW 连接池死锁风险）穿透 RR ReadView 消除与并发 eod-close / eod-catchup 的 Write Skew。
 * 3. 本周 = 今天所在那周的周一到今天；本月 = 今天所在那个月的 1 号到今天。都按营业日。
 * 4. 忘了交班的提醒：进行中那一班的营业日早于 naturalDate(now)（过了第二天早上 6 点还没交），就算"未交班"。
 *
 * 6 点这个数只写在 {@link #CUT_HOUR} 这一处。
 */
@Service
public class BarBizDayService {

    /** 营业日从早上几点切 */
    public static final int CUT_HOUR = 6;
    /** 缺口扫描近一年窗口（与一键补日结单次 366 天上限对齐） */
    private static final long LAG_SCAN_WINDOW_DAYS = 366L;

    /** 1.5.0 L3+ P0-1：滞后与补结区间探测结果（catchupFrom 为最早未结营业日，lagDays 为自然今日之前未结天数） */
    public record LagInfo(LocalDate catchupFrom, int lagDays) {}

    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarDailyCloseMapper dailyCloseMapper;
    @Resource
    @Lazy
    private BarDailyCloseService dailyCloseService;

    /** 某一刻往前推 6 小时的日期：自然营业日 */
    public static LocalDate naturalDate(LocalDateTime at) {
        return at.minusHours(CUT_HOUR).toLocalDate();
    }

    /** 一班的营业日。补老数据之前的老班没有记，按它开班的那一刻算 */
    public static LocalDate bizDateOf(BarShiftDO shift) {
        return shift.getBizDate() != null ? shift.getBizDate() : naturalDate(shift.getOpenedAt());
    }

    /** 本店最新一条日结记录的营业日（走复合索引 idx_bdc_tenant_biz_del 倒序 LIMIT 1），无日结记录返回 null */
    public LocalDate latestClosedDate() {
        BarDailyCloseDO latest = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .select(BarDailyCloseDO::getBizDate)
                .orderByDesc(BarDailyCloseDO::getBizDate)
                .last("LIMIT 1"));
        return latest == null ? null : latest.getBizDate();
    }

    /**
     * 无开放班次时的当前营业日（P0-1 修复）：
     * 取 max(lastClosedDate + 1, naturalDate(now))：
     * - 日结完成后提前推进到 D+1（lastClosed + 1 > natural）仍返回 D+1 不倒退；
     * - 漏日结或老店滞后（lastClosed + 1 < natural）对齐 natural，防止新班次与新流水永久落入历史营业日。
     */
    public LocalDate todayWithoutOpenShift(LocalDateTime now) {
        LocalDate natural = naturalDate(now != null ? now : LocalDateTime.now());
        LocalDate lastClosed = latestClosedDate();
        if (lastClosed != null) {
            LocalDate next = lastClosed.plusDays(1);
            return next.isAfter(natural) ? next : natural;
        }
        return natural;
    }

    /** 今天的营业日：有进行中的班就是这一班的营业日，没有则取 max(lastClosed + 1, naturalDate(now)) */
    public LocalDate today() {
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        if (open != null) {
            return bizDateOf(open);
        }
        return todayWithoutOpenShift(LocalDateTime.now());
    }

    /**
     * 1.5.0 L3+ P1-3：当前读口径的今日营业日（供充值转单/改人/撤充防 RR 写偏斜调用）：
     * 在 READ_COMMITTED 下直接读取最新已提交开放班或最新日结台账；在 RR 下通过 open_key=1 当前读与
     * bar_daily_close 最新提交提示复核，避免旧 ReadView 误放行已日结充值单。
     */
    public LocalDate todayCurrentRead() {
        BarShiftDO open = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getOpenKey, 1)
                .last("FOR SHARE"));
        if (open != null) {
            return bizDateOf(open);
        }
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
        return resolveBizDateForNewShiftLocked(tenantId, LocalDateTime.now());
    }

    /**
     * 1.5.0 L3+ P0-1 & P1-A：探测本店最早未日结营业日与滞后天数（供看板"滞后 N 天"、eod-check 与 eod-catchup 统一口径）：
     * - O(1) 索引点查 `beforeFloor = MAX(biz_date < floor)` + 扫描近 366 天 bar_daily_close（走 idx_bdc_tenant_biz_del）：
     *   - 若存在 `< floor` 历史台账（如滞后 > 366 天老店今晚做了一次正常日结），起点严格从 `beforeFloor + 1` 起算，
     *     绝不因近 366 天内出现单条新日结而吞掉历史 400+ 天缺口；
     *   - 否则若近 366 天内有台账，从最早一条日结日起顺延跳过已结日，识别中间缺口日；
     * - 若存在开放班次且其 bizDate 更早，起始日取 min(开放班 bizDate, 台账缺口起始日)；
     * - lagDays 精确统计 `[catchupFrom, naturalDate(now) - 1]` 区间内实际缺失 bar_daily_close 的天数（不重复扣除 closedSet）。
     */
    public LagInfo inspectLag(BarShiftDO openShift, LocalDateTime now) {
        LocalDateTime refNow = now != null ? now : LocalDateTime.now();
        LocalDate natural = naturalDate(refNow);
        LocalDate openBiz = openShift != null ? bizDateOf(openShift) : null;
        LocalDate floor = natural.minusDays(LAG_SCAN_WINDOW_DAYS);

        BarDailyCloseDO beforeFloor = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .select(BarDailyCloseDO::getBizDate)
                .lt(BarDailyCloseDO::getBizDate, floor)
                .orderByDesc(BarDailyCloseDO::getBizDate)
                .last("LIMIT 1"));
        List<BarDailyCloseDO> recent = dailyCloseMapper.selectList(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .select(BarDailyCloseDO::getBizDate)
                .ge(BarDailyCloseDO::getBizDate, floor)
                .orderByAsc(BarDailyCloseDO::getBizDate));

        Set<LocalDate> closedSet = new HashSet<>(Math.max(16, recent.size() * 2));
        LocalDate firstRecentClosed = null;
        for (BarDailyCloseDO r : recent) {
            if (r != null && r.getBizDate() != null) {
                if (firstRecentClosed == null) {
                    firstRecentClosed = r.getBizDate();
                }
                closedSet.add(r.getBizDate());
            }
        }

        LocalDate cursor = null;
        if (beforeFloor != null && beforeFloor.getBizDate() != null) {
            // 存在早于 366 天窗口的历史台账：从其后一日开始，若恰好衔接 floor 则顺延跳过窗口内已结日
            cursor = beforeFloor.getBizDate().plusDays(1);
            while (closedSet.contains(cursor)) {
                cursor = cursor.plusDays(1);
            }
        } else if (firstRecentClosed != null) {
            cursor = firstRecentClosed;
            while (closedSet.contains(cursor)) {
                cursor = cursor.plusDays(1);
            }
        }

        LocalDate catchupFrom;
        if (openBiz != null && cursor != null) {
            catchupFrom = openBiz.isBefore(cursor) ? openBiz : cursor;
        } else if (openBiz != null) {
            catchupFrom = openBiz;
        } else if (cursor != null) {
            catchupFrom = cursor;
        } else {
            catchupFrom = natural;
        }

        int missing = 0;
        if (catchupFrom.isBefore(natural)) {
            LocalDate scanStart = catchupFrom;
            if (scanStart.isBefore(floor)) {
                // beforeFloor 是严格小于 floor 的最后一条日结记录，因此 (beforeFloor, floor) 区间内必定全缺
                missing += (int) ChronoUnit.DAYS.between(scanStart, floor);
                scanStart = floor;
            }
            for (LocalDate d = scanStart; d.isBefore(natural); d = d.plusDays(1)) {
                if (!closedSet.contains(d)) {
                    missing++;
                }
            }
        }
        return new LagInfo(catchupFrom, missing);
    }

    /** 最早未日结营业日（eod-catchup 区间起点） */
    public LocalDate earliestUnclosedDate(BarShiftDO openShift, LocalDateTime now) {
        return inspectLag(openShift, now).catchupFrom();
    }

    /** 看板滞后天数（自然营业日前尚未日结的天数） */
    public int lagDays(LocalDateTime now) {
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        return inspectLag(open, now).lagDays();
    }

    /**
     * 1.5.0 Slice 4（L3 双红队 P0-2 / P1-2）+ L3+ P0-1 加固：
     * 仅在已持有单店 EOD 互斥锁的临界区内调用，供新开班/自动开班在当前同一 DB 连接上精确确定 bizDate（零 REQUIRES_NEW 第二连接、零跨店 Gap Lock）：
     * - 先普通读 latestClosedDate()（覆盖全部在本事务前已提交/手工写入的日结台账）；
     * - 若 Redis/本地近期已提交日结提示（由刚提交的 eod-close / eod-catchup 在释放锁前写入）晚于当前事务快照，
     *   仅在此时按主键 id 执行单行当前读（FOR SHARE NOWAIT）穿透外层 REPEATABLE READ 旧 ReadView 复核存在性；
     * - 最终取 max(maxClosed + 1, naturalDate(refNow))：
     *   · 日结后提前推进到 D+1（maxClosed + 1 > natural）不倒退；
     *   · 漏日结或长期未日结时对齐 naturalDate(refNow)，杜绝次晚流水记入历史营业日或两晚并账。
     */
    LocalDate resolveBizDateForNewShiftLocked(Long tenantId, LocalDateTime now) {
        LocalDateTime refNow = now != null ? now : LocalDateTime.now();
        LocalDate natural = naturalDate(refNow);
        LocalDate maxClosed = latestClosedDate();
        if (tenantId != null) {
            BarDailyCloseService.ClosedDateHint hint = dailyCloseService.getRecentClosedHint(tenantId);
            if (hint != null && hint.id() != null && hint.bizDate() != null
                    && (maxClosed == null || hint.bizDate().isAfter(maxClosed))) {
                BarDailyCloseDO verified;
                try {
                    verified = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                            .select(BarDailyCloseDO::getId, BarDailyCloseDO::getBizDate)
                            .eq(BarDailyCloseDO::getId, hint.id())
                            .last("FOR SHARE NOWAIT"));
                } catch (CannotAcquireLockException e) {
                    throw exception(SHIFT_BUSY);
                }
                if (verified != null && verified.getBizDate() != null) {
                    if (maxClosed == null || verified.getBizDate().isAfter(maxClosed)) {
                        maxClosed = verified.getBizDate();
                    }
                } else {
                    dailyCloseService.clearRecentClosedHint(tenantId);
                }
            }
        }
        if (maxClosed != null) {
            LocalDate next = maxClosed.plusDays(1);
            return next.isAfter(natural) ? next : natural;
        }
        return natural;
    }

    /** 今天 */
    public DateRange todayRange() {
        return day(today());
    }

    /** 本周：周一到今天 */
    public DateRange weekRange() {
        LocalDate today = today();
        return new DateRange(today.with(DayOfWeek.MONDAY), today);
    }

    /** 本月：1 号到今天 */
    public DateRange monthRange() {
        LocalDate today = today();
        return new DateRange(today.withDayOfMonth(1), today);
    }

    /** 今天的营业日在哪个月 */
    public YearMonth currentMonth() {
        return YearMonth.from(today());
    }

    /** 某个月整月：1 号到月底 */
    public static DateRange monthRange(YearMonth month) {
        return new DateRange(month.atDay(1), month.atEndOfMonth());
    }

    /** 某一天所在的那一周：周一到周日（整改 D，出品页按周往回翻用）。本周到今天为止用 {@link #weekRange()} */
    public static DateRange weekOf(LocalDate day) {
        LocalDate monday = day.with(DayOfWeek.MONDAY);
        return new DateRange(monday, monday.plusDays(6));
    }

    /** 某一天 */
    public static DateRange day(LocalDate date) {
        return new DateRange(date, date);
    }

    /** 这一班是不是"未交班"：还开着，营业日早于现在往前推 6 小时的日期（过了第二天早上 6 点还没交） */
    public static boolean overdue(BarShiftDO open, LocalDateTime now) {
        return open != null && Integer.valueOf(BarShiftDO.STATUS_OPEN).equals(open.getStatus())
                && bizDateOf(open).isBefore(naturalDate(now));
    }

    /**
     * 一段营业日，两头都含。两头都不能是空（空的拿去查，可能变成"不限日期"查出全部）；
     * 开头比结尾晚的照样能建，查出来就是什么都没有。
     */
    public record DateRange(LocalDate from, LocalDate to) {

        public DateRange {
            if (from == null || to == null) {
                throw new IllegalArgumentException("营业日的区间两头都要有：" + from + " 到 " + to);
            }
        }

        public boolean contains(LocalDate date) {
            return date != null && !date.isBefore(from) && !date.isAfter(to);
        }

    }

}
