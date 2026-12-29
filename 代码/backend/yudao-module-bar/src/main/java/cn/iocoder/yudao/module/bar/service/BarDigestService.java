package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.DIGEST_DATE_INVALID;

/**
 * 每日经营小结（增值模块）：把一天的数写成几句大白话。只读，不存东西。
 *
 * 现在这几句话是程序照着数拼出来的，一个字都不编；以后接上大模型，也只让它把这些数说得更顺，数还是程序算。
 * 每个数都调别处的同一个方法，这里不另算一遍，所以跟工作台、交班单、记账、业绩对得上：
 *
 * 写哪几句（最多七句，按这个先后）：
 * 1. 收了多少、结了几单、平均一单多少：实收是 BarStatsService.received；单数 = 结清记录 − 反结账记录（BarSettleService.listByDates）。
 *    跟上周同一个营业日比：看今天时只比到这个钟点，拿上周那天、到账时间早于"现在 − 7 天"的钱比（跟老板工作台"较上周"
 *    同一个算法 BarStatsService.receivedBefore），写"比上周同一天这个时候多 12%"，不然拿半天比一整天不公平；
 *    看以前的日子整天比整天，写"比上周同一天多 12%"。上周那天没收入、或者一样多，就不比。
 *    实收不大于 0 不写平均一单；实收是负数（这一天退前些天的钱比收的还多）也不跟上周比，只写"收了 −1,432.49 元，结了 1 单"
 *    （收尾时改：负数的平均一单、"少 14175%"都没有意义；老板工作台的"较上周"同样不比）。金额是负数时一律写减号"−"（跟商家端一样，不是短横）。
 * 2. 花了多少（其中摊到这一天的房租工资水电）、这一天剩还是亏；后面接这个月 1 号到这一天的累计结余，
 *    写明"单看一天不准，以月累计为准"（房租按天摊、进货一次记一大笔，单看一天常常是亏的）。看今天写"本月累计"，
 *    看以前的日子写"当月累计"（看 10 月 31 日说的是 10 月，看 11 月 10 日说的是 1 到 10 日）。
 *    累计跟这一天的支出、结余一模一样时（每月 1 号；这个月前面的日子既没收入也没开销，比如刚开始用的第一天）不接这半句：
 *    同一个数一屏只说一次（06 第 1.5 节），"以月累计为准"也说不通。monthBalance 照填。
 *    几个数都是 BarLedgerService.part，跟记账页同一个算法：第一个月从第一笔收款那天摊、没填的月份沿用最近一次填的、
 *    手续费按本月累计取差额；本月累计就是记账页"本月"到这一天的结余。
 *    店里开通了记账、而且看的人有"看账和提成"才有。
 * 3. 哪一类开销比平时高（同第 2 句的条件）：零散开销和现金支出按类别（BarLedgerService.spending），现金支出并在它的类别里，
 *    没有单独的"现金支出"一类（钱箱买的冰块算"冰块水果"一起比）。这一天花的比"平时一天"高出两倍以上、而且超过 100 元，
 *    挑最高的那一类说。"平时一天" = 这一天之前 30 天里这一类一共花的 ÷ 天数：从记账开始那天（BarLedgerService.firstSpendDate：
 *    最早一笔没删的零散开销或现金支出记在哪天，只填过房租工资不算）起算，不满 30 天按实际天数，写"近 10 天平均每天 30 元"。
 *    记账满一个星期才比（之前没有"平时"可言）。删掉的开销不算。
 * 4. 出了多少份、哪款最多、全店送了几份（开通了出品数量统计才有）：BarOutputService.board，送的份数含按预设优惠送的。
 * 5. 谁卖得最多（"每人卖了多少"收进了业绩和提成模块：开通了、而且有两个人以上有业绩才写）：BarStatsService.performance。
 *    0 号"客人自助"（客人自己扫码点的）不是一个人，不参加比。
 * 6. 让了多少、送了退了多少（有才写），一句话：
 *    - 让利：几样是打折、减免、抹零（BarStatsService.discounts 的三样）和优惠：预设优惠打折满减让的钱、加上按优惠送的酒的原价
 *      （BarStatsService.promoUsage 各条的合计，跟老板工作台、交班单上"优惠"那一格同一个数；discounts 里另有的"预设优惠"
 *      那一项就不再加，免得算两遍）。交班单那四格是结清记正、反结账记负相加的。
 *      句子里四样各自分开（用户 2026-12-01 定的"分开写"）：这一天结清给的（结清记录）、反结账冲回的（反结账记录）分开数，
 *      同一样两边都有也不相抵。这一天给了的几样写"{用顿号连起来}共 X 元"（X 是这几样之和），只有一样时写"{那一样} X 元"；
 *      冲回的几样另起一个分句"反结账冲回{那一样} Y 元"（几样时"……共 Y 元"），比如"打折 6.80 元，反结账冲回打折 13.60 元"。
 *      四样正负相加记在 offAmount（等于交班单四格之和，跟以前一样）。
 *      "优惠"拆成两部分看（收尾时改）：结清记录里的打折满减（给的、冲回的分开），和按优惠送的酒（送了又退的冲掉，就是 promoUsage
 *      里赠送记录那部分）。后者是负的（送在前一天、退在这一天）跟手动赠送一样不写，那杯已经算在退单里，也不说成反结账冲回；
 *      是正的算进这一天给的"优惠"。
 *    - 团购优惠（券面和售价差的那部分）：结清记录的 groupon_off，跟交班单"团购优惠"那一格同一个口径。单独写，不并进让利的合计
 *      （卖券时就定好的价，不是店里人给出去的优惠，交班单上也是单独一格）：这一天结清给的写"团购优惠 X 元"，
 *      被反结账冲回的另写"反结账冲回团购优惠 Y 元"（用户 2026-12-01 定的也写），两边不相抵；grouponOff 是两边相减（跟交班单一样）。
 *    - 赠送、退单、退款：BarStatsService.losses，跟老板工作台、交班单同一个算法：赠送只算手动送的、扣掉送了又退的（那杯算退单），
 *      按优惠送的算在上面的"优惠"里；退单全算；退款结清前后都算。赠送是负的（送在前一天、退在这一天，那杯在退单里）不写。
 *    例："打折、抹零共 362 元，团购优惠 42 元，赠送 68 元，退款 20 元。""打折 6.80 元，反结账冲回打折 13.60 元。"
 *    "团购优惠 42 元，反结账冲回团购优惠 42 元。"
 * 7. 还有几单没结，一共还差多少：跟交班单的"未结"同一个口径（BarShiftService.unpaidNow：还差大于 0 的进行中的单，
 *    反结账中的也算一单；刚开台、没点酒的不算）。数的是单不是桌（收尾时从"桌"改成"单"，跟交班单一样）：
 *    反结账中、已经清了台的旧单，跟同一张桌上的新单是两单。
 *    - 看今天、还开着班：现算，"还有 2 单没结，共 380 元。"
 *    - 关了店的日子（今天已经交完班、现在没班，或者以前的日子）：取那个营业日最后交的那一班，交班单里存下的未结几单、还差多少，
 *      写"关店时还有 2 单没结，共 380 元。"之后这几单结了这句也不变（按交班时存下的）。那天没交过班就不写。
 *    还差多少是 0（只剩反结账中、不差钱的单）时不写"共 0 元"。
 *
 * 看小结要"看营业数"（门在 BarDigestController）；账的那两句只给"看账和提成"的人，没有的人支出、结余、本月累计三个数也是空，
 * 只有开销的那一天对他来说就是"没有营业记录"。所以同一天的小结，能看账和不能看账的人看到的不一样：
 * 以后接大模型、要把生成的文字存下来时，要么存两份，要么账的那两句单独存。
 * 这里只读模块"开没开通"的开关（BarModuleService.isOn），不调业绩模块的代码。
 *
 * 一天按营业日算（见 BarBizDayService）：收入、单数、业绩、出品、开销、让利、送了退了多少，
 * 都按每一样东西记下的营业日数，不按早 6 点切时间段。
 * 有营业记录：收入、单数、出品、让利、团购优惠、送退、按优惠送的酒、开销、没结的单，有一样不是 0 就算
 * （一晚上只开了台、都挂着没结，也算有营业）。没有就只写一句"这一天没有营业记录。"
 * 看哪一天：今天的营业日里有交过的班、现在又没有进行中的班（关店了），就是今天的；不然是昨天的。
 * "今天"是今天的营业日；往前最多看 60 天，不给明天的。
 */
