package cn.iocoder.yudao.module.bar.controller.admin.shift;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCashExpenseDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftChangeLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarDailyCloseService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarShiftService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHIFT_FLOAT_OWNER_ONLY;

/**
 * 交班的接口。谁能做什么：
 * - 现在有没有开班、几点开的、谁开的，人人都能看；开班人人能点；现金支出人人能记，只能删自己记的（店主都能删）。
 * - 这一班的账（钱数）、交班，要岗位有交班的权限；没有的人在交班页只看得到自己记的现金支出。
 * - 开班以后改备用金、交班后改账（实点现金、备用金、补记和删现金支出），只有店主。
 * - 交了的班（交班记录、交班单），有交班的权限或者能看营业数就能看；按编号取进行中的那一班，要有交班的权限。
 * 写接口碰上数据库判死锁会自动从头再做一遍（BarRetryOnDeadlock）：这里每个写接口只调一次服务、一个事务做完，事务里只写数据库（不调支付通道、不发消息这类回滚不掉的），以后加的也要这样。
 */
@Tag(name = "酒吧 - 交班")
@RestController
@RequestMapping("/bar/shift")
@BarRetryOnDeadlock
@Validated
public class BarShiftController {

    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarDailyCloseService dailyCloseService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;

    @GetMapping("/current")
    @Operation(summary = "现在进行中的班。有交班权限的人带这一班的账；没有的只看得到几点开的班、自己记的现金支出")
    public CommonResult<ShiftVO> current() {
        BarShiftDO shift = shiftService.getOpen();
        if (shift == null) {
            return success(null);
        }
        BarPermService.Perms perms = permService.current();
        return success(toVO(shift, perms, perms.isCanShift(), new HashMap<>()));
    }

    @PostMapping("/open")
    @Operation(summary = "开班，人人能点。备用金不填就用门店设置里的固定备用金")
    public CommonResult<Long> open(@Valid @RequestBody OpenVO reqVO) {
        return success(shiftService.open(reqVO.getFloatAmount()));
    }

    @PostMapping("/float")
    @Operation(summary = "营业中改备用金，只有店主。带上是哪一班")
    public CommonResult<Boolean> setFloat(@Valid @RequestBody FloatVO reqVO) {
        if (!permService.current().isOwner()) {
            throw exception(SHIFT_FLOAT_OWNER_ONLY);
        }
        shiftService.setFloat(reqVO.getShiftId(), reqVO.getFloatAmount());
        return success(true);
    }

    @PostMapping("/amend")
    @Operation(summary = "交班后改实点现金或备用金，只有店主。每改一次留一条记录")
    public CommonResult<Boolean> amend(@Valid @RequestBody AmendVO reqVO) {
        permService.requireOwner("改交了的班");
        shiftService.amend(reqVO.getShiftId(), reqVO.getField(), reqVO.getAmount());
        return success(true);
    }

    @PostMapping("/expense-add")
    @Operation(summary = "记一笔现金支出，人人能记，要先开班。带 shiftId 是给交了的班补记，只有店主")
    public CommonResult<Long> expenseAdd(@Valid @RequestBody ExpenseVO reqVO) {
        // 现金支出是从钱箱里拿钱：岗位上关了"经手现金和挂账"的人不能记（老岗位默认能，照旧人人能记）
        permService.requireCash("记现金支出");
        return success(shiftService.addExpense(reqVO.getAmount(), reqVO.getCategory(), reqVO.getNote(),
                reqVO.getRequestId(), reqVO.getShiftId()));
    }

    @PostMapping("/expense-delete")
    @Operation(summary = "删一笔现金支出：自己记的能删，店主都能删；交了的班只有店主能删。不真删，划掉留着")
    public CommonResult<Boolean> expenseDelete(@Valid @RequestBody IdVO reqVO) {
        shiftService.deleteExpense(reqVO.getId());
        return success(true);
    }

    @PostMapping("/close")
    @Operation(summary = "交班：填实际点出来的现金，这一班的账就此存下来。带上是哪一班")
    public CommonResult<Long> close(@Valid @RequestBody CloseVO reqVO) {
        permService.requireShift();
        permService.requireCash("交班");
        return success(shiftService.close(reqVO.getShiftId(), reqVO.getCashCounted()));
    }

