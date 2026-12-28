package cn.iocoder.yudao.module.bar.controller.admin.perf;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.http.HttpUtils;
import cn.iocoder.yudao.framework.excel.core.handler.ColumnWidthMatchStyleStrategy;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCommissionRuleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarGrouponMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.*;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERF_RANGE_INVALID;

/**
 * 业绩和提成的接口（增值模块）。每个接口进门先看这家店开没开通。谁能看什么：
 * - 自己的业绩提成（/mine）、提成规则（/rule），开通了人人能看（店员手机上"提成规则"、业绩页的规则摘要都用 /rule，
 *   指定酒款、团购套餐每份多少都在里面）。规则页上指定酒款、团购套餐本月卖了几份要"看营业数"，提了多少要"看账和提成"，没有就是空。
 * - 全店的业绩排行（/board）要"看营业数"；排行里的提成那几栏（含套餐提成、套餐份数）要"看账和提成"，没有就是空（业绩、单数照给）。
 * - 月度提成表和导出（/month、/month-export）要"看账和提成"。
 * - 改提成规则只有店主（BarRoles.OWNER）。规则里的团购套餐（整改 C）跟指定酒款一起存，删掉的套餐保存时自动去掉（见 BarPerfService）。
 * 整改 D：每一行多回 owner（店主只算业绩不算提成，提成几栏都是 0，界面写"不计提成"）；客人自助那一行叫"客人自助"、排最后；
 * 月度提成表和导出列全员（这个月有数的人，加上现在在职、那个月月底以前建的账号，没卖的一行全是 0，排在有数的人后面）；
 * 保存规则回酒单上已经删掉、这次自动去掉的名字（dropped）；第一次设规则能选"本月已结的单也算"（canBackdate、fromMonthStart）。
 * "今天、本周、本月、某个月"都按营业日算（见 BarBizDayService）；"本班"是现在进行中的那一班。
 */
@Tag(name = "酒吧 - 业绩和提成")
@RestController
@RequestMapping("/bar/perf")
@Validated
public class BarPerfController {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** 导出的备注：店主那一行 */
    private static final String OWNER_REMARK = "店主不计提成";

    @Resource
    private BarPerfService perfService;
    @Resource
    private BarWaiterPerfService waiterPerfService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarGrouponMapper grouponMapper;

    // ========== 提成规则 ==========

    @GetMapping("/rule")
    @Operation(summary = "现在的提成规则。能看营业数的人还能看到指定酒款、团购套餐本月卖了几份，能看账和提成的人还能看到提了多少")
    public CommonResult<RuleVO> rule() {
        moduleService.require(BarModules.PERF);
        BarCommissionRuleDO rule = perfService.currentRule();
        RuleVO vo = new RuleVO();
        vo.setRateBp(rule == null ? 0 : rule.getRateBp());
        vo.setTopupRateBp(BarPerfService.topupRateOf(rule));
        vo.setWaiterTiers(BarPerfService.waiterTiersOf(rule).stream().map(t -> {
            WaiterTierVO tv = new WaiterTierVO();
            tv.setMinAmount(t.getMinAmount());
            tv.setMaxAmount(t.getMaxAmount());
            tv.setRateBp(t.getRateBp());
            return tv;
        }).toList());
        vo.setEffectiveFrom(rule == null ? null : rule.getEffectiveFrom());
        LocalDate effectiveDate = perfService.effectiveDate(rule);
        vo.setEffectiveDate(effectiveDate == null ? null : effectiveDate.toString());
        vo.setProducts(new ArrayList<>());
        vo.setGroupons(new ArrayList<>());
        vo.setCanBackdate(perfService.canBackdate());
        vo.setBackdated(rule != null && Boolean.TRUE.equals(rule.getBackdated()));
        List<BarCommissionRuleDO.Fixed> fixed = rule == null || rule.getProducts() == null ? List.of() : rule.getProducts();
        List<BarCommissionRuleDO.FixedSet> sets = rule == null || rule.getGroupons() == null ? List.of() : rule.getGroupons();
        if (fixed.isEmpty() && sets.isEmpty()) {
            return success(vo);
        }
        // 本月卖了几份（营业数，含店主卖的）、提了多少（账和提成，不含店主）：结清的加、反结账冲掉的减（退款不减）。两样都看不了就不算
        BarPermService.Perms perms = permService.current();
        BarPerfService.Sheet month = perms.isCanSeeSales() || perms.isCanSeeBooks()
                ? perfService.sheet(bizDayService.monthRange()) : null;
        fillProducts(vo, fixed, perms, month == null ? null : month.getProducts());
        fillGroupons(vo, sets, perms, month == null ? null : month.getGroupons());
        return success(vo);
    }

