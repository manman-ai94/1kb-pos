package cn.iocoder.yudao.module.bar.controller.admin.ledger;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarLedgerService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 记账的接口（增值模块）。每个接口进门先看这家店开没开通。
 * 记一笔零散开销，店里人人都能记；删：店主谁的、哪天的都能删，记的人自己只能删今天动手记的，别人记的只有店主能删。
 * 看账（三个数、每一笔开销），要店主或者岗位有"看账和提成"；填房租工资这些固定开销、看填了多少，只有店主（BarRoles.OWNER）；
 * 手续费率只有平台能填。"今天""某个月"都按营业日算（见 BarBizDayService）。
 * 钱从钱箱拿的（"记一笔"里选了"现金支出"）不走这里，走交班的 /bar/shift/expense-add、/expense-delete（核心，关掉记账照常用）；
 * 记账照样把它读进来、按类别并，列表里每一笔带 source 分开（删的时候前端按它调哪一边）。
 * 写接口碰上数据库判死锁会自动从头再做一遍（BarRetryOnDeadlock）：这里每个写接口只调一次服务、一个事务（或一句）做完，
 * 只写数据库，以后加的也要这样。
 */
@Tag(name = "酒吧 - 记账")
@RestController
@RequestMapping("/bar/ledger")
@BarRetryOnDeadlock
@Validated
public class BarLedgerController {

    @Resource
    private BarLedgerService ledgerService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TenantService tenantService;

    @GetMapping("/summary")
    @Operation(summary = "某个月的账：收入、支出、结余，支出按类别拆开。本月的还带今天这一天的三个数。不填月份就是本月。要看账和提成")
    public CommonResult<BarLedgerService.Summary> summary(@RequestParam(value = "month", required = false) String month) {
        moduleService.require(BarModules.LEDGER);
        permService.requireSeeBooks();
        return success(ledgerService.summary(ledgerService.parseMonth(month)));
    }

    @GetMapping("/entries")
    @Operation(summary = "某个月的每一笔开销：零散开销，加上现金支出（按类别并，source=cash），删掉的也列，晚的在前。要看账和提成")
    public CommonResult<List<EntryVO>> entries(@RequestParam(value = "month", required = false) String month) {
        moduleService.require(BarModules.LEDGER);
        permService.requireSeeBooks();
        Map<Long, String> names = new HashMap<>();
        return success(ledgerService.getEntries(ledgerService.parseMonth(month)).stream().map(e -> toVO(e, names)).toList());
    }

    @GetMapping("/fixed")
    @Operation(summary = "某个月填的固定开销。这个月还没填的话，带上最近一次填的那个月的数，方便照着填。能查的月份同能填的。只有店主能看")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<FixedVO> fixed(@RequestParam(value = "month", required = false) String month) {
        moduleService.require(BarModules.LEDGER);
        YearMonth ym = ledgerService.parseMonth(month);
        ledgerService.requireFixedMonth(ym);
        BarLedgerService.Fixed fixed = ledgerService.fixedOf(ym);
        FixedVO vo = new FixedVO();
        vo.setMonth(ym.toString());
        vo.setFilled(fixed.filled());
        vo.setFromMonth(fixed.from() == null ? null : fixed.from().toString());
        vo.setRent(fixed.amounts().getOrDefault(BarLedgerService.FIXED_RENT, 0));
        vo.setSalary(fixed.amounts().getOrDefault(BarLedgerService.FIXED_SALARY, 0));
        vo.setUtility(fixed.amounts().getOrDefault(BarLedgerService.FIXED_UTILITY, 0));
        vo.setOther(fixed.amounts().getOrDefault(BarLedgerService.FIXED_OTHER, 0));
        return success(vo);
    }

    @PostMapping("/fixed-save")
    @Operation(summary = "填某个月的固定开销（开始用的那个月到下个月）。只有店主能填")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> saveFixed(@Valid @RequestBody FixedSaveVO reqVO) {
        moduleService.require(BarModules.LEDGER);
        Map<Integer, Integer> amounts = new HashMap<>();
        amounts.put(BarLedgerService.FIXED_RENT, reqVO.getRent());
        amounts.put(BarLedgerService.FIXED_SALARY, reqVO.getSalary());
        amounts.put(BarLedgerService.FIXED_UTILITY, reqVO.getUtility());
        amounts.put(BarLedgerService.FIXED_OTHER, reqVO.getOther());
        ledgerService.saveFixed(ledgerService.parseMonth(reqVO.getMonth()), amounts);
        return success(true);
    }

    @PostMapping("/expense-add")
    @Operation(summary = "记一笔零散开销（钱不是从钱箱拿的）。店里人人都能记。带操作编号，同一个编号只记一笔")
    public CommonResult<Long> addExpense(@Valid @RequestBody ExpenseAddVO reqVO) {
        moduleService.require(BarModules.LEDGER);
        return success(ledgerService.addExpense(reqVO.getAmount(), reqVO.getCategory(), reqVO.getNote(), reqVO.getDate(), reqVO.getRequestId()));
    }