    @GetMapping("/blind-info")
    @Operation(summary = "6.2 盲盘交班面板要的：现在这一班的编号、营业日、备用金、现金退款、现金支出（不给现金收了多少、应有多少）；"
            + "没有进行中的班时，说有没有一班等老板验收。人人能看")
    public CommonResult<BlindInfoVO> blindInfo() {
        BlindInfoVO vo = new BlindInfoVO();
        BarShiftDO shift = shiftService.getOpen();
        if (shift != null) {
            int[] parts = shiftService.blindParts(shift);
            vo.setShiftId(shift.getId());
            vo.setBizDate(BarBizDayService.bizDateOf(shift).toString());
            vo.setOpenedAt(shift.getOpenedAt());
            vo.setFloatAmount(parts[0]);
            vo.setCashRefund(parts[1]);
            vo.setCashExpense(parts[2]);
        }
        BarShiftDO pending = shiftService.pendingAccept();
        if (pending != null) {
            vo.setPendingId(pending.getId());
            vo.setPendingBizDate(BarBizDayService.bizDateOf(pending).toString());
            vo.setPendingCount((int) shiftService.pendingAcceptCount());
        }
        return success(vo);
    }

    @PostMapping("/blind-close")
    @Operation(summary = "6.2 盲盘交班：只填实点的现金，交完这一班就结束了（下一班随时能开），交班单留给老板事后验收。回现金差额（实点 − 应有，分）。人人能交")
    public CommonResult<Integer> blindClose(@Valid @RequestBody CloseVO reqVO) {
        permService.requireCash("交班盲盘");
        return success(shiftService.blindClose(reqVO.getShiftId(), reqVO.getCashCounted()));
    }

    @GetMapping("/pending-accept")
    @Operation(summary = "6.2 等验收的交班单里最早的那一张。要有交班权限")
    public CommonResult<ShiftVO> pendingAccept() {
        BarPermService.Perms perms = permService.current();
        permService.requireShift();
        BarShiftDO shift = shiftService.pendingAccept();
        return success(shift == null ? null : toVO(shift, perms, true, new HashMap<>()));
    }

    @PostMapping("/accept")
    @Operation(summary = "6.2 验收一班盲盘交的交班单：只是签字留痕、消掉待验收，不开班也不卡开班。回验收的这一班的编号。要有交班权限")
    public CommonResult<Long> accept(@Valid @RequestBody AcceptVO reqVO) {
        permService.requireShift();
        return success(shiftService.accept(reqVO.getShiftId()));
    }

    @GetMapping("/eod-check")
    @Operation(summary = "1.4.0 Slice 6（#22/#23）收银日结实时体检：核查 4 类未完成项与待清台，严禁纳入待审员工入职申请，严禁暴露应有现金")
    public CommonResult<BarDailyCloseService.EodCheckResult> eodCheck() {
        return success(dailyCloseService.eodCheck());
    }

    @PostMapping("/eod-close")
    @Operation(summary = "1.4.0 Slice 6（#22/#23）+ 1.5.0 Slice 4（#11）执行收银日结：当前读复验阻断清零，存在开放班次时原子盲盘交班+日结库存单+异步打单，幂等落库并将营业日推进+1")
    public CommonResult<BarDailyCloseService.EodCloseResult> eodClose(@Valid @RequestBody(required = false) EodCloseVO reqVO) {
        Integer cashCounted = reqVO == null ? null : reqVO.getCashCountedFen();
        Long expectedShiftId = reqVO == null ? null : reqVO.getExpectedShiftId();
        String requestId = reqVO == null ? null : reqVO.getRequestId();
        return success(dailyCloseService.eodClose(cashCounted, expectedShiftId, requestId));
    }

