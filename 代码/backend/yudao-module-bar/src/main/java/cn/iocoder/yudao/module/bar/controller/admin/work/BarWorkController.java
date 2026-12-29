package cn.iocoder.yudao.module.bar.controller.admin.work;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarLedgerService;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 工作台上的数。
 * - 老板的工作台（/boss）：全店的实收、走势、收款方式、单数、送退款、优惠，要店主或者岗位有"看营业数"。
 * - "每人卖了多少"收进了"业绩和提成"模块：我本班的业绩（/mine）要开通了才能看，开通了人人能看自己的；
 *   老板工作台上每个人的业绩也要开通了才有，没开通是空列表。交班单上每个人卖了多少不归这里管，照旧都有。
 *   这里只读"开没开通"的开关（BarModuleService），不调业绩模块的代码，核心照样不依赖模块。
 * - 整改 D：赠送只算手动送的、扣掉送了又退的；退单下面单列出品后退（谁退了几份）；预设优惠今天用了几次、让了多少
 *   （核心从结清记录、赠送记录就数得出来，开没开通预设优惠由界面决定显示不显示）。客人自助那一行排最后。
 * "今天、本周、本月"都按营业日算（见 BarBizDayService）；"本班"是现在进行中的那一班。
 */
@Tag(name = "酒吧 - 工作台")
@RestController
@RequestMapping("/bar/work")
public class BarWorkController {

    @Resource
    private BarStatsService statsService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarLedgerService ledgerService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPayService payService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarMemberService memberService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarReservationService reservationService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarTeamRankService teamRankService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarDeptService deptService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarOrderService orderService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarDashboardCardsService dashboardCardsService;

    @GetMapping("/mine")
    @Operation(summary = "我本班的业绩。要开通业绩和提成；没有进行中的班就是 0")
    public CommonResult<MineRespVO> mine() {
        moduleService.require(BarModules.PERF);
        MineRespVO vo = new MineRespVO();
        vo.setAmount(0);
        vo.setOrderCount(0);
        BarShiftDO open = shiftService.getOpen();
        if (open != null) {
            BarStatsService.Perf perf = statsService.performanceOfShift(open.getId())
                    .getOrDefault(SecurityFrameworkUtils.getLoginUserId(), new BarStatsService.Perf());
            vo.setAmount(perf.getAmount());
            vo.setOrderCount(perf.getOrderCount());
            vo.setShiftId(open.getId());
        }
        return success(vo);
    }

    @GetMapping("/closing-meta")
    @Operation(summary = "1.4.0 #18 (Helium P2-6)：打烊战报脱敏元信息（仅含营业夜数与最晚结账时刻，零金额泄露）")
    public CommonResult<Map<String, Object>> closingMeta() {
        permService.requireReportModule("打烊战报", "closing_poster");
        BarStatsService.Pulse pulse = statsService.pulse("today", null, 0);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("bizDate", pulse.getFrom());
        out.put("nights", pulse.getNights());
        out.put("lastSettleAt", pulse.getLastSettleAt());
        return success(out);
    }

