package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.dal.dataobject.BarCashExpenseDO.*;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 记账（增值模块）。回答老板一个问题：收了多少、花了多少、还剩多少。
 *
 * 收入：这段营业日的实收（收到的 − 退掉的），跟工作台上的是同一个数。
 *
 * 团购券的收入口径（整改 C）：团购券按客人买券的价钱算收入：套餐按团购价，代金券按售价，手填的按填的数；
 * 券面比售价多的那部分是团购优惠，在应收里减掉，不算收入也不算支出；平台扣的佣金照平台账单记一笔"其他"。
 * 这里的算法不用为它改：收款上记的团购券金额本来就是团购价、售价、填的数（一张一笔，加起来一样）；
 * 结清后退了的券，退的那天收入少这一张。手续费只算扫码收的钱，不算团购券。
 *
 * 支出有四个来源：
 * 1. 固定开销（房租、工资、水电、其他）：每个月填一次，按这个月的自然天数平摊到每一天，不管当天开不开门。
 *    本月还没过完的，只算到今天；过完的月份算全月。平摊分毫不差：摊到第 d 天为止一共是 总额 × d ÷ 天数（舍掉零头），
 *    两头一减就是这几天的，每天加起来正好是整月的。
 *    - 第一个月从"第一笔收款"那天摊起，只摊剩下那些天的份（不是把整月的钱挤进剩下的天里）：开始那天之前的几天一律不算，
 *      开始那天起每天摊的跟别的日子一样。第一笔收款 = 已到账的收款里营业日最早的那一笔的营业日（startDate），
 *      跟收入是同一套营业日：收入从哪天算起，房租就从哪天摊起（凌晨收的一般算前一天）。
 *      现金、扫码、团购券都算；这一笔后来全退了也算（收到过就算开始用了）；全送掉的 0 元单没有收款，不算。
 *      每次现查，不另存（收款只增不删，最早那一笔不会变）。
 *    - 还一笔收款都没有的店：哪个月都不摊、不提醒；本月和下个月照样能先填，第一笔钱一进来就从那天摊起。
 *    - 开始用之前的月份：不摊、不提醒，也不让填（报"11月15日之前还没开始用，不用填"）。
 *      能填（能查）的月份：开始用的那个月（还没收过钱的店是本月）到下个月，最多往前 5 年。
 *    - 某个月没填（一次都没点过保存），沿用它之前最近一次填过的那个月（往前最多找 24 个月）：上个月本身也可能是沿用来的，
 *      所以取"最近一次填的"。填过、哪怕全填 0，就用自己的。沿用着的照样提醒店主确认（needFixed）。
 * 2. 零散开销（进货、冰块水果、维修、其他）：随手记一笔，记在付钱的那个营业日（biz_date：今天记的是今天，补记的是补的那一天）；
 *    另记下动手记的那个营业日（record_date），"今天记的"按它：今天补记一笔昨天的，biz_date 是昨天、record_date 是今天。
 *    库里 record_date 可空（建表时几步同时写、共用一个库，改必填会卡住还没换新代码的人），靠 addExpense 每次都写上；
 *    整改 E 之前的老数据在 053_backfill_e.sql 里补成创建那天（按创建时间往前推 6 小时的日期）。同一个操作编号只记一笔。
 *    删了不真删：记下谁几点删的，列表里划线留痕，算钱的地方只算没删的。店主谁的、哪天的都能删；
 *    记的人自己只能删自己今天动手记的；别人记的只有店主能删（能看账和提成的店长也不行）。
 * 3. 现金支出（钱从钱箱拿的）：只记在交班那边一份（核心，免费），记账不另记一份，照样读进来，按它的类别并进进货、冰块水果、
 *    维修、其他，每一笔标"现金支出"（source = cash）。"记一笔"选了"现金支出"，前端直接调交班的接口。
 *    删掉的（划线的）不算；交班后店主补记、删掉的，跟着变。能不能删照交班的规矩（BarShiftService.deleteExpense）：
 *    进行中这一班的，记的人自己或店主；交了的班的，只有店主。依赖方向只有"记账 → 交班"：交班的代码里不出现记账的任何东西。
 * 4. 支付手续费：扫码收到的钱（微信、支付宝，减掉退款）× 费率，自动算。费率没填就是 0。
 *    按本月累计取差额：某段时间（不跨月）的手续费 = F(本月 1 号到这段最后一天的扫码净额) − F(本月 1 号到这段前一天的扫码净额)，
 *    F(x) = 四舍五入(max(x, 0) × 费率)。每天加起来正好等于整月；整月（或本月到今天）不会是负的，
 *    单看某一天可能是负的（那天退得多，把前面算的手续费冲回来）。
 *
 * 结余 = 收入 − 支出。
 *
 * "一天""一个月"都按营业日算（见 BarBizDayService）：每一笔收款、退款、开销都记下了它属于哪个营业日，按这个查，
 * 不按早 6 点切时间段。"今天"是今天的营业日（有进行中的班就是这一班的营业日），"昨天"是它的前一天。
 * 记账页、老板工作台的今日支出、小结里的支出，都走同一个算法（fill）。一段时间的三个数不跨月（part）。
 * 类别的编号跟交班页的现金支出同一套，常量在核心的 BarCashExpenseDO（核心不依赖记账模块）。
 */
@Service
public class BarLedgerService {