    @PostMapping("/eod-catchup")
    @Operation(summary = "1.5.0 Slice 4（#12）一键补日结（仅店主）：将滞留营业日补结至 targetDate-1 并推进营业日到 targetDate（默认自然今日，跨度<=366天，零脏账阻断）")
    public CommonResult<BarDailyCloseService.EodCatchupResult> eodCatchup(@Valid @RequestBody(required = false) EodCatchupVO reqVO) {
        String targetDate = reqVO == null ? null : reqVO.getTargetDate();
        Integer cashCounted = reqVO == null ? null : reqVO.getCashCountedFen();
        Long expectedShiftId = reqVO == null ? null : reqVO.getExpectedShiftId();
        String requestId = reqVO == null ? null : reqVO.getRequestId();
        return success(dailyCloseService.eodCatchup(targetDate, cashCounted, expectedShiftId, requestId));
    }

    @Data
    public static class EodCloseVO {
        /** 实点现金（分）：存在进行中班次时必填 */
        @Min(value = 0, message = "现金不能是负数")
        @Max(value = 1_000_000_00, message = "金额太大了")
        private Integer cashCountedFen;
        /** 可选：前端体检时看到的当前开放班次 ID，防并发换班误提交 */
        private Long expectedShiftId;
        /** 幂等请求编号 */
        @Size(max = 64, message = "操作编号太长了")
        private String requestId;
    }

    @Data
    public static class EodCatchupVO {
        /** 目标营业日 YYYY-MM-DD（留空默认自然今日，范围 (currentBizDate, naturalDate(now)+1]，跨度<=366天） */
        @Size(max = 16, message = "日期格式不对")
        private String targetDate;
        /** 实点现金（分）：存在进行中班次时必填 */
        @Min(value = 0, message = "现金不能是负数")
        @Max(value = 1_000_000_00, message = "金额太大了")
        private Integer cashCountedFen;
        /** 可选：当前开放班次 ID，防并发换班误提交 */
        private Long expectedShiftId;
        /** 幂等请求编号 */
        @Size(max = 64, message = "操作编号太长了")
        private String requestId;
    }

    @Data
    public static class AcceptVO {
        @NotNull(message = "请选哪一班")
        private Long shiftId;
    }

    @Data
    public static class BlindInfoVO {
        /** 现在进行中的班。没有是空 */
        private Long shiftId;
        private String bizDate;
        private LocalDateTime openedAt;
        private Integer floatAmount;
        private Integer cashRefund;
        private Integer cashExpense;
        /** 等老板验收的那一班。没有是空 */
        private Long pendingId;
        private String pendingBizDate;
        /** 等验收的交班单一共几张 */
        private Integer pendingCount;
    }

    @GetMapping("/list")
    @Operation(summary = "交班记录：交了的班，晚交的在前，一次 20 班。往前翻带上这一页最后一班的编号；回来不到 20 班就是翻到头了")
    public CommonResult<List<ShiftVO>> list(@RequestParam(value = "beforeId", required = false) Long beforeId) {
        permService.requireShiftOrReportModule("交班记录", "audit_log", "shift_close");
        BarPermService.Perms perms = permService.current();
        Map<Long, String> names = new HashMap<>();
        return success(shiftService.getClosedList(beforeId).stream().map(s -> toVO(s, perms, false, names)).toList());
    }

    @GetMapping("/get")
    @Operation(summary = "一班的账。交了的班有交班权限或者能看营业数就能看；进行中的那一班要有交班权限")
    public CommonResult<ShiftVO> get(@RequestParam("id") Long id) {
        permService.requireShiftOrReportModule("交班详情", "audit_log", "shift_close");
        BarPermService.Perms perms = permService.current();
        BarShiftDO shift = shiftService.get(id);
        if (BarShiftService.isOpen(shift) && !perms.isCanShift()) {
            permService.requireShift();
        }
        ShiftVO vo = toVO(shift, perms, true, new HashMap<>());
        if (!BarShiftService.isOpen(shift)) {
            vo.setLaterReopens(shiftService.laterReopens(shift));
        }
        return success(vo);
    }