    @GetMapping("/pulse")
    @Operation(summary = "6.2 老板看板：一段时间（today、week、month）的实收、结了几单、各渠道实收和走势上的几个点。"
            + "date 是那一段里的任意一天（不填是今天），back 是再往前翻几段（1 = 昨日、上周、上月）。要看营业数")
    public CommonResult<BarStatsService.Pulse> pulse(@RequestParam(value = "range", required = false) String range,
                                                     @RequestParam(value = "date", required = false) String date,
                                                     @RequestParam(value = "back", required = false) Integer back) {
        permService.requireBoardData();
        BarStatsService.Pulse pulse = statsService.pulse(range, parseDay(date), back == null ? 0 : back);
        // 0.6.0 会员储值：这一段充了多少（不算实收）、扣卡消费了多少（实收里方式 5 那一路）
        if (moduleService.isOn(BarModules.MEMBER)) {
            pulse.setMemberTopup(memberService.topupOf(new BarBizDayService.DateRange(pulse.getFrom(), pulse.getTo())));
            pulse.setMemberSpend(pulse.getMethods() == null ? 0 : pulse.getMethods().getOrDefault(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_MEMBER, 0));
        }
        // 0.9.3 #17 #18 会员消费拆本金、赠送，收款总额、营业额（不管会员储值开没开：关了以后老数据照样要对得上）
        fillReceived(pulse);
        // 这一段里每个人的业绩（开通了业绩和提成才有）：高的在前，客人自助不列；非店主且有部门范围限制时同步收窄
        if (moduleService.isOn(BarModules.PERF)) {
            Set<Long> allowedPulseStaff = deptService.allowedDeptUserIds(permService.current());
            pulse.setStaff(statsService.performance(new BarBizDayService.DateRange(pulse.getFrom(), pulse.getTo())).entrySet().stream()
                    .filter(e -> !Objects.equals(e.getKey(), BarShareService.SELF_ORDER) && e.getValue().getAmount() > 0)
                    .filter(e -> allowedPulseStaff == null || allowedPulseStaff.contains(e.getKey()))
                    // 0.9.4 #4：按有效业绩（业绩 − 充值本金）排，同额按业绩、再按人，跟销售业绩排行的前三一致
                    .sorted(Comparator.<Map.Entry<Long, BarStatsService.Perf>>comparingInt(e -> e.getValue().getAmount() - e.getValue().getTopupAmount()).reversed()
                            .thenComparing(Comparator.<Map.Entry<Long, BarStatsService.Perf>>comparingInt(e -> e.getValue().getAmount()).reversed())
                            .thenComparing(Map.Entry.comparingByKey()))
                    .map(e -> new BarStatsService.PulseStaff(staffNameService.getNickname(e.getKey()), e.getValue().getAmount(), e.getValue().getOrderCount(),
                            e.getValue().getAmount() - e.getValue().getTopupAmount()))
                    .toList());
        }
        // 支出：开通了记账、这个人能看账，才带上
        if (moduleService.isOn(BarModules.LEDGER) && permService.current().isCanSeeBooks()) {
            // 记账那边一段营业日不能跨月（本周可能从上个月最后几天算起）：按月切开，一段段算了加起来
            int expense = 0, fixed = 0;
            for (java.time.LocalDate d = pulse.getFrom(); !d.isAfter(pulse.getTo()); ) {
                java.time.LocalDate end = d.withDayOfMonth(d.lengthOfMonth());
                if (end.isAfter(pulse.getTo())) {
                    end = pulse.getTo();
                }
                BarLedgerService.Part part = ledgerService.part(new BarBizDayService.DateRange(d, end));
                expense += part.getExpense();
                fixed += part.getFixed();
                d = end.plusDays(1);
            }
            pulse.setExpense(expense);
            pulse.setFixed(fixed);
        }
        return success(pulse);
    }

    /**
     * 0.9.3 #17 #18：memberSpend = 方式 5 的净额；赠送那一截从会员卡流水取（BarMemberHook），本金 = memberSpend − 赠送（两个加起来一定等于 memberSpend）；
     * cardTopup = 充值本金净额（撤回的减掉，赠送不算）；营业额 = 四渠道实收 + memberSpend；收款总额 = 四渠道实收 + cardTopup。
     * 所以 收款总额 = 微信 + 支付宝 + 现金 + 团购 + cardTopup = 营业额 + cardTopup − (本金 + 赠送)，两式恒等、0 分尾差
     */
    private void fillReceived(BarStatsService.Pulse pulse) {
        BarBizDayService.DateRange range = new BarBizDayService.DateRange(pulse.getFrom(), pulse.getTo());
        int memberSpend = pulse.getMethods() == null ? 0
                : pulse.getMethods().getOrDefault(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO.METHOD_MEMBER, 0);
        int giftSpend = memberService.giftSpendOf(range);
        int cardTopup = memberService.topupOf(range);
        pulse.setMemberGiftSpend(giftSpend);
        pulse.setMemberPrincipalSpend(memberSpend - giftSpend);
        pulse.setCardTopup(cardTopup);
        pulse.setTurnover(pulse.getRev() + memberSpend);
        pulse.setTotalReceived(pulse.getRev() + cardTopup);
    }

