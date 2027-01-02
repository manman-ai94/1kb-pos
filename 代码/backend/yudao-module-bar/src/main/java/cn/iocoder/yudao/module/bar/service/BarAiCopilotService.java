package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.AI_QUESTION_EMPTY;

/**
 * AI 经营副驾的后端引擎（0.6.7，这一轮只有接口、没有界面）。两样：
 * - 简报（{@link #brief}）：隐形漏水体检、四大待办、几句结构化的结论；
 * - 口语问数（{@link #ask}）：一句人话问一个数，按关键词认出问的是哪一类，回一句人话加这个数和支撑它的几行。
 *
 * 铁律：
 * 1. 不编造。每个数都是从库表现算的；算不出来的那一项回 null 再带一句 reason，不拿 0 充数。
 * 2. 口径跟老板看板、交班单一致：能调现成服务的一律调（BarStatsService、BarShiftService、BarTeamRankService、
 *    BarWineWakeService、BarCashCallService、BarReservationService、BarMinSpendService、BarOutputService），这里不另写一套算钱的口径。
 *    这里自己直接查表的只有"列清单"性质的（在座的单、挂起的明细、没回款的签单、岗位上的赠送上限）。
 * 3. 不调任何外部接口、大模型：问法靠关键词和正则认（{@link #route}），认不出来就老实说答不了、列出能问什么。
 * 4. 只读：一个字不写库。只看本店（底座自动加店铺编号）。谁能调由接口管（能看营业数的人）。
 *
 * 简报里各项的口径（"今天"= 今天这个营业日，见 BarBizDayService；有开着的班时另给本班的数）：
 * - 退单 voids：份数 quantity、金额 amount 就是看板上的退单（BarStatsService.losses）；count 是退了几笔（一次退单拆成几条的算一笔）；
 *   canceledOrders 是整单作废几张（点过酒、全退掉又撤台的，跟交班单的"整单作废"同一个数法）。
 * - 免低消 waivedMinSpend：今天结清的（没被反结账冲掉的）和现在还开着的单里，免了低消的有几桌；
 *   amount 是免掉的差额 = 低消 − 已消费（BarMinSpendService 整桌的数），同一拨搭台的只算一次。
 * - 赠酒 gifts：usedAmount 是今天手动送出去的（原价、扣掉送了又退的，就是看板上的"赠"）；
 *   capAmount 是所有在职、不是店主、"能赠送、岗位上设了每班上限"的员工的上限加起来（停用的账号不算）；一个都没设就是 null。ratio = usedAmount ÷ capAmount。
 *   开台例送不在里面（它不写赠送记录）。
 * - 改收款方式 payMethodChanges：今天改了几次（风控日志里的同一批，BarPayService.methodLogsOn）。
 * - 挂起超时 heldOver20m：在座的单上挂起（先下单、还没叫起）超过 20 分钟的明细。
 * - 空坐 idleTables：开台超过 40 分钟、单上合计还是 0 的在座桌（只有开台例送那一行的也算 0）。
 * - 待办：存酒待唤醒（BarWineWakeService.wakeList 里还没联系过的）、签单没回款的、在座没结的（交班单"未结"的口径，
 *   另数几桌在等吧台收现金）、等老板验收的盲盘交班单。
 * - 结论 conclusions：今日实收（看板口径：落袋的，不含会员卡扣款）对昨日此时、昨日全天、上周同一个星期几此时，
 *   基线直接取看板 pulse 算好的那几条；基线是 0 或者没有的，写"没有可比的数"，不硬比。
 */
@Service
public class BarAiCopilotService {

    public static final int HELD_MINUTES = 20;
    public static final int IDLE_MINUTES = 40;
    public static final int QUESTION_MAX = 100;
    private static final int LIST_MAX = 20;
    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    private static final String[] METHODS = {"", "微信", "支付宝", "现金", "团购券", "会员卡扣款"};

    @Resource
    private BarStatsService statsService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarCashCallService cashCallService;
    @Resource
    private BarWineWakeService wineWakeService;
    @Resource
    private BarReservationService reservationService;
    @Resource
    private BarTeamRankService teamRankService;
    @Resource
    private BarMemberService memberService;
    @Resource
    private BarOutputService outputService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarCreditTabMapper creditMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarPositionMapper positionMapper;
    @Resource
    private BarShiftMapper shiftMapper;

    // ================================================================================================================
    // 简报
    // ================================================================================================================