    private ShiftVO toVO(BarShiftDO shift, BarPermService.Perms perms, boolean withReport, Map<Long, String> names) {
        boolean open = BarShiftService.isOpen(shift);
        Long me = SecurityFrameworkUtils.getLoginUserId();
        ShiftVO vo = new ShiftVO();
        vo.setId(shift.getId());
        vo.setStatus(shift.getStatus());
        vo.setBizDate(BarBizDayService.bizDateOf(shift).toString());
        vo.setOverdue(BarBizDayService.overdue(shift, LocalDateTime.now()));
        vo.setAutoOpened(Boolean.TRUE.equals(shift.getAutoOpened()));
        vo.setAutoAction(shift.getAutoAction());
        vo.setOpenedAt(shift.getOpenedAt());
        vo.setOpenedByName(name(names, shift.getOpenedBy()));
        vo.setClosedAt(shift.getClosedAt());
        vo.setClosedByName(shift.getClosedBy() == null ? null : name(names, shift.getClosedBy()));
        boolean blindPending = Boolean.TRUE.equals(shift.getAcceptPending());
        boolean maskBlindSummary = blindPending && !perms.isOwner();
        boolean maskBlindDetail = blindPending && !perms.isOwner() && !perms.isCanShift();
        vo.setFloatAmount(shift.getFloatAmount());
        vo.setBlind(Boolean.TRUE.equals(shift.getBlind()));
        vo.setAcceptPending(blindPending);
        vo.setReceivedAmount((withReport ? maskBlindDetail : maskBlindSummary) ? null : shift.getReceivedAmount());
        vo.setCashCounted(shift.getCashCounted());
        vo.setCashDiff((withReport ? maskBlindDetail : maskBlindSummary) ? null : shift.getCashDiff());
        vo.setCanEditFloat(open && perms.isOwner());
        vo.setCanAmend(!open && perms.isOwner());
        if (withReport && !maskBlindDetail) {
            vo.setReport(shiftService.report(shift));
            vo.setChanges(shiftService.getChangeList(shift.getId()));
            vo.setExpenses(expenses(shiftService.getExpenseList(shift.getId()), open, perms, me, names));
        } else if (open) {
            // 没有交班权限的人：只看得到自己记的现金支出，看不到这一班的钱
            vo.setExpenses(expenses(shiftService.getExpenseList(shift.getId()).stream()
                    .filter(e -> Objects.equals(e.getSpentBy(), me)).toList(), true, perms, me, names));
        }
        return vo;
    }

    private List<ExpenseItemVO> expenses(List<BarCashExpenseDO> list, boolean open, BarPermService.Perms perms,
                                         Long me, Map<Long, String> names) {
        return list.stream().map(e -> {
            ExpenseItemVO item = new ExpenseItemVO();
            item.setId(e.getId());
            item.setAmount(e.getAmount());
            item.setCategory(e.getCategory());
            item.setNote(e.getNote());
            item.setSpentByName(name(names, e.getSpentBy()));
            item.setSpentAt(e.getSpentAt());
            item.setRemovedByName(e.getRemovedBy() == null ? null : name(names, e.getRemovedBy()));
            item.setRemovedAt(e.getRemovedAt());
            // 进行中的班：自己记的或者店主；交了的班：只有店主
            boolean live = e.getRemovedAt() == null;
            item.setCanDelete(live && (perms.isOwner() || (open && Objects.equals(e.getSpentBy(), me))));
            return item;
        }).toList();
    }

    private String name(Map<Long, String> names, Long userId) {
        return userId == null ? "" : names.computeIfAbsent(userId, staffNameService::getNickname);
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选是哪一笔")
        private Long id;
    }

    @Data
    public static class OpenVO {
        /** 备用金，单位：分。不填就用门店设置里的固定备用金；不收现金的店填 0 */
        @Min(value = 0, message = "备用金不能是负数") @Max(value = 100_000_00, message = "备用金太大了")
        private Integer floatAmount;
    }

    @Data
    public static class FloatVO {
        @NotNull(message = "请选是哪一班")
        private Long shiftId;
        /** 备用金，单位：分 */
        @NotNull(message = "请填备用金")
        @Min(value = 0, message = "备用金不能是负数") @Max(value = 100_000_00, message = "备用金太大了")
        private Integer floatAmount;
    }