    /** 规则页上的指定酒款：现在的名字、图、售价；酒单上删掉了标"已删除"（名字用保存规则时抄下的，下次保存时自动去掉） */
    private void fillProducts(RuleVO vo, List<BarCommissionRuleDO.Fixed> fixed, BarPermService.Perms perms,
                              Map<Long, BarPerfService.ProductStat> stats) {
        if (fixed.isEmpty()) {
            return;
        }
        Map<Long, BarProductDO> products = new HashMap<>();
        productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                        .in(BarProductDO::getId, fixed.stream().map(BarCommissionRuleDO.Fixed::getProductId).toList()))
                .forEach(p -> products.put(p.getId(), p));
        for (BarCommissionRuleDO.Fixed f : fixed) {
            BarProductDO p = products.get(f.getProductId());
            RuleProductVO pv = new RuleProductVO();
            pv.setProductId(f.getProductId());
            pv.setName(p != null ? p.getName() : f.getName());
            pv.setPicUrl(p != null ? p.getPicUrl() : null);
            pv.setPrice(p != null ? p.getPrice() : null);
            pv.setRemoved(p == null);
            pv.setMode(f.isRateMode() ? BarCommissionRuleDO.Fixed.MODE_RATE : BarCommissionRuleDO.Fixed.MODE_FIXED);
            pv.setAmount(f.getAmount());
            pv.setRateBp(f.getRateBp());
            if (stats != null) {
                BarPerfService.ProductStat stat = stats.getOrDefault(f.getProductId(), new BarPerfService.ProductStat());
                if (perms.isCanSeeSales()) {
                    pv.setMonthQuantity(stat.getQuantity());
                }
                if (perms.isCanSeeBooks()) {
                    pv.setMonthCommission(stat.getCommission());
                }
            }
            vo.getProducts().add(pv);
        }
    }

    /**
     * 规则页上的团购套餐（整改 C）：现在的名字、平台、团购价；后台删掉了标"已删除"（名字、平台用保存规则时抄下的，团购价是空），
     * 再保存一次规则就去掉了。本月卖了几份、提了多少照指定酒款：分别要"看营业数""看账和提成"，没有就是空
     */
    private void fillGroupons(RuleVO vo, List<BarCommissionRuleDO.FixedSet> sets, BarPermService.Perms perms,
                              Map<Long, BarPerfService.ProductStat> stats) {
        if (sets.isEmpty()) {
            return;
        }
        // 删掉的套餐在这里查不到（标记删除的底座自动去掉）
        Map<Long, BarGrouponDO> groupons = new HashMap<>();
        grouponMapper.selectList(new LambdaQueryWrapperX<BarGrouponDO>()
                        .in(BarGrouponDO::getId, sets.stream().map(BarCommissionRuleDO.FixedSet::getGrouponId).toList()))
                .forEach(g -> groupons.put(g.getId(), g));
        for (BarCommissionRuleDO.FixedSet f : sets) {
            BarGrouponDO g = groupons.get(f.getGrouponId());
            RuleGrouponVO gv = new RuleGrouponVO();
            gv.setGrouponId(f.getGrouponId());
            gv.setName(g != null ? g.getName() : f.getName());
            gv.setPlatform(g != null ? g.getPlatform() : f.getPlatform());
            gv.setPrice(g != null ? g.getPrice() : null);
            gv.setRemoved(g == null);
            gv.setAmount(f.getAmount());
            if (stats != null) {
                BarPerfService.ProductStat stat = stats.getOrDefault(f.getGrouponId(), new BarPerfService.ProductStat());
                if (perms.isCanSeeSales()) {
                    gv.setMonthQuantity(stat.getQuantity());
                }
                if (perms.isCanSeeBooks()) {
                    gv.setMonthCommission(stat.getCommission());
                }
            }
            vo.getGroupons().add(gv);
        }
    }

    @PostMapping("/rule-save")
    @Operation(summary = "保存提成规则。只有店主能改；保存之后才第一次结清的单按新规则算。团购套餐不传就是没有。回酒单上已经删掉、这次自动去掉的名字")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<RuleSaveRespVO> saveRule(@Valid @RequestBody RuleSaveVO reqVO) {
        moduleService.require(BarModules.PERF);
        List<BarCommissionRuleDO.Fixed> products = null;
        if (reqVO.getProducts() != null) {
            products = new ArrayList<>();
            for (RuleSaveProductVO p : reqVO.getProducts()) {
                if (p == null) {
                    products.add(null);
                    continue;
                }
                BarCommissionRuleDO.Fixed f = new BarCommissionRuleDO.Fixed();
                f.setProductId(p.getProductId());
                f.setMode(p.getMode());
                f.setAmount(p.getAmount());
                f.setRateBp(p.getRateBp());
                products.add(f);
            }
        }
        List<BarCommissionRuleDO.FixedSet> groupons = null;
        if (reqVO.getGroupons() != null) {
            groupons = new ArrayList<>();
            for (RuleSaveGrouponVO g : reqVO.getGroupons()) {
                if (g == null) {
                    groupons.add(null);
                    continue;
                }
                BarCommissionRuleDO.FixedSet f = new BarCommissionRuleDO.FixedSet();
                f.setGrouponId(g.getGrouponId());
                f.setAmount(g.getAmount());
                groupons.add(f);
            }
        }
        List<BarCommissionRuleDO.WaiterTier> waiterTiers = null;
        if (reqVO.getWaiterTiers() != null) {
            waiterTiers = new ArrayList<>();
            for (WaiterTierVO t : reqVO.getWaiterTiers()) {
                waiterTiers.add(t == null ? null : new BarCommissionRuleDO.WaiterTier(t.getMinAmount(), t.getMaxAmount(), t.getRateBp()));
            }
        }
        RuleSaveRespVO vo = new RuleSaveRespVO();
        vo.setDropped(perfService.saveRule(reqVO.getRateBp(), reqVO.getTopupRateBp(), waiterTiers, products, groupons,
                Boolean.TRUE.equals(reqVO.getFromMonthStart())));
        return success(vo);
    }

    @PostMapping("/waiter-fixed-batch")
    @Operation(summary = "1.3.0 Slice 4（#4c）：批量设置/清除商品服务员单品固定提成（统一写 mode=1，透传保留阶梯与充卡比例）")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Integer> batchSaveWaiterFixed(@Valid @RequestBody WaiterFixedBatchSaveVO reqVO) {
        moduleService.require(BarModules.PERF);
        List<BarPerfService.WaiterFixedChange> changes = new ArrayList<>();
        if (reqVO.getItems() != null) {
            for (WaiterFixedItemVO it : reqVO.getItems()) {
                changes.add(it == null ? null : new BarPerfService.WaiterFixedChange(it.getProductId(), it.getAmount()));
            }
        }
        return success(perfService.batchSaveWaiterFixed(changes));
    }

    @org.springframework.beans.factory.annotation.Value("${bar.report.max-days:${BARPOS_REPORT_MAX_DAYS:366}}")
    private long reportMaxDays = 366L;

    @GetMapping("/waiter-summary")
    @Operation(summary = "1.3.0 Slice 4（K3）：按动态营业日区间实时核算服务员阶梯提成与单品固定提成")
    public CommonResult<BarWaiterPerfService.Summary> waiterSummary(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        moduleService.require(BarModules.PERF);
        permService.requireSeeSales();
        LocalDate today = bizDayService.today();
        LocalDate from = parseBizDate(fromDate, today);
        LocalDate to = parseBizDate(toDate, from);
        long maxSpan = Math.max(1L, Math.min(365L, reportMaxDays));
        if (from.isAfter(to) || from.isBefore(today.minusYears(5))
                || java.time.temporal.ChronoUnit.DAYS.between(from, to) > maxSpan || to.isAfter(today.plusDays(1))) {
            throw exception(PERF_RANGE_INVALID);
        }
        BarWaiterPerfService.Summary summary = waiterPerfService.summarize(new DateRange(from, to));
        BarPermService.Perms perms = permService.current();
        Set<Long> allowed = deptService.allowedDeptUserIds(perms);
        if (allowed != null) {
            List<BarWaiterPerfService.Row> filtered = summary.getList().stream()
                    .filter(r -> r.getStaffId() != null && allowed.contains(r.getStaffId()))
                    .toList();
            summary.setList(filtered);
            summary.setZeroList(summary.getZeroList().stream()
                    .filter(z -> z.getStaffId() != null && allowed.contains(z.getStaffId()))
                    .toList());
            BarWaiterPerfService.Row total = new BarWaiterPerfService.Row();
            for (BarWaiterPerfService.Row r : filtered) {
                total.setOrderCount(total.getOrderCount() + r.getOrderCount());
                total.setItemCount(total.getItemCount() + r.getItemCount());
                total.setAmount(total.getAmount() + r.getAmount());
                total.setCommissionableAmount(total.getCommissionableAmount() + r.getCommissionableAmount());
                total.setNonCommissionableAmount(total.getNonCommissionableAmount() + r.getNonCommissionableAmount());
                total.setTierCommission(total.getTierCommission() + (r.getTierCommission() == null ? 0L : r.getTierCommission()));
                total.setFixedCommission(total.getFixedCommission() + (r.getFixedCommission() == null ? 0L : r.getFixedCommission()));
                total.setTotalCommission(total.getTotalCommission() + (r.getTotalCommission() == null ? 0L : r.getTotalCommission()));
            }
            summary.setTotal(total);
        }
        if (!perms.isCanSeeBooks()) {
            for (BarWaiterPerfService.Row r : summary.getList()) {
                hideWaiterCommission(r);
            }
            hideWaiterCommission(summary.getTotal());
        }
        return success(summary);
    }

    private static LocalDate parseBizDate(String raw, LocalDate fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw exception(PERF_RANGE_INVALID);
        }
    }

    private static void hideWaiterCommission(BarWaiterPerfService.Row r) {
        if (r == null) {
            return;
        }
        r.setMatchedTierRateBp(null);
        r.setTierCommission(null);
        r.setFixedCommission(null);
        r.setTotalCommission(null);
    }

    // ========== 业绩和提成 ==========

    @GetMapping("/mine-lines")
    @Operation(summary = "6.2 我的提成明细，一行一行：这一班的（没有进行中的班就是今天的），新的在前")
    public CommonResult<List<BarPerfService.MyLine>> mineLines() {
        moduleService.require(BarModules.PERF);
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        BarShiftDO open = shiftService.getOpen();
        return success(open != null ? perfService.myLinesOfShift(open.getId(), userId)
                : perfService.myLines(userId, bizDayService.todayRange()));
    }

    @GetMapping("/mine")
    @Operation(summary = "我本班、今天和本月的业绩、提成")
    public CommonResult<MineVO> mine() {
        moduleService.require(BarModules.PERF);
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        MineVO vo = new MineVO();
        vo.setToday(toVO(userId, perfService.sheet(bizDayService.todayRange()).of(userId), null));
        vo.setMonth(toVO(userId, perfService.sheet(bizDayService.monthRange()).of(userId), null));
        // 本班：现在进行中的那一班。没有进行中的班就是空
        BarShiftDO open = shiftService.getOpen();
        vo.setShift(open == null ? null : toVO(userId, perfService.sheetOfShift(open.getId()).of(userId), null));
        // 我是不是店主：店主不计提成（几栏都是 0）
        boolean owner = permService.current().isOwner();
        for (LineVO l : Arrays.asList(vo.getToday(), vo.getMonth(), vo.getShift())) {
            if (l != null) {
                l.setOwner(owner);
            }
        }
        RuleCounts counts = ruleCounts();
        vo.setRateBp(counts.rateBp());
        vo.setFixedCount(counts.fixedCount());
        vo.setGrouponCount(counts.grouponCount());
        return success(vo);
    }

    @GetMapping("/board")
    @Operation(summary = "全店的业绩排行：今天、本周、本月（按营业日）。要看营业数；提成那几栏要看账和提成，没有就是空")
    public CommonResult<BoardVO> board(@RequestParam(value = "range", defaultValue = "today") String range) {
        moduleService.require(BarModules.PERF);
        permService.requireSeeSales();
        DateRange dates = switch (range) {
            case "today" -> bizDayService.todayRange();
            case "week" -> bizDayService.weekRange();
            case "month" -> bizDayService.monthRange();
            default -> throw exception(PERF_RANGE_INVALID);
        };
        BoardVO vo = new BoardVO();
        vo.setRange(range);
        fill(vo, perfService.sheet(dates), List.of());
        if (!permService.current().isCanSeeBooks()) {
            hideCommission(vo);
        }
        RuleCounts counts = ruleCounts();
        vo.setRateBp(counts.rateBp());
        vo.setFixedCount(counts.fixedCount());
        vo.setGrouponCount(counts.grouponCount());
        return success(vo);
    }

    /** 规则摘要：全店比例、指定酒款几款、团购套餐几个（"按折后实收 5% · 指定酒款 2 款 · 团购套餐 1 个"） */
    private record RuleCounts(int rateBp, int fixedCount, int grouponCount) {
    }

    /**
     * 现在这一版规则的摘要。指定酒款、团购套餐只数还在的：酒单上删掉的酒、后台删掉的套餐不数（店主再保存一次规则才去掉），
     * 跟 /rule 点开后列的一样（那里标"已删除"，店员手机上不列），摘要写的个数和点开后的行数对得上
     */
    private RuleCounts ruleCounts() {
        BarCommissionRuleDO rule = perfService.currentRule();
        if (rule == null) {
            return new RuleCounts(0, 0, 0);
        }
        List<BarCommissionRuleDO.Fixed> fixed = rule.getProducts() == null ? List.of() : rule.getProducts();
        List<BarCommissionRuleDO.FixedSet> sets = rule.getGroupons() == null ? List.of() : rule.getGroupons();
        // 删掉的在这里查不到（标记删除的底座自动去掉，别家店的也查不到），跟 fillProducts、fillGroupons 一样的查法
        Set<Long> products = new HashSet<>();
        if (!fixed.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                            .in(BarProductDO::getId, fixed.stream().map(BarCommissionRuleDO.Fixed::getProductId).toList()))
                    .forEach(p -> products.add(p.getId()));
        }
        Set<Long> groupons = new HashSet<>();
        if (!sets.isEmpty()) {
            grouponMapper.selectList(new LambdaQueryWrapperX<BarGrouponDO>()
                            .in(BarGrouponDO::getId, sets.stream().map(BarCommissionRuleDO.FixedSet::getGrouponId).toList()))
                    .forEach(g -> groupons.add(g.getId()));
        }
        return new RuleCounts(rule.getRateBp() == null ? 0 : rule.getRateBp(),
                (int) fixed.stream().filter(f -> products.contains(f.getProductId())).count(),
                (int) sets.stream().filter(f -> groupons.contains(f.getGrouponId())).count());
    }

    @GetMapping("/month")
    @Operation(summary = "月度提成表：每个人的业绩、提成，和退款扣回、反结账冲回的明细。不填月份就是本月。要看账和提成")
    public CommonResult<MonthVO> month(@RequestParam(value = "month", required = false) String month) {
        moduleService.require(BarModules.PERF);
        permService.requireSeeBooks();
        return success(monthSheet(month));
    }

    @GetMapping("/month-export")
    @Operation(summary = "导出月度提成表（表格文件，两页：提成表、退款扣回明细）。要看账和提成")
    public void exportMonth(@RequestParam(value = "month", required = false) String month,
                            HttpServletResponse response) throws IOException {
        moduleService.require(BarModules.PERF);
        permService.requireSeeBooks();
        MonthVO sheet = monthSheet(month);

        // 0.6.4 多"充值业绩""充值提成"两列（Gemini 验收 P1-2），横着加减对得上：
        // 结清的业绩 − 退款扣回的业绩 − 反结账冲回的业绩 + 充值业绩 = 业绩；
        // 按比例的提成 + 指定酒款的提成 + 套餐提成 − 退款扣回的提成 − 反结账冲回的提成 + 充值提成 = 提成
        List<List<String>> head = heads("员工", "单数", "结清的业绩", "退款扣回的业绩", "反结账冲回的业绩", "充值业绩", "业绩",
                "按比例的提成", "指定酒款份数", "指定酒款的提成", "套餐份数", "套餐提成", "促销份数", "促销提成", "退款扣回的提成", "反结账冲回的提成", "充值提成",
                "提成", "备注");
        List<List<Object>> rows = new ArrayList<>();
        for (LineVO l : sheet.getList()) {
            rows.add(Arrays.asList(l.getName(), l.getOrderCount(), yuan(l.getGrossAmount()), yuan(l.getRefundAmount()),
                    yuan(l.getReopenAmount()), yuan(l.getTopupAmount()), yuan(l.getAmount()), yuan(l.getRateCommission()), l.getFixedQuantity(),
                    yuan(l.getFixedCommission()), l.getSetQuantity(), yuan(l.getSetCommission()),
                    l.getPromoQuantity(), yuan(l.getPromoCommission()),
                    yuan(l.getClawback()), yuan(l.getReopenCommission()), yuan(l.getTopupCommission()), yuan(l.getCommission()),
                    Boolean.TRUE.equals(l.getOwner()) ? OWNER_REMARK : ""));
        }
        LineVO t = sheet.getTotal();
        rows.add(Arrays.asList("合计", "", yuan(t.getGrossAmount()), yuan(t.getRefundAmount()), yuan(t.getReopenAmount()),
                yuan(t.getTopupAmount()), yuan(t.getAmount()), yuan(t.getRateCommission()), t.getFixedQuantity(), yuan(t.getFixedCommission()),
                t.getSetQuantity(), yuan(t.getSetCommission()),
                t.getPromoQuantity(), yuan(t.getPromoCommission()),
                yuan(t.getClawback()), yuan(t.getReopenCommission()), yuan(t.getTopupCommission()), yuan(t.getCommission()), ""));

        // 第二页：退款扣回、反结账冲回，一行一个人；反结账的原因写"反结账"
        List<List<String>> head2 = heads("时间", "桌号", "结清时间", "员工", "扣回的业绩", "扣回的提成", "原因");
        List<List<Object>> rows2 = new ArrayList<>();
        for (DeductionVO d : sheet.getDeductions()) {
            rows2.add(Arrays.asList(d.getRefundedAt() == null ? "" : d.getRefundedAt().format(TIME), d.getTableNo(),
                    d.getClosedAt() == null ? "" : d.getClosedAt().format(TIME),
                    d.getName(), yuan(d.getAmount()), yuan(d.getCommission()), d.getReason() == null ? "" : d.getReason()));
        }

        // 先在内存里把表格做完，再发出去：中途出错的话，不会给人一个下了一半的坏文件
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = FesodSheet.write(out).registerWriteHandler(new ColumnWidthMatchStyleStrategy()).build()) {
            writer.write(rows, FesodSheet.writerSheet(0, "提成表").head(head).build());
            writer.write(rows2, FesodSheet.writerSheet(1, "退款扣回明细").head(head2).build());
        }
        response.addHeader("Content-Disposition", "attachment;filename=" + HttpUtils.encodeUtf8("提成表-" + sheet.getMonth() + ".xlsx"));
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setContentLength(out.size());
        response.getOutputStream().write(out.toByteArray());
    }

    /**
     * 某个月的提成表。月份按营业日算：本月从 1 号算到今天，过完的月份算整月。
     * 列全员：这个月有数的人，加上现在在职、那个月月底以前建的账号（没卖的一行全是 0，见 BarPerfService.rosterOf）
     */
    private MonthVO monthSheet(String month) {
        LocalDate today = bizDayService.today();
        YearMonth current = YearMonth.from(today);
        YearMonth ym = current;
        if (month != null && !month.isBlank()) {
            try {
                ym = YearMonth.parse(month);
            } catch (DateTimeParseException e) {
                throw exception(PERF_RANGE_INVALID);
            }
        }
        if (ym.isAfter(current) || ym.isBefore(current.minusYears(5))) {
            throw exception(PERF_RANGE_INVALID);
        }
        DateRange range = ym.equals(current) ? new DateRange(ym.atDay(1), today) : BarBizDayService.monthRange(ym);
        BarPerfService.Sheet sheet = perfService.sheet(range);
        MonthVO vo = new MonthVO();
        vo.setMonth(ym.toString());
        vo.setCurrent(ym.equals(current));
        vo.setFromDate(range.from().toString());
        vo.setToDate(range.to().toString());
        Map<Long, String> names = fill(vo, sheet, perfService.rosterOf(ym));
        vo.setDeductions(sheet.getDeductions().stream().map(d -> {
            DeductionVO dv = new DeductionVO();
            dv.setKind(d.getKind());
            dv.setOrderId(d.getOrderId());
            dv.setRefundedAt(d.getRefundedAt());
            dv.setTableNo(d.getTableNo());
            dv.setClosedAt(d.getClosedAt());
            dv.setUserId(d.getUserId());
            dv.setName(names.computeIfAbsent(d.getUserId(), staffNameService::getNickname));
            dv.setAmount(d.getAmount());
            dv.setCommission(d.getCommission());
            dv.setReason(d.getReason());
            return dv;
        }).toList());
        return vo;
    }

    /**
     * 把每个人的一行和合计填进去，返回用到的名字。roster 是要补上的在职员工（提成表用；排行不补，传空）：
     * 这一段里没有数的，补一行全是 0 的。排序：有数的人业绩高的在前，然后是补上的没卖的人，客人自助排最后
     */
    private Map<Long, String> fill(BoardVO vo, BarPerfService.Sheet sheet, Collection<Long> roster) {
        Map<Long, String> names = new HashMap<>();
        BarPerfService.Line total = new BarPerfService.Line();
        List<LineVO> list = new ArrayList<>();
        sheet.getLines().forEach((userId, line) -> {
            list.add(toVO(userId, line, names));
            total.setOrderCount(total.getOrderCount() + line.getOrderCount());
            total.setGrossAmount(total.getGrossAmount() + line.getGrossAmount());
            total.setRefundAmount(total.getRefundAmount() + line.getRefundAmount());
            total.setRateCommission(total.getRateCommission() + line.getRateCommission());
            total.setFixedCommission(total.getFixedCommission() + line.getFixedCommission());
            total.setFixedQuantity(total.getFixedQuantity() + line.getFixedQuantity());
            total.setSetCommission(total.getSetCommission() + line.getSetCommission());
            total.setSetQuantity(total.getSetQuantity() + line.getSetQuantity());
            total.setPromoCommission(total.getPromoCommission() + line.getPromoCommission());
            total.setPromoQuantity(total.getPromoQuantity() + line.getPromoQuantity());
            total.setClawback(total.getClawback() + line.getClawback());
            total.setReopenCount(total.getReopenCount() + line.getReopenCount());
            total.setReopenAmount(total.getReopenAmount() + line.getReopenAmount());
            total.setReopenCommission(total.getReopenCommission() + line.getReopenCommission());
            total.setTopupAmount(total.getTopupAmount() + line.getTopupAmount());
            total.setTopupCount(total.getTopupCount() + line.getTopupCount());
            total.setTopupCommission(total.getTopupCommission() + line.getTopupCommission());
        });
        Set<Long> idle = new HashSet<>();
        for (Long userId : roster) {
            if (!sheet.getLines().containsKey(userId)) {
                idle.add(userId);
                list.add(toVO(userId, new BarPerfService.Line(), names));
            }
        }
        list.sort(Comparator.comparing((LineVO l) -> Boolean.TRUE.equals(l.getSelfOrder()) ? 2 : idle.contains(l.getUserId()) ? 1 : 0)
                .thenComparing(Comparator.comparingInt(LineVO::getAmount).reversed())
                .thenComparing(LineVO::getUserId));
        vo.setList(list);
        vo.setTotal(toVO(null, total, null));
        return names;
    }

    private LineVO toVO(Long userId, BarPerfService.Line line, Map<Long, String> names) {
        LineVO vo = new LineVO();
        vo.setUserId(userId);
        if (names != null) {
            vo.setName(names.computeIfAbsent(userId, staffNameService::getNickname));
            vo.setSelfOrder(Objects.equals(userId, BarPerfService.SELF_ORDER));
            vo.setOwner(line.isOwner());
        }
        vo.setOrderCount(line.getOrderCount());
        vo.setGrossAmount(line.getGrossAmount());
        vo.setRefundAmount(line.getRefundAmount());
        vo.setAmount(line.getAmount());
        vo.setRateCommission(line.getRateCommission());
        vo.setFixedCommission(line.getFixedCommission());
        vo.setFixedQuantity(line.getFixedQuantity());
        vo.setSetCommission(line.getSetCommission());
        vo.setSetQuantity(line.getSetQuantity());
        vo.setPromoCommission(line.getPromoCommission());
        vo.setPromoQuantity(line.getPromoQuantity());
        vo.setClawback(line.getClawback());
        vo.setReopenCount(line.getReopenCount());
        vo.setReopenAmount(line.getReopenAmount());
        vo.setReopenCommission(line.getReopenCommission());
        vo.setTopupAmount(line.getTopupAmount());
        vo.setTopupCount(line.getTopupCount());
        vo.setTopupCommission(line.getTopupCommission());
        vo.setCommission(line.getCommission());
        return vo;
    }

    /** 没有"看账和提成"的人看排行：每一行和合计的提成那几栏回空，业绩、单数照给 */
    private static void hideCommission(BoardVO vo) {
        vo.getList().forEach(BarPerfController::hideCommission);
        hideCommission(vo.getTotal());
    }

    private static void hideCommission(LineVO line) {
        line.setRateCommission(null);
        line.setFixedCommission(null);
        line.setFixedQuantity(null);
        line.setSetCommission(null);
        line.setSetQuantity(null);
        line.setPromoCommission(null);
        line.setPromoQuantity(null);
        line.setClawback(null);
        line.setReopenCommission(null);
        line.setTopupCommission(null);
        line.setCommission(null);
    }

    private static List<List<String>> heads(String... names) {
        List<List<String>> head = new ArrayList<>();
        for (String name : names) {
            head.add(List.of(name));
        }
        return head;
    }

    /** 分变成元，给表格用 */
    private static BigDecimal yuan(int fen) {
        return BigDecimal.valueOf(fen, 2);
    }

    @Data
    public static class RuleVO {
        /** 全店统一比例，万分之几：500 就是 5% */
        private Integer rateBp;
        /** 0.6.4 会员充值的提成比例，万分之几（只按本金算）。没改过是默认的 500 = 5%；从没设过规则的店还没有提成，这里回的是存规则以后会用的默认值 */
        private Integer topupRateBp;
        /** 1.3.0 Slice 4：服务员业绩阶梯提成列表（空列表表示未设阶梯 = 0%） */
        private List<WaiterTierVO> waiterTiers;
        /** 这一版规则从什么时候起生效。从没设过是空 */
        private LocalDateTime effectiveFrom;
        /**
         * 这一版从哪个营业日起，形如 2026-11-30（界面上写"11月30日起"）：生效那一刻那一班的营业日，班没交、过了早上 6 点改的
         * 也算开班那天（见 BarPerfService.effectiveDate）。从没设过是空
         */
        private String effectiveDate;
        private List<RuleProductVO> products;
        /** 单设了提成的团购套餐（整改 C）。从没设过是空列表 */
        private List<RuleGrouponVO> groupons;
        /**
         * 能不能选"本月已结的单也算"（整改 D）：这家店从没存过规则、本月（营业日）已经有结清的单，而且看的人是店主。
         * 选了，这一版从本月营业日 1 号起最早开的那一班算起
         */
        private Boolean canBackdate;
        /** 现在这一版是第一次设规则时选了"本月已结的单也算"的 */
        private Boolean backdated;
    }

    /** 规则里的一个团购套餐：每份提多少。在这里的套餐按份给，不按比例算；套餐里的杯不算任何提成 */
    @Data
    public static class RuleGrouponVO {
        private Long grouponId;
        /** 套餐现在的名字；后台删掉了的是保存规则时的名字 */
        private String name;
        /** 平台：1 美团 2 抖音 */
        private Integer platform;
        /** 现在的团购价，单位：分。后台删掉了的是空 */
        private Integer price;
        /** 后台删掉了（再保存一次规则就去掉） */
        private Boolean removed;
        /** 每卖一份提多少，单位：分。0 是这个套餐不算提成 */
        private Integer amount;
        /** 本月卖了几份（含店主卖的；反结账冲掉的减掉，退款不减）。没有"看营业数"的人看不到，是空 */
        private Integer monthQuantity;
        /** 本月这个套餐提了多少（不含店主），单位：分。没有"看账和提成"的人看不到，是空 */
        private Integer monthCommission;
    }

    @Data
    public static class RuleProductVO {
        private Long productId;
        private String name;
        private String picUrl;
        /** 现在的售价，单位：分。酒单上已经删掉的是空 */
        private Integer price;
        /** 酒单上已经删掉了（下次保存规则时自动去掉） */
        private Boolean removed;
        /** 1.0.5 Batch 4A：1 固定金额(分/份) 2 按实收比例(万分之几) */
        private Integer mode;
        /** 每卖一份提多少，单位：分（mode=1） */
        private Integer amount;
        /** 按实收比例万分之几（mode=2，0~5000 步长 50） */
        private Integer rateBp;
        /** 本月卖了几份（含店主卖的；反结账冲掉的减掉）。没有"看营业数"的人看不到，是空 */
        private Integer monthQuantity;
        /** 本月这款酒提了多少（不含店主），单位：分。没有"看账和提成"的人看不到，是空 */
        private Integer monthCommission;
    }

    @Data
    public static class RuleSaveVO {
        @NotNull(message = "请填提成比例")
        private Integer rateBp;
        /** 0.6.4 会员充值的提成比例，万分之几（0 到 5000，50 的倍数）。不传就照上一版的，从没存过是 500 */
        private Integer topupRateBp;
        /** 1.3.0 Slice 4：服务员业绩阶梯提成列表；不传（null）则原样透传上一版不清空，传空数组 [] 清空 */
        @Valid
        private List<WaiterTierVO> waiterTiers;
        @Valid
        private List<RuleSaveProductVO> products;
        /** 单设了提成的团购套餐。不传就是没有（页面没加载到套餐时也要把原来的原样带回来，不然就冲掉了） */
        @Valid
        private List<RuleSaveGrouponVO> groupons;
        /** 第一次设规则时选了"本月已结的单也算"（只在 canBackdate 时传；存过规则以后再传报错） */
        private Boolean fromMonthStart;
    }

    @Data
    public static class RuleSaveProductVO {
        @NotNull(message = "请选酒款")
        private Long productId;
        /** 1 或空 = 固定金额（分/份）；2 = 按实收比例（万分之几） */
        @jakarta.validation.constraints.Min(value = 1, message = "提成方式无效")
        @jakarta.validation.constraints.Max(value = 2, message = "提成方式无效")
        private Integer mode;
        private Integer amount;
        private Integer rateBp;
    }

    @Data
    public static class RuleSaveGrouponVO {
        @NotNull(message = "请选套餐")
        private Long grouponId;
        /** 每份提多少，单位：分。0 是不算提成 */
        @NotNull(message = "请填每份提多少")
        private Integer amount;
    }

    /** 保存规则回的 */
    @Data
    public static class RuleSaveRespVO {
        /** 酒单上已经删掉、这次自动去掉的酒款（和后台删掉的团购套餐）的名字。没有是空列表 */
        private List<String> dropped;
    }

    /** 1.3.0 Slice 4：服务员业绩阶梯档位 VO（金额分 / 比例万分之几） */
    @Data
    public static class WaiterTierVO {
        /** 起算业绩（分），>= 0 */
        private Long minAmount;
        /** 截止业绩（分，不含），null 表示无上限（仅末档可空） */
        private Long maxAmount;
        /** 提成比例（万分之几，0~5000） */
        private Integer rateBp;
    }

    /** 1.3.0 Slice 4：批量设置/清除商品服务员单品固定提成入参 */
    @Data
    public static class WaiterFixedBatchSaveVO {
        @Valid
        @jakarta.validation.constraints.NotEmpty(message = "请至少选择一款商品")
        @jakarta.validation.constraints.Size(max = 1000, message = "单次最多批量设置 1000 款商品")
        private List<WaiterFixedItemVO> items;
    }

    @Data
    public static class WaiterFixedItemVO {
        @NotNull(message = "请选商品")
        private Long productId;
        /** 每份固定提成（分）；null 或 0 表示清除该商品的单品固定提成 */
        private Integer amount;
    }

    /**
     * 一个人的一行。金额单位都是分。
     * 单数、指定酒款份数、套餐份数是净数（结清的减掉反结账冲掉的）；钱分开给：结清的、退款扣回的、反结账冲回的，最后是净数。
     * 排行（/board）里没有"看账和提成"的人：按比例的提成、指定酒款的提成和份数、套餐的提成和份数、退款扣回的提成、
     * 反结账冲回的提成、提成这几栏是空
     */
    @Data
    public static class LineVO {
        private Long userId;
        /** 名字。客人自己扫码点的那一行叫"客人自助" */
        private String name;
        /** 是不是"客人自助"那一行（客人自己扫码点的）：不算任何人的业绩，也没有提成 */
        private Boolean selfOrder;
        /** 是不是店主那一行：业绩、份数照算，提成几栏都是 0（界面写"不计提成"）。合计那一行是空 */
        private Boolean owner;
        /** 单数：结清的减掉反结账冲掉的（全是会员卡扣的单不算）；0.6.4 起一笔会员充值也算一单，撤回的减掉 */
        private Integer orderCount;
        /** 结清的单摊到头上的 */
        private Integer grossAmount;
        /** 结清之后退款扣回的业绩 */
        private Integer refundAmount;
        /** 业绩 = 结清的 − 退款扣回的 − 反结账冲回的 + 会员充值的本金。0.6.4：会员卡扣卡的那一截不算 */
        private Integer amount;
        private Integer rateCommission;
        private Integer fixedCommission;
        private Integer fixedQuantity;
        /** 团购套餐的提成：规则里单设了每份金额的套餐，每份 × 份数（整改 C） */
        private Integer setCommission;
        /** 单设了每份金额的团购套餐卖了几份（每份填 0 的不算） */
        private Integer setQuantity;
        /** 1.1.2 #10：促销员促销品提成（分）与份数 */
        private Integer promoCommission;
        private Integer promoQuantity;
        /** 退款扣回的提成 */
        private Integer clawback;
        /** 反结账冲掉了几次 */
        private Integer reopenCount;
        /** 反结账冲回的业绩（正数，从业绩里减掉） */
        private Integer reopenAmount;
        /** 反结账冲回的提成（正数，从提成里减掉） */
        private Integer reopenCommission;
        /** 0.6.4 会员充值的本金（撤回的减掉），已经含在业绩里 */
        private Integer topupAmount;
        /** 0.6.4 会员充值的笔数（撤回的减掉），已经含在单数里 */
        private Integer topupCount;
        /** 0.6.4 会员充值的提成（撤回的减掉）。没有"看账和提成"的人看排行时是空 */
        private Integer topupCommission;
        /** 提成 = 按比例的 + 指定酒款的 + 套餐的 − 退款扣回的 − 反结账冲回的 + 会员充值的 */
        private Integer commission;
    }

    @Data
    public static class MineVO {
        /** 今天（今天的营业日） */
        private LineVO today;
        /** 本月（营业日的 1 号到今天） */
        private LineVO month;
        /** 本班：现在进行中这一班里我的业绩和提成。没有进行中的班是空 */
        private LineVO shift;
        private Integer rateBp;
        /** 指定酒款有几款（酒单上删掉了的不数，跟 /rule 点开后列的一样） */
        private Integer fixedCount;
        /** 单设了每份提成的团购套餐有几个（整改 C 的套餐提成；后台删掉了的不数） */
        private Integer grouponCount;
    }

    @Data
    public static class BoardVO {
        /** today、week、month */
        private String range;
        private LineVO total;
        private List<LineVO> list;
        private Integer rateBp;
        /** 指定酒款有几款（酒单上删掉了的不数） */
        private Integer fixedCount;
        /** 单设了每份提成的团购套餐有几个（后台删掉了的不数） */
        private Integer grouponCount;
    }

    @Data
    @lombok.EqualsAndHashCode(callSuper = true)
    public static class MonthVO extends BoardVO {
        /** 哪个月，比如 2026-11 */
        private String month;
        /** 是不是本月（本月还没过完，数还会变） */
        private Boolean current;
        /** 从哪个营业日算到哪个营业日（两头都含），形如 2026-11-01。本月只算到今天，过完的月份是整月 */
        private String fromDate;
        private String toDate;
        private List<DeductionVO> deductions;
    }

    /** 扣回明细的一行：一笔退款、或者一次反结账，在一个人头上扣了多少 */
    @Data
    public static class DeductionVO {
        /** refund 退款扣回；reopen 反结账冲回 */
        private String kind;
        private Long orderId;
        /** 退款或者反结账的时间 */
        private LocalDateTime refundedAt;
        private String tableNo;
        /** 被扣的那次结清是什么时候结的 */
        private LocalDateTime closedAt;
        private Long userId;
        private String name;
        private Integer amount;
        private Integer commission;
        /** 退款的原因；反结账冲回的是"反结账" */
        private String reason;
    }

}