    public Map<String, Object> brief() {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.today();
        DateRange day = BarBizDayService.day(today);
        BarShiftDO open = shiftService.getOpen();
        // 在座的单（进行中、还占着桌的）：挂起超时、空坐都从这一批里看
        List<BarOrderDO> seated = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN).isNotNull(BarOrderDO::getOpenKey)
                .orderByAsc(BarOrderDO::getOpenedAt).orderByAsc(BarOrderDO::getId));

        Map<String, Object> leaks = new LinkedHashMap<>();
        leaks.put("voids", voids(today, day, open));
        leaks.put("waivedMinSpend", waived(day, open));
        leaks.put("gifts", gifts(day, open));
        leaks.put("payMethodChanges", methodChanges(today, open));
        leaks.put("heldOver20m", held(seated, now));
        leaks.put("idleTables", idle(seated, now));

        Map<String, Object> todos = new LinkedHashMap<>();
        todos.put("wineWake", wineWake());
        todos.put("creditUnpaid", creditUnpaid());
        todos.put("unpaidTables", unpaidTables());
        todos.put("shiftsToVerify", map("count", (int) shiftService.pendingAcceptCount()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bizDate", today.toString());
        out.put("shiftOpen", open != null);
        out.put("shiftId", open == null ? null : open.getId());
        out.put("leaks", leaks);
        out.put("todos", todos);
        // v1.7.0 #8 (Helium P1-3)：仅具备营业实收查看权（店主/看营业数/白名单含营业或日汇总报表）时透出全店今日实收同比结论，防仅获 wb_leak_check 员工旁路获知全店实收
        out.put("conclusions", permService.canSeeBriefRevenue() ? conclusions(today) : List.of());
        return out;
    }

    /** 退单：看板上的份数、金额，加上几笔、整单作废几张 */
    private Map<String, Object> voids(LocalDate today, DateRange day, BarShiftDO open) {
        BarStatsService.Losses l = statsService.losses(day);
        List<Long> shiftIds = shiftMapper.selectList(new LambdaQueryWrapperX<BarShiftDO>().eq(BarShiftDO::getBizDate, today))
                .stream().map(BarShiftDO::getId).toList();
        Map<String, Object> m = map("count", voidTimes(adjustService.getAdjustListByDate(today)),
                "quantity", l.getVoidCount(), "amount", l.getVoidAmount(),
                "canceledOrders", shiftIds.isEmpty() ? 0 : canceled(shiftIds));
        if (open != null) {
            BarStatsService.Losses s = statsService.lossesOfShift(open.getId());
            m.put("shift", map("count", voidTimes(adjustMapper.selectList(BarOrderAdjustDO::getShiftId, open.getId())),
                    "quantity", s.getVoidCount(), "amount", s.getVoidAmount(), "canceledOrders", canceled(List.of(open.getId()))));
        } else {
            m.put("shift", null);
        }
        return m;
    }

    /** 这几条记录里退了几笔：一次退单拆成几条的（split_of 指着第一条）只算一笔 */
    private static int voidTimes(List<BarOrderAdjustDO> adjusts) {
        return (int) adjusts.stream().filter(a -> Integer.valueOf(BarOrderAdjustDO.TYPE_VOID).equals(a.getType()) && a.getSplitOf() == null).count();
    }

    /** 记在这几班上的整单作废（点过酒、全退掉又撤台）有几张：跟交班单的 cancelCount 同一个数法 */
    private int canceled(Collection<Long> shiftIds) {
        return Math.toIntExact(orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_CANCELED).in(BarOrderDO::getClosedShiftId, shiftIds)));
    }

    /** 免低消：今天结清的和现在开着的单里免了的；本班的是本班结清的和现在开着的 */
    private Map<String, Object> waived(DateRange day, BarShiftDO open) {
        List<BarOrderSettleDO> settles = settleService.listByDatesAll(day).stream().filter(BarSettleService::isSettle).toList();
        Set<Long> reversed = settleService.reversed(settles.stream().map(BarOrderSettleDO::getId).toList());
        List<BarOrderSettleDO> alive = settles.stream().filter(s -> !reversed.contains(s.getId())).toList();
        List<BarOrderDO> openOrders = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN).eq(BarOrderDO::getMinWaived, true));
        Map<String, Object> m = waivedOf(alive.stream().map(BarOrderSettleDO::getOrderId).collect(Collectors.toSet()), openOrders);
        if (open != null) {
            m.put("shift", waivedOf(alive.stream().filter(s -> open.getId().equals(s.getShiftId()))
                    .map(BarOrderSettleDO::getOrderId).collect(Collectors.toSet()), openOrders));
        } else {
            m.put("shift", null);
        }
        return m;
    }

    private Map<String, Object> waivedOf(Set<Long> settledIds, List<BarOrderDO> openOrders) {
        Map<Long, BarOrderDO> orders = new LinkedHashMap<>();
        if (!settledIds.isEmpty()) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>().in(BarOrderDO::getId, settledIds).eq(BarOrderDO::getMinWaived, true))
                    .forEach(o -> orders.put(o.getId(), o));
        }
        openOrders.forEach(o -> orders.put(o.getId(), o));
        int count = 0;
        int amount = 0;
        List<Map<String, Object>> tables = new ArrayList<>();
        Set<Long> seenSit = new HashSet<>();
        for (BarOrderDO o : orders.values()) {
            // 同一拨搭台的（一张免了整桌都免）只算一次
            if (o.getSitId() != null && !seenSit.add(o.getSitId())) {
                continue;
            }
            int[] t = minSpendService.table(o);
            if (t[0] <= 0) {
                continue;
            }
            int diff = Math.max(0, t[0] - t[1]);
            count++;
            amount += diff;
            if (tables.size() < LIST_MAX) {
                tables.add(map("tableNo", o.getTableNo(), "minSpend", t[0], "spend", t[1], "amount", diff));
            }
        }
        return map("count", count, "amount", amount, "tables", tables);
    }

    /** 赠酒：今天手动送出去的（看板的数），对所有人每班上限加起来 */
    private Map<String, Object> gifts(DateRange day, BarShiftDO open) {
        int used = statsService.losses(day).getGiftAmount();
        Map<Long, BarPositionDO> positions = new HashMap<>();
        positionMapper.selectList().forEach(p -> positions.put(p.getId(), p));
        long cap = 0;
        int capped = 0;
        int uncapped = 0;
        // 只算在职的（账号没停用）、不是店主的员工：离职的人不占额度，店主本来就不受限（跟提成表列谁同一个口径，BarPerfService.rosterOf）
        Set<Long> active = staffService.getUserList().stream()
                .filter(u -> cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus())
                        && !permService.isOwner(u.getId()))
                .map(cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO::getId).collect(Collectors.toSet());
        for (BarStaffDO st : staffMapper.selectList()) {
            if (!active.contains(st.getUserId())) {
                continue;
            }
            BarPositionDO p = st.getPositionId() == null ? null : positions.get(st.getPositionId());
            if (p == null || !Boolean.TRUE.equals(p.getCanGift())) {
                continue;
            }
            if (p.getGiftCap() == null) {
                uncapped++;
            } else {
                capped++;
                cap += p.getGiftCap();
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("usedAmount", used);
        m.put("capAmount", capped == 0 ? null : (int) cap);
        m.put("ratio", ratio(used, capped == 0 ? null : cap));
        m.put("cappedStaff", capped);
        m.put("uncappedStaff", uncapped);
        if (capped == 0) {
            m.put("reason", "没有岗位设每班赠送上限，算不出占比");
        } else if (cap == 0) {
            m.put("reason", "每班赠送上限加起来是 0，算不出占比");
        }
        if (open != null) {
            int shiftUsed = statsService.lossesOfShift(open.getId()).getGiftAmount();
            m.put("shift", map("usedAmount", shiftUsed, "ratio", ratio(shiftUsed, capped == 0 ? null : cap)));
        } else {
            m.put("shift", null);
        }
        return m;
    }

    /** 占比，四位小数；额度没有或是 0 回空 */
    private static BigDecimal ratio(int used, Long cap) {
        if (cap == null || cap <= 0) {
            return null;
        }
        return BigDecimal.valueOf(used).divide(BigDecimal.valueOf(cap), 4, RoundingMode.HALF_UP);
    }

    /** 改收款方式：今天几次（风控日志里的同一批），本班几次 */
    private Map<String, Object> methodChanges(LocalDate today, BarShiftDO open) {
        List<BarPayMethodLogDO> logs = payService.methodLogsOn(today);
        Map<String, Object> m = map("count", logs.size(), "amount", logs.stream().mapToInt(l -> nz(l.getAmount())).sum());
        m.put("shift", open == null ? null
                : map("count", (int) logs.stream().filter(l -> open.getId().equals(l.getShiftId())).count()));
        return m;
    }

    /** 挂起超过 20 分钟还没叫起的明细 */
    private Map<String, Object> held(List<BarOrderDO> seated, LocalDateTime now) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (!seated.isEmpty()) {
            Map<Long, BarOrderDO> orders = new HashMap<>();
            seated.forEach(o -> orders.put(o.getId(), o));
            List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .in(BarOrderItemDO::getOrderId, orders.keySet()).eq(BarOrderItemDO::getHeld, true).orderByAsc(BarOrderItemDO::getId));
            Map<Long, BarOrderBatchDO> batches = new HashMap<>();
            if (!rows.isEmpty()) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .in(BarOrderBatchDO::getId, rows.stream().map(BarOrderItemDO::getBatchId).collect(Collectors.toSet())))
                        .forEach(b -> batches.put(b.getId(), b));
            }
            for (BarOrderItemDO r : rows) {
                BarOrderBatchDO b = batches.get(r.getBatchId());
                if (nz(r.getQuantity()) - nz(r.getVoidQuantity()) <= 0 || b == null || b.getOrderedAt() == null) {
                    continue;
                }
                long minutes = Duration.between(b.getOrderedAt(), now).toMinutes();
                if (minutes < HELD_MINUTES) {
                    continue;
                }
                items.add(map("tableNo", orders.get(r.getOrderId()).getTableNo(), "name", r.getProductName(),
                        "minutes", (int) minutes, "quantity", nz(r.getQuantity()) - nz(r.getVoidQuantity()), "itemId", r.getId()));
            }
        }
        items.sort((a, b) -> (Integer) b.get("minutes") - (Integer) a.get("minutes"));
        return map("count", items.size(), "items", items.size() > LIST_MAX ? new ArrayList<>(items.subList(0, LIST_MAX)) : items);
    }

    /** 开台超过 40 分钟、合计还是 0 的在座桌（坐得久的在前） */
    private List<Map<String, Object>> idle(List<BarOrderDO> seated, LocalDateTime now) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (BarOrderDO o : seated) {
            if (o.getOpenedAt() == null || nz(o.getTotalAmount()) != 0) {
                continue;
            }
            long minutes = Duration.between(o.getOpenedAt(), now).toMinutes();
            if (minutes >= IDLE_MINUTES) {
                out.add(map("tableNo", o.getTableNo(), "minutes", (int) minutes, "orderId", o.getId()));
            }
        }
        out.sort((a, b) -> (Integer) b.get("minutes") - (Integer) a.get("minutes"));
        return out;
    }

    /** 存酒待唤醒：唤醒名单里还没联系过的客人、他们名下临期和过期的酒 */
    private Map<String, Object> wineWake() {
        if (!moduleService.isOn(BarModules.WINE)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customers", null);
            m.put("bottles", null);
            m.put("reason", "存酒取酒模块没开通");
            return m;
        }
        List<BarWineWakeService.Guest> todo = wineWakeService.wakeList().stream().filter(g -> !"woke".equals(g.getSegment())).toList();
        return map("customers", todo.size(), "bottles", todo.stream().mapToInt(g -> g.getWines().size()).sum(),
                "expiredCustomers", (int) todo.stream().filter(g -> "expired".equals(g.getSegment())).count());
    }

    private List<BarCreditTabDO> unpaidCredits() {
        return creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID).orderByAsc(BarCreditTabDO::getId));
    }

    private Map<String, Object> creditUnpaid() {
        List<BarCreditTabDO> tabs = unpaidCredits();
        return map("count", tabs.size(), "amount", tabs.stream().mapToInt(t -> nz(t.getAmount())).sum());
    }

    /** 在座待收：交班单"未结"的那几张（BarShiftService.unpaidNow），其中几桌在等吧台收现金 */
    private Map<String, Object> unpaidTables() {
        BarShiftService.Unpaid u = shiftService.unpaidNow();
        return map("count", u.count(), "amount", u.amount(), "cashCalls", cashCallService.open().size());
    }

    /** 几句结论：今日实收对昨日此时、昨日全天、上周同一个星期几此时。基线都取看板 pulse 算好的 */
    private List<Map<String, Object>> conclusions(LocalDate today) {
        BarStatsService.Pulse p = statsService.pulse("today");
        int rev = p.getRev();
        Integer yesterdayNow = null;
        Integer lastWeekNow = null;
        // 0.9.4 起今天的走势是营业日整点刻度（0.9.5 起 25 个），没到的刻度标 future：基线上"此时"那个数在最后一个不是 future 的刻度上，不在数组末尾
        int now = 0;
        if (p.getPoints() != null) {
            for (int k = 0; k < p.getPoints().size(); k++) {
                if (!p.getPoints().get(k).future()) {
                    now = k;
                }
            }
        }
        if (p.getBaselines() != null) {
            for (BarStatsService.Baseline b : p.getBaselines()) {
                int[] pts = b.getPoints();
                Integer last = pts == null || pts.length == 0 ? null : pts[Math.min(now, pts.length - 1)];
                if ("yesterday".equals(b.getKey())) {
                    yesterdayNow = last;
                } else if ("lastWeekDay".equals(b.getKey())) {
                    lastWeekNow = last;
                }
            }
        }
        int[] recent = p.getRecent();
        Integer yesterdayAll = recent == null || recent.length < 2 ? null : recent[recent.length - 2];
        String wd = "上" + WEEKDAYS[today.minusWeeks(1).getDayOfWeek().getValue() - 1];
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(conclusion("vsYesterdaySameTime", rev, yesterdayNow, "昨日此时"));
        out.add(conclusion("vsYesterdayFull", rev, yesterdayAll, "昨日全天"));
        out.add(conclusion("vsLastWeekSameTime", rev, lastWeekNow, wd + "此时"));
        return out;
    }

    /** 一句结论。基线没有、或者是 0（那天那时还没进钱）：写"没有可比的数"，base、diff 都是空 */
    private static Map<String, Object> conclusion(String key, int today, Integer base, String label) {
        boolean comparable = base != null && base > 0;
        String text;
        if (!comparable) {
            text = "今日实收 " + yuan(today) + "；" + label + "没有可比的数";
        } else if (today == base) {
            text = "今日实收 " + yuan(today) + "，跟" + label + "持平";
        } else {
            int diff = today - base;
            String pct = BigDecimal.valueOf(Math.abs(diff)).multiply(BigDecimal.valueOf(100))
                    .divide(BigDecimal.valueOf(base), 0, RoundingMode.HALF_UP).toPlainString();
            text = "今日实收 " + yuan(today) + "，比" + label + "（" + yuan(base) + "）" + (diff > 0 ? "多 " : "少 ") + yuan(Math.abs(diff)) + "（" + pct + "%）";
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("text", text);
        m.put("today", today);
        m.put("base", comparable ? base : null);
        m.put("baseLabel", label);
        m.put("diff", comparable ? today - base : null);
        return m;
    }

    // ================================================================================================================
    // 口语问数
    // ================================================================================================================

    public static final String REVENUE = "revenue";
    public static final String TOP_SELLER = "topSeller";
    public static final String CREDIT_UNPAID = "creditUnpaid";
    public static final String MEMBER_TOPUP = "memberTopup";
    public static final String GIFTS = "gifts";
    public static final String BEST_PRODUCT = "bestProduct";
    public static final String SHIFT_CASH = "shiftCash";
    public static final String RESERVATIONS = "reservations";
    public static final String UNKNOWN = "unknown";

    private static final Pattern P_CREDIT = Pattern.compile("签单|挂账|赊账|挂单|欠账|欠款");
    private static final Pattern P_TOPUP = Pattern.compile("充了|充值|充卡|储值|充会员|(会员|卡).{0,4}充|充.{0,6}(会员|卡)");
    private static final Pattern P_CASH = Pattern.compile("现金|钱箱|抽屉|备用金");
    private static final Pattern P_RESERVE = Pattern.compile("预订|预定|订台|订桌|订位|订座|订了|订的|订出");
    private static final Pattern P_GIFT = Pattern.compile("赠酒|赠送|赠饮|赠了|赠出|送酒|送了|送出|送掉|招待");
    private static final Pattern P_PRODUCT = Pattern.compile(
            "(哪|什么|啥).{0,4}(酒|单品|饮品|产品|东西|品).{0,6}(卖|销|点)|(卖|销|点)得?最(好|多|火)的.{0,2}(酒|单品|饮品|产品|东西|是什么|是哪|是啥)"
                    + "|爆款|畅销|销量(最高|最好|第一|冠军)|什么(卖|销|点)得?最(好|多|火)|(酒|单品|饮品).{0,4}销量");
    private static final Pattern P_SELLER = Pattern.compile(
            "谁.{0,8}(卖|业绩|销|开单)|销冠|业绩.{0,3}(排行|排名|第一|最高|最好|最多|榜|前)|排行榜|(哪个|哪位)(员工|人|销售|服务员|同事).{0,8}(卖|业绩|销)|(卖|销)得?最(好|多)的(人|员工|销售)");
    private static final Pattern P_REVENUE = Pattern.compile("实收|营业额|流水|营收|收入|进账|收了多少|卖了多少|做了多少|赚了多少|收多少|生意怎么样|生意如何");
    private static final Pattern P_TOP_N = Pattern.compile("(前|top)\\s*([0-9]{1,2}|[一二两三四五六七八九十])");

    /** 能问的几类，认不出来时列给人看 */
    public static final String HELP = "这个问题我还答不了。现在能问这几类：实收多少（今天、昨日、本周、上周、本月）；谁卖得最多；还有多少签单没收；"
            + "今天充了多少会员卡；本班赠了多少钱酒；哪款酒卖得最好；本班应有多少现金；今晚订了哪几桌。";

    /** 按关键词认出问的是哪一类（纯函数，不查库）。认不出来回 unknown */
    public static String route(String q) {
        String s = normalize(q);
        if (s.isEmpty()) {
            return UNKNOWN;
        }
        if (P_CREDIT.matcher(s).find()) {
            return CREDIT_UNPAID;
        }
        if (P_TOPUP.matcher(s).find()) {
            return MEMBER_TOPUP;
        }
        if (P_CASH.matcher(s).find()) {
            return SHIFT_CASH;
        }
        if (P_RESERVE.matcher(s).find()) {
            return RESERVATIONS;
        }
        if (P_GIFT.matcher(s).find()) {
            return GIFTS;
        }
        if (P_PRODUCT.matcher(s).find()) {
            return BEST_PRODUCT;
        }
        if (P_SELLER.matcher(s).find()) {
            return TOP_SELLER;
        }
        if (P_REVENUE.matcher(s).find()) {
            return REVENUE;
        }
        return UNKNOWN;
    }

    /** 去掉空白和标点、英文转小写：问法里夹着空格、问号不影响认 */
    private static String normalize(String q) {
        return q == null ? "" : q.replaceAll("[\\s\\p{Punct}，。？！、；：“”‘’（）《》…—·]", "").toLowerCase(Locale.ROOT);
    }

    public Answer ask(String q) {
        if (q == null || q.isBlank() || q.trim().length() > QUESTION_MAX) {
            throw exception(AI_QUESTION_EMPTY);
        }
        String s = normalize(q);
        String intent = route(q);
        return switch (intent) {
            case REVENUE -> revenue(s);
            case TOP_SELLER -> topSeller(s);
            case CREDIT_UNPAID -> credit();
            case MEMBER_TOPUP -> topup(s);
            case GIFTS -> giftsAsked(s);
            case BEST_PRODUCT -> bestProduct(s);
            case SHIFT_CASH -> shiftCash();
            case RESERVATIONS -> reservations(s);
            default -> {
                Answer a = new Answer();
                a.setIntent(UNKNOWN);
                a.setOk(false);
                a.setAnswer(HELP);
                a.setReason("unknown");
                yield a;
            }
        };
    }

    // ---------- 问的是哪一段时间 ----------

    /** 一段时间：shift 不是空就是"本班"（range 是这一班的营业日那一天，只用来回给界面） */
    private record Span(String label, DateRange range, BarShiftDO shift, boolean askedShift) {
    }

    /**
     * 从问法里认时间：上周、本周、上月、本月、昨天、前天、今天（今晚）、本班。没说的用 fallback（today 或 shift）。
     * 周、月的范围跟看板翻页用同一个算法（BarStatsService.pulseSpan）。问"本班"但现在没有开着的班：按今天算，askedShift 记着
     */
    private Span span(String s, String fallback) {
        String key = fallback;
        if (s.matches(".*(上周|上星期|上礼拜|上个星期|上个礼拜).*")) {
            key = "lastWeek";
        } else if (s.matches(".*(本周|这周|这星期|这个星期|这礼拜|这个礼拜|本星期).*")) {
            key = "week";
        } else if (s.matches(".*(上月|上个月).*")) {
            key = "lastMonth";
        } else if (s.matches(".*(本月|这个月|这月|当月).*")) {
            key = "month";
        } else if (s.matches(".*(昨天|昨日|昨晚|昨夜).*")) {
            key = "yesterday";
        } else if (s.contains("前天")) {
            key = "dayBefore";
        } else if (s.matches(".*(本班|这一班|这班|当班|这个班).*")) {
            key = "shift";
        } else if (s.matches(".*(今天|今日|今晚|今夜|现在|目前|当前).*")) {
            key = "today";
        }
        switch (key) {
            case "lastWeek":
                return new Span("上周", statsService.pulseSpan("week", null, 1).whole(), null, false);
            case "week":
                return new Span("本周", statsService.pulseSpan("week", null, 0).whole(), null, false);
            case "lastMonth":
                return new Span("上月", statsService.pulseSpan("month", null, 1).whole(), null, false);
            case "month":
                return new Span("本月", statsService.pulseSpan("month", null, 0).whole(), null, false);
            case "yesterday":
                return new Span("昨日", statsService.pulseSpan("yesterday", null, 0).whole(), null, false);
            case "dayBefore":
                return new Span("前天", statsService.pulseSpan("today", null, 2).whole(), null, false);
            case "shift":
                BarShiftDO open = shiftService.getOpen();
                if (open != null) {
                    return new Span("本班", BarBizDayService.day(BarBizDayService.bizDateOf(open)), open, true);
                }
                return new Span("今天", bizDayService.todayRange(), null, true);
            default:
                return new Span("今天", bizDayService.todayRange(), null, false);
        }
    }

    /** 问了"本班"、现在却没有开着的班：答话前面先说一声 */
    private static String noShiftNote(Span sp) {
        return sp.askedShift() && sp.shift() == null ? "现在没有开着的班，按今天算：" : "";
    }

    private static Answer answer(String intent, Span sp) {
        Answer a = new Answer();
        a.setIntent(intent);
        a.setOk(true);
        if (sp != null) {
            a.setRange(new Range(sp.range().from().toString(), sp.range().to().toString(), sp.label()));
        }
        return a;
    }

    // ---------- 一、实收 ----------

    /** 实收：看板的口径（落袋的四个渠道，不含会员卡扣款）；本班的是交班单上的实收 */
    private Answer revenue(String s) {
        Span sp = span(s, "today");
        Answer a = answer(REVENUE, sp);
        a.setUnit("fen");
        List<Row> rows = new ArrayList<>();
        if (sp.shift() != null) {
            BarShiftDO.Report r = shiftService.report(sp.shift());
            a.setAmount(r.getReceived());
            a.setCount(r.getOrderCount());
            addRow(rows, "微信", r.getWechat());
            addRow(rows, "支付宝", r.getAlipay());
            addRow(rows, "现金", r.getCash());
            addRow(rows, "团购券", r.getGroupon());
            addRow(rows, "其他实收", r.getOtherRev());
            // 交班单的实收 = 微信 + 支付宝 + 现金 + 团购券 + 其他实收，不含会员卡扣款与非实收方式：几行加起来严格等于实收
            a.setRows(rows);
            a.setAnswer("本班实收 " + yuan(r.getReceived()) + "，结了 " + r.getOrderCount() + " 单"
                    + (r.getMember() != 0 ? "（另有会员卡扣款 " + yuan(r.getMember()) + "，不算实收）" : "") + "。");
            return a;
        }
        Map<Integer, Integer> byMethod = statsService.receivedByMethod(sp.range());
        int rev = 0;
        for (Map.Entry<Integer, Integer> e : byMethod.entrySet()) {
            if (!Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(e.getKey())) {
                rev += e.getValue();
                addRow(rows, methodName(e.getKey()), e.getValue());
            }
        }
        int orders = settleService.listByDates(sp.range()).stream().mapToInt(BarSettleService::sign).sum();
        int member = byMethod.getOrDefault(BarPaymentDO.METHOD_MEMBER, 0);
        a.setAmount(rev);
        a.setCount(orders);
        a.setRows(rows);
        a.setAnswer(noShiftNote(sp) + sp.label() + "实收 " + yuan(rev) + "，结了 " + orders + " 单"
                + (member != 0 ? "（另有会员卡扣款 " + yuan(member) + "，不算实收）" : "") + "。");
        return a;
    }

    // ---------- 二、谁卖得最多 ----------

    private Answer topSeller(String s) {
        Span sp = span(s, "today");
        Answer a = answer(TOP_SELLER, sp);
        a.setUnit("fen");
        if (!moduleService.isOn(BarModules.PERF)) {
            return off(a, "业绩和提成");
        }
        int n = topN(s);
        List<Row> all = new ArrayList<>();
        if (sp.shift() != null) {
            statsService.performanceOfShift(sp.shift().getId()).entrySet().stream()
                    .filter(e -> !Objects.equals(e.getKey(), BarShareService.SELF_ORDER) && e.getValue().getAmount() > 0)
                    .sorted(Map.Entry.<Long, BarStatsService.Perf>comparingByValue(Comparator.comparingInt(BarStatsService.Perf::getAmount).reversed())
                            .thenComparing(Map.Entry.comparingByKey()))
                    .forEach(e -> all.add(new Row(staffNameService.getNickname(e.getKey()), e.getValue().getAmount())));
        } else {
            teamRankService.rank(sp.range()).getStaff().stream().filter(st -> st.getAmount() > 0)
                    .forEach(st -> all.add(new Row(st.getName(), st.getAmount())));
        }
        a.setCount(all.size());
        a.setRows(new ArrayList<>(all.subList(0, Math.min(n, all.size()))));
        if (all.isEmpty()) {
            a.setAnswer(noShiftNote(sp) + sp.label() + "还没有人有业绩。");
            return a;
        }
        a.setAmount(all.get(0).getValue());
        StringBuilder sb = new StringBuilder(noShiftNote(sp)).append(sp.label()).append("卖得最多的是").append(all.get(0).getLabel())
                .append("，业绩 ").append(yuan(all.get(0).getValue()));
        for (int i = 1; i < a.getRows().size(); i++) {
            sb.append(i == 1 ? "；后面是" : "、").append(a.getRows().get(i).getLabel()).append(" ").append(yuan(a.getRows().get(i).getValue()));
        }
        a.setAnswer(sb.append("。").toString());
        return a;
    }

    /** "前三""前 5 名""top3"：要列几个，1 到 10，没说是 3 */
    private static int topN(String s) {
        Matcher m = P_TOP_N.matcher(s);
        if (!m.find()) {
            return 3;
        }
        String g = m.group(2);
        int n = g.matches("[0-9]+") ? Integer.parseInt(g) : "一二三四五六七八九十".indexOf(g) + 1;
        if ("两".equals(g)) {
            n = 2;
        }
        return Math.max(1, Math.min(10, n));
    }

    // ---------- 三、签单 ----------

    private Answer credit() {
        Answer a = answer(CREDIT_UNPAID, null);
        a.setUnit("fen");
        List<BarCreditTabDO> tabs = unpaidCredits();
        int amount = tabs.stream().mapToInt(t -> nz(t.getAmount())).sum();
        Map<String, Integer> bySigner = new LinkedHashMap<>();
        tabs.forEach(t -> bySigner.merge(t.getSigner() == null ? "" : t.getSigner(), nz(t.getAmount()), Integer::sum));
        List<Row> rows = bySigner.entrySet().stream().map(e -> new Row(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(Row::getValue).reversed()).limit(10).collect(Collectors.toCollection(ArrayList::new));
        a.setAmount(amount);
        a.setCount(tabs.size());
        a.setRows(rows);
        a.setAnswer(tabs.isEmpty() ? "现在没有没回款的签单。"
                : "还有 " + tabs.size() + " 笔签单没收，一共 " + yuan(amount) + "；最多的是" + rows.get(0).getLabel() + " " + yuan(rows.get(0).getValue()) + "。");
        return a;
    }

    // ---------- 四、会员充值 ----------

    private Answer topup(String s) {
        Span sp = span(s, "today");
        Answer a = answer(MEMBER_TOPUP, sp);
        a.setUnit("fen");
        if (!moduleService.isOn(BarModules.MEMBER)) {
            return off(a, "会员储值");
        }
        List<BarMemberHook.TopupPerf> list = sp.shift() != null ? statsService.topupsOfShift(sp.shift().getId()) : statsService.topupsOf(sp.range());
        // 本金：充值是正、撤回是负，加起来就是看板上的"充值"（BarMemberService.topupOf 是同一批流水）
        int amount = sp.shift() != null ? list.stream().mapToInt(BarMemberHook.TopupPerf::principal).sum() : memberService.topupOf(sp.range());
        int count = list.stream().mapToInt(BarMemberHook.TopupPerf::sign).sum();
        Map<String, Integer> byLabel = new LinkedHashMap<>();
        byLabel.put("微信", 0);
        byLabel.put("支付宝", 0);
        byLabel.put("现金", 0);
        list.forEach(t -> {
            Integer pm = t.payMethod();
            String lb;
            if (pm != null && (pm == BarPaymentDO.METHOD_WECHAT || pm == BarPaymentDO.METHOD_ALIPAY || pm == BarPaymentDO.METHOD_CASH)) {
                lb = methodName(pm);
            } else {
                lb = BarPayMethodService.displayName(t.payMethodName(), pm, null);
            }
            byLabel.merge(lb, t.principal(), Integer::sum);
        });
        List<Row> rows = new ArrayList<>();
        byLabel.forEach((lb, v) -> addRow(rows, lb, v));
        a.setAmount(amount);
        a.setCount(count);
        a.setRows(rows);
        a.setAnswer(noShiftNote(sp) + (count == 0 && amount == 0 ? sp.label() + "还没有会员充值。"
                : sp.label() + "会员卡充了 " + count + " 笔，本金一共 " + yuan(amount) + "（赠送的不算）。"));
        return a;
    }

    // ---------- 五、赠了多少 ----------

    /** 赠了多少酒：没说时间的按本班（没有开着的班按今天）。只算手动送的（看板、交班单上的"赠"），按优惠送的另说一句 */
    private Answer giftsAsked(String s) {
        Span sp = span(s, "shift");
        Answer a = answer(GIFTS, sp);
        a.setUnit("fen");
        BarStatsService.Losses l = sp.shift() != null ? statsService.lossesOfShift(sp.shift().getId()) : statsService.losses(sp.range());
        List<Row> rows = new ArrayList<>();
        l.getByUser().entrySet().stream().filter(e -> e.getValue().getGiftAmount() != 0)
                .sorted((x, y) -> y.getValue().getGiftAmount() - x.getValue().getGiftAmount())
                .forEach(e -> rows.add(new Row(staffNameService.getNickname(e.getKey()), e.getValue().getGiftAmount())));
        a.setAmount(l.getGiftAmount());
        a.setCount(l.getGiftCount());
        a.setRows(rows);
        a.setAnswer(noShiftNote(sp) + sp.label() + "手动赠送 " + l.getGiftCount() + " 份，按原价 " + yuan(l.getGiftAmount())
                + (l.getPromoGiftAmount() != 0 ? "；另有按优惠送的 " + yuan(l.getPromoGiftAmount()) : "") + "。");
        return a;
    }

    // ---------- 六、哪款酒卖得最好 ----------

    /** 按卖出去的份数（出品统计的口径：点的 − 退的，再去掉送的；在座没结的单也算）。只数份数，不带钱 */
    private Answer bestProduct(String s) {
        Span sp = span(s, "today");
        Answer a = answer(BEST_PRODUCT, sp);
        a.setUnit("qty");
        BarOutputService.Board board = sp.shift() != null ? outputService.boardOfShift(sp.shift().getId()) : outputService.board(sp.range());
        List<Row> all = new ArrayList<>();
        board.getProducts().forEach(r -> {
            int sold = r.getQuantity() - r.getVoidMadeQuantity() - r.getGiftQuantity();
            if (sold > 0) {
                all.add(new Row(r.getName(), sold));
            }
        });
        // 份数多的在前；一样多的照出品统计原来的先后
        List<Row> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparingInt(Row::getValue).reversed());
        a.setRows(new ArrayList<>(sorted.subList(0, Math.min(5, sorted.size()))));
        if (sorted.isEmpty()) {
            a.setCount(0);
            a.setAnswer(noShiftNote(sp) + sp.label() + "还没有卖出去的酒。");
            return a;
        }
        a.setCount(sorted.get(0).getValue());
        StringBuilder sb = new StringBuilder(noShiftNote(sp)).append(sp.label()).append("卖得最好的是").append(sorted.get(0).getLabel())
                .append("，卖了 ").append(sorted.get(0).getValue()).append(" 份");
        if (sorted.size() > 1) {
            sb.append("；其次是").append(sorted.get(1).getLabel()).append(" ").append(sorted.get(1).getValue()).append(" 份");
        }
        a.setAnswer(sb.append("。").toString());
        return a;
    }

    // ---------- 七、本班应有现金 ----------

    private Answer shiftCash() {
        // 0.6.10 盲盘交班严防漏底：进行中的班在提交实点前，非店主一律不得通过 AI 问数偷看应有现金
        if (!permService.current().isOwner()) {
            Answer a = answer(SHIFT_CASH, null);
            a.setOk(false);
            a.setUnit("fen");
            a.setReason("blind_shift_protected");
            a.setAnswer("盲盘交班规矩：交班前本班应有现金只对店主可见，请按钱箱实际清点数盲盘。");
            return a;
        }
        BarShiftDO open = shiftService.getOpen();
        if (open == null) {
            Answer a = answer(SHIFT_CASH, null);
            a.setOk(false);
            a.setUnit("fen");
            a.setReason("no_open_shift");
            a.setAnswer("现在没有开着的班，没有应有现金这个数。");
            return a;
        }
        Answer a = answer(SHIFT_CASH, new Span("本班", BarBizDayService.day(BarBizDayService.bizDateOf(open)), open, true));
        a.setUnit("fen");
        BarShiftDO.Report r = shiftService.report(open);
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("备用金", r.getFloatAmount()));
        rows.add(new Row("现金收款", r.getCashIn()));
        rows.add(new Row("现金充值", r.getCashTopup()));
        rows.add(new Row("现金退款", -r.getCashRefund()));
        rows.add(new Row("现金支出", -r.getCashExpense()));
        a.setAmount(r.getCashExpected());
        a.setRows(rows);
        a.setAnswer("本班钱箱里应有现金 " + yuan(r.getCashExpected()) + "：备用金 " + yuan(r.getFloatAmount()) + "，现金收款 " + yuan(r.getCashIn())
                + (r.getCashTopup() != 0 ? "，现金充值 " + yuan(r.getCashTopup()) : "")
                + (r.getCashRefund() != 0 ? "，现金退款 " + yuan(r.getCashRefund()) : "")
                + (r.getCashExpense() != 0 ? "，现金支出 " + yuan(r.getCashExpense()) : "") + "。");
        return a;
    }

    // ---------- 八、订了哪几桌 ----------

    /** 今晚（或者明天、后天）订的台：退了定金释台的不算（跟销售业绩排行的"订了几桌"同一批）。金额是定金合计 */
    private Answer reservations(String s) {
        LocalDate day = BarReservationService.today();
        String label = "今晚";
        if (s.contains("后天")) {
            day = day.plusDays(2);
            label = "后天";
        } else if (s.matches(".*(明天|明晚|明日).*")) {
            day = day.plusDays(1);
            label = "明天";
        } else if (s.matches(".*(昨天|昨晚|昨日).*")) {
            day = day.minusDays(1);
            label = "昨晚";
        }
        Answer a = answer(RESERVATIONS, new Span(label, BarBizDayService.day(day), null, false));
        a.setUnit("fen");
        List<BarReservationDO> list = new ArrayList<>(reservationService.bookedOf(day, day));
        list.sort(Comparator.comparing((BarReservationDO r) -> r.getArriveTime() == null ? "" : r.getArriveTime())
                .thenComparing(r -> r.getTableNo() == null ? "" : r.getTableNo()).thenComparing(BarReservationDO::getId));
        List<Row> rows = new ArrayList<>();
        for (BarReservationDO r : list) {
            String state = Integer.valueOf(BarReservationDO.STATUS_ARRIVED).equals(r.getStatus()) ? "已到店"
                    : Integer.valueOf(BarReservationDO.STATUS_FORFEITED).equals(r.getStatus()) ? "爽约没收" : "待到店";
            rows.add(new Row(r.getTableNo() + " " + (r.getName() == null || r.getName().isBlank() ? "预订客人" : r.getName()) + " " + nz(r.getGuests()) + "位 " + (r.getArriveTime() == null ? "" : r.getArriveTime() + " ") + state,
                    nz(r.getDeposit())));
        }
        int deposit = list.stream().mapToInt(r -> nz(r.getDeposit())).sum();
        a.setAmount(deposit);
        a.setCount(list.size());
        a.setRows(rows);
        a.setAnswer(list.isEmpty() ? label + "还没有订台。"
                : label + "订了 " + list.size() + " 桌：" + list.stream().map(BarReservationDO::getTableNo).collect(Collectors.joining("、"))
                + "，定金一共 " + yuan(deposit) + "。");
        return a;
    }

    // ---------- 小工具 ----------

    /** 模块没开通：如实说，不给数 */
    private static Answer off(Answer a, String moduleName) {
        a.setOk(false);
        a.setReason("module_off");
        a.setAmount(null);
        a.setCount(null);
        a.setRows(null);
        a.setAnswer(moduleName + "模块没开通，这个问题答不了。");
        return a;
    }

    private static void addRow(List<Row> rows, String label, int value) {
        if (value != 0) {
            rows.add(new Row(label, value));
        }
    }

    private static String methodName(Integer method) {
        return method != null && method >= 1 && method < METHODS.length ? METHODS[method] : "其他";
    }

    /** 金额写成 ¥1,234 这样（有零头的带两位小数）；负数的减号在 ¥ 前面 */
    static String yuan(int fen) {
        long abs = Math.abs((long) fen);
        String body = String.format("%,d", abs / 100) + (abs % 100 == 0 ? "" : String.format(".%02d", abs % 100));
        return (fen < 0 ? "−" : "") + "¥" + body;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /** 按先后放的一个小对象：键、值、键、值…… */
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    // ---------- 回给界面的样子 ----------

    /** 口语问数的回答 */
    @Data
    public static class Answer {
        /** 认出来问的是哪一类：revenue、topSeller、creditUnpaid、memberTopup、gifts、bestProduct、shiftCash、reservations；认不出来是 unknown */
        private String intent;
        /** 答上来了没有。认不出来、模块没开通是假 */
        private boolean ok;
        /** 一句人话 */
        private String answer;
        /** 这个问题的那个数，单位：分。没有（认不出来、没开通、问的是份数）是空 */
        private Integer amount;
        /** 支撑它的条数：几单、几笔、几个人、几份、几桌。没有是空 */
        private Integer count;
        /** 支撑它的几行。没有是空 */
        private List<Row> rows;
        /** 算的是哪一段营业日。跟时间没关系的（签单）是空 */
        private Range range;
        /** rows 里的 value 是什么：fen 金额（分）、qty 份数 */
        private String unit;
        /** 答不上来的原因：unknown 认不出来、module_off 模块没开通、no_open_shift 现在没有开着的班。答上来了是空 */
        private String reason;
    }

    @Data
    @lombok.AllArgsConstructor
    @lombok.NoArgsConstructor
    public static class Row {
        private String label;
        private int value;
    }

    @Data
    @lombok.AllArgsConstructor
    @lombok.NoArgsConstructor
    public static class Range {
        private String from;
        private String to;
        private String label;
    }

}