    @Data
    public static class AmendVO {
        @NotNull(message = "请选是哪一班")
        private Long shiftId;
        /** 改哪一样：1 备用金 2 实点现金 */
        @NotNull(message = "请选改哪一样")
        @Min(value = BarShiftChangeLogDO.FIELD_FLOAT, message = "只能改备用金或实点现金")
        @Max(value = BarShiftChangeLogDO.FIELD_CASH_COUNTED, message = "只能改备用金或实点现金")
        private Integer field;
        /** 改成多少，单位：分 */
        @NotNull(message = "请填金额")
        @Min(value = 0, message = "金额不能是负数") @Max(value = 1_000_000_00, message = "金额太大了")
        private Integer amount;

        @AssertTrue(message = "备用金太大了")
        public boolean isFloatInRange() {
            return field == null || amount == null || field != BarShiftChangeLogDO.FIELD_FLOAT || amount <= 100_000_00;
        }
    }

    @Data
    public static class ExpenseVO {
        @NotNull(message = "请填金额")
        @Min(value = 1, message = "金额要大于 0") @Max(value = 100_000_00, message = "金额太大了")
        private Integer amount;
        /** 类别：1 进货 2 冰块水果 3 维修 4 其他 */
        @NotNull(message = "请选类别")
        @Min(value = BarCashExpenseDO.CATEGORY_STOCK, message = "类别不对")
        @Max(value = BarCashExpenseDO.CATEGORY_OTHER, message = "类别不对")
        private Integer category;
        /** 补一句说明，可以不填 */
        @Size(max = 50, message = "最多 50 个字")
        private String note;
        /** 操作编号：每次点"记上"生成一个，重试用同一个 */
        @Size(max = 36, message = "操作编号太长了")
        private String requestId;
        /** 给交了的哪一班补记（只有店主）。营业中记不用带 */
        private Long shiftId;
    }

    @Data
    public static class CloseVO {
        @NotNull(message = "请选是哪一班")
        private Long shiftId;
        /** 实际点出来的现金，单位：分 */
        @NotNull(message = "请填实际点出来的现金")
        @Min(value = 0, message = "现金不能是负数") @Max(value = 1_000_000_00, message = "金额太大了")
        private Integer cashCounted;
    }

    /** 一班。金额单位都是分 */
    @Data
    public static class ShiftVO {
        private Long id;
        /** 0 进行中 1 已交班 */
        private Integer status;
        /** 这一班算哪个营业日，形如 2026-11-29 */
        private String bizDate;
        /** 未交班：过了第二天早上 6 点还没交 */
        private Boolean overdue;
        private Boolean autoOpened;
        /** 自动开班时在做什么：开台、点单、收款……手动开的是空 */
        private String autoAction;
        private LocalDateTime openedAt;
        private String openedByName;
        private LocalDateTime closedAt;
        private String closedByName;
        private Integer floatAmount;
        private Boolean blind;
        private Boolean acceptPending;
        private Integer receivedAmount;
        private Integer cashCounted;
        private Integer cashDiff;
        /** 营业中我能不能改备用金（店主） */
        private Boolean canEditFloat;
        /** 交了的班，我能不能改实点现金、备用金，补记和删现金支出（店主） */
        private Boolean canAmend;
        /** 备用金、实点现金的改动记录。没有权限看钱的时候是空 */
        private List<BarShiftDO.ChangeLine> changes;
        /** 交了的班：这一班结的单，后来被反结账的（现查） */
        private List<BarShiftDO.ReopenLine> laterReopens;
        /** 这一班的账。没有权限看钱的时候是空 */
        private BarShiftDO.Report report;
        /** 现金支出，带删掉的。没有交班权限的人只有自己记的 */
        private List<ExpenseItemVO> expenses;
    }

    @Data
    public static class ExpenseItemVO {
        private Long id;
        private Integer amount;
        /** 1 进货 2 冰块水果 3 维修 4 其他 */
        private Integer category;
        private String note;
        private String spentByName;
        private LocalDateTime spentAt;
        /** 谁删的、什么时候删的。没删的是空 */
        private String removedByName;
        private LocalDateTime removedAt;
        /** 我能不能删 */
        private Boolean canDelete;
    }

}
