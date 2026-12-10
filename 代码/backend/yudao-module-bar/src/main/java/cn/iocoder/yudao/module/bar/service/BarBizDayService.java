package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;

/**
 * 营业日：酒吧过了半夜还在营业，一天不按日历切，跟着班走。五句话：
 *
 * 1. 一班算哪天：开班那一刻往前推 6 小时的日期（凌晨 0 点到 5:59 开的班算前一天）。开班时写进班次，之后不变；手动开、自动开一样。
 * 2. 每一样东西跟着班走：收款到账、退款、退单赠送、结清和反结账、每一轮下单、现金支出、存取酒，
 *    发生的那一刻记下当时那一班的班次和营业日（从 BarShiftLock 按住的那一班拿）。所以只要这一班没交，
 *    过了半夜 12 点、甚至过了早上 6 点，都算开班那天。没有班时发生的：班次是空，营业日 = 那一刻往前推 6 小时的日期。
 * 3. "今天"算哪天：有进行中的班，就是这一班的营业日；没有，就是现在往前推 6 小时的日期。
 *    例：周六凌晨 2 点刚交完周五的班，"今天"还是周五（老板这时看到的是今晚的数）；周六下午 3 点还没开班，"今天"是周六，数都是 0。
 * 4. 本周 = 今天所在那周的周一到今天；本月 = 今天所在那个月的 1 号到今天。都按营业日。
 *    查数一律按营业日的区间查（两头都含），不按时间段查：顺带根治"数据库时间四舍五入，刚收的一笔比此刻晚半秒"那个老问题。
 * 5. 忘了交班的提醒：进行中那一班的营业日早于"现在往前推 6 小时的日期"（过了第二天早上 6 点还没交），就算"未交班"。
 *    只提醒，系统不自动交班。
 *
 * 6 点这个数只写在 {@link #CUT_HOUR} 这一处。以后门店设置里有了"营业日从几点算"，只改这里去读门店设置。
 */
@Service
public class BarBizDayService {

    /** 营业日从早上几点切 */
    public static final int CUT_HOUR = 6;

    @Resource
    private BarShiftMapper shiftMapper;

    /** 某一刻往前推 6 小时的日期：没有班的时候，这一刻算哪个营业日 */
    public static LocalDate naturalDate(LocalDateTime at) {
        return at.minusHours(CUT_HOUR).toLocalDate();
    }

    /** 一班的营业日。补老数据之前的老班没有记，按它开班的那一刻算 */
    public static LocalDate bizDateOf(BarShiftDO shift) {
        return shift.getBizDate() != null ? shift.getBizDate() : naturalDate(shift.getOpenedAt());
    }

    /** 今天的营业日：有进行中的班就是这一班的营业日，没有就是现在往前推 6 小时的日期 */
    public LocalDate today() {
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        return open != null ? bizDateOf(open) : naturalDate(LocalDateTime.now());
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
