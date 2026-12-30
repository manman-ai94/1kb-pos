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

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHIFT_BUSY;

/**
 * 营业日：酒吧过了半夜还在营业，一天不按日历切，跟着班与收银日结台账走。
 *
 * 1. "今天"算哪天（1.5.0 #11 升级）：
 *    - 有进行中的班，就是这一班的营业日；
 *    - 没有进行中的班时，查本店最新一条 bar_daily_close.biz_date（走复合索引 idx_bdc_tenant_biz_del 倒序 LIMIT 1）：
 *      有记录则返回 lastClosedDate + 1（日结完成后营业日立即推进到下一天；老店若滞后多日则停在真实滞后营业日待补结）；
 *      无记录（从未做过日结的店）回退为现在往前推 6 小时的自然营业日 naturalDate(now)。
 * 2. 一班算哪天：开班/自动开班在单店 Redis EOD 锁保护的微秒临界区内计算营业日并插入 bar_shift（占住 open_key=1），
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

    /** 无开放班次时的当前营业日：有日结记录则推进至 lastClosedDate + 1，否则回退自然营业日 */
    public LocalDate todayWithoutOpenShift(LocalDateTime now) {
        LocalDate lastClosed = latestClosedDate();
        if (lastClosed != null) {
            return lastClosed.plusDays(1);
        }
        return naturalDate(now != null ? now : LocalDateTime.now());
    }

    /** 今天的营业日：有进行中的班就是这一班的营业日，没有则联动 bar_daily_close（无记录回退自然营业日） */
    public LocalDate today() {
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        if (open != null) {
            return bizDateOf(open);
        }
        return todayWithoutOpenShift(LocalDateTime.now());
    }

    /**
     * 1.5.0 Slice 4（L3 双红队 P0-2 / P1-2 加固）：
     * 仅在已持有单店 Redis EOD 锁的微秒临界区内调用，供新开班/自动开班在当前同一 DB 连接上精确确定 bizDate（零 REQUIRES_NEW 第二连接、零跨店 Gap Lock）：
     * - 先普通读 latestClosedDate()（覆盖全部在本事务前已提交/手工写入的日结台账）；
     * - 若 Redis/本地近期已提交日结提示（由刚提交的 eod-close / eod-catchup 在释放 Redis 锁前写入）晚于当前事务快照，
     *   仅在此时按主键 id 执行单行当前读（FOR SHARE NOWAIT）穿透外层 REPEATABLE READ 旧 ReadView 复核存在性，
     *   既彻底堵死并发 RR 写偏斜，又杜绝被删数据残留误导；
     * - 若存在最新已结日 maxClosed，直接返回 maxClosed + 1（不按过期时间戳回夹，06:00 跨切日零倒退）。
     */
    LocalDate resolveBizDateForNewShiftLocked(Long tenantId, LocalDateTime now) {
        LocalDateTime refNow = now != null ? now : LocalDateTime.now();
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
        return maxClosed != null ? maxClosed.plusDays(1) : naturalDate(refNow);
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