    @GetMapping("/team-rank")
    @Operation(summary = "0.6.4 销售业绩排行：一段时间里每个人的实收业绩（充卡计、扣卡消费不计）、销售业绩（折前）、笔数、订了几桌，和按桌的明细。"
            + "参数跟 /pulse 一样（range、date、back），看的是同一段营业日。要看营业数；每个人那一栏要开通业绩和提成，提成要看账和提成")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarTeamRankService.Rank> teamRank(
            @RequestParam(value = "range", required = false) String range,
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "back", required = false) Integer back) {
        permService.requireReportModule("营销业绩", "rpt_mkt");
        cn.iocoder.yudao.module.bar.service.BarTeamRankService.Rank rank =
                teamRankService.rank(statsService.pulseSpan(range, parseDay(date), back == null ? 0 : back).whole());
        // 1.1.0 Batch 2：非店主且配置了 view_dept_ids 部门范围时，仅保留授权部门子树的业绩排行并重算汇总
        Set<Long> allowed = deptService.allowedDeptUserIds(permService.current());
        if (allowed != null && rank.getStaff() != null) {
            List<cn.iocoder.yudao.module.bar.service.BarTeamRankService.Staff> filtered = rank.getStaff().stream()
                    .filter(s -> s.getUserId() != null && allowed.contains(s.getUserId()))
                    .toList();
            rank.setStaff(filtered);
            rank.setTotalAmount(filtered.stream().mapToInt(cn.iocoder.yudao.module.bar.service.BarTeamRankService.Staff::getAmount).sum());
            rank.setTotalSales(filtered.stream().mapToInt(cn.iocoder.yudao.module.bar.service.BarTeamRankService.Staff::getSalesAmount).sum());
            rank.setTotalEffective(filtered.stream().mapToInt(cn.iocoder.yudao.module.bar.service.BarTeamRankService.Staff::getEffectiveAmount).sum());
            rank.setTotalOrderSales(filtered.stream().mapToInt(cn.iocoder.yudao.module.bar.service.BarTeamRankService.Staff::getOrderSalesAmount).sum());
        }
        return success(rank);
    }

    @GetMapping("/dashboard-cards")
    @Operation(summary = "0.9.0 #3/#11 老板看板扩展模块：桌台排行、酒水销售排行(按分类)、出品状况(售+赠)、营销赠送金额明细、服务员点单业绩排行")
    public CommonResult<BarDashboardCardsService.DashboardCardsVO> dashboardCards(
            @RequestParam(value = "range", required = false) String range,
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "back", required = false) Integer back) {
        permService.requireBoardData();
        return success(dashboardCardsService.load(statsService.pulseSpan(range, parseDay(date), back == null ? 0 : back).whole()));
    }

    @GetMapping("/audit")
    @Operation(summary = "6.2 风控日志里今天的另外几样（退单、赠送、退款在 day-log 里）：改收款方式、签单、盲盘交班的现金差额。要看营业数或者有交班权限。"
            + "带 from、to（营业日，两头都含，最多 62 天）是看板翻到过去时用的，要看营业数")
    public CommonResult<List<AuditVO>> audit(@RequestParam(value = "from", required = false) String from,
                                             @RequestParam(value = "to", required = false) String to) {
        java.time.LocalDate today = bizDayService.today();
        java.time.LocalDate first = parseDay(from), last = parseDay(to);
        if (first == null && last == null) {
            permService.requireShiftOrReportModule("风控日志", "audit_log", "shift_close", "rpt_order");
            first = today;
            last = today;
        } else {
            permService.requireReportModule("风控日志", "audit_log");
            if (first == null || last == null || first.isAfter(last) || last.isAfter(today)
                    || java.time.temporal.ChronoUnit.DAYS.between(first, last) > 62) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                        cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID);
            }
        }
        Map<Long, String> names = new java.util.HashMap<>();
        java.util.function.Function<Long, String> name = id -> id == null ? null : names.computeIfAbsent(id, staffNameService::getNickname);
        List<AuditVO> out = new java.util.ArrayList<>();
        for (java.time.LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            auditOfDay(day, name, out);
        }
        out.sort(Comparator.comparing(AuditVO::getAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return success(out);
    }

    /** 日期参数：不填是空；写得不对报"日期不对" */
    private static java.time.LocalDate parseDay(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(date.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID);
        }
    }

    private void auditOfDay(java.time.LocalDate day, java.util.function.Function<Long, String> name, List<AuditVO> out) {
        payService.methodLogsOn(day).forEach(l -> {
            AuditVO vo = new AuditVO();
            vo.setKind("method");
            vo.setAt(l.getChangedAt());
            vo.setOrderId(l.getOrderId());
            vo.setAmount(l.getAmount());
            vo.setFromMethod(l.getFromMethod());
            vo.setToMethod(l.getToMethod());
            vo.setFromPayMethodName(l.getFromPayMethodName());
            vo.setToPayMethodName(l.getToPayMethodName());
            vo.setWho(name.apply(l.getChangedBy()));
            out.add(vo);
        });
        payService.creditTabsOn(day).forEach(t -> {
            AuditVO vo = new AuditVO();
            vo.setKind("credit");
            vo.setAt(t.getSignedAt());
            vo.setOrderId(t.getOrderId());
            vo.setTableNo(t.getTableNo());
            vo.setAmount(t.getAmount());
            vo.setSigner(t.getSigner());
            vo.setStatus(t.getStatus());
            vo.setWho(name.apply(t.getSignedBy()));
            out.add(vo);
        });
        shiftService.blindShiftsOn(day).forEach(sh -> {
            AuditVO vo = new AuditVO();
            vo.setKind("shift");
            vo.setAt(sh.getClosedAt());
            vo.setAmount(sh.getCashDiff());
            vo.setCashCounted(sh.getCashCounted());
            vo.setPending(Boolean.TRUE.equals(sh.getAcceptPending()));
            vo.setWho(name.apply(sh.getClosedBy()));
            out.add(vo);
        });
        shiftService.openFloatChangesOn(day).forEach(c -> {
            AuditVO vo = new AuditVO();
            vo.setKind("floatChange");
            vo.setAt(c.getChangedAt());
            vo.setCashCounted(c.getFromAmount());
            vo.setAmount(c.getToAmount());
            vo.setWho(name.apply(c.getChangedBy()));
            out.add(vo);
        });
        // 0.6.0 撤回的会员充值（把收进来的钱退出去了）
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO> cards = new java.util.HashMap<>();
        memberService.undosOn(day).forEach(u -> {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO card = cards.computeIfAbsent(u.getCardId(), memberService::get);
            AuditVO vo = new AuditVO();
            vo.setKind("topupUndo");
            vo.setAt(u.getOperatedAt());
            vo.setAmount(-u.getPrincipalDelta());
            vo.setFromMethod(u.getPayMethod());
            vo.setFromPayMethodName(cn.iocoder.yudao.module.bar.service.BarPayMethodService.displayName(
                    u.getPayMethodName(), u.getPayMethod(), null));
            vo.setSigner(card == null ? null : (card.getName() == null || card.getName().isBlank() ? "尾号 " + card.getPhoneTail() : card.getName()));
            vo.setWho(name.apply(u.getOperatorId()));
            out.add(vo);
        });
        // 0.6.10 带赠金的会员充值 & 手填团购券（含无码提示）全量进老板风控雷达
        memberService.giftTopupsOn(day).forEach(t -> {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO card = cards.computeIfAbsent(t.getCardId(), memberService::get);
            AuditVO vo = new AuditVO();
            vo.setKind("topupGift");
            vo.setAt(t.getOperatedAt());
            vo.setAmount(t.getGiftDelta());
            vo.setCashCounted(t.getPrincipalDelta());
            vo.setFromMethod(t.getPayMethod());
            vo.setFromPayMethodName(cn.iocoder.yudao.module.bar.service.BarPayMethodService.displayName(
                    t.getPayMethodName(), t.getPayMethod(), null));
            vo.setTableNo(t.getTableNo());
            vo.setSigner(card == null ? null : (card.getName() == null || card.getName().isBlank() ? "尾号 " + card.getPhoneTail() : card.getName()));
            vo.setWho(name.apply(t.getOperatorId()));
            out.add(vo);
        });
        java.util.List<cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO> manuals = payService.manualGrouponsOn(day);
        if (!manuals.isEmpty()) {
            Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> ordMap = orderService.getOrderMap(
                    manuals.stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO::getOrderId).toList());
            manuals.forEach(p -> {
                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o = ordMap.get(p.getOrderId());
                AuditVO vo = new AuditVO();
                vo.setKind("manualGroupon");
                vo.setAt(p.getPaidAt());
                vo.setOrderId(p.getOrderId());
                vo.setTableNo(o == null ? null : o.getTableNo());
                vo.setAmount(p.getAmount());
                vo.setSigner(p.getCouponCode() == null || p.getCouponCode().isBlank() ? "未填券码" : "券码 " + p.getCouponCode());
                vo.setWho(name.apply(p.getReceivedBy()));
                out.add(vo);
            });
        }
        reservationService.canceledOn(day).forEach(r -> {
            AuditVO vo = new AuditVO();
            vo.setKind("reserve");
            vo.setAt(r.getHandledAt());
            vo.setTableNo(r.getTableNo());
            vo.setAmount(r.getDeposit());
            vo.setSigner(r.getName());
            vo.setStatus(r.getStatus());
            vo.setWho(name.apply(r.getHandledBy()));
            out.add(vo);
        });
    }

    @Data
    public static class AuditVO {
        /** method 改收款方式、credit 签单、shift 盲盘交班、reserve 预订取消（status 2 退定金 3 没收；signer 是客人称呼，amount 是定金）、
         * topupUndo 撤回会员充值（amount 是撤回的本金，fromMethod 是当初怎么充的，signer 是会员称呼或尾号） */
        private String kind;
        private java.time.LocalDateTime at;
        private Long orderId;
        private String tableNo;
        /** 改收款方式、签单：这一笔多少钱；盲盘交班：现金差额（实点 − 应有）。单位：分 */
        private Integer amount;
        private Integer fromMethod;
        private Integer toMethod;
        private String fromPayMethodName;
        private String toPayMethodName;
        private String signer;
        /** 签单：0 没回款 1 已回款 2 作废 */
        private Integer status;
        private Integer cashCounted;
        /** 盲盘交班：还等着验收 */
        private Boolean pending;
        private String who;
    }

    @GetMapping("/boss")
    @Operation(summary = "老板的工作台：今天、本周、本月的实收，收款方式，每个人的业绩（要开通业绩和提成），今天送了退了多少、出品后退、预设优惠用了多少。要看营业数")
    public CommonResult<BossRespVO> boss() {
        permService.requireBoardData();
        BarStatsService.BossBoard board = statsService.bossBoard();
        BossRespVO vo = new BossRespVO();
        vo.setBizDate(board.getBizDate().toString());
        vo.setWeekday(board.getWeekday());
        vo.setDayStart(board.getDayStart());
        vo.setToday(board.getToday());
        vo.setLastWeekSameTime(board.getLastWeekSameTime());
        vo.setWeek(board.getWeek());
        vo.setMonth(board.getMonth());
        vo.setHourly(board.getHourly());
        vo.setOrderCount(board.getOrderCount());
        vo.setMethods(board.getMethods().entrySet().stream().map(e -> {
            MethodVO m = new MethodVO();
            m.setMethod(e.getKey());
            m.setAmount(e.getValue());
            return m;
        }).toList());
        // 每个人的业绩收进了"业绩和提成"模块：没开通的店是空列表。业绩高的在前，客人自助排最后；尊重部门范围限制
        Set<Long> allowedBossStaff = deptService.allowedDeptUserIds(permService.current());
        vo.setStaff(!moduleService.isOn(BarModules.PERF) ? List.of() : board.getStaff().entrySet().stream()
                .filter(e -> allowedBossStaff == null || allowedBossStaff.contains(e.getKey()))
                .map(e -> {
            StaffVO s = new StaffVO();
            s.setUserId(e.getKey());
            s.setName(staffNameService.getNickname(e.getKey()));
            s.setAmount(e.getValue().getAmount());
            s.setOrderCount(e.getValue().getOrderCount());
            return s;
        }).sorted(Comparator.comparing((StaffVO s) -> Objects.equals(s.getUserId(), BarShareService.SELF_ORDER))
                .thenComparing(Comparator.comparingInt(StaffVO::getAmount).reversed())
                .thenComparing(StaffVO::getUserId)).toList());
        vo.setGiftCount(board.getGiftCount());
        vo.setGiftAmount(board.getGiftAmount());
        vo.setVoidCount(board.getVoidCount());
        vo.setVoidAmount(board.getVoidAmount());
        vo.setVoidMadeCount(board.getVoidMadeCount());
        vo.setVoidMadeAmount(board.getVoidMadeAmount());
        vo.setVoidMadeBy(board.getVoidMadeBy().stream().map(v -> {
            VoidMadeVO m = new VoidMadeVO();
            m.setUserId(v.getUserId());
            m.setName(staffNameService.getNickname(v.getUserId()));
            m.setCount(v.getCount());
            m.setAmount(v.getAmount());
            return m;
        }).toList());
        vo.setPromoCount(board.getPromoCount());
        vo.setPromoAmount(board.getPromoAmount());
        vo.setRefundCount(board.getRefundCount());
        vo.setRefundAmount(board.getRefundAmount());
        return success(vo);
    }

    /** 金额单位是分 */
    @Data
    public static class MineRespVO {
        /** 本班的业绩 */
        private Integer amount;
        /** 本班结清的单里，有几张单上有我点的酒（反结账的减掉） */
        private Integer orderCount;
        /** 现在进行中的那一班。没有进行中的班是空，上面两个数是 0 */
        private Long shiftId;
    }

    /** 金额单位都是分 */
    @Data
    public static class BossRespVO {
        /** 今天的营业日，形如 2026-11-29 */
        private String bizDate;
        /** 今天的营业日是星期几：1 周一 …… 7 周日 */
        private Integer weekday;
        /** 走势从几点画起：今天最早那一班开班的那个钟头。今天还没开过班是空（不画走势） */
        private LocalDateTime dayStart;
        private Integer today;
        /** 上周同一个营业日、到这个钟点为止的实收。没有就是 0 */
        private Integer lastWeekSameTime;
        /** 本周：周一到今天 */
        private Integer week;
        /** 本月：1 号到今天 */
        private Integer month;
        /** 今天每个钟头的实收，从 dayStart 那个钟头排起 */
        private List<Integer> hourly;
        /** 今天结清了几张单（反结账的减掉） */
        private Integer orderCount;
        private List<MethodVO> methods;
        /** 每个人今天的业绩，高的在前；客人自助（userId 0）排最后。店里没开通业绩和提成是空列表 */
        private List<StaffVO> staff;
        /** 赠送：手动送的几份、多少钱，扣掉送了又退的（那杯算退单）。按优惠送的在 promoCount、promoAmount 里 */
        private Integer giftCount;
        private Integer giftAmount;
        /** 退单：全部，含出品后退 */
        private Integer voidCount;
        private Integer voidAmount;
        /** 其中出品后退：几份、多少钱 */
        private Integer voidMadeCount;
        private Integer voidMadeAmount;
        /** 今天谁出品后退了几份、多少钱（记在动手退的人头上），多的在前 */
        private List<VoidMadeVO> voidMadeBy;
        /** 预设优惠今天用了几次、让了多少：打折满减按结清的单（反结账的减掉，挂着让了 0 元的不算），加上按优惠送的酒 */
        private Integer promoCount;
        private Integer promoAmount;
        private Integer refundCount;
        private Integer refundAmount;
    }

    @Data
    public static class MethodVO {
        /** 1 微信 2 支付宝 3 现金 4 团购券 */
        private Integer method;
        private Integer amount;
    }

    @Data
    public static class StaffVO {
        private Long userId;
        /** 名字。客人自己扫码点的那一行叫"客人自助" */
        private String name;
        private Integer amount;
        private Integer orderCount;
    }

    /** 一个人今天出品后退了几份、多少钱 */
    @Data
    public static class VoidMadeVO {
        private Long userId;
        private String name;
        private Integer count;
        private Integer amount;
    }

}