    public static final int FIXED_RENT = 1, FIXED_SALARY = 2, FIXED_UTILITY = 3, FIXED_OTHER = 4;
    /** 每一笔开销从哪来：记账里记的零散开销、交班那边记的现金支出（钱从钱箱拿的） */
    public static final String SOURCE_LEDGER = "ledger", SOURCE_CASH = "cash";
    /** 明细里每一类的代号，界面按这个认 */
    private static final String[] FIXED_KEYS = {"", "rent", "salary", "utility", "fixedOther"};
    private static final String[] SPEND_KEYS = {"", "stock", "fresh", "repair", "other"};
    /** 单笔最多一千万元，防手滑 */
    private static final int AMOUNT_MAX = 1_000_000_000;
    /** 手续费率最高 10% */
    private static final int FEE_MAX = 1000;
    /** 补记以前的开销，最多往前 62 天 */
    private static final int BACK_DAYS = 62;
    /** 某个月没填固定开销，往前最多找几个月沿用 */
    private static final int CARRY_MONTHS = 24;
    /** 扫码的收款方式：1 微信 2 支付宝 */
    private static final Set<Integer> SCAN_METHODS = Set.of(BarPaymentDO.METHOD_WECHAT, BarPaymentDO.METHOD_ALIPAY);

    @Resource
    private BarLedgerFixedMapper fixedMapper;
    @Resource
    private BarLedgerExpenseMapper expenseMapper;
    @Resource
    private BarLedgerSettingMapper settingMapper;
    @Resource
    private BarCashExpenseMapper cashExpenseMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;

    // ========== 开始用的那天 ==========