@Service
public class BarDigestService {

    /** 最多往回看 60 天 */
    private static final int BACK_DAYS = 60;
    /** 一类开销比"平时一天"高出这么多倍、而且超过这么多钱，才值得提 */
    private static final int HIGH_TIMES = 2;
    private static final int HIGH_MIN = 10000;
    /** "平时一天"最多看这一天之前几天 */
    private static final int USUAL_DAYS = 30;
    /** 记账满几天才跟"平时"比 */
    private static final int USUAL_MIN_DAYS = 7;
    /** 零散开销、现金支出的类别（BarLedgerService.spending 的键），按这个先后比，一样高的说前面那一类 */
    private static final List<String> SPEND_KEYS = List.of("stock", "fresh", "repair", "other");
    private static final Map<String, String> SPEND_NAMES = Map.of("stock", "进货", "fresh", "冰块水果", "repair", "维修", "other", "其他开销");

    @Resource
    private BarStatsService statsService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarLedgerService ledgerService;
    @Resource
    private BarOutputService outputService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShiftMapper shiftMapper;

    /** 现在该看哪一天的小结：今天的营业日里有交过的班、现在又没有进行中的班（关店了），看今天的；不然看昨天的 */
    public LocalDate latestDate() {
        LocalDate today = bizDayService.today();
        boolean closedToday = shiftMapper.selectCount(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getStatus, BarShiftDO.STATUS_CLOSED).eq(BarShiftDO::getBizDate, today)) > 0;
        return closedToday && shiftService.getOpen() == null ? today : today.minusDays(1);
    }

    /**
     * 某一个营业日的小结。withBooks：看的人有没有"看账和提成"，没有的话不写花了多少、哪一类开销比平时高，支出、结余、本月累计是空
     */
    public Digest digest(LocalDate date, boolean withBooks) {
        LocalDate today = bizDayService.today();
        if (date.isAfter(today) || date.isBefore(today.minusDays(BACK_DAYS))) {
            throw exception(DIGEST_DATE_INVALID);
        }
        DateRange day = BarBizDayService.day(date);
        Digest d = new Digest();
        d.setDate(date);
        d.setToday(date.equals(today));
        d.setDaysAgo((int) ChronoUnit.DAYS.between(date, today));
        d.setDateText(date.getMonthValue() + "月" + date.getDayOfMonth() + "日 周" + "一二三四五六日".charAt(date.getDayOfWeek().getValue() - 1));
        List<String> lines = new ArrayList<>();

        // 1. 收入（0.6.10 与看板、记账统一口径：落袋实收不含会员卡扣卡）；单数 = 这一天的结清记录 − 反结账记录
        int income = statsService.receivedCash(day);
        List<BarOrderSettleDO> settles = settleService.listByDates(day);
        int orderCount = settles.stream().mapToInt(BarSettleService::sign).sum();
        d.setIncome(income);
        d.setOrderCount(orderCount);
        StringBuilder first = new StringBuilder("收了 " + yuan(income) + " 元");
        if (orderCount > 0) {
            first.append("，结了 ").append(orderCount).append(" 单");
            // 平均一单说到整数的元就够了。实收不大于 0（这一天退前些天的钱比收的还多）不写：平均一单是负数没有意义
            if (income > 0) {
                first.append("，平均一单 ").append(String.format("%,d", Math.round(income / (orderCount * 100f)))).append(" 元");
            }
        }
        // 实收是负数也不跟上周比（比出来是"少 14175%"这种数；跟老板工作台的"较上周"一个做法）
        if (income >= 0) {
            first.append(versusLastWeek(date, d.isToday(), income));
        }
        lines.add(first.append("。").toString());

        // 2、3. 支出、结余、本月累计，哪一类开销比平时高：开通了记账，而且看的人能看账和提成
        if (withBooks && moduleService.isOn(BarModules.LEDGER)) {
            BarLedgerService.Part part = ledgerService.day(date);
            BarLedgerService.Part month = ledgerService.part(new DateRange(date.withDayOfMonth(1), date));
            d.setExpense(part.getExpense());
            d.setBalance(part.getBalance());
            d.setMonthBalance(month.getBalance());
            String spent = "花了 " + yuan(part.getExpense()) + " 元"
                    + (part.getFixed() > 0 ? "（其中摊到这一天的房租工资水电 " + yuan(part.getFixed()) + " 元）" : "");
            StringBuilder second = new StringBuilder(spent + "，这一天" + left(part.getBalance()));
            // 累计跟这一天一模一样（1 号、这个月前面的日子什么都没有）：不再说一遍同一个数
            boolean sameAsDay = month.getExpense() == part.getExpense() && month.getBalance() == part.getBalance();
            if (!sameAsDay) {
                second.append("；").append(d.isToday() ? "本月" : "当月").append("累计").append(left(month.getBalance()))
                        .append("，单看一天不准，以月累计为准");
            }
            lines.add(second.append("。").toString());
            String high = highSpending(date);
            if (high != null) {
                lines.add(high);
            }
        }

        // 4. 出品："全店送了几份"含按优惠送的（出品统计的 giftQuantity）
        int outQuantity = 0;
        if (moduleService.isOn(BarModules.OUTPUT)) {
            BarOutputService.Board board = outputService.board(day);
            outQuantity = board.getQuantity();
            if (outQuantity > 0) {
                BarOutputService.Row top = board.getProducts().get(0);
                lines.add("出了 " + outQuantity + " 份，" + top.getName() + "最多（" + top.getQuantity() + " 份）"
                        + (board.getGiftQuantity() > 0 ? "，全店送了 " + board.getGiftQuantity() + " 份" : "") + "。");
            }
        }

        // 5. 谁卖得最多："每人卖了多少"收进了业绩和提成模块，开通了才写。0 号"客人自助"不是一个人，不参加比
        if (moduleService.isOn(BarModules.PERF)) {
            Map<Long, BarStatsService.Perf> perf = statsService.performance(day);
            List<Map.Entry<Long, BarStatsService.Perf>> ranked = perf.entrySet().stream()
                    .filter(e -> e.getKey() != null && e.getKey() != BarShareService.SELF_ORDER && e.getValue().getAmount() > 0)
                    .sorted((a, b) -> b.getValue().getAmount() != a.getValue().getAmount()
                            ? Integer.compare(b.getValue().getAmount(), a.getValue().getAmount()) : Long.compare(a.getKey(), b.getKey())).toList();
            if (ranked.size() >= 2) {
                lines.add(staffNameService.getNickname(ranked.get(0).getKey()) + "卖得最多，" + yuan(ranked.get(0).getValue().getAmount()) + " 元。");
            }
        }

        // 6. 让了多少（打折、减免、抹零、优惠，团购优惠单列）、送了退了多少，一句话。
        //    四样各自把这一天结清给的（结清记录）和反结账冲回的（反结账记录）分开数、不相抵（用户 2026-12-01 定的"分开写"），
        //    跟 BarStatsService.discountsOf、promoUsageOf 同一个口径（只数让了钱的那几条），所以给的 − 冲回的就是交班单那一格。
        //    "优惠"用 promoUsage 各条的合计，discounts 里的预设优惠那一项不再加
        BarStatsService.Discounts discounts = BarStatsService.discountsOf(settles);
        int promo = statsService.promoUsage(day).values().stream().mapToInt(BarStatsService.Usage::getAmount).sum();
        BarStatsService.Losses losses = statsService.losses(day);
        Offs offs = offsOf(settles);
        // "优惠"拆成两部分看（加起来就是 promo）：结清记录里的打折满减（给的、冲回的分开），剩下的是按优惠送的酒
        // （送了又退的冲掉，就是 promoUsage 里赠送记录那部分）
        int promoGift = promo - (offs.promo[GIVEN] - offs.promo[BACK]);
        int offAmount = discounts.getRateAmount() + discounts.getReduceAmount() + discounts.getVoucherAmount()
                + discounts.getWipeAmount() + discounts.getMemberPriceAmount() + promo;
        int grouponOff = offs.groupon[GIVEN] - offs.groupon[BACK];
        d.setOffAmount(offAmount);
        d.setGrouponOff(grouponOff);
        int gift = losses.getGiftAmount();
        int voided = losses.getVoidAmount();
        int refund = losses.getRefundAmount();
        // 这一天给出去的一串；反结账冲回的另起一个分句，不列进前面那一串、也不跟它相抵（同一样两边都有就两边都写）
        Map<String, Integer> given = new LinkedHashMap<>();
        Map<String, Integer> back = new LinkedHashMap<>();
        both(given, back, "打折", offs.rate);
        both(given, back, "减免", offs.reduce);
        both(given, back, "代金券", offs.voucher);
        both(given, back, "抹零", offs.wipe);
        both(given, back, "会员价", offs.member);
        // 按优惠送的酒是负的（送在前一天、退在这一天）：那杯已经算在退单里，跟手动赠送一样不写，也不说成反结账冲回
        both(given, back, "优惠", new int[]{offs.promo[GIVEN] + Math.max(promoGift, 0), offs.promo[BACK]});
        List<String> money = new ArrayList<>();
        if (!given.isEmpty()) {
            money.add(offText(new ArrayList<>(given.keySet()), given.values().stream().mapToInt(Integer::intValue).sum()));
        }
        if (!back.isEmpty()) {
            money.add("反结账冲回" + offText(new ArrayList<>(back.keySet()), back.values().stream().mapToInt(Integer::intValue).sum()));
        }
        // 团购优惠单独写（卖券时就定好的价，不是店里人给出去的，不并进让利的合计）；被反结账冲回的也写
        if (offs.groupon[GIVEN] > 0) {
            money.add("团购优惠 " + yuan(offs.groupon[GIVEN]) + " 元");
        }
        if (offs.groupon[BACK] > 0) {
            money.add("反结账冲回团购优惠 " + yuan(offs.groupon[BACK]) + " 元");
        }
        if (gift > 0) {
            money.add("赠送 " + yuan(gift) + " 元");
        }
        if (voided > 0) {
            money.add("退单 " + yuan(voided) + " 元");
        }
        if (refund > 0) {
            money.add("退款 " + yuan(refund) + " 元");
        }
        if (!money.isEmpty()) {
            lines.add(String.join("，", money) + "。");
        }

        // 7. 没结的单：跟交班单的"未结"同一个口径。看今天、还开着班现算；关了店的日子取那天最后交的那一班存下的
        fillUnpaid(d);
        if (d.getUnpaidCount() > 0) {
            lines.add((d.isUnpaidAtClose() ? "关店时还有 " : "还有 ") + d.getUnpaidCount() + " 单没结"
                    + (d.getUnpaidAmount() > 0 ? "，共 " + yuan(d.getUnpaidAmount()) + " 元" : "") + "。");
        }

        // 单数可能是负的（这一天只有反结账、还没重新结清），也算有记录；只按优惠送了酒的一天、只挂着没结的一天也算
        boolean hasData = income != 0 || orderCount != 0 || outQuantity > 0 || !given.isEmpty() || !back.isEmpty() || offAmount != 0
                || offs.groupon[GIVEN] > 0 || offs.groupon[BACK] > 0
                || gift != 0 || voided != 0 || refund != 0 || losses.getPromoGiftTimes() > 0
                || (d.getExpense() != null && d.getExpense() > 0) || d.getUnpaidCount() > 0;
        d.setHasData(hasData);
        d.setLines(hasData ? lines : List.of("这一天没有营业记录。"));
        return d;
    }

    /**
     * 跟上周同一个营业日比，回"，比上周同一天（这个时候）多 12%"；上周那天没收入、或者一样多，回空串（不比）。
     * 看今天：只拿上周那天、到账时间早于"现在 − 7 天"的钱比（跟老板工作台"较上周"同一个算法）；看以前的日子：整天比整天
     */
    private String versusLastWeek(LocalDate date, boolean today, int income) {
        int lastWeek = today ? statsService.receivedBeforeCash(date.minusDays(7), LocalDateTime.now().minusDays(7))
                : statsService.receivedCash(BarBizDayService.day(date.minusDays(7)));
        if (lastWeek <= 0 || income == lastWeek) {
            return "";
        }
        int pct = Math.round(Math.abs(income - lastWeek) * 100f / lastWeek);
        return "，比上周同一天" + (today ? "这个时候" : "") + (income > lastWeek ? "多" : "少") + " " + pct + "%";
    }

    /**
     * 哪一类开销比平时高：这一天花的，比"平时一天"高出两倍以上，而且超过 100 元，挑最高的那一类说。
     * 平时一天 = 这一天之前 30 天里这一类一共花的 ÷ 天数，从记账开始那天起算（不满 30 天按实际天数）。
     * 记账不满一个星期的不比（没有"平时"可言）。删掉的开销不算（记账那边就不算）
     */
    private String highSpending(LocalDate date) {
        LocalDate first = ledgerService.firstSpendDate();
        if (first == null || !first.isBefore(date.minusDays(USUAL_MIN_DAYS))) {
            return null;
        }
        LocalDate from = first.isAfter(date.minusDays(USUAL_DAYS)) ? first : date.minusDays(USUAL_DAYS);
        int days = (int) ChronoUnit.DAYS.between(from, date);
        Map<String, Integer> today = ledgerService.spending(BarBizDayService.day(date));
        Map<String, Integer> before = ledgerService.spending(new DateRange(from, date.minusDays(1)));
        String key = null;
        int most = 0;
        for (String k : SPEND_KEYS) {
            int spent = today.getOrDefault(k, 0);
            int usual = before.getOrDefault(k, 0) / days;
            if (spent >= HIGH_MIN && spent > usual * HIGH_TIMES && spent > most) {
                key = k;
                most = spent;
            }
        }
        if (key == null) {
            return null;
        }
        int usual = before.getOrDefault(key, 0) / days;
        return SPEND_NAMES.get(key) + "花了 " + yuan(most) + " 元，比平时高（近 " + days + " 天平均每天 " + yuan(usual) + " 元）。";
    }

    /** 让利的一样：这一天给的（amount[GIVEN]）放进"给出去的"，反结账冲回的（amount[BACK]）放进"冲回的"；是 0 的那边不放 */
    private static void both(Map<String, Integer> given, Map<String, Integer> back, String name, int[] amount) {
        if (amount[GIVEN] > 0) {
            given.put(name, amount[GIVEN]);
        }
        if (amount[BACK] > 0) {
            back.put(name, amount[BACK]);
        }
    }

    /** 让利的几样写成一个分句：只有一样"抹零 0.50 元"，几样"打折、抹零共 14.10 元"。amount 是这几样之和（正的） */
    private static String offText(List<String> names, int amount) {
        return names.size() == 1 ? names.get(0) + " " + yuan(amount) + " 元" : String.join("、", names) + "共 " + yuan(amount) + " 元";
    }

    /** Offs 里每一样两个数的下标：这一天结清给的、反结账冲回的（都是正数） */
    private static final int GIVEN = 0;
    private static final int BACK = 1;

    /**
     * 这一天的结清记录里，打折、减免、抹零、预设优惠（打折满减）、团购优惠各让了多少：结清记录的记在"给的"，反结账记录的记在"冲回的"，
     * 两边都是正数、不相抵。只数让了钱的那几条，跟 BarStatsService.discountsOf（打折、减免、抹零）、promoUsageOf（预设优惠要有是哪一条）、
     * 交班单"团购优惠"那一格同一个口径：给的 − 冲回的就是交班单上那一格
     */
    private static Offs offsOf(List<BarOrderSettleDO> settles) {
        Offs o = new Offs();
        for (BarOrderSettleDO s : settles) {
            int side = BarSettleService.isReopen(s) ? BACK : GIVEN;
            o.rate[side] += Math.max(nz(s.getRateOff()), 0);
            o.reduce[side] += Math.max(nz(s.getReduceOff()), 0);
            o.voucher[side] += Math.max(nz(s.getVoucherOff()), 0);
            o.wipe[side] += Math.max(nz(s.getWipeOff()), 0);
            if (s.getPromoId() != null) {
                o.promo[side] += Math.max(nz(s.getPromoOff()), 0);
            }
            o.member[side] += Math.max(nz(s.getMemberPriceOff()), 0);
            o.groupon[side] += Math.max(nz(s.getGrouponOff()), 0);
        }
        return o;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 这一天结清记录里各样让了多少：每一样两个数，[GIVEN] 结清给的、[BACK] 反结账冲回的 */
    private static class Offs {
        final int[] rate = new int[2];
        final int[] reduce = new int[2];
        final int[] voucher = new int[2];
        final int[] wipe = new int[2];
        final int[] promo = new int[2];
        final int[] member = new int[2];
        final int[] groupon = new int[2];
    }

    /**
     * 没结的单（几单、还差多少），跟交班单的"未结"同一个口径：
     * 看今天、还开着班，现算（BarShiftService.unpaidNow，交班单调的同一个方法）；
     * 关了店的日子（今天已经交完班、现在没班，或者以前的日子），取那个营业日最后交的那一班交班单里存下的数。那天没交过班就是 0
     */
    private void fillUnpaid(Digest d) {
        if (d.isToday() && shiftService.getOpen() != null) {
            BarShiftService.Unpaid unpaid = shiftService.unpaidNow();
            d.setUnpaidCount(unpaid.count());
            d.setUnpaidAmount(unpaid.amount());
            return;
        }
        BarShiftDO last = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getStatus, BarShiftDO.STATUS_CLOSED).eq(BarShiftDO::getBizDate, d.getDate())
                .orderByDesc(BarShiftDO::getClosedAt).orderByDesc(BarShiftDO::getId).last("LIMIT 1"));
        if (last == null || last.getReport() == null) {
            return;
        }
        d.setUnpaidCount(last.getReport().getUnpaidCount());
        d.setUnpaidAmount(last.getReport().getUnpaidAmount());
        d.setUnpaidAtClose(true);
    }

    /** 剩还是亏："净剩 1,366 元"、"亏 150 元" */
    private static String left(int balance) {
        return balance >= 0 ? "净剩 " + yuan(balance) + " 元" : "亏 " + yuan(-balance) + " 元";
    }

    /** 把"分"写成给人看的"元"：整数不带小数，带千位的逗号；负数前面是减号"−"（不是短横，跟商家端 utils/format 一样） */
    private static String yuan(int fen) {
        String sign = fen < 0 ? "−" : "";
        int v = Math.abs(fen);
        String whole = String.format("%,d", v / 100);
        return sign + (v % 100 == 0 ? whole : whole + String.format(".%02d", v % 100));
    }

    @Data
    public static class Digest {
        /** 哪一个营业日 */
        private LocalDate date;
        /** 是不是今天 */
        private boolean today;
        /** 离今天几天：0 是今天，1 是昨天 */
        private int daysAgo;
        /** 给人看的日期，比如"11月29日 周日" */
        private String dateText;
        /** 这一天有没有营业记录 */
        private boolean hasData;
        /** 几句大白话 */
        private List<String> lines;
        /** 实收，单位：分 */
        private int income;
        private int orderCount;
        /** 支出、结余，单位：分。店里没开通记账、或者看的人没有"看账和提成"，就是空 */
        private Integer expense;
        private Integer balance;
        /**
         * 这个月 1 号到这一天的结余（看今天是"本月累计"，看以前的日子是"当月累计"），单位：分。
         * 就是记账页"本月"到这一天的结余。跟支出、结余一样，没开通记账、或者看的人没有"看账和提成"，就是空
         */
        private Integer monthBalance;
        /** 这一天结清记录里各项整单让利（打折、减免、代金券、抹零、预设优惠、会员价、团购优惠）净额，单位：分 */
        private int offAmount;
        /** 团购优惠（券面和售价差的那部分），单位：分。结清记正、反结账记负（句子里两边分开写） */
        private int grouponOff;
        /** 没结的单：几单、一共还差多少（单位：分，只加还差大于 0 的）。跟交班单的"未结"同一个口径 */
        private int unpaidCount;
        private int unpaidAmount;
        /** 上面两个数是不是关店时的（那天最后交的那一班存下的）；假的是看今天、还开着班时现算的，或者那天没交过班 */
        private boolean unpaidAtClose;
    }

}