    @PostMapping("/expense-delete")
    @Operation(summary = "删一笔零散开销（不真删，划掉留着）。店主都能删；记的人自己只能删今天动手记的；别人记的只有店主能删")
    public CommonResult<Boolean> deleteExpense(@Valid @RequestBody IdVO reqVO) {
        moduleService.require(BarModules.LEDGER);
        ledgerService.deleteExpense(reqVO.getId());
        return success(true);
    }

    @GetMapping("/expense-mine")
    @Operation(summary = "我今天（今天的营业日）动手记的：零散开销（补记成昨天的也在）加现金支出，删掉的也列，晚记的在前。形状同 entries")
    public CommonResult<List<EntryVO>> mine() {
        moduleService.require(BarModules.LEDGER);
        Map<Long, String> names = new HashMap<>();
        return success(ledgerService.getMineToday().stream().map(e -> toVO(e, names)).toList());
    }

    @PostMapping("/fee-set")
    @Operation(summary = "平台给某一家店填扫码收款的手续费率")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    public CommonResult<Boolean> setFee(@Valid @RequestBody FeeSetVO reqVO) {
        if (tenantService.getTenant(reqVO.getTenantId()) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        ledgerService.setFeeRate(reqVO.getTenantId(), reqVO.getFeeRateBp());
        return success(true);
    }

    private EntryVO toVO(BarLedgerService.Entry e, Map<Long, String> names) {
        EntryVO vo = new EntryVO();
        vo.setId(e.getId());
        vo.setSource(e.getSource());
        vo.setKey(BarLedgerService.keyOf(e.getCategory()));
        vo.setAmount(e.getAmount());
        vo.setNote(e.getNote());
        vo.setDate(e.getBizDate() == null ? null : e.getBizDate().toString());
        vo.setSpentAt(e.getSpentAt());
        vo.setSpentByName(name(names, e.getSpentBy()));
        vo.setRemoved(e.getRemovedAt() != null);
        vo.setRemovedByName(e.getRemovedAt() == null ? null : name(names, e.getRemovedBy()));
        vo.setRemovedAt(e.getRemovedAt());
        vo.setCanDelete(e.isCanDelete());
        return vo;
    }

    private String name(Map<Long, String> names, Long userId) {
        return userId == null ? "" : names.computeIfAbsent(userId, staffNameService::getNickname);
    }

    /** 一笔开销（记账页的每一笔、"今天记的"） */
    @Data
    public static class EntryVO {
        /** 编号：零散开销是记账这边的，现金支出是交班那边的（两张表，编号会重，靠 source 分） */
        private Long id;
        /** ledger 零散开销；cash 现金支出（钱从钱箱拿的，交班页或者"记一笔"选了现金支出记的） */
        private String source;
        /** stock 进货、fresh 冰块水果、repair 维修、other 其他 */
        private String key;
        private Integer amount;
        private String note;
        /** 记在哪个营业日（补记昨天的就是昨天），形如 2026-11-29 */
        private String date;
        private LocalDateTime spentAt;
        private String spentByName;
        /** 删掉了（不真删，划线）：谁、几点删的 */
        private Boolean removed;
        private String removedByName;
        private LocalDateTime removedAt;
        /**
         * 我能不能删。零散开销：店主都能删，记的人自己只能删今天动手记的；现金支出照交班的规矩：进行中这一班的，记的人自己或店主，
         * 交了的班的只有店主。删掉的是假
         */
        private Boolean canDelete;
    }

    /** 金额单位都是分 */
    @Data
    public static class FixedVO {
        private String month;
        /** 这个月自己填过没有。没填的话，下面四个数是最近一次填的那个月（fromMonth）的，给老板照着填 */
        private Boolean filled;
        /** 没填时带出的是哪个月的数，形如 2026-10。填过了、或者以前都没填过是空 */
        private String fromMonth;
        private Integer rent;
        private Integer salary;
        private Integer utility;
        private Integer other;
    }

    @Data
    public static class FixedSaveVO {
        @NotBlank(message = "请选月份")
        private String month;
        @NotNull(message = "请填房租，没有就填 0")
        private Integer rent;
        @NotNull(message = "请填工资，没有就填 0")
        private Integer salary;
        @NotNull(message = "请填水电，没有就填 0")
        private Integer utility;
        @NotNull(message = "请填其他固定开销，没有就填 0")
        private Integer other;
    }

    @Data
    public static class ExpenseAddVO {
        @NotNull(message = "请填金额")
        private Integer amount;
        /** 1 进货 2 冰块水果 3 维修 4 其他 */
        @NotNull(message = "请选类别")
        private Integer category;
        @Size(max = 50, message = "说明最多 50 个字")
        private String note;
        /** 哪天花的（营业日），形如 2026-11-28。不填就是今天的营业日 */
        private LocalDate date;
        /** 操作编号：每次点"记下"生成一个，重试用同一个 */
        @Size(max = 36, message = "操作编号太长了")
        private String requestId;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选是哪一笔")
        private Long id;
    }

    @Data
    public static class FeeSetVO {
        @NotNull(message = "请选店铺")
        private Long tenantId;
        @NotNull(message = "请填费率")
        private Integer feeRateBp;
    }

}