    /**
     * 第一笔收款的营业日：已到账的收款里营业日最早的那一笔（同一天的取编号小的）。还一笔都没收过是空。
     * 等待支付、已取消的收款没有营业日，正好排除；现金、扫码、团购券都算，后来全退了也算。每次现查，不另存
     */
    public LocalDate startDate() {
        BarPaymentDO first = paymentMapper.selectOne(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED).isNotNull(BarPaymentDO::getBizDate)
                .orderByAsc(BarPaymentDO::getBizDate).orderByAsc(BarPaymentDO::getId).last("LIMIT 1"));
        return first == null ? null : first.getBizDate();
    }

    /**
     * 这个月的固定开销从第几天摊起：开始那天在这个月之前是 1，在这个月里是那天是几号；
     * 还没收过钱、或者开始那天在这个月之后，是"当月天数 + 1"（整月不摊）
     */
    private static int startDay(YearMonth month, LocalDate start) {
        int days = month.lengthOfMonth();
        if (start == null) {
            return days + 1;
        }
        YearMonth first = YearMonth.from(start);
        if (first.isBefore(month)) {
            return 1;
        }
        return first.equals(month) ? start.getDayOfMonth() : days + 1;
    }

    // ========== 固定开销 ==========

    /** 某个月自己填的固定开销。键是类别，没填的类别不在里面；这个月一次都没点过保存就是空的 */
    public Map<Integer, Integer> getFixed(YearMonth month) {
        Map<Integer, Integer> map = new TreeMap<>();
        fixedMapper.selectList(BarLedgerFixedDO::getMonth, month.toString()).forEach(f -> map.put(f.getCategory(), f.getAmount()));
        return map;
    }

    /**
     * 某个月算账用的固定开销：这个月自己填过（点过保存，哪怕全填 0）就用自己的；没填就沿用它之前最近一次填过的那个月
     * （往前最多找 24 个月，上个月本身也可能是沿用来的，所以取"最近一次填的"）；都没有是空的。
     * 填写面板带出的数也是这个（4a-6），跟沿用同一个来源
     */
    public Fixed fixedOf(YearMonth month) {
        List<BarLedgerFixedDO> rows = fixedMapper.selectList(new LambdaQueryWrapperX<BarLedgerFixedDO>()
                .ge(BarLedgerFixedDO::getMonth, month.minusMonths(CARRY_MONTHS).toString())
                .le(BarLedgerFixedDO::getMonth, month.toString())
                .orderByDesc(BarLedgerFixedDO::getMonth));
        if (rows.isEmpty()) {
            return new Fixed(Map.of(), false, null);
        }
        String latest = rows.get(0).getMonth();
        Map<Integer, Integer> amounts = new TreeMap<>();
        rows.stream().filter(r -> latest.equals(r.getMonth())).forEach(r -> amounts.put(r.getCategory(), r.getAmount()));
        YearMonth from = YearMonth.parse(latest);
        boolean filled = from.equals(month);
        return new Fixed(amounts, filled, filled ? null : from);
    }

    /**
     * 能不能填（查）这个月的固定开销：开始用的那个月（还没收过钱的店是本月）到下个月，最多往前 5 年。
     * 开始用之前的月份报"11月15日之前还没开始用，不用填"（还没收过钱的店是"本月之前……"）
     */
    public void requireFixedMonth(YearMonth month) {
        YearMonth current = currentMonth();
        if (month.isAfter(current.plusMonths(1)) || month.isBefore(current.minusYears(5))) {
            throw exception(LEDGER_MONTH_INVALID);
        }
        LocalDate start = startDate();
        YearMonth first = start == null ? current : YearMonth.from(start);
        if (month.isBefore(first)) {
            throw exception(LEDGER_MONTH_BEFORE_START, start == null ? "本月" : start.getMonthValue() + "月" + start.getDayOfMonth() + "日");
        }
    }

    /**
     * 填某个月的固定开销：四个类别一起存，没给的类别记 0。能填哪几个月见 requireFixedMonth（可以提前填下个月）。
     * 两个人同时存同一个月：后插的那一行撞上唯一索引，用加锁读查出先存的那一行（普通读看不到别人刚提交的），改成这次的数
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveFixed(YearMonth month, Map<Integer, Integer> amounts) {
        requireFixedMonth(month);
        for (int category = FIXED_RENT; category <= FIXED_OTHER; category++) {
            int amount = amounts.getOrDefault(category, 0);
            if (amount < 0 || amount > AMOUNT_MAX) {
                throw exception(LEDGER_AMOUNT_INVALID);
            }
        }
        for (int category = FIXED_RENT; category <= FIXED_OTHER; category++) {
            int amount = amounts.getOrDefault(category, 0);
            BarLedgerFixedDO row = fixedMapper.selectOne(BarLedgerFixedDO::getMonth, month.toString(), BarLedgerFixedDO::getCategory, category);
            if (row == null) {
                row = new BarLedgerFixedDO();
                row.setMonth(month.toString());
                row.setCategory(category);
                row.setAmount(amount);
                try {
                    fixedMapper.insert(row);
                    continue;
                } catch (DuplicateKeyException e) {
                    row = fixedMapper.selectOne(new LambdaQueryWrapperX<BarLedgerFixedDO>()
                            .eq(BarLedgerFixedDO::getMonth, month.toString()).eq(BarLedgerFixedDO::getCategory, category)
                            .last("FOR UPDATE"));
                    if (row == null) {
                        throw e;
                    }
                }
            }
            BarLedgerFixedDO update = new BarLedgerFixedDO();
            update.setId(row.getId());
            update.setAmount(amount);
            fixedMapper.updateById(update);
        }
    }

    // ========== 零散开销 ==========

    /**
     * 记一笔零散开销（钱不是从钱箱拿的；从钱箱拿的走交班的现金支出）。date 不填就是今天的营业日；补记以前的填那一天。
     * 动手记的那一天（record_date）每次都写上，"今天记的"按它。
     * requestId：同一个编号只记一笔（防连点、防重试）。查重比的是：谁记的、金额、类别、说明、记在哪天；
     * 一样就当是同一次，原样回那一笔的编号；不一样报"操作编号重复了"。"记在哪天"这样比：
     * 记今天的（没填 date，或者填的就是今天）只看那一笔当时也是"记今天"（记在的那天就是动手那天），不跟现在的今天比——
     * 回包丢了、营业日换了天（交了班、过了早上 6 点）再点，还是同一次，不会被当成"重复了"、再点一下又多记一笔；
     * 补记以前的，比记在的那一天。先查一遍；两个同时来、插第二个撞上唯一索引时，
     * 用加锁读查出先插的那一笔（普通读可能看不到别人刚提交的）
     */
    public Long addExpense(Integer amount, Integer category, String note, LocalDate date, String requestId) {
        if (amount == null || amount <= 0 || amount > AMOUNT_MAX) {
            throw exception(LEDGER_AMOUNT_INVALID);
        }
        if (category == null || category < CATEGORY_STOCK || category > CATEGORY_OTHER) {
            throw exception(LEDGER_CATEGORY_INVALID);
        }
        LocalDate today = bizDayService.today();
        LocalDate bizDate = today;
        LocalDateTime spentAt = LocalDateTime.now();
        // 补记以前的那一天；记今天的是空（查重时不跟现在的今天比，见上面）
        LocalDate backDate = null;
        if (date != null && !date.equals(today)) {
            if (date.isAfter(today) || date.isBefore(today.minusDays(BACK_DAYS))) {
                throw exception(LEDGER_DATE_INVALID);
            }
            // 补记的，记成那天中午
            bizDate = date;
            spentAt = date.atTime(12, 0);
            backDate = date;
        }
        String text = StrUtil.blankToDefault(StrUtil.trim(note), null);
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (rid != null) {
            BarLedgerExpenseDO done = expenseMapper.selectOne(BarLedgerExpenseDO::getRequestId, rid);
            if (done != null) {
                return sameOrReused(done, userId, amount, category, text, backDate);
            }
        }
        BarLedgerExpenseDO row = new BarLedgerExpenseDO();
        row.setAmount(amount);
        row.setCategory(category);
        row.setNote(text);
        row.setSpentAt(spentAt);
        row.setBizDate(bizDate);
        row.setSpentBy(userId);
        row.setRecordDate(today);
        row.setRequestId(rid);
        try {
            expenseMapper.insert(row);
            return row.getId();
        } catch (DuplicateKeyException e) {
            if (rid == null) {
                throw e;
            }
            BarLedgerExpenseDO done = expenseMapper.selectOne(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                    .eq(BarLedgerExpenseDO::getRequestId, rid).last("FOR SHARE"));
            if (done == null) {
                throw e;
            }
            return sameOrReused(done, userId, amount, category, text, backDate);
        }
    }

    /**
     * 操作编号用过了：同一个人、同样的金额类别说明、记在同一天，就是同一次，回那一笔的编号；不一样报"操作编号重复了"。
     * backDate：这次补记的是哪一天；记今天的是空，这时只看那一笔当时也是记今天的（记在的那天 = 动手那天），不管现在是哪天
     */
    private static Long sameOrReused(BarLedgerExpenseDO done, Long userId, int amount, int category, String note, LocalDate backDate) {
        boolean sameDay = backDate == null ? Objects.equals(bizDateOf(done), recordDateOf(done))
                : Objects.equals(bizDateOf(done), backDate);
        boolean same = Objects.equals(done.getSpentBy(), userId) && Objects.equals(done.getAmount(), amount)
                && Objects.equals(done.getCategory(), category) && Objects.equals(done.getNote(), note)
                && sameDay;
        if (!same) {
            throw exception(REQUEST_ID_REUSED);
        }
        return done.getId();
    }

    /**
     * 删一笔零散开销。不真删：记下谁几点删的，列表里划线，不算钱。
     * 店主谁的、哪天的都能删；记的人自己只能删自己今天动手记的（补记成昨天的那笔，今天记的也能删）；别人记的只有店主能删。
     * 两个人同时删同一笔：只改"还没删的"那一行，后一个改到 0 行，报"这笔已经删过了"，不会把前一个的删除人盖掉
     */
    public void deleteExpense(Long id) {
        BarLedgerExpenseDO row = id == null ? null : expenseMapper.selectById(id);
        if (row == null) {
            throw exception(LEDGER_EXPENSE_NOT_EXISTS);
        }
        if (row.getRemovedAt() != null) {
            throw exception(LEDGER_EXPENSE_REMOVED);
        }
        if (!canDelete(row, viewer())) {
            throw exception(LEDGER_EXPENSE_NOT_YOURS);
        }
        int rows = expenseMapper.update(null, new LambdaUpdateWrapper<BarLedgerExpenseDO>()
                .eq(BarLedgerExpenseDO::getId, id).isNull(BarLedgerExpenseDO::getRemovedAt)
                .set(BarLedgerExpenseDO::getRemovedBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarLedgerExpenseDO::getRemovedAt, LocalDateTime.now()));
        if (rows == 0) {
            throw exception(LEDGER_EXPENSE_REMOVED);
        }
    }

    /**
     * 我今天（今天的营业日）动手记的：零散开销（按动手那天 record_date，补记成昨天的也在里面）加上我今天记的现金支出
     * （不是店主的人只能记进进行中这一班，营业日就是今天）。删掉的也列（划线），带上能不能删。晚记的在前
     */
    public List<Entry> getMineToday() {
        Viewer v = viewer();
        List<Entry> list = new ArrayList<>();
        expenseMapper.selectList(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                        .eq(BarLedgerExpenseDO::getSpentBy, v.userId()).eq(BarLedgerExpenseDO::getRecordDate, v.today()))
                .forEach(e -> list.add(entryOf(e, v)));
        cashExpenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                        .eq(BarCashExpenseDO::getSpentBy, v.userId()).eq(BarCashExpenseDO::getBizDate, v.today()))
                .forEach(c -> list.add(entryOf(c, v)));
        list.sort(Comparator.comparing(Entry::getRecordedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::getSpentAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::getSource)
                .thenComparing(Entry::getId, Comparator.reverseOrder()));
        return list;
    }

    /**
     * 某个月（营业日）的每一笔开销：零散开销，加上现金支出（按类别并，标 source = cash）。删掉的也列（划线），
     * 带上谁几点删的、我能不能删。晚的在前（按花钱的时间；同一秒里记的，后记的在前，保证每次排出来都一样）
     */
    public List<Entry> getEntries(YearMonth month) {
        DateRange range = BarBizDayService.monthRange(month);
        Viewer v = viewer();
        List<Entry> list = new ArrayList<>();
        expenseMapper.selectList(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                        .ge(BarLedgerExpenseDO::getBizDate, range.from()).le(BarLedgerExpenseDO::getBizDate, range.to()))
                .forEach(e -> list.add(entryOf(e, v)));
        cashExpenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                        .ge(BarCashExpenseDO::getBizDate, range.from()).le(BarCashExpenseDO::getBizDate, range.to()))
                .forEach(c -> list.add(entryOf(c, v)));
        list.sort(Comparator.comparing(Entry::getSpentAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::getRecordedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::getSource)
                .thenComparing(Entry::getId, Comparator.reverseOrder()));
        return list;
    }

    /** 看列表的人：权限、是谁、今天是哪个营业日、进行中那一班的编号（算"能不能删"用） */
    private record Viewer(BarPermService.Perms perms, Long userId, LocalDate today, Long openShiftId) {
    }

    private Viewer viewer() {
        BarShiftDO open = shiftService.getOpen();
        return new Viewer(permService.current(), SecurityFrameworkUtils.getLoginUserId(), bizDayService.today(),
                open == null ? null : open.getId());
    }

    /** 零散开销：店主都能删；记的人自己只能删今天动手记的；删掉的、平台进店只能看的都不能删 */
    private static boolean canDelete(BarLedgerExpenseDO e, Viewer v) {
        if (e.getRemovedAt() != null || v.perms().isReadOnly()) {
            return false;
        }
        return v.perms().isOwner() || (Objects.equals(e.getSpentBy(), v.userId()) && v.today().equals(recordDateOf(e)));
    }

    /** 现金支出照交班的规矩：进行中这一班的，记的人自己或店主；交了的班的，只有店主 */
    private static boolean canDelete(BarCashExpenseDO c, Viewer v) {
        if (c.getRemovedAt() != null || v.perms().isReadOnly()) {
            return false;
        }
        return v.perms().isOwner()
                || (v.openShiftId() != null && v.openShiftId().equals(c.getShiftId()) && Objects.equals(c.getSpentBy(), v.userId()));
    }

    private static Entry entryOf(BarLedgerExpenseDO e, Viewer v) {
        Entry entry = new Entry();
        entry.setId(e.getId());
        entry.setSource(SOURCE_LEDGER);
        entry.setCategory(categoryOf(e.getCategory()));
        entry.setAmount(e.getAmount());
        entry.setNote(e.getNote());
        entry.setBizDate(bizDateOf(e));
        entry.setSpentAt(e.getSpentAt());
        entry.setSpentBy(e.getSpentBy());
        entry.setRemovedBy(e.getRemovedBy());
        entry.setRemovedAt(e.getRemovedAt());
        entry.setRecordedAt(e.getCreateTime());
        entry.setCanDelete(canDelete(e, v));
        return entry;
    }

    private static Entry entryOf(BarCashExpenseDO c, Viewer v) {
        Entry entry = new Entry();
        entry.setId(c.getId());
        entry.setSource(SOURCE_CASH);
        entry.setCategory(categoryOf(c.getCategory()));
        entry.setAmount(c.getAmount());
        entry.setNote(c.getNote());
        entry.setBizDate(c.getBizDate() != null ? c.getBizDate() : BarBizDayService.naturalDate(c.getSpentAt()));
        entry.setSpentAt(c.getSpentAt());
        entry.setSpentBy(c.getSpentBy());
        entry.setRemovedBy(c.getRemovedBy());
        entry.setRemovedAt(c.getRemovedAt());
        entry.setRecordedAt(c.getCreateTime());
        entry.setCanDelete(canDelete(c, v));
        return entry;
    }

    // ========== 三个数 ==========

    /**
     * 某个月的账：收入、支出、结余，支出按类别拆开。是本月的话，还带上今天这一天的三个数。
     * 第一个月从开始那天摊起；没填的月份沿用最近一次填的；开始用之前的月份不摊、不提醒
     */
    public Summary summary(YearMonth month) {
        LocalDate today = bizDayService.today();
        YearMonth current = YearMonth.from(today);
        if (month.isAfter(current) || month.isBefore(current.minusYears(5))) {
            throw exception(LEDGER_MONTH_INVALID);
        }
        boolean isCurrent = month.equals(current);
        int days = month.lengthOfMonth();
        // 本月只算到今天（含今天）；过完的月份算全月
        int lastDay = isCurrent ? today.getDayOfMonth() : days;
        LocalDate start = startDate();
        int startDay = startDay(month, start);
        boolean beforeStart = start == null || month.isBefore(YearMonth.from(start));
        Fixed fixed = fixedOf(month);
        int feeBp = feeRateBp();

        Summary s = new Summary();
        s.setMonth(month.toString());
        s.setCurrent(isCurrent);
        s.setDays(days);
        s.setDaysCounted(Math.max(0, lastDay - startDay + 1));
        s.setFixedFilled(fixed.filled());
        s.setFixedFrom(fixed.from() == null ? null : fixed.from().toString());
        s.setStartDate(start == null ? null : start.toString());
        s.setFirstMonth(start != null && YearMonth.from(start).equals(month));
        s.setBeforeStart(beforeStart);
        // 这个月没自己填、不早于开始用的那个月（还没收过钱的店不提醒）；不晚于本月（上面已经拦了）
        s.setNeedFixed(!fixed.filled() && !beforeStart);
        s.setFeeRateBp(feeBp);
        fill(s, new DateRange(month.atDay(1), month.atDay(lastDay)), fixed.amounts(), days, startDay, feeBp);
        if (isCurrent) {
            Part todayPart = new Part();
            fill(todayPart, BarBizDayService.day(today), fixed.amounts(), days, startDay, feeBp);
            s.setToday(todayPart);
        }
        return s;
    }

    /**
     * 一段营业日（两头都含，不能跨月）的三个数：收入、支出、结余，支出按类别拆开，带上其中摊的固定开销。
     * 跟记账页同一个算法（第一个月从开始那天摊、沿用、手续费按本月累计取差额）。
     * 这个月 1 号到某一天，就是记账页"本月"到那一天的数（小结的本月累计用）
     */
    public Part part(DateRange range) {
        YearMonth month = YearMonth.from(range.from());
        if (!YearMonth.from(range.to()).equals(month)) {
            throw new IllegalArgumentException("记账的一段营业日不能跨月：" + range.from() + " 到 " + range.to());
        }
        Part part = new Part();
        fill(part, range, fixedOf(month).amounts(), month.lengthOfMonth(), startDay(month, startDate()), feeRateBp());
        return part;
    }

    /** 某一个营业日这一天的三个数（给每日小结用） */
    public Part day(LocalDate date) {
        return part(BarBizDayService.day(date));
    }

    /** v1.7.0 #7：区间分摊固定开销与扫码手续费结果（分） */
    public record FixedFeeRange(long fixedExpense, long feeExpense) {
    }

    /**
     * v1.7.0 #7：计算任意营业日区间（支持跨月）内分摊的固定开销与支付手续费（分），
     * 严格复用与 {@link #fill} 完全一致的首笔收款起摊（startDate）、24 月沿用与月内累计手续费差额口径，0 分尾差。
     */
    public FixedFeeRange fixedAndFeeForRange(DateRange range) {
        if (range == null || range.from() == null || range.to() == null || range.from().isAfter(range.to())) {
            return new FixedFeeRange(0L, 0L);
        }
        LocalDate start = startDate();
        int feeBp = feeRateBp();
        // Helium P2-6：单次批量查出 [fromMonth - CARRY_MONTHS, toMonth] 全部固定开销行，在内存中按月沿用（消除 13 月循环 N 次查询）
        YearMonth firstYm = YearMonth.from(range.from());
        YearMonth lastYm = YearMonth.from(range.to());
        NavigableMap<YearMonth, Map<Integer, Integer>> fixedByMonth = new TreeMap<>();
        if (start != null && !YearMonth.from(start).isAfter(lastYm)) {
            List<BarLedgerFixedDO> allFixed = fixedMapper.selectList(new LambdaQueryWrapperX<BarLedgerFixedDO>()
                    .ge(BarLedgerFixedDO::getMonth, firstYm.minusMonths(CARRY_MONTHS).toString())
                    .le(BarLedgerFixedDO::getMonth, lastYm.toString()));
            for (BarLedgerFixedDO r : allFixed) {
                if (r.getMonth() == null) continue;
                try {
                    YearMonth m = YearMonth.parse(r.getMonth());
                    fixedByMonth.computeIfAbsent(m, k -> new TreeMap<>()).put(r.getCategory(), r.getAmount());
                } catch (DateTimeParseException ignored) {
                }
            }
        }
        long fixedTotal = 0L;
        long feeTotal = 0L;
        for (LocalDate d = range.from(); !d.isAfter(range.to()); ) {
            YearMonth ym = YearMonth.from(d);
            LocalDate end = d.withDayOfMonth(d.lengthOfMonth());
            if (end.isAfter(range.to())) {
                end = range.to();
            }
            int days = ym.lengthOfMonth();
            int sDay = startDay(ym, start);
            int dayFrom = d.getDayOfMonth() - 1;
            int dayTo = end.getDayOfMonth();
            int effFrom = Math.max(dayFrom, sDay - 1);
            int effTo = Math.max(dayTo, effFrom);
            if (effTo > effFrom && !fixedByMonth.isEmpty()) {
                Map.Entry<YearMonth, Map<Integer, Integer>> floorEntry = fixedByMonth.floorEntry(ym);
                if (floorEntry != null && !floorEntry.getKey().isBefore(ym.minusMonths(CARRY_MONTHS))) {
                    Map<Integer, Integer> fixed = floorEntry.getValue();
                    for (int c = FIXED_RENT; c <= FIXED_OTHER; c++) {
                        long total = fixed.getOrDefault(c, 0);
                        fixedTotal += total * effTo / days - total * effFrom / days;
                    }
                }
            }
            if (feeBp > 0) {
                LocalDate monthStart = d.withDayOfMonth(1);
                long before = d.equals(monthStart) ? 0L : scanNet(new DateRange(monthStart, d.minusDays(1)));
                long spanScan = scanNet(new DateRange(d, end));
                feeTotal += (long) feeOf(before + spanScan, feeBp) - feeOf(before, feeBp);
            }
            d = end.plusDays(1);
        }
        return new FixedFeeRange(fixedTotal, feeTotal);
    }

    /**
     * v1.7.0 #7：读取指定营业日所在月份当前配置的固定开销日均参考额（分/天），用于营业报表今日态原地编辑固定日摊的表单回显。
     */
    public long fixedDailyRateFen(LocalDate refDate) {
        YearMonth ym = YearMonth.from(refDate != null ? refDate : bizDayService.today());
        Map<Integer, Integer> fixed = fixedOf(ym).amounts();
        long monthTotal = 0L;
        for (int c = FIXED_RENT; c <= FIXED_OTHER; c++) {
            monthTotal += fixed.getOrDefault(c, 0);
        }
        if (monthTotal <= 0L) {
            return 0L;
        }
        return Math.round((double) monthTotal / ym.lengthOfMonth());
    }

    /**
     * 一段营业日里零散开销和现金支出，每一类一共多少（不含固定开销和手续费，删掉的不算）。键是类别的代号：stock、fresh、repair、other。
     * 现金支出按它的类别并进来，没有单独的"现金支出"一类（钱箱买的冰块算进"冰块水果"）
     */
    public Map<String, Integer> spending(DateRange range) {
        Map<String, Integer> map = new HashMap<>();
        expenses(range).forEach(e -> map.merge(keyOf(e.getCategory()), e.getAmount(), Integer::sum));
        cashExpenses(range).forEach(c -> map.merge(keyOf(c.getCategory()), c.getAmount(), Integer::sum));
        return map;
    }

    /**
     * 记账从哪天开始：最早一笔没删的零散开销或现金支出记在哪个营业日。还没记过是空。
     * 只填过房租工资不算（小结"跟平时比"按它算记了几天账）
     */
    public LocalDate firstSpendDate() {
        BarLedgerExpenseDO e = expenseMapper.selectOne(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                .isNull(BarLedgerExpenseDO::getRemovedAt).isNotNull(BarLedgerExpenseDO::getBizDate)
                .orderByAsc(BarLedgerExpenseDO::getBizDate).last("LIMIT 1"));
        BarCashExpenseDO c = cashExpenseMapper.selectOne(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .isNull(BarCashExpenseDO::getRemovedAt).isNotNull(BarCashExpenseDO::getBizDate)
                .orderByAsc(BarCashExpenseDO::getBizDate).last("LIMIT 1"));
        LocalDate a = e == null ? null : e.getBizDate();
        LocalDate b = c == null ? null : c.getBizDate();
        if (a == null || b == null) {
            return a != null ? a : b;
        }
        return a.isBefore(b) ? a : b;
    }

    /**
     * 算一段营业日（不跨月）的三个数。
     * 固定开销：这段是这个月的第 dayFrom+1 天到第 dayTo 天，摊到第 d 天为止一共是 总额 × d ÷ 天数（舍掉零头），两头一减就是这几天的；
     * 开始那天（startDay）之前的部分一律不算：effFrom = max(dayFrom, startDay − 1)，effTo = max(dayTo, effFrom)。
     * 零散开销和现金支出按类别并，删掉的不算。手续费按本月累计取差额（见类开头）
     */
    private void fill(Part part, DateRange range, Map<Integer, Integer> fixed, int days, int startDay, int feeBp) {
        List<Category> categories = new ArrayList<>();
        int dayFrom = range.from().getDayOfMonth() - 1;
        int dayTo = range.to().getDayOfMonth();
        int effFrom = Math.max(dayFrom, startDay - 1);
        int effTo = Math.max(dayTo, effFrom);
        int fixedSum = 0;
        for (int c = FIXED_RENT; c <= FIXED_OTHER; c++) {
            long total = fixed.getOrDefault(c, 0);
            int amount = (int) (total * effTo / days - total * effFrom / days);
            fixedSum += amount;
            categories.add(category(FIXED_KEYS[c], "fixed", amount, 0));
        }
        int[] sum = new int[CATEGORY_OTHER + 1];
        int[] count = new int[CATEGORY_OTHER + 1];
        for (BarLedgerExpenseDO e : expenses(range)) {
            int c = categoryOf(e.getCategory());
            sum[c] += e.getAmount();
            count[c]++;
        }
        for (BarCashExpenseDO e : cashExpenses(range)) {
            int c = categoryOf(e.getCategory());
            sum[c] += e.getAmount();
            count[c]++;
        }
        for (int c = CATEGORY_STOCK; c <= CATEGORY_OTHER; c++) {
            categories.add(category(SPEND_KEYS[c], "manual", sum[c], count[c]));
        }
        Map<Integer, Integer> byMethod = statsService.receivedByMethod(range);
        long scan = 0;
        int income = 0;
        for (Map.Entry<Integer, Integer> e : byMethod.entrySet()) {
            // 0.6.10 账本口径与老板看板拉齐：会员卡扣卡（含赠金）单列，不算进真金落袋收入虚增净结余
            if (!Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_MEMBER).equals(e.getKey())) {
                income += e.getValue();
            }
            if (SCAN_METHODS.contains(e.getKey())) {
                scan += e.getValue();
            }
        }
        // 手续费：本月 1 号到这段最后一天的累计，减去本月 1 号到这段前一天的累计（费率是 0 就不用查）
        int fee = 0;
        if (feeBp > 0) {
            LocalDate monthStart = range.from().withDayOfMonth(1);
            long before = range.from().equals(monthStart) ? 0 : scanNet(new DateRange(monthStart, range.from().minusDays(1)));
            fee = feeOf(before + scan, feeBp) - feeOf(before, feeBp);
        }
        categories.add(category("fee", "auto", fee, 0));

        int expense = categories.stream().mapToInt(Category::getAmount).sum();
        // 没花钱的类别不列；花得多的在前（某一天的手续费可能是负的，排最后）
        categories.removeIf(c -> c.getAmount() == 0);
        categories.sort(Comparator.comparingInt(Category::getAmount).reversed());
        part.setIncome(income);
        part.setExpense(expense);
        part.setBalance(income - expense);
        part.setFixed(fixedSum);
        part.setCategories(categories);
    }

    /** 一段营业日里扫码（微信、支付宝）的实收：收到的 − 退掉的 */
    private long scanNet(DateRange range) {
        long scan = 0;
        for (Map.Entry<Integer, Integer> e : statsService.receivedByMethod(range).entrySet()) {
            if (SCAN_METHODS.contains(e.getKey())) {
                scan += e.getValue();
            }
        }
        return scan;
    }

    /** 累计到某一天的手续费：扫码净额不到 0 按 0，乘费率，四舍五入到分 */
    private static int feeOf(long scan, int feeBp) {
        return (int) ((Math.max(scan, 0) * feeBp + 5000) / 10000);
    }

    private static Category category(String key, String kind, int amount, int count) {
        Category c = new Category();
        c.setKey(key);
        c.setKind(kind);
        c.setAmount(amount);
        c.setCount(count);
        return c;
    }

    /** 一段营业日里（两头都含）随手记的开销，删掉的不算 */
    private List<BarLedgerExpenseDO> expenses(DateRange range) {
        return expenseMapper.selectList(new LambdaQueryWrapperX<BarLedgerExpenseDO>()
                .ge(BarLedgerExpenseDO::getBizDate, range.from()).le(BarLedgerExpenseDO::getBizDate, range.to())
                .isNull(BarLedgerExpenseDO::getRemovedAt));
    }

    /** 一段营业日里（两头都含）交班那边记的现金支出，删掉的不算 */
    private List<BarCashExpenseDO> cashExpenses(DateRange range) {
        return cashExpenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .ge(BarCashExpenseDO::getBizDate, range.from()).le(BarCashExpenseDO::getBizDate, range.to())
                .isNull(BarCashExpenseDO::getRemovedAt));
    }

    /** 一笔零散开销记在哪个营业日。补老数据之前的老数据没有，按它花钱的那一刻算 */
    private static LocalDate bizDateOf(BarLedgerExpenseDO row) {
        return row.getBizDate() != null ? row.getBizDate() : BarBizDayService.naturalDate(row.getSpentAt());
    }

    /** 一笔零散开销是哪个营业日动手记的。整改 E 之前的老数据还没补（sql/bar/053_backfill_e.sql）时，按创建那一刻算（跟 053 补的一样） */
    private static LocalDate recordDateOf(BarLedgerExpenseDO row) {
        if (row.getRecordDate() != null) {
            return row.getRecordDate();
        }
        return row.getCreateTime() != null ? BarBizDayService.naturalDate(row.getCreateTime()) : bizDateOf(row);
    }

    /** 类别编号，不认得的（不该有）算"其他" */
    private static int categoryOf(Integer category) {
        return category != null && category >= CATEGORY_STOCK && category <= CATEGORY_OTHER ? category : CATEGORY_OTHER;
    }

    /** 零散开销、现金支出类别的代号：stock 进货、fresh 冰块水果、repair 维修、other 其他 */
    public static String keyOf(Integer category) {
        return SPEND_KEYS[categoryOf(category)];
    }

    // ========== 手续费率 ==========

    public int feeRateBp() {
        BarLedgerSettingDO setting = settingMapper.selectOne(new LambdaQueryWrapperX<BarLedgerSettingDO>().last("LIMIT 1"));
        return setting == null || setting.getFeeRateBp() == null ? 0 : setting.getFeeRateBp();
    }

    /** 平台给某一家店填手续费率 */
    public void setFeeRate(Long tenantId, Integer feeRateBp) {
        if (feeRateBp == null || feeRateBp < 0 || feeRateBp > FEE_MAX) {
            throw exception(LEDGER_FEE_INVALID);
        }
        TenantUtils.execute(tenantId, () -> {
            BarLedgerSettingDO setting = settingMapper.selectOne(new LambdaQueryWrapperX<BarLedgerSettingDO>().last("LIMIT 1"));
            if (setting == null) {
                setting = new BarLedgerSettingDO();
                setting.setFeeRateBp(feeRateBp);
                try {
                    settingMapper.insert(setting);
                    return;
                } catch (DuplicateKeyException e) {
                    setting = settingMapper.selectOne(new LambdaQueryWrapperX<BarLedgerSettingDO>().last("LIMIT 1"));
                }
            }
            BarLedgerSettingDO update = new BarLedgerSettingDO();
            update.setId(setting.getId());
            update.setFeeRateBp(feeRateBp);
            settingMapper.updateById(update);
        });
    }

    /** 现在是哪个月：今天的营业日在哪个月（有进行中的班，就是这一班的营业日所在的月） */
    public YearMonth currentMonth() {
        return bizDayService.currentMonth();
    }

    /** 月份写成 2026-11 这样；不填就是现在这个月 */
    public YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return currentMonth();
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw exception(LEDGER_MONTH_INVALID);
        }
    }

    /**
     * 某个月算账用的固定开销。amounts：键是类别（1 房租 2 工资 3 水电 4 其他固定），没有的类别是 0；
     * filled：这个月自己填过（点过保存，哪怕全填 0）；from：没填、正沿用的是哪个月（自己填了、或者没得沿用是空）
     */
    public record Fixed(Map<Integer, Integer> amounts, boolean filled, YearMonth from) {
    }

    /** 一段时间的三个数。金额单位都是分 */
    @Data
    public static class Part {
        private int income;
        private int expense;
        private int balance;
        /** 其中摊到这段时间的固定开销（房租、工资、水电、其他固定）。老板工作台"今日结余"下面写"含固定开销 ¥2,200" */
        private int fixed;
        /** 支出按类别拆开，花得多的在前；没花钱的类别不列 */
        private List<Category> categories;
    }

    @Data
    @lombok.EqualsAndHashCode(callSuper = true)
    public static class Summary extends Part {
        /** 哪个月，形如 2026-11 */
        private String month;
        /** 是不是本月 */
        private boolean current;
        /** 这个月一共几天 */
        private int days;
        /**
         * 固定开销实际摊了几天：本月是摊到今天为止，过完的月份是一共摊了几天；第一个月从开始那天数起
         * （"固定开销 15 日起摊 · 已摊 16 天"）；开始用之前的月份是 0
         */
        private int daysCounted;
        /** 这个月自己填过固定开销没有（点过保存，哪怕全填 0） */
        private boolean fixedFilled;
        /** 这个月没填、正沿用以前的：沿用的是哪个月，形如 2026-10（"暂按 10 月的数算"）。自己填了、或者没得沿用是空 */
        private String fixedFrom;
        /** 第一笔收款的营业日，形如 2026-11-15：固定开销从这天摊起。还没收过钱是空 */
        private String startDate;
        /** 这个月就是开始用的那个月：从 startDate 那天摊起，前面的日子不算 */
        private boolean firstMonth;
        /** 这个月在开始用之前（还没收过钱的店，哪个月都是）：不算固定开销、不提醒、不能填 */
        private boolean beforeStart;
        /** 要提醒填固定开销：这个月没自己填（沿用着的也提醒）、不早于开始用的那个月、不晚于本月。界面上只给店主看 */
        private boolean needFixed;
        /** 扫码收款的手续费率，万分之几 */
        private int feeRateBp;
        /** 今天这一天的三个数。不是本月就是空 */
        private Part today;
    }

    @Data
    public static class Category {
        /** rent 房租、salary 工资、utility 水电、fixedOther 其他固定、stock 进货、fresh 冰块水果、repair 维修、other 其他、fee 手续费 */
        private String key;
        /** fixed 固定的、manual 随手记的（零散开销和现金支出）、auto 自动算进来的（手续费） */
        private String kind;
        private int amount;
        /** 几笔（零散开销加现金支出，删掉的不算）。固定的和手续费没有笔数，是 0 */
        private int count;
    }

    /** 一笔开销：零散开销或现金支出（两张表，编号会重，靠 source 分） */
    @Data
    public static class Entry {
        /** 编号：零散开销是记账这边的，现金支出是交班那边的 */
        private Long id;
        /** ledger 零散开销、cash 现金支出 */
        private String source;
        /** 类别：1 进货 2 冰块水果 3 维修 4 其他 */
        private int category;
        private int amount;
        private String note;
        /** 记在哪个营业日（补记昨天的就是昨天） */
        private LocalDate bizDate;
        private LocalDateTime spentAt;
        private Long spentBy;
        /** 谁、几点删的。没删的是空 */
        private Long removedBy;
        private LocalDateTime removedAt;
        /** 什么时候动手记的（"今天记的"按它排） */
        private LocalDateTime recordedAt;
        /** 我能不能删（照上面的规矩算好的） */
        private boolean canDelete;
    }

}
