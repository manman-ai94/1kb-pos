package cn.iocoder.yudao.module.bar.controller.admin.order;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderAdjustDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.AdjustLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.RefundLine;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarAdjustService;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarCouponQuery;
import cn.iocoder.yudao.module.bar.service.BarGrouponScanService;
import cn.iocoder.yudao.module.bar.service.BarOrderService;
import cn.iocoder.yudao.module.bar.service.BarPayService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSettleService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import cn.iocoder.yudao.module.bar.service.BarStatsService;
import cn.iocoder.yudao.module.bar.service.BarVoidApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ORDER_NOT_EXISTS;

/**
 * 订单的接口。开台、点单、出品、换桌、并台、清台、一键清台（交班页，/clear-all），登录了就能做。
 * 桌台列表、单的详情回应收（payable，跟结账页同一个算法）；几轮待出品、吧台待办只算还占着桌的单（规矩见 BarOrderService 开头"待办"）。
 * 退单和赠送要看岗位：老板在员工页里给这个岗位开了才行。每做一次都记着是谁、为什么。
 * 退单可以选退哪种（正价、赠送），出品以后退的单独记成出品后退，退单时能改成"未出品"（整改 D；12-09 以前只有反结账中能改，见 BarAdjustService 开头）；
 * 退单、赠送之前可以先预览（/adjust-preview）：在一个最后回滚的事务里照真的走一遍，回退后应收和原因，不改任何东西、不开班。
 * 赠送还有每班上限（岗位上的"每班赠送"，按原价，每人各算各的，送了又退额度回来，店主不受限），超了送不了；
 * 赠送面板上的"本班可赠"从 /gift-quota 取（见 BarAdjustService 开头）。
 * 反结账：没交班的那一班里结的单，店主和岗位能退款的能做；交了班的只有店主（服务里判断，见 BarOrderService）。
 * 今日订单：登录了就能看，能往前翻 7 天。退单赠送退款明细（/day-log）：有交班权限或者能看营业数的人才能看，跟交班记录同一个门。
 * 写接口碰上数据库判死锁会自动从头再做一遍（BarRetryOnDeadlock）：这里每个写接口只调一次服务、一个事务做完，事务里只写数据库（不调支付通道、不发消息这类回滚不掉的），以后加的也要这样。
 * 团购套餐（整改 C）：点单时一样可以是一份套餐（grouponId、几份、任选的组挑了哪几杯）；单上一行套餐带钱、下面几行杯管出品，
 * 明细回 kind（0 单点 1 套餐 2 套餐里的一杯）、parentId、setQty，套餐那一行多回已经收了几张券（couponCount）。规矩见 BarOrderService 开头。
 */
@Tag(name = "酒吧 - 订单")
@RestController
@RequestMapping("/bar/order")
@BarRetryOnDeadlock
@Validated
public class BarOrderController {

    @Resource
    private cn.iocoder.yudao.module.bar.service.BarCashCallService cashCallService;
    @Resource
    private org.springframework.context.ApplicationContext applicationContext;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarMinSpendService minSpendService;
    @Resource
    private BarOrderService orderService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarOrderBatchOpsService batchOpsService;
    @Resource
    private BarAdjustService adjustService;
    @Resource
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarGrouponScanService grouponScanService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarWineService wineService;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private BarStatsService statsService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarMemberCouponService memberCouponService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper productMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper productSkuMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarDeptService deptService;

    private static final java.util.Set<String> UNIT_WHITELIST = java.util.Set.of(
            "杯", "瓶", "支", "扎", "桶", "听", "罐", "壶", "打", "套", "份",
            "盘", "碟", "碗", "串", "根", "盒", "包", "个", "例", "位", "组", "箱", "提"
    );

    /** 1.1.2 #4：批量预取商品自定义单位名（零 N+1） */
    private Map<Long, String> productUnitMap(java.util.Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> clean = productIds.stream().filter(id -> id != null && id > 0).collect(java.util.stream.Collectors.toSet());
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> out = new HashMap<>(clean.size() * 2);
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO p : productMapper.selectBatchIds(clean)) {
            if (p != null && p.getId() != null && p.getUnitName() != null && !p.getUnitName().isBlank()) {
                out.put(p.getId(), p.getUnitName().trim());
            }
        }
        return out;
    }

    /** 1.1.2 #4 (P1-1)：批量预取 SKU 自身单位名（多规格下单如「杯」覆盖商品默认「瓶」，零 N+1） */
    private Map<Long, String> skuUnitMap(java.util.Collection<Long> skuIds) {
        if (skuIds == null || skuIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> clean = skuIds.stream().filter(id -> id != null && id > 0).collect(java.util.stream.Collectors.toSet());
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> out = new HashMap<>(clean.size() * 2);
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO sk : productSkuMapper.selectBatchIds(clean)) {
            if (sk != null && sk.getId() != null && sk.getUnitName() != null && !sk.getUnitName().isBlank()) {
                out.put(sk.getId(), sk.getUnitName().trim());
            }
        }
        return out;
    }

    /** 1.1.2 #4 (P1-1)：统一解析明细展示单位，避免多规格错显默认 SKU 单位及套餐消费/赠送前后不一致 */
    private static String resolveOrderItemUnit(BarOrderItemDO item, Map<Long, String> prodUnits, Map<Long, String> skuUnits, boolean omitDefaultFen) {
        if (item == null) return null;
        boolean combo = Boolean.TRUE.equals(item.getIsCombo()) || BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_SET;
        if (combo) {
            String pu = item.getProductId() == null ? null : prodUnits.get(item.getProductId());
            if (pu == null || pu.isBlank() || "份".equals(pu)) {
                return null;
            }
            return pu;
        }
        String resolved = null;
        if (item.getSkuId() != null) {
            String su = skuUnits.get(item.getSkuId());
            if (su != null && !su.isBlank()) {
                resolved = su;
            } else if (item.getSkuName() != null && UNIT_WHITELIST.contains(item.getSkuName().trim())) {
                resolved = item.getSkuName().trim();
            }
        }
        if (resolved == null && item.getProductId() != null) {
            String pu = prodUnits.get(item.getProductId());
            if (pu != null && !pu.isBlank()) {
                resolved = pu;
            }
        }
        if (omitDefaultFen && "份".equals(resolved)) {
            return null;
        }
        return resolved;
    }

    @PostMapping("/open")
    @Operation(summary = "开台。桌上挂着已结清的单报\"A3 已结清，先清台\"")
    public CommonResult<Long> open(@Valid @RequestBody OpenReqVO reqVO) {
        return success(orderService.openOrder(reqVO.getTableId(), reqVO.getGuests(), reqVO.getStaffId(),
                reqVO.getCustomerTail(), reqVO.getCustomerName(), reqVO.getMinSpend(), reqVO.getRemark(), reqVO.getReservePhone()));
    }

    @PostMapping("/update-open-info")
    @Operation(summary = "0.7.0 / 0.7.4 编辑已开台信息（客人名、尾号、人数、营销归属、低消、备注）")
    public CommonResult<Boolean> updateOpenInfo(@Valid @RequestBody UpdateOpenInfoReqVO reqVO) {
        boolean staffSet = Boolean.TRUE.equals(reqVO.getUpdateStaff()) || reqVO.getStaffId() != null;
        orderService.updateOpenInfo(reqVO.getOrderId(), reqVO.getStaffId(), staffSet,
                reqVO.getCustomerName(), reqVO.getCustomerTail(), reqVO.getMinSpend(), reqVO.getRemark(), reqVO.getGuests(),
                reqVO.getReservePhone());
        return success(true);
    }

    @PostMapping("/batch/update-ordered-by")
    @Operation(summary = "1.5.0 #7 / L3+ P1-2 修改单轮消费/赠送批次下单人（会改点单业绩与单品固定提成归属；普通员工仅可改本人 STATUS_OPEN 未日结批次，已结单/他人批次仅 owner||canAdmin）")
    public CommonResult<Boolean> updateBatchOrderedBy(@Valid @RequestBody UpdateBatchOrderedByReqVO reqVO) {
        orderService.updateBatchOrderedBy(reqVO.getBatchId(), reqVO.getOrderedBy());
        return success(true);
    }

    @PostMapping("/update-attribution")
    @Operation(summary = "1.6.0 #17 修改已结订单的营销归属与下单人，并同步重算相关员工业绩与提成")
    public CommonResult<Boolean> updateAttribution(@Valid @RequestBody UpdateOrderAttributionReqVO reqVO) {
        orderService.updateOrderAttribution(
                reqVO.getOrderId(),
                Boolean.TRUE.equals(reqVO.getUpdateStaff()),
                reqVO.getStaffId(),
                Boolean.TRUE.equals(reqVO.getUpdateOrderedBy()),
                reqVO.getOrderedBy(),
                reqVO.getBatchId());
        return success(true);
    }

    @PostMapping("/cancel")
    @Operation(summary = "撤台。已结清的桌上客人再点时接出来的新单撤台：旧单回到桌上，还是已结清没清台（没出品的照旧在待办里）")
    public CommonResult<Boolean> cancel(@Valid @RequestBody IdReqVO reqVO) {
        orderService.cancelOrder(reqVO.getId());
        return success(true);
    }

    @PostMapping("/clear")
    @Operation(summary = "清台：已结清的单把桌腾出来。已经清过的也回 true")
    public CommonResult<Boolean> clear(@Valid @RequestBody OrderIdReqVO reqVO) {
        orderService.clearOrder(reqVO.getOrderId());
        return success(true);
    }

    @PostMapping("/reopen")
    @Operation(summary = "反结账：已结清的单重新打开来改")
    public CommonResult<Boolean> reopen(@Valid @RequestBody OrderIdReqVO reqVO) {
        orderService.reopenOrder(reqVO.getOrderId());
        return success(true);
    }

    @GetMapping("/reopen-candidates")
    @Operation(summary = "0.7.2 #11/#12 查某桌台当营业日已清台的可复台账单（带开台信息与消费摘要）")
    public CommonResult<List<ReopenCandidateVO>> reopenCandidates(@RequestParam("tableId") Long tableId) {
        List<BarOrderDO> list = orderService.reopenCandidates(tableId);
        if (list.isEmpty()) {
            return success(List.of());
        }
        Map<Long, String> names = new HashMap<>();
        List<Long> oids = list.stream().map(BarOrderDO::getId).toList();
        List<BarOrderBatchDO> allBatches = orderService.getBatchList(oids);
        List<BarOrderItemDO> allItems = allBatches.isEmpty() ? List.of() : orderService.getItemListByBatchIds(allBatches.stream().map(BarOrderBatchDO::getId).toList());
        Map<Long, List<BarOrderItemDO>> itemsByOrder = allItems.stream().collect(Collectors.groupingBy(BarOrderItemDO::getOrderId));
        Map<Long, BarOrderService.ReopenPreview> previews = orderService.previewReopenCandidates(tableId, list);
        Map<Long, Integer> unpaidCreditAmt = payService.creditOf(oids);
        Map<Long, String> unpaidCreditSigner = payService.unpaidCreditSignerOf(oids);
        BarPermService.Perms cpRc = permService.current();
        boolean maskRcOrd = !cpRc.isOwner() && cpRc.getExtPerms() != null && Boolean.TRUE.equals(cpRc.getExtPerms().getHideOrderAmount());
        return success(list.stream().map(o -> {
            ReopenCandidateVO vo = new ReopenCandidateVO();
            vo.setOrderId(o.getId());
            vo.setOrderNo5(String.format("%05d", o.getId() % 100000));
            vo.setTableNo(o.getTableNo());
            vo.setSubNo(o.getSubNo() == null ? 0 : o.getSubNo());
            BarOrderService.ReopenPreview pv = previews.get(o.getId());
            vo.setSameSitGroup(pv != null && pv.sameSitGroup());
            vo.setPreviewTableNo(pv != null ? pv.previewTableNo() : o.getTableNo());
            vo.setPreviewSubNo(pv != null ? pv.previewSubNo() : 0);
            vo.setOpenedAt(o.getOpenedAt());
            vo.setClosedAt(o.getClosedAt());
            vo.setStaffName(o.getStaffId() == null ? "自来客" : userName(o.getStaffId(), names));
            vo.setCustomerName(o.getCustomerName());
            vo.setCustomerTail(o.getCustomerTail());
            vo.setGuests(o.getGuests());
            vo.setAmount(maskRcOrd ? 0 : o.getTotalAmount());
            vo.setPayAmount(maskRcOrd ? 0 : (o.getPayAmount() != null ? o.getPayAmount() : o.getTotalAmount()));
            int cAmt = unpaidCreditAmt.getOrDefault(o.getId(), 0);
            vo.setCreditAmount(maskRcOrd ? 0 : cAmt);
            vo.setHasUnpaidCredit(cAmt > 0);
            vo.setCreditSigner(unpaidCreditSigner.get(o.getId()));
            vo.setRemark(o.getRemark());
            List<String> summary = itemsByOrder.getOrDefault(o.getId(), List.of()).stream()
                    .filter(i -> BarOrderItemDO.kindOf(i.getKind()) != BarOrderItemDO.KIND_IN_SET)
                    .map(i -> i.getProductName() + "×" + Math.max(0, (i.getQuantity() == null ? 0 : i.getQuantity()) - (i.getVoidQuantity() == null ? 0 : i.getVoidQuantity())))
                    .limit(6).toList();
            vo.setItemsSummary(summary);
            return vo;
        }).toList());
    }

    @PostMapping("/reopen-table")
    @Operation(summary = "0.7.2 #11/#12 复台：原桌空闲直接回原桌；原桌已被占用则自动生成「桌台号-复1」独立桌台")
    public CommonResult<ReopenTableRespVO> reopenTable(@Valid @RequestBody ReopenTableReqVO reqVO) {
        BarOrderService.ReopenTableResult r = orderService.reopenToTable(reqVO.getOrderId(), reqVO.getTableId());
        ReopenTableRespVO vo = new ReopenTableRespVO();
        vo.setOrderId(r.orderId());
        vo.setTableId(r.tableId());
        vo.setTableNo(r.tableNo());
        vo.setSpawnedTemp(r.spawnedTemp());
        return success(vo);
    }

    @PostMapping("/void-submit")
    @Operation(summary = "0.9.2 #6 退品按权限分流：无退品权挂审(pending)；有退品权直接退(voided)；有退款权且确认直退则一步退品并原路退款(voided_refunded)")
    public CommonResult<VoidSubmitRespVO> voidSubmit(@Valid @RequestBody VoidSubmitReqVO reqVO) {
        List<BarVoidApprovalService.RefundSplit> splits = reqVO.getRefundSplits() == null ? null
                : reqVO.getRefundSplits().stream()
                .map(s -> new BarVoidApprovalService.RefundSplit(s.getPaymentId(), s.getAmount())).toList();
        BarVoidApprovalService.SubmitResult r = voidApprovalService.submit(
                reqVO.getItemId(), reqVO.getQuantity(), reqVO.getReason(), reqVO.getPart(),
                requestId(reqVO.getRequestId()), reqVO.getAutoRefund(), splits, reqVO.getRestoreSoldout());
        VoidSubmitRespVO vo = new VoidSubmitRespVO();
        vo.setMode(r.mode());
        vo.setRequestId(r.requestId());
        vo.setRefundedAmount(r.refundedAmount());
        return success(vo);
    }

    @PostMapping("/void-approve")
    @Operation(summary = "0.7.2 #4/#5 审核退品申请：approve=true 通过执行真实退品，false 驳回解除挂审")
    public CommonResult<Boolean> voidApprove(@Valid @RequestBody VoidApproveReqVO reqVO) {
        voidApprovalService.review(reqVO.getRequestId(), Boolean.TRUE.equals(reqVO.getApprove()), reqVO.getNote(), reqVO.getRestoreSoldout());
        return success(true);
    }

    @PostMapping("/groupon-scan-verify")
    @Operation(summary = "0.7.2 #6 / 0.9.6 #16 / 1.0.13 #6/#10 团购与系统商品券统一验券：支持抵扣已点团购、批量核销系统商品券与可选套餐换品选择")
    public CommonResult<GrouponScanRespVO> grouponScanVerify(@Valid @RequestBody GrouponScanReqVO reqVO) {
        BarGrouponScanService.ScanResult r = grouponScanService.scanVerify(
                reqVO.getOrderId(), reqVO.getCode(), reqVO.getGrouponId(), reqVO.getTargetItemId(),
                requestId(reqVO.getRequestId()), reqVO.getCodes(), reqVO.getItemPicks(), reqVO.getPicks(), reqVO.getGroupPicks());
        GrouponScanRespVO vo = new GrouponScanRespVO();
        vo.setItemId(r.itemId());
        vo.setGrouponId(r.grouponId());
        vo.setGrouponName(r.grouponName());
        vo.setPrice(r.price());
        vo.setPlatform(r.platform());
        vo.setKind(r.kind());
        return success(vo);
    }

    @GetMapping("/staff-options")
    @Operation(summary = "6.2 开台时能选的负责员工：这家店的人。人人能看")
    public CommonResult<List<StaffOptionVO>> staffOptions() {
        return success(orderService.staffOptions().entrySet().stream().map(e -> {
            StaffOptionVO vo = new StaffOptionVO();
            vo.setId(e.getKey());
            vo.setName(e.getValue());
            return vo;
        }).toList());
    }

    @GetMapping("/promoter-options")
    @Operation(summary = "1.1.2 #10 点促销品可选促销员名单（本店全部在职员工，与下单校验口径一致）")
    public CommonResult<List<StaffOptionVO>> promoterOptions() {
        return success(orderService.promoterOptions().entrySet().stream().map(e -> {
            StaffOptionVO vo = new StaffOptionVO();
            vo.setId(e.getKey());
            vo.setName(e.getValue());
            return vo;
        }).toList());
    }

    @PostMapping("/sub-open")
    @Operation(summary = "6.2 / 0.8.0 #12 新增拼台子单：等同开台，支持重新确认营销、人数、称呼、手机号、低消、备注。回子单的编号")
    public CommonResult<Long> subOpen(@Valid @RequestBody SubOpenReqVO reqVO) {
        return success(orderService.openSub(
                reqVO.getId(), reqVO.getGuests(), Boolean.TRUE.equals(reqVO.getUpdateStaff()),
                reqVO.getStaffId(), reqVO.getCustomerName(), reqVO.getCustomerTail(),
                reqVO.getReservePhone(), reqVO.getMinSpend(), reqVO.getRemark()));
    }

    @PostMapping("/sub-merge")
    @Operation(summary = "6.2 合并搭台子单：这张桌上别的进行中的单都并进主单")
    public CommonResult<Boolean> subMerge(@Valid @RequestBody IdReqVO reqVO) {
        orderService.mergeSubs(reqVO.getId());
        return success(true);
    }

    @PostMapping("/link")
    @Operation(summary = "6.2 联台：两张在座的桌互相指上（各记各的单，结账时可以合在一起结）")
    public CommonResult<Boolean> link(@Valid @RequestBody LinkReqVO reqVO) {
        orderService.linkOrders(reqVO.getOrderId(), reqVO.getTargetId());
        return success(true);
    }

    @PostMapping("/unlink")
    @Operation(summary = "6.2 解除联台")
    public CommonResult<Boolean> unlink(@Valid @RequestBody IdReqVO reqVO) {
        orderService.unlinkOrder(reqVO.getId());
        return success(true);
    }

    @Data
    public static class LinkReqVO {
        @NotNull(message = "请选这一桌")
        private Long orderId;
        @NotNull(message = "请选联哪一桌")
        private Long targetId;
    }

    @PostMapping("/claim")
    @Operation(summary = "6.2 认领本桌：把这张进行中的单的负责员工改成我")
    public CommonResult<Boolean> claim(@Valid @RequestBody IdReqVO reqVO) {
        orderService.claim(reqVO.getId());
        return success(true);
    }

    @PostMapping("/precheck")
    @Operation(summary = "6.2 待买单：客人叫了买单、还没付，桌台上标出来。on 假是取消")
    public CommonResult<Boolean> precheck(@Valid @RequestBody PrecheckReqVO reqVO) {
        orderService.setPrecheck(reqVO.getId(), Boolean.TRUE.equals(reqVO.getOn()));
        return success(true);
    }

    @PostMapping("/item-fire")
    @Operation(summary = "6.2 叫起：挂起的一样酒现在让吧台做")
    public CommonResult<Boolean> itemFire(@Valid @RequestBody IdReqVO reqVO) {
        orderService.fireItem(reqVO.getId());
        return success(true);
    }

    @PostMapping("/item-rush")
    @Operation(summary = "6.2 催单：记下催的时间")
    public CommonResult<Boolean> itemRush(@Valid @RequestBody IdReqVO reqVO) {
        orderService.rushItem(reqVO.getId());
        return success(true);
    }

    @Data
    public static class StaffOptionVO {
        private Long id;
        private String name;
    }

    @Data
    public static class PrecheckReqVO {
        @NotNull(message = "编号不能为空")
        private Long id;
        private Boolean on;
    }

    @PostMapping("/place")
    @Operation(summary = "点单、加单：下一轮。prepay=true 为 0.9.6 #4 点结账生成的先付后出票未结批次（未付清不出吧台票）")
    public CommonResult<Long> place(@Valid @RequestBody PlaceReqVO reqVO) {
        List<BarOrderService.PlaceItem> items = BeanUtils.toBean(reqVO.getItems(), BarOrderService.PlaceItem.class);
        return success(orderService.placeOrder(reqVO.getOrderId(), items, reqVO.getRemark(),
                requestId(reqVO.getRequestId()), Boolean.TRUE.equals(reqVO.getBackfill()), false,
                Boolean.TRUE.equals(reqVO.getPrepay())));
    }

    @PostMapping("/append-batch")
    @Operation(summary = "v1.7.0 #1.2 结账页「继续点单」：向当前未结批次直接追加商品明细（同单号，后结仅打新增出品单）")
    public CommonResult<Long> appendBatch(@Valid @RequestBody AppendBatchReqVO reqVO) {
        List<BarOrderService.PlaceItem> items = BeanUtils.toBean(reqVO.getItems(), BarOrderService.PlaceItem.class);
        return success(batchOpsService.appendItemsToBatch(reqVO.getBatchId(), items, reqVO.getRemark(),
                requestId(reqVO.getRequestId())));
    }

    @PostMapping("/cancel-batch")
    @Operation(summary = "v1.7.0 #1.3 结账页未付明细「取消订单」：未出票直消；已出票后结走整批退品或退品审批；有收款/验券拦截")
    public CommonResult<CancelBatchRespVO> cancelBatch(@Valid @RequestBody CancelBatchReqVO reqVO) {
        cn.iocoder.yudao.module.bar.service.BarOrderBatchOpsService.CancelBatchResult r = batchOpsService.cancelUnpaidBatch(
                reqVO.getBatchId(), reqVO.getReason(), requestId(reqVO.getRequestId()));
        CancelBatchRespVO vo = new CancelBatchRespVO();
        vo.setMode(r.mode());
        vo.setCount(r.count());
        vo.setRequestIds(r.requestIds());
        return success(vo);
    }

    @PostMapping("/quick-place")
    @Operation(summary = "1.0.14 仅点单模式（吧台直点）：原子建不占物理桌的直点单并落先付批次，直接返回单号进结账")
    public CommonResult<QuickPlaceRespVO> quickPlace(@Valid @RequestBody QuickPlaceReqVO reqVO) {
        List<BarOrderService.PlaceItem> items = BeanUtils.toBean(reqVO.getItems(), BarOrderService.PlaceItem.class);
        BarOrderService.QuickPlaceResult r = orderService.quickPlace(items, reqVO.getRemark(), requestId(reqVO.getRequestId()));
        QuickPlaceRespVO vo = new QuickPlaceRespVO();
        vo.setOrderId(r.orderId());
        vo.setBatchId(r.batchId());
        vo.setTableNo(r.tableNo());
        return success(vo);
    }

    @PostMapping("/quick-cancel")
    @Operation(summary = "1.0.14 仅点单模式「返回改单」：撤销未收款直点单并释放估清库存")
    public CommonResult<Boolean> quickCancel(@Valid @RequestBody IdReqVO reqVO) {
        orderService.cancelQuickOrder(reqVO.getId());
        return success(true);
    }

    @PostMapping("/cancel-prepay-batch")
    @Operation(summary = "0.9.6 #4 手动取消先付后出票「未结订单」批次（已有收款/在途待付/待审自动拦截；纯未付自动同步撤回现金呼叫）")
    public CommonResult<Boolean> cancelPrepayBatch(@Valid @RequestBody CancelPrepayBatchReqVO reqVO) {
        orderService.cancelPrepayBatch(reqVO.getBatchId());
        return success(true);
    }

    @GetMapping("/prepay-cancel-check")
    @Operation(summary = "0.9.11 Bug#2 取消未结订单前置检查：返回是否可直接取消及需先退款的支付方式/金额明细（单位：分）")
    public CommonResult<BarOrderService.PrepayCancelCheck> prepayCancelCheck(@RequestParam("batchId") Long batchId) {
        return success(orderService.prepayCancelCheck(batchId));
    }

    @PostMapping("/place-gift")
    @Operation(summary = "0.9.0 #5 桌台未勾选直接点「赠送」进入赠送点单页：单事务落单并直接转赠（校验职位可赠白名单与本班赠额）")
    public CommonResult<Long> placeGift(@Valid @RequestBody PlaceReqVO reqVO) {
        permService.requireGift();
        List<BarOrderService.PlaceItem> items = BeanUtils.toBean(reqVO.getItems(), BarOrderService.PlaceItem.class);
        return success(adjustService.placeAndGift(reqVO.getOrderId(), items, reqVO.getRemark(), requestId(reqVO.getRequestId())));
    }

    @PostMapping("/batch-made")
    @Operation(summary = "这一轮出品了")
    public CommonResult<Boolean> batchMade(@Valid @RequestBody IdReqVO reqVO) {
        orderService.markBatchMade(reqVO.getId());
        return success(true);
    }

    @PostMapping("/void-item")
    @Operation(summary = "退单：把一样酒退掉几份。part 选退哪种（charged 先退收钱的，gift 只退送的）；notMade 把已出品的这一轮记为还没做（不算出品后退）；restoreSoldout 已出品退单是否回补估清(默认否)")
    public CommonResult<Boolean> voidItem(@Valid @RequestBody AdjustReqVO reqVO) {
        permService.requireVoid();
        String rid = requestId(reqVO.getRequestId());
        // 1.0.10-rc3 P1-2：未付先结未出票（prepayPending）单品统一委派 voidApprovalService.submit，复用 bar_void_request.request_id 唯一键防弱网重试双退
        if (voidApprovalService.isUnpaidPrepayOrHandledByVoidReq(reqVO.getItemId(), rid)) {
            voidApprovalService.submit(reqVO.getItemId(), reqVO.getQuantity(), reqVO.getReason(), reqVO.getPart(),
                    rid, false, null, reqVO.getRestoreSoldout());
            return success(true);
        }
        adjustService.voidItem(reqVO.getItemId(), reqVO.getQuantity(), reqVO.getReason(), rid,
                reqVO.getPart(), reqVO.getNotMade(), reqVO.getRestoreSoldout());
        return success(true);
    }

    @PostMapping("/adjust-preview")
    @Operation(summary = "退单、赠送之前先看结果：退后应收、原应收、算不算出品后退、几句说明；做不了的回原因。不改任何东西。退单要退单权限，赠送要赠送权限")
    public CommonResult<PreviewRespVO> adjustPreview(@Valid @RequestBody PreviewReqVO reqVO) {
        if (reqVO.getType() == BarOrderAdjustDO.TYPE_GIFT) {
            permService.requireGift();
        } else {
            permService.requireVoid();
        }
        BarAdjustService.Preview p = adjustService.preview(reqVO.getItemId(), reqVO.getType(), reqVO.getQuantity(),
                reqVO.getPart(), reqVO.getNotMade());
        return success(BeanUtils.toBean(p, PreviewRespVO.class));
    }

    @GetMapping("/gift-eligible-staff")
    @Operation(summary = "v1.7.0 #1.4 本店在职具备赠酒权限且剩余赠额 > 0（含店主不限）的员工列表，供结账页选人赠送")
    public CommonResult<List<EligibleGiftStaffVO>> giftEligibleStaff(
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "amountFen", required = false) Integer amountFen) {
        return success(adjustService.eligibleGiftStaff(productId, amountFen).stream().map(s -> {
            EligibleGiftStaffVO vo = new EligibleGiftStaffVO();
            vo.setUserId(s.userId());
            vo.setName(s.name());
            vo.setStaffNo(s.staffNo());
            vo.setOwner(s.owner());
            vo.setUnlimited(s.unlimited());
            vo.setShiftCap(s.shiftCap());
            vo.setShiftUsed(s.shiftUsed());
            vo.setShiftLeft(s.shiftLeft());
            vo.setMonthlyCap(s.monthlyCap());
            vo.setMonthlyUsed(s.monthlyUsed());
            vo.setMonthlyLeft(s.monthlyLeft());
            vo.setEffectiveLeft(s.effectiveLeft());
            vo.setProductAllowed(s.productAllowed());
            vo.setQuotaEnough(s.quotaEnough());
            vo.setQuotaMasked(s.quotaMasked());
            return vo;
        }).toList());
    }

    @PostMapping("/gift-item")
    @Operation(summary = "赠送：把一样酒里的几份送给客人。v1.7.0 #1.4 支持传 giftStaffUserId 代选有赠额员工赠送")
    public CommonResult<Boolean> giftItem(@Valid @RequestBody AdjustReqVO reqVO) {
        if (reqVO.getGiftStaffUserId() != null) {
            adjustService.giftItemForStaff(reqVO.getItemId(), reqVO.getQuantity(), reqVO.getReason(),
                    requestId(reqVO.getRequestId()), reqVO.getGiftStaffUserId());
        } else {
            permService.requireGift();
            adjustService.giftItem(reqVO.getItemId(), reqVO.getQuantity(), reqVO.getReason(), requestId(reqVO.getRequestId()));
        }
        return success(true);
    }

    @PostMapping("/gift-items")
    @Operation(summary = "0.8.0 #2 → v1.7.0 #1.4 批量赠送多个商品（支持 giftStaffUserId 代选员工）")
    public CommonResult<Boolean> giftItems(@Valid @RequestBody GiftItemsReqVO reqVO) {
        if (reqVO.getGiftStaffUserId() != null) {
            adjustService.giftItemsForStaff(reqVO.getItemIds(), reqVO.getReason(),
                    requestId(reqVO.getRequestId()), reqVO.getGiftStaffUserId());
        } else {
            permService.requireGift();
            adjustService.giftItems(reqVO.getItemIds(), reqVO.getReason(), requestId(reqVO.getRequestId()));
        }
        return success(true);
    }

    @GetMapping("/gift-quota")
    @Operation(summary = "我这一班还能送多少：每班上限、这一班手动送出去还没被退掉的、还剩多少（不限是空）、这一班的营业日、是不是过了第二天早上 6 点还没交班")
    public CommonResult<GiftQuotaRespVO> giftQuota() {
        BarAdjustService.GiftQuota quota = adjustService.giftQuota();
        GiftQuotaRespVO vo = new GiftQuotaRespVO();
        vo.setCap(quota.getCap());
        vo.setUsed(quota.getUsed());
        vo.setLeft(quota.getLeft());
        vo.setBizDate(quota.getBizDate() == null ? null : quota.getBizDate().toString());
        vo.setOverdue(quota.isOverdue());
        vo.setMonthlyCap(quota.getMonthlyCap());
        vo.setMonthlyUsed(quota.getMonthlyUsed());
        vo.setMonthlyLeft(quota.getMonthlyLeft());
        return success(vo);
    }

    @PostMapping("/move")
    @Operation(summary = "换桌")
    public CommonResult<Boolean> move(@Valid @RequestBody MoveReqVO reqVO) {
        orderService.moveOrder(reqVO.getOrderId(), reqVO.getTableId());
        return success(true);
    }

    @PostMapping("/merge")
    @Operation(summary = "并台：把 fromId 这张单并到 toId 上")
    public CommonResult<Boolean> merge(@Valid @RequestBody MergeReqVO reqVO) {
        orderService.mergeOrder(reqVO.getFromId(), reqVO.getToId());
        return success(true);
    }

    @PostMapping("/transfer-batch")
    @Operation(summary = "0.9.1 #25 单笔转单：把这一轮订单（batchId）转到另一张在座单（targetOrderId）或空台（targetTableId），返回目标订单编号")
    public CommonResult<Long> transferBatch(@Valid @RequestBody TransferBatchReqVO reqVO) {
        return success(orderService.transferBatch(reqVO.getBatchId(), reqVO.getTargetTableId(), reqVO.getTargetOrderId()));
    }

    @GetMapping("/open-list")
    @Operation(summary = "桌台上的单：进行中的、已结清还没清台的、反结账中不占桌的。每张带应收（payable，跟结账页同一个算法）；"
            + "几轮待出品只算占着桌的单（含这张桌上接新单之前那几张没出品的），不占桌的是 0")
    public CommonResult<List<OrderRespVO>> openList() {
        if (!permService.visiting()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        List<BarOrderDO> orders = orderService.getTableOrderList();
        Map<Long, List<BarOrderBatchDO>> batches = orderService.getBatchList(orders.stream().map(BarOrderDO::getId).toList())
                .stream().collect(Collectors.groupingBy(BarOrderBatchDO::getOrderId));
        Set<Long> reopenable = orderService.getReopenableIds(orders);
        Map<Long, Integer> pending = orderService.pendingCounts(orders);
        Set<Long> recent = orderService.recentIds(orders);
        Map<String, Integer> visits = orderService.visitCounts(orders.stream().map(BarOrderDO::getCustomerTail).filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<Long, BarOrderDO> partners = BarOrderService.linkedPartners(orders);
        Map<Long, String> names = new HashMap<>();
        // 0.6.0 哪几张单挂着"待吧台收现金"（外场呼了吧台、吧台还没确认入箱）：人人看得到这个标，清单和确认只给能经手现金的人
        Set<Long> cashCalled = new HashSet<>(cashCallService.calledOrderIds());
        Map<Long, Integer> pendingVoids = voidApprovalService.pendingCounts(orders.stream().map(BarOrderDO::getId).toList());
        BarPermService.Perms curP = permService.current();
        BarPermService.ExtPerms extP = curP.getExtPerms();
        boolean maskCardAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideTableCardAmount());
        boolean maskOrdAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideOrderAmount());
        boolean maskTopupAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideTopupAmount());
        boolean maskGiftAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideGiftAmount());
        Map<Long, BarPayService.Quote> quotesByOrder = new HashMap<>();
        for (BarOrderDO order : orders) {
            quotesByOrder.put(order.getId(), payService.quote(order));
        }
        Set<Long> clearReadyIds = orderService.computeClearReadyOrderIds(orders, quotesByOrder, pendingVoids, cashCalled);
        return success(orders.stream().map(order -> {
            List<BarOrderBatchDO> own = batches.getOrDefault(order.getId(), List.of());
            OrderRespVO vo = toOrderVO(order, names, reopenable, quotesByOrder.get(order.getId()));
            vo.setClearReady(clearReadyIds.contains(order.getId()));
            vo.setItemCount(own.stream().mapToInt(BarOrderBatchDO::getItemCount).sum());
            vo.setPendingBatchCount(pending.getOrDefault(order.getId(), 0));
            vo.setPendingVoidCount(pendingVoids.getOrDefault(order.getId(), 0));
            vo.setRecent(recent.contains(order.getId()));
            vo.setCashCall(cashCalled.contains(order.getId()));
            BarOrderDO partner = partners.get(order.getId());
            vo.setLinkedOrderId(partner == null ? null : partner.getId());
            vo.setLinkedTableNo(partner == null ? null : partner.getTableNo());
            if (order.getCustomerTail() != null) {
                vo.setVisitNo(visits.getOrDefault(order.getCustomerTail(), 0) + 1);
            }
            // 1.1.0 L3 rc3 P1-2：绝不半遮罩撕裂 unpaid/minDiff/depositAmount 算式；maskCardAmt 或 maskOrdAmt 命中任一时整组同步归零并打标 amountMasked=true
            if (maskCardAmt || maskOrdAmt) {
                vo.setAmountMasked(true);
                vo.setAmount(0);
                vo.setPayable(0);
                vo.setUnpaid(0);
                vo.setOverpaid(0);
                vo.setPaid(0);
                if (vo.getPayAmount() != null) {
                    vo.setPayAmount(0);
                }
                vo.setCreditAmount(0);
                vo.setDepositAmount(0);
                vo.setMinDiff(0);
                if (vo.getSitSpend() != null) {
                    vo.setSitSpend(0);
                }
            }
            if (maskTopupAmt) {
                vo.setTopupMasked(true);
            }
            if (maskGiftAmt) {
                vo.setGiftMasked(true);
            }
            return vo;
        }).toList());
    }

    @PostMapping("/clear-all")
    @Operation(summary = "一键清台（交班页）：把已结清没清台的桌一次清掉，回清了几桌。带 orderIds 只清这几张里还已结清、还占着桌的；"
            + "不带是所有已结清没清台的。人人能点，不开班")
    public CommonResult<Integer> clearAll(@Valid @RequestBody(required = false) ClearAllReqVO reqVO) {
        return success(orderService.clearSettled(reqVO == null ? null : reqVO.getOrderIds()));
    }

    @GetMapping("/clear-board")
    @Operation(summary = "1.0.2 #1/#7 工作台《待清台》总览：按物理桌整组区分可清台与暂不可清台（含阻塞原因）")
    public CommonResult<BarOrderService.ClearBoardResult> clearBoard() {
        if (!permService.visiting()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        return success(orderService.getClearBoard());
    }

    @PostMapping("/clear-batch")
    @cn.iocoder.yudao.module.bar.framework.BarNoDeadlockRetry
    @Operation(summary = "1.0.2 #1/#7 按物理桌逐桌一键清台（部分成功并回跳过原因，严禁强清未结或挂审桌）")
    public CommonResult<BarOrderService.ClearBatchResult> clearBatch(@Valid @RequestBody(required = false) ClearBatchReqVO reqVO) {
        return success(orderService.clearTablesBatch(reqVO == null ? null : reqVO.getTableIds()));
    }

    @GetMapping("/closed-list")
    @Operation(summary = "某个营业日的订单：一行是一次结清或一次反结账，晚的在前。不填日期是当前营业日，支持回溯最多 90 天")
    public CommonResult<List<ClosedOrderRespVO>> closedList(@RequestParam(value = "date", required = false) String date) {
        LocalDate day = orderService.requireClosedListDay(date);
        BarPermService.Perms cpClosed = permService.current();
        boolean maskClosedAmt = !cpClosed.isOwner() && cpClosed.getExtPerms() != null
                && Boolean.TRUE.equals(cpClosed.getExtPerms().getHideOrderAmount());
        return success(buildClosedOrderList(day, maskClosedAmt));
    }

    @GetMapping("/report-tabs")
    @Operation(summary = "v1.7.0 #2 订单报表三栏（订单待收 / 订单已收 / 已清台）：支持按营业日回溯最多 90 天，严格区分未清台已结批次与已清台整单并隔离未回款挂账")
    public CommonResult<OrderReportTabsRespVO> reportTabs(@RequestParam(value = "date", required = false) String date) {
        LocalDate day = orderService.requireClosedListDay(date);
        LocalDate currentBizDate = orderService.currentBizDate();
        boolean isCurrentBizDay = currentBizDate != null && day.equals(currentBizDate);
        if (isCurrentBizDay && !permService.visiting()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        BarPermService.Perms curP = permService.current();
        BarPermService.ExtPerms extP = curP.getExtPerms();
        boolean maskOrdAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideOrderAmount());
        boolean maskCardAmt = !curP.isOwner() && extP != null && Boolean.TRUE.equals(extP.getHideTableCardAmount());
        boolean maskPendingAmt = maskOrdAmt || maskCardAmt;

        // 1) 读取所选营业日有效结清记录（先取未脱敏整数分供批次拆分核算，最终统一脱敏）
        List<ClosedOrderRespVO> rawClosed = buildClosedOrderList(day, false);
        List<ClosedOrderRespVO> effectiveSettles = rawClosed.stream()
                .filter(c -> "settle".equals(c.getKind()) && !Boolean.TRUE.equals(c.getReopened()))
                .toList();
        List<ClosedOrderRespVO> clearedOrders = new ArrayList<>();
        Set<Long> settledOrderIds = new LinkedHashSet<>();
        for (ClosedOrderRespVO c : effectiveSettles) {
            if (c.getId() != null) {
                settledOrderIds.add(c.getId());
            }
            if (Boolean.TRUE.equals(c.getCleared())) {
                clearedOrders.add(c);
            }
        }

        // 2) 读取当前进行中订单（含占桌与吧台直点），用于「订单待收」（仅当营业日）与「订单已收」在桌未清台已付批次
        List<BarOrderDO> openOrders = orderService.getTableOrderList().stream()
                .filter(o -> o != null && Objects.equals(o.getStatus(), BarOrderDO.STATUS_OPEN))
                .toList();
        Set<Long> allOrderIds = new LinkedHashSet<>(settledOrderIds);
        Map<Long, BarOrderDO> allOrderMap = new HashMap<>(orderService.getOrderMap(settledOrderIds));
        List<Long> openOrderIds = new ArrayList<>();
        for (BarOrderDO o : openOrders) {
            if (o.getId() != null) {
                allOrderIds.add(o.getId());
                allOrderMap.putIfAbsent(o.getId(), o);
                openOrderIds.add(o.getId());
            }
        }

        Map<Long, String> names = new HashMap<>();
        List<BarOrderBatchDO> rawBatches = allOrderIds.isEmpty() ? List.of() : orderService.getBatchList(allOrderIds);
        Map<Long, BarOrderBatchDO> rawBatchById = new HashMap<>();
        for (BarOrderBatchDO rb : rawBatches) {
            if (rb != null && rb.getId() != null) {
                rawBatchById.put(rb.getId(), rb);
            }
        }
        OrderPayContext payCtx = loadOrderPayContext(allOrderIds, null);
        List<BatchRespVO> batchVOs = rawBatches.isEmpty() ? List.of() : toBatchVOs(rawBatches, allOrderMap, names, payCtx);
        Map<Long, List<BatchRespVO>> batchesByOrder = batchVOs.stream()
                .collect(Collectors.groupingBy(BatchRespVO::getOrderId));

        // 3) 栏 1：订单待收（仅当前营业日返回；历史营业日恒为空态）
        List<ReportOrderItemVO> pendingItems = new ArrayList<>();
        if (isCurrentBizDay && !openOrders.isEmpty()) {
            Set<Long> cashCalled = new HashSet<>(cashCallService.calledOrderIds());
            Map<Long, Integer> pendingVoids = voidApprovalService.pendingCounts(openOrderIds);
            for (BarOrderDO ord : openOrders) {
                BarPayService.Quote q = payService.quote(ord);
                int remaining = Math.max(0, q.getRemaining());
                if (remaining <= 0) {
                    continue;
                }
                List<BatchRespVO> obList = batchesByOrder.getOrDefault(ord.getId(), List.of());
                List<BatchRespVO> unpaidBatches = obList.stream()
                        .filter(b -> !Boolean.TRUE.equals(b.getPrepayCanceled()) && b.getUnpaidAmount() != null && b.getUnpaidAmount() > 0)
                        .toList();
                int activeBatchCount = (int) obList.stream().filter(b -> !Boolean.TRUE.equals(b.getPrepayCanceled())).count();
                String ordNo5 = String.format("%05d", ord.getId() % 100000);
                boolean isCashCall = cashCalled.contains(ord.getId());
                int pvCnt = pendingVoids.getOrDefault(ord.getId(), 0);
                String staffNm = ord.getStaffId() == null ? "" : userName(ord.getStaffId(), names);
                if (!unpaidBatches.isEmpty()) {
                    Set<Long> unpaidBatchIdSet = new LinkedHashSet<>();
                    Map<Long, Long> weightMap = new HashMap<>();
                    for (BatchRespVO ub : unpaidBatches) {
                        unpaidBatchIdSet.add(ub.getId());
                        weightMap.put(ub.getId(), Math.max(1L, ub.getUnpaidAmount() == null ? 1L : ub.getUnpaidAmount()));
                    }
                    // L3 Helium NEW-P1-1：遍历整单全部有效批次 obList 扣除已归属各轮（含已付清批次）的非券实收，防将他轮已付额串加到未付轮
                    int sumDirectPaid = 0;
                    for (BatchRespVO ob : obList) {
                        if (Boolean.TRUE.equals(ob.getPrepayCanceled())) {
                            continue;
                        }
                        int bp = ob.getPaidAmount() == null ? 0 : Math.max(0, ob.getPaidAmount());
                        int bv = ob.getPayDetails() == null ? 0 : ob.getPayDetails().stream()
                                .filter(pd -> pd != null && (Boolean.TRUE.equals(pd.getVoucher()) || Boolean.TRUE.equals(pd.getCredit())))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        sumDirectPaid += Math.max(0, bp - bv);
                    }
                    int extraWholePaid = Math.max(0, q.getPaid() - sumDirectPaid);
                    for (BatchRespVO ub : unpaidBatches) {
                        int allocUnpaid = unpaidBatches.size() == 1
                                ? remaining
                                : allocateFenByWeight(remaining, unpaidBatchIdSet, weightMap, ub.getId());
                        if (allocUnpaid <= 0) {
                            continue;
                        }
                        int allocWholePaid = extraWholePaid > 0
                                ? (unpaidBatches.size() == 1 ? extraWholePaid : allocateFenByWeight(extraWholePaid, unpaidBatchIdSet, weightMap, ub.getId()))
                                : 0;
                        ReportOrderItemVO row = new ReportOrderItemVO();
                        row.setRowKey("p_o" + ord.getId() + "_b" + ub.getId());
                        row.setTab("pending");
                        row.setOrderId(ord.getId());
                        row.setBatchId(ub.getId());
                        row.setBatchNo(ub.getBatchNo());
                        row.setSettleId(null);
                        row.setTableId(ord.getTableId());
                        row.setTableNo(ord.getTableNo());
                        row.setQuickOrder(ord.isQuickOrder());
                        row.setCleared(false);
                        row.setOnTable(ord.getOpenKey() != null);
                        row.setOrderStatus(ord.getStatus());
                        row.setOrderNo5(ordNo5);
                        row.setBizDate(day.toString());
                        row.setIsCurrentBizDay(true);
                        row.setOpenedAt(ub.getOrderedAt() != null ? ub.getOrderedAt() : (ord.getOpenedAt() != null ? ord.getOpenedAt() : ord.getCreateTime()));
                        row.setPaidAt(null);
                        row.setStaffId(ord.getStaffId());
                        row.setStaffName(staffNm);
                        row.setOrderedBy(ub.getOrderedBy());
                        row.setOrderedByName(Boolean.TRUE.equals(ub.getSelfOrder()) ? "客人扫码" : ub.getOrderedByName());
                        row.setSelfOrder(Boolean.TRUE.equals(ub.getSelfOrder()));
                        List<ClosedLine> uLines = extractBatchLines(ub, false);
                        row.setLines(uLines);
                        row.setItemCount(uLines.stream().mapToInt(l -> l.getQuantity() == null ? 0 : l.getQuantity()).sum());
                        row.setAmount(allocUnpaid);
                        row.setUnpaidAmount(allocUnpaid);
                        row.setPaidAmount(Math.max(0, (ub.getPaidAmount() == null ? 0 : ub.getPaidAmount()) + allocWholePaid));
                        row.setRevenueAmount(0);
                        row.setRefundAmount(0);
                        row.setCreditAmount(0);
                        row.setVoidedCredit(0);
                        row.setCreditUnpaid(false);
                        row.setCreditRepaid(false);
                        row.setCountedInRevenue(false);
                        row.setVoucherOff(0);
                        row.setReversed(false);
                        row.setPrepayPending(Boolean.TRUE.equals(ub.getPrepayPending()));
                        row.setCashCall(isCashCall);
                        row.setPendingVoidCount(pvCnt);
                        row.setReserveKind(ord.getReserveKind() == null ? 0 : ord.getReserveKind());
                        String tg = ord.isQuickOrder() ? "吧台直点"
                                : (isCashCall ? "待收现金"
                                : (pvCnt > 0 ? "待审批"
                                : (Boolean.TRUE.equals(ub.getPrepayPending()) ? "待付款" : "")));
                        row.setTag(tg);
                        row.setMethods(List.of());
                        row.setMethodNames(List.of());
                        row.setPaySummary("待收款");
                        row.setPayDetails(List.of());
                        row.setWholeOrderPay(false);
                        row.setCanEditAttribution(false);
                        row.setOrderBatchCount(activeBatchCount);
                        row.setAmountMasked(false);
                        pendingItems.add(row);
                    }
                } else {
                    // 仅剩低消补差等整单级待收款项
                    ReportOrderItemVO row = new ReportOrderItemVO();
                    row.setRowKey("p_o" + ord.getId());
                    row.setTab("pending");
                    row.setOrderId(ord.getId());
                    row.setBatchId(null);
                    row.setBatchNo(null);
                    row.setSettleId(null);
                    row.setTableId(ord.getTableId());
                    row.setTableNo(ord.getTableNo());
                    row.setQuickOrder(ord.isQuickOrder());
                    row.setCleared(false);
                    row.setOnTable(ord.getOpenKey() != null);
                    row.setOrderStatus(ord.getStatus());
                    row.setOrderNo5(ordNo5);
                    row.setBizDate(day.toString());
                    row.setIsCurrentBizDay(true);
                    row.setOpenedAt(ord.getOpenedAt() != null ? ord.getOpenedAt() : ord.getCreateTime());
                    row.setPaidAt(null);
                    row.setStaffId(ord.getStaffId());
                    row.setStaffName(staffNm);
                    row.setOrderedBy(ord.getOpenedBy());
                    row.setOrderedByName(userName(ord.getOpenedBy(), names));
                    row.setSelfOrder(false);
                    row.setLines(List.of());
                    row.setItemCount(0);
                    row.setAmount(remaining);
                    row.setUnpaidAmount(remaining);
                    row.setPaidAmount(Math.max(0, q.getPaid()));
                    row.setRevenueAmount(0);
                    row.setRefundAmount(0);
                    row.setCreditAmount(0);
                    row.setVoidedCredit(0);
                    row.setCreditUnpaid(false);
                    row.setCreditRepaid(false);
                    row.setCountedInRevenue(false);
                    row.setVoucherOff(0);
                    row.setReversed(false);
                    row.setPrepayPending(false);
                    row.setCashCall(isCashCall);
                    row.setPendingVoidCount(pvCnt);
                    row.setReserveKind(ord.getReserveKind() == null ? 0 : ord.getReserveKind());
                    row.setTag(q.getMinDiff() > 0 ? "低消补差" : (ord.isQuickOrder() ? "吧台直点" : (isCashCall ? "待收现金" : "")));
                    row.setMethods(List.of());
                    row.setMethodNames(List.of());
                    row.setPaySummary("待收款");
                    row.setPayDetails(List.of());
                    row.setWholeOrderPay(false);
                    row.setCanEditAttribution(false);
                    row.setOrderBatchCount(activeBatchCount);
                    row.setAmountMasked(false);
                    pendingItems.add(row);
                }
            }
        }

        // 4) 栏 2：订单已收（所选营业日全部已收款单笔订单/批次：含已结清整单各批次 + 在桌未清台已付批次；未回款挂账单明确打标不混实收）
        List<ReportOrderItemVO> paidItems = new ArrayList<>();
        // 4A：已结清订单（含仍在桌未清台 STATUS_PAID 与已清台离桌 STATUS_PAID）
        for (ClosedOrderRespVO s : effectiveSettles) {
            BarOrderDO ord = allOrderMap.get(s.getId());
            boolean isFullRev = Boolean.TRUE.equals(s.getFullReversed());
            boolean isForfeit = Integer.valueOf(2).equals(s.getReserveKind());
            boolean isCleared = Boolean.TRUE.equals(s.getCleared());
            int ordUnpaidCredit = payCtx.creditOf(s.getId());
            int ordVoidedCredit = s.getVoidedCredit() == null ? 0 : Math.max(0, s.getVoidedCredit());
            boolean ordCreditRepaid = Boolean.TRUE.equals(s.getCreditRepaid());
            String ordNo5 = String.format("%05d", s.getId() % 100000);
            List<BatchRespVO> activeBatches = batchesByOrder.getOrDefault(s.getId(), List.of()).stream()
                    .filter(b -> !Boolean.TRUE.equals(b.getPrepayCanceled()) && !Boolean.TRUE.equals(b.getPrepayPending()))
                    .toList();
            List<BatchRespVO> emitBatches = new ArrayList<>();
            if (!isForfeit) {
                for (BatchRespVO b : activeBatches) {
                    List<ClosedLine> pLines = extractBatchLines(b, true);
                    int bPaid = b.getPaidAmount() == null ? 0 : Math.max(0, b.getPaidAmount());
                    boolean hasPay = bPaid > 0 || (b.getPayDetails() != null && !b.getPayDetails().isEmpty());
                    if (hasPay || (isFullRev && !pLines.isEmpty())) {
                        emitBatches.add(b);
                    }
                }
            }
            if (!emitBatches.isEmpty()) {
                // 多批次合付场景下，按各批次权重守恒分摊整单实结净额、整单挂账额与整单代金券抵扣额，确保 sum(paidItems.amount) == s.amount（零分误差）
                Set<Long> wholeBatchIds = new LinkedHashSet<>();
                Map<Long, Long> wholeWeights = new HashMap<>();
                int nonWholeNetSettledSum = 0;
                for (BatchRespVO b : emitBatches) {
                    if (Boolean.TRUE.equals(b.getWholeOrderPay())) {
                        wholeBatchIds.add(b.getId());
                        wholeWeights.put(b.getId(), Math.max(1L, b.getPaidAmount() == null ? 1L : b.getPaidAmount()));
                    } else {
                        List<PayDetailLineVO> bd = b.getPayDetails() != null ? b.getPayDetails() : List.of();
                        int bp = b.getPaidAmount() == null ? 0 : Math.max(0, b.getPaidAmount());
                        int bv = bd.stream().filter(pd -> Boolean.TRUE.equals(pd.getVoucher()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        nonWholeNetSettledSum += Math.max(0, bp - bv);
                    }
                }
                int orderNetSettled = s.getAmount() == null ? 0 : Math.max(0, s.getAmount());
                int wholeNetPool = Math.max(0, orderNetSettled - nonWholeNetSettledSum);
                // L3 Helium P0-1：多批次整单合付代金券总额严格按整单券扣除独享批次券精确汇总（禁止取单批最大值）
                int sharedVoucherTotal = 0;
                if (wholeBatchIds.size() > 1) {
                    Set<String> nonWholeVoucherCodes = new HashSet<>();
                    int nonWholeVoucherSum = 0;
                    for (BatchRespVO b : emitBatches) {
                        if (!Boolean.TRUE.equals(b.getWholeOrderPay()) && b.getPayDetails() != null) {
                            for (PayDetailLineVO pd : b.getPayDetails()) {
                                if (pd != null && Boolean.TRUE.equals(pd.getVoucher())) {
                                    nonWholeVoucherSum += pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount());
                                    if (pd.getCodes() != null) {
                                        nonWholeVoucherCodes.addAll(pd.getCodes());
                                    }
                                }
                            }
                        }
                    }
                    List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult> ordVouchers =
                            payCtx.vouchersByOrder().getOrDefault(s.getId(), List.of());
                    boolean allHaveCodes = !ordVouchers.isEmpty() && ordVouchers.stream()
                            .allMatch(v -> v != null && v.code() != null && !v.code().isBlank());
                    if (allHaveCodes) {
                        for (cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult v : ordVouchers) {
                            if (!nonWholeVoucherCodes.contains(v.code().trim())) {
                                sharedVoucherTotal += Math.max(0, v.actualDiscount());
                            }
                        }
                    } else {
                        sharedVoucherTotal = Math.max(0, payCtx.voucherOffOf(s.getId()) - nonWholeVoucherSum);
                    }
                }
                Set<Long> allEmitIds = new LinkedHashSet<>();
                Map<Long, Long> allEmitWeights = new HashMap<>();
                for (BatchRespVO b : emitBatches) {
                    allEmitIds.add(b.getId());
                    int lineSum = extractBatchLines(b, true).stream().mapToInt(l -> l.getAmount() == null ? 0 : Math.max(0, l.getAmount())).sum();
                    allEmitWeights.put(b.getId(), Math.max(1L, lineSum > 0 ? lineSum : (b.getPaidAmount() == null ? 1L : b.getPaidAmount())));
                }
                int ordWholeRepaidCredit = payCtx.creditTabsOf(s.getId()).stream()
                        .filter(ct -> Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(ct.getStatus())
                                && ct.getBatchId() == null
                                && (ct.getMarkItems() == null || ct.getMarkItems().isBlank()))
                        .mapToInt(ct -> ct.getAmount() == null ? 0 : Math.max(0, ct.getAmount())).sum();
                for (BatchRespVO b : emitBatches) {
                    List<PayDetailLineVO> bDetails = b.getPayDetails() != null ? b.getPayDetails() : List.of();
                    int bPaid = b.getPaidAmount() == null ? 0 : Math.max(0, b.getPaidAmount());
                    int bCredit;
                    int bRepaidCredit;
                    int bVoucher;
                    int netSettled;
                    if (Boolean.TRUE.equals(b.getWholeOrderPay()) && wholeBatchIds.size() > 1) {
                        bCredit = allocateFenByWeight(ordUnpaidCredit, wholeBatchIds, wholeWeights, b.getId());
                        // L3 Carbon R2 P1-2：多批整单已回款挂账统一按批次权重守恒分摊，避免共享 bDetails 全额重复累加
                        bRepaidCredit = ordWholeRepaidCredit > 0
                                ? allocateFenByWeight(ordWholeRepaidCredit, wholeBatchIds, wholeWeights, b.getId())
                                : 0;
                        bVoucher = allocateFenByWeight(sharedVoucherTotal, wholeBatchIds, wholeWeights, b.getId());
                        netSettled = allocateFenByWeight(wholeNetPool, wholeBatchIds, wholeWeights, b.getId());
                    } else if (Boolean.TRUE.equals(b.getWholeOrderPay()) && wholeBatchIds.size() == 1) {
                        bCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCredit()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        bRepaidCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCreditRepaid()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        if (bRepaidCredit == 0 && ordWholeRepaidCredit > 0) {
                            bRepaidCredit = ordWholeRepaidCredit;
                        }
                        bVoucher = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getVoucher()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        netSettled = wholeNetPool;
                    } else {
                        bCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCredit()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        bRepaidCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCreditRepaid()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        if (bRepaidCredit == 0 && ordWholeRepaidCredit > 0 && emitBatches.size() == 1) {
                            bRepaidCredit = ordWholeRepaidCredit;
                        }
                        bVoucher = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getVoucher()))
                                .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                        netSettled = Math.max(0, bPaid - bVoucher);
                    }
                    int bRefund = emitBatches.size() == 1
                            ? (s.getRefundAmount() == null ? 0 : Math.max(0, s.getRefundAmount()))
                            : allocateFenByWeight(s.getRefundAmount() == null ? 0 : Math.max(0, s.getRefundAmount()), allEmitIds, allEmitWeights, b.getId());
                    int bVoidedCred = emitBatches.size() == 1
                            ? ordVoidedCredit
                            : allocateFenByWeight(ordVoidedCredit, allEmitIds, allEmitWeights, b.getId());
                    boolean bCreditUnpaid = !isFullRev && bCredit > 0;
                    // L3 Helium P1-4 / Carbon P0-5：严格按批次自身挂账回款归属判定，严禁因 settledMark=true 把同桌纯现金/微信批次误标为「挂账已回」
                    boolean bCreditRepaid = !isFullRev && !bCreditUnpaid
                            && (Boolean.TRUE.equals(b.getCreditRepaid()) || bRepaidCredit > 0
                            || (ordCreditRepaid && (emitBatches.size() == 1 || Boolean.TRUE.equals(b.getWholeOrderPay()))));
                    List<ClosedLine> pLines = extractBatchLines(b, true);
                    int revLineSum = pLines.stream().mapToInt(l -> l.getAmount() == null ? 0 : Math.max(0, l.getAmount())).sum();
                    // L3 Helium P0-2 & Carbon P0-2/P0-5：门店代金券不入实结，未回款与已回款挂账均严禁计入营业实收（revenueAmount / countedInRevenue）
                    int displayAmt = isFullRev
                            ? (emitBatches.size() == 1 ? (s.getPayAmount() == null ? revLineSum : s.getPayAmount()) : allocateFenByWeight(s.getPayAmount() == null ? 0 : Math.max(0, s.getPayAmount()), allEmitIds, allEmitWeights, b.getId()))
                            : netSettled;
                    int cashLikeNet = isFullRev ? 0 : Math.max(0, netSettled - bCredit - bRepaidCredit);
                    ReportOrderItemVO row = new ReportOrderItemVO();
                    row.setRowKey("d_s" + s.getSettleId() + "_b" + b.getId());
                    row.setTab("paid");
                    row.setOrderId(s.getId());
                    row.setBatchId(b.getId());
                    row.setBatchNo(b.getBatchNo());
                    row.setSettleId(s.getSettleId());
                    row.setTableId(s.getTableId());
                    row.setTableNo(s.getTableNo());
                    row.setQuickOrder(ord != null && ord.isQuickOrder());
                    row.setCleared(isCleared);
                    row.setOnTable(!isCleared);
                    row.setOrderStatus(ord == null ? BarOrderDO.STATUS_PAID : ord.getStatus());
                    row.setOrderNo5(ordNo5);
                    row.setBizDate(s.getBizDate() != null ? s.getBizDate() : day.toString());
                    row.setIsCurrentBizDay(Boolean.TRUE.equals(s.getIsCurrentBizDay()));
                    row.setOpenedAt(b.getOrderedAt() != null ? b.getOrderedAt() : s.getOpenedAt());
                    row.setPaidAt(s.getClosedAt());
                    row.setStaffId(s.getStaffId());
                    row.setStaffName(s.getStaffName() == null ? "" : s.getStaffName());
                    row.setOrderedBy(b.getOrderedBy());
                    row.setOrderedByName(Boolean.TRUE.equals(b.getSelfOrder()) ? "客人扫码" : b.getOrderedByName());
                    row.setSelfOrder(Boolean.TRUE.equals(b.getSelfOrder()));
                    row.setLines(pLines);
                    row.setItemCount(pLines.stream().mapToInt(l -> l.getQuantity() == null ? 0 : l.getQuantity()).sum());
                    row.setAmount(displayAmt);
                    row.setPaidAmount(isFullRev ? 0 : cashLikeNet);
                    row.setRevenueAmount(cashLikeNet);
                    row.setUnpaidAmount(0);
                    row.setRefundAmount(bRefund);
                    row.setCreditAmount(bCredit);
                    row.setVoidedCredit(bVoidedCred);
                    row.setCreditUnpaid(bCreditUnpaid);
                    row.setCreditRepaid(bCreditRepaid);
                    row.setCountedInRevenue(!isFullRev && !bCreditUnpaid && cashLikeNet > 0);
                    row.setVoucherOff(bVoucher);
                    row.setReversed(isFullRev);
                    row.setPrepayPending(false);
                    row.setCashCall(false);
                    row.setPendingVoidCount(0);
                    row.setReserveKind(s.getReserveKind() == null ? 0 : s.getReserveKind());
                    String tg = bCreditUnpaid ? "挂账"
                            : (bCreditRepaid ? "挂账已回"
                            : (bVoidedCred > 0 ? "挂账已作废"
                            : (!isCleared ? "在桌已收" : "")));
                    row.setTag(tg);
                    fillPayMetaFromDetails(row, isFullRev ? List.of() : bDetails, bCreditUnpaid, isFullRev ? s.getMethods() : null, isFullRev ? s.getMethodNames() : null, b.getPaidMethodSummary());
                    row.setWholeOrderPay(Boolean.TRUE.equals(b.getWholeOrderPay()));
                    row.setCanEditAttribution(Boolean.TRUE.equals(s.getCanEditAttribution()));
                    row.setOrderBatchCount(emitBatches.size());
                    row.setAmountMasked(false);
                    paidItems.add(row);
                }
            } else if (isForfeit || isFullRev || (s.getPayAmount() != null && s.getPayAmount() > 0)
                    || (s.getVoucherOff() != null && s.getVoucherOff() > 0) || ordUnpaidCredit > 0) {
                // 没收定金单 / 纯低消补差整单 / 无有效批次快照的已结单兜底（s.getAmount() 已扣代金券，禁止二次扣 vOff）
                boolean bCreditUnpaid = !isFullRev && ordUnpaidCredit > 0;
                int vOff = s.getVoucherOff() == null ? 0 : Math.max(0, s.getVoucherOff());
                int amt = isFullRev ? (s.getPayAmount() == null ? 0 : s.getPayAmount()) : (s.getAmount() == null ? 0 : Math.max(0, s.getAmount()));
                int cashLikeNet = isFullRev ? 0 : Math.max(0, amt - ordUnpaidCredit);
                ReportOrderItemVO row = new ReportOrderItemVO();
                row.setRowKey("d_s" + s.getSettleId());
                row.setTab("paid");
                row.setOrderId(s.getId());
                row.setBatchId(null);
                row.setBatchNo(null);
                row.setSettleId(s.getSettleId());
                row.setTableId(s.getTableId());
                row.setTableNo(s.getTableNo());
                row.setQuickOrder(ord != null && ord.isQuickOrder());
                row.setCleared(isCleared);
                row.setOnTable(!isCleared);
                row.setOrderStatus(ord == null ? BarOrderDO.STATUS_PAID : ord.getStatus());
                row.setOrderNo5(ordNo5);
                row.setBizDate(s.getBizDate() != null ? s.getBizDate() : day.toString());
                row.setIsCurrentBizDay(Boolean.TRUE.equals(s.getIsCurrentBizDay()));
                row.setOpenedAt(s.getOpenedAt() != null ? s.getOpenedAt() : s.getClosedAt());
                row.setPaidAt(s.getClosedAt());
                row.setStaffId(s.getStaffId());
                row.setStaffName(s.getStaffName() == null ? "" : s.getStaffName());
                row.setOrderedBy(s.getOpenedBy());
                row.setOrderedByName(s.getOpenedByName());
                row.setSelfOrder(false);
                if (isForfeit) {
                    ClosedLine fl = new ClosedLine();
                    fl.setName("预订爽约 · 没收定金");
                    fl.setQuantity(1);
                    fl.setAmount(s.getPayAmount() == null ? 0 : s.getPayAmount());
                    row.setLines(List.of(fl));
                    row.setItemCount(1);
                } else {
                    row.setLines(s.getLines() == null ? List.of() : s.getLines());
                    row.setItemCount(row.getLines().stream().mapToInt(l -> l.getQuantity() == null ? 0 : l.getQuantity()).sum());
                }
                row.setAmount(amt);
                row.setPaidAmount(isFullRev ? 0 : cashLikeNet);
                row.setRevenueAmount(cashLikeNet);
                row.setUnpaidAmount(0);
                row.setRefundAmount(s.getRefundAmount() == null ? 0 : Math.max(0, s.getRefundAmount()));
                row.setCreditAmount(ordUnpaidCredit);
                row.setVoidedCredit(ordVoidedCredit);
                row.setCreditUnpaid(bCreditUnpaid);
                row.setCreditRepaid(!isFullRev && !bCreditUnpaid && ordCreditRepaid);
                row.setCountedInRevenue(!isFullRev && !bCreditUnpaid && cashLikeNet > 0);
                row.setVoucherOff(vOff);
                row.setReversed(isFullRev);
                row.setPrepayPending(false);
                row.setCashCall(false);
                row.setPendingVoidCount(0);
                row.setReserveKind(s.getReserveKind() == null ? 0 : s.getReserveKind());
                String tg = isForfeit ? "没收定金"
                        : (bCreditUnpaid ? "挂账"
                        : (ordCreditRepaid ? "挂账已回"
                        : (ordVoidedCredit > 0 ? "挂账已作废"
                        : (!isCleared ? "在桌已收" : ""))));
                row.setTag(tg);
                fillPayMetaFromDetails(row, s.getPayDetails() == null ? List.of() : s.getPayDetails(), bCreditUnpaid, s.getMethods(), s.getMethodNames(), null);
                row.setWholeOrderPay(false);
                row.setCanEditAttribution(Boolean.TRUE.equals(s.getCanEditAttribution()));
                row.setOrderBatchCount(1);
                row.setAmountMasked(false);
                paidItems.add(row);
            }
        }

        // 4B：在桌未结清整单（STATUS_OPEN）内已经收款的独立批次（如按品分账已付、先付已付、复台保留已结批次）与在桌整单预收款
        for (BarOrderDO ord : openOrders) {
            if (settledOrderIds.contains(ord.getId())) {
                continue;
            }
            List<BatchRespVO> obList = batchesByOrder.getOrDefault(ord.getId(), List.of());
            int activeBatchCount = (int) obList.stream().filter(b -> !Boolean.TRUE.equals(b.getPrepayCanceled())).count();
            List<BarPaymentDO> orderPays = payCtx.paymentsByOrder().getOrDefault(ord.getId(), List.of());
            String ordNo5 = String.format("%05d", ord.getId() % 100000);
            String staffNm = ord.getStaffId() == null ? "" : userName(ord.getStaffId(), names);
            // L3 Carbon R2 P1-2：精准追踪已被具体批次 bDetails 实际承接的 paymentId，避免按单挂账 settledMark=true 误吞同桌整单定金/预收款
            Set<Long> claimedPayIds = new HashSet<>();
            for (BatchRespVO b : obList) {
                if (Boolean.TRUE.equals(b.getPrepayCanceled()) || Boolean.TRUE.equals(b.getPrepayPending())) {
                    continue;
                }
                int bPaid = b.getPaidAmount() == null ? 0 : Math.max(0, b.getPaidAmount());
                List<PayDetailLineVO> bDetails = b.getPayDetails() != null ? b.getPayDetails() : List.of();
                if (bPaid <= 0 && bDetails.isEmpty()) {
                    continue;
                }
                Set<Long> bDetailPayIds = new HashSet<>();
                for (PayDetailLineVO pd : bDetails) {
                    if (pd != null && pd.getPaymentIds() != null) {
                        for (Long pid : pd.getPaymentIds()) {
                            if (pid != null) {
                                bDetailPayIds.add(pid);
                                claimedPayIds.add(pid);
                            }
                        }
                    }
                }
                // 精准核验该在桌已付批次的收款营业日（防跨日营业日误串）
                Set<Long> bItemIds = b.getItems() == null ? Set.of()
                        : b.getItems().stream().map(ItemRespVO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
                Set<Long> matchedMarkItemIds = new HashSet<>();
                LocalDate payBizDate = null;
                LocalDateTime payAt = null;
                for (BarPaymentDO p : orderPays) {
                    if (p == null) continue;
                    if (Integer.valueOf(6).equals(p.getMethod())) continue;
                    int net = Math.max(0, (p.getAmount() == null ? 0 : p.getAmount()) - (p.getRefundedAmount() == null ? 0 : p.getRefundedAmount()));
                    if (net <= 0) continue;
                    boolean matched = false;
                    List<Long> marks = BarPayService.parseMarkItemIdList(p.getMarkItems());
                    if (!marks.isEmpty()) {
                        for (Long mid : marks) {
                            if (bItemIds.contains(mid)) {
                                matched = true;
                                matchedMarkItemIds.add(mid);
                            }
                        }
                    } else if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(p.getMethod()) && p.getGrouponItemId() != null) {
                        if (bItemIds.contains(p.getGrouponItemId())) {
                            matched = true;
                            matchedMarkItemIds.add(p.getGrouponItemId());
                        }
                    } else if (p.getId() != null && bDetailPayIds.contains(p.getId())) {
                        matched = true;
                    }
                    if (matched) {
                        if (p.getBizDate() != null && (payBizDate == null || p.getBizDate().isAfter(payBizDate))) {
                            payBizDate = p.getBizDate();
                        }
                        if (p.getPaidAt() != null && (payAt == null || p.getPaidAt().isAfter(payAt))) {
                            payAt = p.getPaidAt();
                        }
                    }
                }
                // L3 Carbon P2-5c：在桌挂账批次若无 BarPaymentDO，优先按归属 BarCreditTabDO 的 bizDate / signedAt 归属营业日（防跨日回退旧批次下单日）
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO ct : payCtx.creditTabsOf(ord.getId())) {
                    if (ct == null) continue;
                    boolean ctMatched = b.getId() != null && b.getId().equals(ct.getBatchId());
                    if (!ctMatched && ct.getMarkItems() != null && !ct.getMarkItems().isBlank()) {
                        for (Long mid : BarPayService.parseMarkItemIdList(ct.getMarkItems())) {
                            if (bItemIds.contains(mid)) {
                                ctMatched = true;
                                break;
                            }
                        }
                    }
                    if (ctMatched) {
                        if (ct.getBizDate() != null && (payBizDate == null || ct.getBizDate().isAfter(payBizDate))) {
                            payBizDate = ct.getBizDate();
                        }
                        if (ct.getSignedAt() != null && (payAt == null || ct.getSignedAt().isAfter(payAt))) {
                            payAt = ct.getSignedAt();
                        }
                    }
                }
                BarOrderBatchDO rawB = rawBatchById.get(b.getId());
                if (payBizDate == null) {
                    payBizDate = rawB != null && rawB.getBizDate() != null ? rawB.getBizDate() : currentBizDate;
                }
                if (!day.equals(payBizDate)) {
                    continue;
                }
                int bCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCredit()))
                        .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                int bRepaidCredit = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getCreditRepaid()))
                        .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                int bVoucher = bDetails.stream().filter(pd -> Boolean.TRUE.equals(pd.getVoucher()))
                        .mapToInt(pd -> pd.getAmount() == null ? 0 : Math.max(0, pd.getAmount())).sum();
                boolean bCreditUnpaid = bCredit > 0;
                boolean bCreditRepaid = !bCreditUnpaid && (Boolean.TRUE.equals(b.getCreditRepaid()) || bRepaidCredit > 0);
                int netSettled = Math.max(0, bPaid - bVoucher);
                // L3 Carbon P0-5：在桌已回款挂账严禁计入营业实收（cashLikeNet 必须同步扣除 bRepaidCredit）
                int cashLikeNet = Math.max(0, netSettled - bCredit - bRepaidCredit);
                List<ClosedLine> paidLines = extractBatchLines(b, true);
                if (paidLines.isEmpty() && !matchedMarkItemIds.isEmpty()) {
                    // L3 Carbon P1-1：按品部分扣款尚未置 paidMark 时，按 markItems 命中项回显明细，绝不出现 0 项幽灵单
                    paidLines = extractMarkedBatchLines(b, matchedMarkItemIds);
                }
                ReportOrderItemVO row = new ReportOrderItemVO();
                row.setRowKey("d_o" + ord.getId() + "_b" + b.getId());
                row.setTab("paid");
                row.setOrderId(ord.getId());
                row.setBatchId(b.getId());
                row.setBatchNo(b.getBatchNo());
                row.setSettleId(null);
                row.setTableId(ord.getTableId());
                row.setTableNo(ord.getTableNo());
                row.setQuickOrder(ord.isQuickOrder());
                row.setCleared(false);
                row.setOnTable(ord.getOpenKey() != null);
                row.setOrderStatus(ord.getStatus());
                row.setOrderNo5(ordNo5);
                row.setBizDate(day.toString());
                row.setIsCurrentBizDay(isCurrentBizDay);
                row.setOpenedAt(b.getOrderedAt() != null ? b.getOrderedAt() : ord.getOpenedAt());
                row.setPaidAt(payAt != null ? payAt : b.getOrderedAt());
                row.setStaffId(ord.getStaffId());
                row.setStaffName(staffNm);
                row.setOrderedBy(b.getOrderedBy());
                row.setOrderedByName(Boolean.TRUE.equals(b.getSelfOrder()) ? "客人扫码" : b.getOrderedByName());
                row.setSelfOrder(Boolean.TRUE.equals(b.getSelfOrder()));
                row.setLines(paidLines);
                row.setItemCount(paidLines.stream().mapToInt(l -> l.getQuantity() == null ? 0 : l.getQuantity()).sum());
                row.setAmount(netSettled);
                row.setPaidAmount(cashLikeNet);
                row.setRevenueAmount(cashLikeNet);
                row.setUnpaidAmount(0);
                row.setRefundAmount(0);
                row.setCreditAmount(bCredit);
                row.setVoidedCredit(0);
                row.setCreditUnpaid(bCreditUnpaid);
                row.setCreditRepaid(bCreditRepaid);
                row.setCountedInRevenue(!bCreditUnpaid && cashLikeNet > 0);
                row.setVoucherOff(bVoucher);
                row.setReversed(false);
                row.setPrepayPending(false);
                row.setCashCall(false);
                row.setPendingVoidCount(0);
                row.setReserveKind(ord.getReserveKind() == null ? 0 : ord.getReserveKind());
                row.setTag(bCreditUnpaid ? "挂账" : (bCreditRepaid ? "挂账已回" : "在桌已收"));
                fillPayMetaFromDetails(row, bDetails, bCreditUnpaid, null, null, b.getPaidMethodSummary());
                row.setWholeOrderPay(Boolean.TRUE.equals(b.getWholeOrderPay()));
                row.setCanEditAttribution(false);
                row.setOrderBatchCount(activeBatchCount);
                row.setAmountMasked(false);
                paidItems.add(row);
            }
            // L3 Carbon P1-1 & Helium P1-6 & Carbon R2 P1-2：在桌未结单的整单预收款/定金/反结账原已收款（按 claimedPayIds 精确去重，0 漏算、0 重算）
            if (!orderPays.isEmpty()) {
                List<BarPaymentDO> dayWholePays = new ArrayList<>();
                LocalDateTime lastWpAt = null;
                int wpNetSum = 0;
                for (BarPaymentDO p : orderPays) {
                    if (p == null) continue;
                    if (Integer.valueOf(6).equals(p.getMethod())) continue;
                    if (p.getId() != null && claimedPayIds.contains(p.getId())) continue;
                    int net = Math.max(0, (p.getAmount() == null ? 0 : p.getAmount()) - (p.getRefundedAmount() == null ? 0 : p.getRefundedAmount()));
                    if (net <= 0) continue;
                    List<Long> marks = BarPayService.parseMarkItemIdList(p.getMarkItems());
                    if (!marks.isEmpty() || p.getGrouponItemId() != null) continue;
                    LocalDate pDay = p.getBizDate() != null ? p.getBizDate() : currentBizDate;
                    if (!day.equals(pDay)) continue;
                    dayWholePays.add(p);
                    wpNetSum += net;
                    if (p.getPaidAt() != null && (lastWpAt == null || p.getPaidAt().isAfter(lastWpAt))) {
                        lastWpAt = p.getPaidAt();
                    }
                }
                if (wpNetSum > 0) {
                    List<PayDetailLineVO> wpDetails = aggregatePayDetails(dayWholePays, payCtx.memberSplitByPayId(), List.of(), 0);
                    ClosedLine wpLine = new ClosedLine();
                    wpLine.setName("在桌预收款 / 整单部分已付");
                    wpLine.setQuantity(1);
                    wpLine.setAmount(wpNetSum);
                    ReportOrderItemVO row = new ReportOrderItemVO();
                    row.setRowKey("d_o" + ord.getId() + "_wp");
                    row.setTab("paid");
                    row.setOrderId(ord.getId());
                    row.setBatchId(null);
                    row.setBatchNo(null);
                    row.setSettleId(null);
                    row.setTableId(ord.getTableId());
                    row.setTableNo(ord.getTableNo());
                    row.setQuickOrder(ord.isQuickOrder());
                    row.setCleared(false);
                    row.setOnTable(ord.getOpenKey() != null);
                    row.setOrderStatus(ord.getStatus());
                    row.setOrderNo5(ordNo5);
                    row.setBizDate(day.toString());
                    row.setIsCurrentBizDay(isCurrentBizDay);
                    row.setOpenedAt(ord.getOpenedAt() != null ? ord.getOpenedAt() : ord.getCreateTime());
                    row.setPaidAt(lastWpAt != null ? lastWpAt : ord.getOpenedAt());
                    row.setStaffId(ord.getStaffId());
                    row.setStaffName(staffNm);
                    row.setOrderedBy(ord.getOpenedBy());
                    row.setOrderedByName(userName(ord.getOpenedBy(), names));
                    row.setSelfOrder(false);
                    row.setLines(List.of(wpLine));
                    row.setItemCount(1);
                    row.setAmount(wpNetSum);
                    row.setPaidAmount(wpNetSum);
                    row.setRevenueAmount(wpNetSum);
                    row.setUnpaidAmount(0);
                    row.setRefundAmount(0);
                    row.setCreditAmount(0);
                    row.setVoidedCredit(0);
                    row.setCreditUnpaid(false);
                    row.setCreditRepaid(false);
                    row.setCountedInRevenue(true);
                    row.setVoucherOff(0);
                    row.setReversed(false);
                    row.setPrepayPending(false);
                    row.setCashCall(false);
                    row.setPendingVoidCount(0);
                    row.setReserveKind(ord.getReserveKind() == null ? 0 : ord.getReserveKind());
                    row.setTag("在桌预收");
                    fillPayMetaFromDetails(row, wpDetails, false, null, null, null);
                    row.setWholeOrderPay(true);
                    row.setCanEditAttribution(false);
                    row.setOrderBatchCount(Math.max(1, activeBatchCount));
                    row.setAmountMasked(false);
                    paidItems.add(row);
                }
            }
        }

        // 5) 统一按时间排序并执行金额隐私遮罩
        Comparator<ReportOrderItemVO> timeOrder = Comparator
                .comparing((ReportOrderItemVO r) -> r.getOpenedAt() == null ? LocalDateTime.MIN : r.getOpenedAt())
                .thenComparing(r -> r.getOrderId() == null ? 0L : r.getOrderId())
                .thenComparing(r -> r.getBatchNo() == null ? 0 : r.getBatchNo());
        pendingItems.sort(timeOrder);
        paidItems.sort(timeOrder);

        if (maskPendingAmt) {
            pendingItems.forEach(BarOrderController::maskReportOrderItem);
        }
        if (maskOrdAmt) {
            paidItems.forEach(BarOrderController::maskReportOrderItem);
            clearedOrders.forEach(BarOrderController::maskClosedOrder);
        }

        OrderReportTabsRespVO resp = new OrderReportTabsRespVO();
        resp.setBizDate(day.toString());
        resp.setCurrentBizDate(currentBizDate == null ? day.toString() : currentBizDate.toString());
        resp.setIsCurrentBizDay(isCurrentBizDay);
        resp.setPendingItems(pendingItems);
        resp.setPaidItems(paidItems);
        resp.setClearedOrders(clearedOrders);
        return success(resp);
    }

    private static List<ClosedLine> extractBatchLines(BatchRespVO b, boolean paidOnly) {
        if (b == null || b.getItems() == null || b.getItems().isEmpty()) {
            return List.of();
        }
        boolean batchSettled = Boolean.TRUE.equals(b.getSettledMark());
        List<ClosedLine> out = new ArrayList<>();
        for (ItemRespVO it : b.getItems()) {
            if (it == null || BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
            int gift = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
            int charged = Math.max(0, left - gift);
            if (charged <= 0) {
                continue;
            }
            int kind = BarOrderItemDO.kindOf(it.getKind());
            int qty;
            if (kind == BarOrderItemDO.KIND_SET) {
                int usedC = Math.min(charged, it.getCouponCount() == null ? 0 : it.getCouponCount());
                qty = paidOnly ? (batchSettled ? charged : usedC) : (batchSettled ? 0 : Math.max(0, charged - usedC));
            } else {
                boolean itemPaid = Boolean.TRUE.equals(it.getPaidMark()) || batchSettled;
                qty = paidOnly ? (itemPaid ? charged : 0) : (itemPaid ? 0 : charged);
            }
            if (qty <= 0) {
                continue;
            }
            int unit = it.getUnitPrice() == null ? 0 : it.getUnitPrice();
            long rawAmt = Math.multiplyExact((long) unit, (long) qty);
            if (qty == charged && kind == BarOrderItemDO.KIND_NORMAL) {
                long off = (it.getPromoOff() == null ? 0L : it.getPromoOff()) + (it.getMemberPriceOff() == null ? 0L : it.getMemberPriceOff());
                rawAmt = Math.max(0L, rawAmt - off);
            }
            ClosedLine ln = new ClosedLine();
            ln.setName(it.getProductName());
            ln.setQuantity(qty);
            ln.setAmount((int) Math.min(Integer.MAX_VALUE, rawAmt));
            if (it.getRecipeText() != null && !it.getRecipeText().isBlank()) {
                ln.setRecipeText(it.getRecipeText());
            }
            ln.setUnitName(it.getUnitName());
            if (it.getSkuName() != null && !it.getSkuName().isBlank() && !"份".equals(it.getSkuName().trim())) {
                ln.setSkuName(it.getSkuName().trim());
            }
            if (Boolean.TRUE.equals(it.getIsCombo())) {
                ln.setIsCombo(true);
            }
            if (kind == BarOrderItemDO.KIND_SET) {
                ln.setIsGroupPkg(true);
            }
            out.add(ln);
        }
        return out;
    }

    /** L3 Carbon P1-1：按品部分扣款尚未置 paidMark 时，按 markItems 命中项回显明细，避免 0 项幽灵卡片 */
    private static List<ClosedLine> extractMarkedBatchLines(BatchRespVO b, Set<Long> markedItemIds) {
        if (b == null || b.getItems() == null || markedItemIds == null || markedItemIds.isEmpty()) {
            return List.of();
        }
        List<ClosedLine> out = new ArrayList<>();
        for (ItemRespVO it : b.getItems()) {
            if (it == null || it.getId() == null || !markedItemIds.contains(it.getId())
                    || BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
            int gift = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
            int charged = Math.max(0, left - gift);
            if (charged <= 0) {
                continue;
            }
            int unit = it.getUnitPrice() == null ? 0 : it.getUnitPrice();
            long rawAmt = Math.multiplyExact((long) unit, (long) charged);
            if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_NORMAL) {
                long off = (it.getPromoOff() == null ? 0L : it.getPromoOff()) + (it.getMemberPriceOff() == null ? 0L : it.getMemberPriceOff());
                rawAmt = Math.max(0L, rawAmt - off);
            }
            ClosedLine ln = new ClosedLine();
            ln.setName(it.getProductName());
            ln.setQuantity(charged);
            ln.setAmount((int) Math.min(Integer.MAX_VALUE, rawAmt));
            if (it.getRecipeText() != null && !it.getRecipeText().isBlank()) {
                ln.setRecipeText(it.getRecipeText());
            }
            ln.setUnitName(it.getUnitName());
            if (it.getSkuName() != null && !it.getSkuName().isBlank() && !"份".equals(it.getSkuName().trim())) {
                ln.setSkuName(it.getSkuName().trim());
            }
            if (Boolean.TRUE.equals(it.getIsCombo())) {
                ln.setIsCombo(true);
            }
            if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET) {
                ln.setIsGroupPkg(true);
            }
            out.add(ln);
        }
        return out;
    }

    private static void fillPayMetaFromDetails(ReportOrderItemVO row, List<PayDetailLineVO> details, boolean creditUnpaid,
                                               List<Integer> fallbackMethods, List<String> fallbackNames, String fallbackSummary) {
        List<Integer> methods = new ArrayList<>();
        List<String> methodNames = new ArrayList<>();
        if (details != null && !details.isEmpty()) {
            for (PayDetailLineVO pd : details) {
                if (pd == null) continue;
                if (pd.getMethod() != null && !methods.contains(pd.getMethod())) {
                    methods.add(pd.getMethod());
                }
                String lbl = Boolean.TRUE.equals(pd.getCredit()) ? "挂账" : pd.getLabel();
                if (lbl != null && !lbl.isBlank() && !methodNames.contains(lbl)) {
                    methodNames.add(lbl);
                }
            }
            row.setPayDetails(details);
        } else {
            if (fallbackMethods != null) methods.addAll(fallbackMethods);
            if (fallbackNames != null) methodNames.addAll(fallbackNames);
            if (creditUnpaid && !methods.contains(6)) {
                methods.add(6);
            }
            if (creditUnpaid && !methodNames.contains("挂账")) {
                methodNames.add("挂账");
            }
            row.setPayDetails(List.of());
        }
        row.setMethods(methods);
        row.setMethodNames(methodNames);
        String summary = !methodNames.isEmpty() ? String.join("+", methodNames)
                : (fallbackSummary != null && !fallbackSummary.isBlank() ? fallbackSummary : (creditUnpaid ? "挂账" : "已收款"));
        row.setPaySummary(summary);
    }

    private static void maskReportOrderItem(ReportOrderItemVO vo) {
        if (vo == null) return;
        vo.setAmountMasked(true);
        vo.setAmount(0);
        vo.setPaidAmount(0);
        vo.setRevenueAmount(0);
        vo.setUnpaidAmount(0);
        vo.setRefundAmount(0);
        vo.setCreditAmount(0);
        vo.setVoidedCredit(0);
        vo.setVoucherOff(0);
        vo.setPayDetails(List.of());
        if (vo.getLines() != null) {
            vo.getLines().forEach(ln -> ln.setAmount(0));
        }
    }

    private static void maskClosedOrder(ClosedOrderRespVO vo) {
        if (vo == null) return;
        vo.setAmountMasked(true);
        vo.setPayAmount(0);
        vo.setAmount(0);
        vo.setRefundAmount(0);
        vo.setCredit(0);
        vo.setVoidedCredit(0);
        vo.setVoucherOff(0);
        vo.setMethodBreakdown(List.of());
        vo.setPayDetails(List.of());
        if (vo.getLines() != null) {
            vo.getLines().forEach(ln -> ln.setAmount(0));
        }
    }

    private List<ClosedOrderRespVO> buildClosedOrderList(LocalDate day, boolean maskClosedAmt) {
        LocalDate currentBizDate = orderService.currentBizDate();
        // 签单没回款的那一条也要列出来（单子要看得到、找得到）。同一天里签了又回了款的：只留没被反结账冲掉的正常结清那一条，免得一张单两行
        List<BarOrderSettleDO> records = new ArrayList<>(settleService.listByDatesAll(BarBizDayService.day(day)));
        List<Long> allSettleIds = records.stream().filter(BarSettleService::isSettle).map(BarOrderSettleDO::getId).toList();
        Set<Long> reversed = settleService.reversed(allSettleIds);
        Set<Long> countedOrders = records.stream()
                .filter(r -> BarSettleService.isSettle(r) && !Boolean.TRUE.equals(r.getCreditPending()) && !reversed.contains(r.getId()))
                .map(BarOrderSettleDO::getOrderId).collect(java.util.stream.Collectors.toSet());
        records.removeIf(r -> Boolean.TRUE.equals(r.getCreditPending()) && countedOrders.contains(r.getOrderId()));
        List<Long> settleIds = records.stream().filter(BarSettleService::isSettle).map(BarOrderSettleDO::getId).toList();
        // 结清之后退掉的（不管哪天退的）
        Map<Long, Integer> refunded = settleService.refundsAgainst(settleIds);
        records.sort(Comparator.comparing(BarOrderSettleDO::getOperatedAt).thenComparing(BarOrderSettleDO::getId).reversed());
        Set<Long> oids = records.stream().map(BarOrderSettleDO::getOrderId).collect(java.util.stream.Collectors.toSet());
        Map<Long, BarOrderDO> orderMap = orderService.getOrderMap(oids);
        Set<Long> reopenable = orderService.getReopenableIds(orderMap.values());
        Map<Long, List<Integer>> methods = payService.methodsOf(oids);
        Map<Long, List<String>> methodNames = payService.methodNamesOf(oids);
        Map<Long, List<BarPayService.MethodBreakdown>> breakdowns = payService.breakdownOf(oids);
        Map<Long, Integer> credits = payService.creditOf(oids);
        OrderPayContext closedPayCtx = loadOrderPayContext(oids, credits);
        Map<Long, Integer> signed = payService.signedOf(oids);
        Map<Long, Integer> repaidCredits = payService.repaidCreditOf(oids);
        Map<Long, Integer> voidedCredits = payService.voidedCreditOf(oids);
        Map<Long, Integer> reserveKinds = orderService.reserveKinds(oids);
        Set<Long> wineOrders = wineService.orderIdsWithActiveWine(oids);
        // 1.0.9 #11 & 1.1.2 #4：批量预取本页订单明细的做法快照与商品/SKU单位（零 N+1）
        Map<Long, String> recipeTextByItemId = new HashMap<>();
        Map<Long, BarOrderItemDO> orderItemById = new HashMap<>();
        Set<Long> closedProdIds = new java.util.HashSet<>();
        Set<Long> closedSkuIds = new java.util.HashSet<>();
        if (!oids.isEmpty()) {
            List<BarOrderBatchDO> allBatches = orderService.getBatchList(oids);
            if (!allBatches.isEmpty()) {
                for (BarOrderItemDO oi : orderService.getItemListByBatchIds(allBatches.stream().map(BarOrderBatchDO::getId).toList())) {
                    orderItemById.put(oi.getId(), oi);
                    if (oi.getProductId() != null && oi.getProductId() > 0) {
                        closedProdIds.add(oi.getProductId());
                    }
                    if (oi.getSkuId() != null && oi.getSkuId() > 0) {
                        closedSkuIds.add(oi.getSkuId());
                    }
                    if (oi.getRecipeSnapshot() != null && !oi.getRecipeSnapshot().isBlank()) {
                        String rt = recipeTextOf(cn.iocoder.yudao.module.bar.service.BarRecipeService.parseSnapshot(oi.getRecipeSnapshot()));
                        if (!rt.isEmpty()) {
                            recipeTextByItemId.put(oi.getId(), rt);
                        }
                    }
                }
            }
        }
        Map<Long, String> closedUnitByProd = productUnitMap(closedProdIds);
        Map<Long, String> closedUnitBySku = skuUnitMap(closedSkuIds);
        Map<Long, LocalDate> consumptionBizByOrder = orderService.consumptionBizDateMap(oids);
        Map<Long, String> names = new HashMap<>();
        BarPermService.Perms cpClosed = permService.current();
        Set<Long> allowedAttrDeptUsers = cpClosed.isOwner() ? null : deptService.allowedDeptUserIds(cpClosed);
        return records.stream().map(r -> {
            boolean settle = BarSettleService.isSettle(r);
            ClosedOrderRespVO vo = new ClosedOrderRespVO();
            vo.setId(r.getOrderId());
            vo.setSettleId(r.getId());
            vo.setKind(settle ? "settle" : "reopen");
            vo.setTableNo(r.getTableNo());
            vo.setGuests(r.getGuests());
            vo.setOpenedByName(userName(r.getOpenedBy(), names));
            vo.setOperatorName(r.getOperatedBy() == null ? null : userName(r.getOperatedBy(), names));
            vo.setClosedAt(r.getOperatedAt());
            vo.setPayAmount(r.getPayAmount());
            boolean isReopened = settle && reversed.contains(r.getId());
            int after = settle ? refunded.getOrDefault(r.getId(), 0) : 0;
            int voided = (settle && !isReopened) ? voidedCredits.getOrDefault(r.getOrderId(), 0) : 0;
            vo.setRefundAmount(after);
            vo.setVoidedCredit(voided);
            vo.setAmount(settle ? Math.max(0, r.getPayAmount() - after - voided) : -r.getPayAmount());
            vo.setReopened(isReopened);
            vo.setMethods(methods.getOrDefault(r.getOrderId(), List.of()));
            List<String> rawMethodNames = new ArrayList<>(methodNames.getOrDefault(r.getOrderId(), List.of()));
            // 1.6.0 #18：签单下单当天即算业绩（credit_pending=false）且回款不补第二条 settle；
            // 用 signedOf / creditOf / repaidCreditOf / voidedCreditOf 精准展示签单额与是否已回款，同时兼容历史 pre-v1.6.0 两行模型
            int unpaid = credits.getOrDefault(r.getOrderId(), 0);
            int signedAmt = signed.getOrDefault(r.getOrderId(), 0);
            boolean hasRepaidCred = settle && !isReopened && repaidCredits.getOrDefault(r.getOrderId(), 0) > 0;
            int creditAmt = !settle ? 0 : (isReopened ? 0 : Math.max(unpaid, signedAmt));
            vo.setCredit(creditAmt);
            vo.setCreditRepaid(hasRepaidCred && unpaid == 0 && voided == 0);
            // 1.5.0 #1 & Carbon P0-1：补齐结构化 payDetails、voucherOff 与纯代金券全退冲回识别（绝不计入实收或可退 methodBreakdown）
            int vOff = (settle && !isReopened) ? closedPayCtx.voucherOffOf(r.getOrderId()) : 0;
            int settledVOff = (settle && !isReopened && r.getVoucherOff() != null) ? Math.max(0, r.getVoucherOff()) : 0;
            boolean pureVoucherReversed = settle && !isReopened
                    && (r.getPayAmount() == null || r.getPayAmount() <= 0)
                    && settledVOff > 0 && vOff == 0;
            vo.setVoucherOff(vOff);
            if (settle && !isReopened && (vOff > 0 || pureVoucherReversed) && !rawMethodNames.contains("代金券")) {
                rawMethodNames.add(0, "代金券");
            }
            vo.setMethodNames(rawMethodNames);
            vo.setPayDetails((settle && !isReopened) ? buildOrderPayDetails(r.getOrderId(), closedPayCtx, unpaid) : List.of());
            int rk = reserveKinds.getOrDefault(r.getOrderId(), 0);
            vo.setReserveKind(rk);
            // 1.0.2 #6 补齐物理桌台、营销归属、下单时间、可复台判定、在柜存酒提醒与精确分通道可退明细
            BarOrderDO ord = orderMap.get(r.getOrderId());
            vo.setCleared(ord == null || ord.getOpenKey() == null);
            if (ord != null) {
                vo.setTableId(ord.getTableId());
                vo.setStaffId(ord.getStaffId());
                vo.setStaffName(ord.getStaffId() == null ? "" : userName(ord.getStaffId(), names));
                vo.setOpenedBy(r.getOpenedBy() != null ? r.getOpenedBy() : ord.getOpenedBy());
                vo.setOpenedAt(ord.getOpenedAt() != null ? ord.getOpenedAt() : ord.getCreateTime());
            } else {
                vo.setOpenedBy(r.getOpenedBy());
            }
            LocalDate rowBizDate = r.getBizDate() != null ? r.getBizDate() : day;
            // 1.6.0 L3 Carbon P0-1：历史签单在今日回款生成的 S_repay 行，仍按原始消费营业日判定历史属性，绝不开放反结账/整单退款
            LocalDate consumptionBiz = consumptionBizByOrder.getOrDefault(r.getOrderId(), rowBizDate);
            boolean isCurBizDay = currentBizDate == null || consumptionBiz == null || !consumptionBiz.isBefore(currentBizDate);
            vo.setBizDate(rowBizDate == null ? null : rowBizDate.toString());
            vo.setIsCurrentBizDay(isCurBizDay);
            vo.setHasActiveWine(wineOrders.contains(r.getOrderId()));
            List<MethodBreakdownVO> mbList = new ArrayList<>();
            for (BarPayService.MethodBreakdown b : breakdowns.getOrDefault(r.getOrderId(), List.of())) {
                if (b.refundableAmount() <= 0) {
                    continue;
                }
                MethodBreakdownVO mb = new MethodBreakdownVO();
                mb.setMethod(b.method());
                mb.setPayMethodId(b.payMethodId());
                mb.setLabel(b.label());
                mb.setPaidAmount(b.paidAmount());
                mb.setRefundedAmount(b.refundedAmount());
                mb.setRefundableAmount(b.refundableAmount());
                mb.setOnline(b.online());
                mb.setCountInRev(b.countInRev());
                mb.setGroupon(b.method() == BarPaymentDO.METHOD_GROUPON);
                mb.setCredit(false);
                mbList.add(mb);
            }
            if (unpaid > 0) {
                MethodBreakdownVO cb = new MethodBreakdownVO();
                cb.setMethod(6);
                cb.setLabel("签单挂账（作废应收，不扣实收）");
                cb.setPaidAmount(unpaid);
                cb.setRefundedAmount(0);
                cb.setRefundableAmount(unpaid);
                cb.setOnline(false);
                cb.setGroupon(false);
                cb.setCredit(true);
                mbList.add(cb);
            }
            vo.setMethodBreakdown(mbList);
            boolean fullReversed = (r.getPayAmount() != null && r.getPayAmount() > 0 && (after + voided) >= r.getPayAmount())
                    || pureVoucherReversed;
            vo.setFullReversed(fullReversed);
            boolean canRt = false;
            String blockWhy = null;
            if (!settle || isReopened) {
                blockWhy = "已反结账";
            } else if (fullReversed) {
                blockWhy = "已全退冲回";
            } else if (rk == 2) {
                blockWhy = "没收定金单不可复台";
            } else if (ord == null || ord.getTableId() == null) {
                blockWhy = "订单未关联桌台";
            } else if (ord.isQuickOrder()) {
                blockWhy = "吧台直点单不可复台";
            } else if (ord.getOpenKey() != null) {
                blockWhy = "仍在桌上未清台";
            } else if (after > 0) {
                blockWhy = "已发生退款不可复台";
            } else if (!isCurBizDay) {
                blockWhy = "历史营业日订单不可反结账";
            } else if (hasRepaidCred) {
                blockWhy = "挂账已回款，请先反审并撤销回款";
            } else if (!reopenable.contains(r.getOrderId())) {
                blockWhy = "已跨班或无权限复台";
            } else {
                canRt = true;
            }
            vo.setCanReopenTable(canRt);
            vo.setReopenBlockReason(blockWhy);
            boolean canRef = false;
            String refWhy = null;
            if (!settle || isReopened) {
                refWhy = "已反结账";
            } else if (fullReversed) {
                refWhy = "已全退冲回";
            } else if (!isCurBizDay) {
                refWhy = "历史营业日订单不可整单退款";
            } else if (hasRepaidCred) {
                refWhy = "挂账已回款，请先反审并撤销回款";
            } else if (!cpClosed.isOwner() && !cpClosed.isCanRefund()) {
                refWhy = "无退款权限";
            } else {
                canRef = true;
            }
            vo.setCanRefundAll(canRef);
            vo.setRefundBlockReason(refWhy);
            boolean deptCanAttr = allowedAttrDeptUsers == null
                    || (ord != null && ord.getStaffId() != null && allowedAttrDeptUsers.contains(ord.getStaffId()))
                    || (vo.getOpenedBy() != null && allowedAttrDeptUsers.contains(vo.getOpenedBy()));
            vo.setCanEditAttribution(settle && !isReopened && !fullReversed && rk != 2
                    && !cpClosed.isReadOnly() && (cpClosed.isOwner() || cpClosed.isCanAdmin()) && deptCanAttr);
            vo.setLines(r.getItems() == null ? List.of() : r.getItems().stream()
                    .filter(i -> i.getKind() == null || i.getKind() != BarOrderItemDO.KIND_IN_SET)
                    .map(i -> {
                        ClosedLine l = new ClosedLine();
                        l.setName(i.getProductName());
                        l.setQuantity(i.getChargeQty());
                        l.setAmount(i.getAmount());
                        l.setRecipeText(i.getItemId() == null ? null : recipeTextByItemId.get(i.getItemId()));
                        BarOrderItemDO rawOi = i.getItemId() == null ? null : orderItemById.get(i.getItemId());
                        if (rawOi != null) {
                            l.setUnitName(resolveOrderItemUnit(rawOi, closedUnitByProd, closedUnitBySku, true));
                            String sn = rawOi.getSkuName() == null ? null : rawOi.getSkuName().trim();
                            if (sn != null && !sn.isBlank() && !"份".equals(sn)) {
                                l.setSkuName(sn);
                            }
                            if (Boolean.TRUE.equals(rawOi.getIsCombo())) {
                                l.setIsCombo(true);
                            }
                            if (BarOrderItemDO.kindOf(rawOi.getKind()) == BarOrderItemDO.KIND_SET) {
                                l.setIsGroupPkg(true);
                            }
                        } else if (Integer.valueOf(BarOrderItemDO.KIND_SET).equals(i.getKind())) {
                            l.setIsGroupPkg(true);
                        }
                        return l;
                    })
                    .toList());
            if (maskClosedAmt) {
                maskClosedOrder(vo);
            }
            return vo;
        }).toList();
    }

    @GetMapping("/day-log")
    @Operation(summary = "某个营业日的退单、赠送、退款明细，晚的在前。不填日期是今天，最多往前 7 天。要有交班权限、能看营业数或工作台白名单")
    public CommonResult<DayLogRespVO> dayLog(@RequestParam(value = "date", required = false) String date) {
        permService.requireShiftOrReportModule("退送与退款明细", "audit_log", "rpt_order", "shift_close");
        LocalDate day = orderService.requireRecentDay(date);
        return success(dayLogOf(adjustService.getAdjustListByDate(day), payService.getRefundListByDate(day)));
    }

    @GetMapping("/range-log")
    @Operation(summary = "6.2 老板看板翻到过去时用：一段营业日（两头都含，最多 62 天）的退单、赠送、退款明细，晚的在前。要看营业数或白名单")
    public CommonResult<DayLogRespVO> rangeLog(@RequestParam("from") String from, @RequestParam("to") String to) {
        permService.requireReportModule("退送与退款明细", "audit_log", "rpt_order");
        LocalDate first, last;
        try {
            first = LocalDate.parse(from.trim());
            last = LocalDate.parse(to.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID);
        }
        if (first.isAfter(last) || last.isAfter(orderService.requireRecentDay(null)) || java.time.temporal.ChronoUnit.DAYS.between(first, last) > 62) {
            throw exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.OUTPUT_DATE_INVALID);
        }
        List<BarOrderAdjustDO> adjusts = new ArrayList<>();
        List<BarRefundDO> refunds = new ArrayList<>();
        // 晚的那一天在前（每一天里面本来就是晚的在前）
        for (LocalDate d = last; !d.isBefore(first); d = d.minusDays(1)) {
            adjusts.addAll(adjustService.getAdjustListByDate(d));
            refunds.addAll(payService.getRefundListByDate(d));
        }
        return success(dayLogOf(adjusts, refunds));
    }

    private DayLogRespVO dayLogOf(List<BarOrderAdjustDO> adjusts, List<BarRefundDO> refunds) {
        Set<Long> orderIds = new HashSet<>();
        adjusts.forEach(a -> orderIds.add(a.getOrderId()));
        refunds.forEach(r -> orderIds.add(r.getOrderId()));
        Map<Long, BarOrderDO> orders = orderService.getOrderMap(orderIds);
        // 退的是团购券的，要写是哪个平台、哪种、哪个项目：从它退的那一笔收款上取
        Map<Long, BarPaymentDO> payments = orderService.getPaymentMap(refunds.stream()
                .filter(r -> Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(r.getMethod())).map(BarRefundDO::getPaymentId).toList());
        Map<Long, String> names = new HashMap<>();
        Function<Long, String> name = userId -> userName(userId, names);
        DayLogRespVO vo = new DayLogRespVO();
        vo.setAdjusts(adjusts.stream().map(a -> toAdjustLine(a, orders.get(a.getOrderId()), name)).toList());
        vo.setRefunds(refunds.stream().map(r -> toDayRefundLine(r, orders.get(r.getOrderId()), payments.get(r.getPaymentId()), name)).toList());
        // "赠送"那一段标题上的合计：跟老板工作台"赠送"那一格同一个算法（手动送的，扣掉送了又退的；同一批记录算的）。
        // 送了又退要看退掉的是哪一条赠送，那条可能在前一天，界面上自己加不准，所以后端给
        BarStatsService.Losses losses = statsService.lossesOf(adjusts, refunds);
        vo.setGiftCount(losses.getGiftCount());
        vo.setGiftAmount(losses.getGiftAmount());
        vo.setPromoGiftTimes(losses.getPromoGiftTimes());
        return vo;
    }

    @GetMapping("/get")
    @Operation(summary = "一张单的详情：每一轮点了什么")
    public CommonResult<OrderDetailRespVO> get(@RequestParam("id") Long id) {
        if (!permService.visiting()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        BarOrderDO order = orderService.getOrder(id);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        Map<Long, String> names = new HashMap<>();
        OrderPayContext payCtx = loadOrderPayContext(List.of(id), null);
        OrderDetailRespVO vo = BeanUtils.toBean(toOrderVO(order, names, orderService.getReopenableIds(List.of(order))), OrderDetailRespVO.class);
        vo.setBatches(toBatchVOs(orderService.getBatchList(List.of(id)), Map.of(id, order), names, payCtx));
        vo.setItemCount(vo.getBatches().stream().mapToInt(BatchRespVO::getItemCount).sum());
        List<PayDetailLineVO> ordPayDetails = buildOrderPayDetails(id, payCtx, payCtx.creditOf(id));
        vo.setVoucherOff(payCtx.voucherOffOf(id));
        vo.setPayDetails(ordPayDetails);
        vo.setPaySummary(summarizePayDetails(ordPayDetails));
        // 几轮待出品跟桌台列表一个数：占着桌的算上这张桌接新单之前那几张没出品的，不占桌的是 0
        vo.setPendingBatchCount(orderService.pendingCounts(List.of(order)).getOrDefault(id, 0));
        vo.setRecent(orderService.isRecent(order));
        // 0.9.3 #13 订单详情"消费 / 充值 / 赠送"三栏：这一桌这张单开着的那段时间里的会员充值（含撤回的，带 undone）、本单送出去的
        fillTopupsAndGifts(vo, order, names);
        applyDetailMask(vo, permService.current());
        return success(vo);
    }

    /**
     * 0.9.3 #13：topups = 这一桌从开台到清台（没清台的到结清，都没有的到现在）之间的会员充值（桌台内充卡，按桌号认，跟销售业绩排行一个认法）；
     * gifts = 本单每一行送出去的（giftQuantity，开台例送也在，带 openGift）、送了又退的（voidGiftQuantity，界面画灰杠）。
     * 金额单位是分；前端分三栏只用这里回的，不自己加总
     */
    private void fillTopupsAndGifts(OrderDetailRespVO vo, BarOrderDO order, Map<Long, String> names) {
        List<TopupLine> topups = new ArrayList<>();
        LocalDateTime to = order.getClearedAt() != null ? order.getClearedAt() : order.getClosedAt();
        if (!order.isQuickOrder()) {
            boolean includeLegacy = order.getSubNo() == null || order.getSubNo() == 0;
            for (cn.iocoder.yudao.module.bar.service.BarMemberHook h
                    : applicationContext.getBeansOfType(cn.iocoder.yudao.module.bar.service.BarMemberHook.class).values()) {
                for (cn.iocoder.yudao.module.bar.service.BarMemberHook.TableTopup t : h.tableTopupsForOrder(order.getId(), order.getTableNo(), includeLegacy, order.getOpenedAt(), to)) {
                    TopupLine l = new TopupLine();
                    l.setId(t.txnId());
                    l.setTxnId(t.txnId());
                    l.setPrincipal(t.principal());
                    l.setGift(t.gift());
                    l.setPayMethod(t.payMethod());
                    l.setPayMethodName(t.payMethodName());
                    l.setStaffId(t.staffId());
                    l.setStaffName(t.staffId() == null ? "" : userName(t.staffId(), names));
                    l.setCardName(t.cardName() == null ? "" : t.cardName());
                    l.setPhoneTail(t.phoneTail() == null ? "" : t.phoneTail());
                    l.setAt(t.at());
                    l.setUndone(t.undone());
                    topups.add(l);
                }
            }
        }
        vo.setTopups(topups);
        List<GiftLine> gifts = new ArrayList<>();
        for (BatchRespVO b : vo.getBatches() == null ? List.<BatchRespVO>of() : vo.getBatches()) {
            for (ItemRespVO it : b.getItems() == null ? List.<ItemRespVO>of() : b.getItems()) {
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int g = it.getGiftQuantity() == null ? 0 : it.getGiftQuantity();
                int vg = it.getVoidGiftQuantity() == null ? 0 : it.getVoidGiftQuantity();
                if (g <= 0 && vg <= 0) {
                    continue;
                }
                // 一行明细拆成两行：还算数的送（voided 假）、送了又退掉的（voided 真，界面画灰杠）
                if (g > 0) {
                    gifts.add(giftLine(it, g, false));
                }
                if (vg > 0) {
                    gifts.add(giftLine(it, vg, true));
                }
            }
        }
        vo.setGifts(gifts);
        vo.setTopupAmount(topups.stream().filter(t -> !Boolean.TRUE.equals(t.getUndone())).mapToInt(TopupLine::getPrincipal).sum());
        vo.setGiftAmount(gifts.stream().filter(g -> !Boolean.TRUE.equals(g.getVoided())).mapToInt(GiftLine::getAmount).sum());
    }

    private static GiftLine giftLine(ItemRespVO it, int quantity, boolean voided) {
        GiftLine l = new GiftLine();
        l.setItemId(it.getId());
        l.setName(it.getProductName());
        l.setProductName(it.getProductName());
        l.setUnitName(it.getUnitName());
        l.setSkuName(it.getSkuName());
        l.setIsCombo(it.getIsCombo());
        l.setSpecText(it.getSpecText());
        l.setRecipeText(it.getRecipeText());
        l.setUnitPrice(it.getUnitPrice());
        l.setQuantity(quantity);
        l.setAmount(Math.multiplyExact(it.getUnitPrice() == null ? 0 : it.getUnitPrice(), quantity));
        l.setVoided(voided);
        l.setOpenGift(Boolean.TRUE.equals(it.getOpenGift()));
        l.setMemberCoupon(Boolean.TRUE.equals(it.getMemberCoupon()));
        l.setMemberCouponCode(it.getMemberCouponCode());
        return l;
    }

    @GetMapping("/open-details")
    @Operation(summary = "0.6.0-Prep 桌台页一次取齐：所有还占着桌、没结清的单的详情（跟 /get 回的一样）。"
            + "以前商家端刷新桌台时一张单调一次 /get，十几桌就是十几个请求一起发")
    public CommonResult<List<OrderDetailRespVO>> openDetails() {
        if (!permService.visiting()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        List<BarOrderDO> orders = orderService.getTableOrderList().stream()
                .filter(o -> o.getOpenKey() != null).toList();
        if (orders.isEmpty()) {
            return success(List.of());
        }
        Map<Long, String> names = new HashMap<>();
        Map<Long, BarOrderDO> byId = orders.stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o));
        OrderPayContext payCtx = loadOrderPayContext(byId.keySet(), null);
        Set<Long> reopenable = new HashSet<>(orderService.getReopenableIds(orders));
        Map<Long, List<BatchRespVO>> batches = toBatchVOs(orderService.getBatchList(new ArrayList<>(byId.keySet())), byId, names, payCtx)
                .stream().collect(Collectors.groupingBy(BatchRespVO::getOrderId));
        Map<Long, Integer> pending = orderService.pendingCounts(orders);
        Set<Long> recent = orderService.recentIds(orders);
        BarPermService.Perms curP = permService.current();
        return success(orders.stream().map(order -> {
            OrderDetailRespVO vo = BeanUtils.toBean(toOrderVO(order, names, reopenable), OrderDetailRespVO.class);
            vo.setBatches(batches.getOrDefault(order.getId(), List.of()));
            vo.setItemCount(vo.getBatches().stream().mapToInt(BatchRespVO::getItemCount).sum());
            List<PayDetailLineVO> ordPayDetails = buildOrderPayDetails(order.getId(), payCtx, payCtx.creditOf(order.getId()));
            vo.setVoucherOff(payCtx.voucherOffOf(order.getId()));
            vo.setPayDetails(ordPayDetails);
            vo.setPaySummary(summarizePayDetails(ordPayDetails));
            vo.setPendingBatchCount(pending.getOrDefault(order.getId(), 0));
            vo.setRecent(recent.contains(order.getId()));
            // 0.9.3 #13：跟 /get 回的一模一样（三栏的充值、赠送）
            fillTopupsAndGifts(vo, order, names);
            applyDetailMask(vo, curP);
            return vo;
        }).toList());
    }

    @GetMapping("/pending-batches")
    @Operation(summary = "吧台待办：还占着桌的单上没出品的轮次，早下的在前。清了台的单上没出品的不在里面；接过新单的旧单上的照算，桌号写客人现在坐的那张桌")
    public CommonResult<List<BatchRespVO>> pendingBatches() {
        BarOrderService.PendingBatches pending = orderService.getPendingBatches();
        return success(toBatchVOs(pending.batches(), pending.tables(), new HashMap<>()));
    }

    // ========== 拼返回的数据 ==========

    /** 操作编号：空的当没带 */
    public static String requestId(String requestId) {
        return requestId == null || requestId.isBlank() ? null : requestId.trim();
    }

    private String userName(Long userId, Map<Long, String> cache) {
        return cache.computeIfAbsent(userId, staffNameService::getNickname);
    }

    private OrderRespVO toOrderVO(BarOrderDO order, Map<Long, String> names, Set<Long> reopenable) {
        return toOrderVO(order, names, reopenable, null);
    }

    private OrderRespVO toOrderVO(BarOrderDO order, Map<Long, String> names, Set<Long> reopenable, BarPayService.Quote precomputedQuote) {
        OrderRespVO vo = BeanUtils.toBean(order, OrderRespVO.class);
        // P0-4：非店主严禁通过桌台列表拿到完整 11 位预订手机号，仅回尾号与标记；智能取酒走后端 source 解析
        boolean owner = permService.current().isOwner();
        vo.setHasReservePhone(order.getReservePhone() != null && !order.getReservePhone().isBlank());
        vo.setReservePhoneTail(cn.iocoder.yudao.module.bar.service.BarWineService.tailOf(order.getReservePhone()));
        if (!owner) {
            vo.setReservePhone(null);
        }
        // 联台的指针要两边核对过才算数：这里先清掉，桌台列表（open-list）核对完再填
        vo.setLinkedOrderId(null);
        vo.setAmount(order.getTotalAmount());
        // 应收、还差跟结账页同一个算法（BarPayService.quote）：已结清的是结清时记下的应收
        BarPayService.Quote quote = precomputedQuote != null ? precomputedQuote : payService.quote(order);
        vo.setPayable(quote.getPayable());
        vo.setMinDiff(quote.getMinDiff());
        if (order.getSitId() != null) {
            int[] t = minSpendService.table(order);
            vo.setSitMinSpend(t[0]);
            vo.setSitSpend(t[1]);
        }
        vo.setUnpaid(quote.getRemaining());
        vo.setOverpaid(Math.max(0, -quote.getNormalDue()));
        vo.setPaid(order.getPaidAmount() - order.getRefundAmount());
        // Helium P1-7 & L3 rc3 P1-2：在遮罩清零前固化业务状态位，避免遮罩角色误把未结桌判清台或把纯定金桌判撤台
        vo.setHasUnpaid(quote.getRemaining() > 0);
        vo.setHasOverpaid(Math.max(0, -quote.getNormalDue()) > 0);
        vo.setHasMinDiff(quote.getMinDiff() > 0);
        vo.setHasPaid(quote.getPaid() > 0 || (order.getDepositAmount() != null && order.getDepositAmount() > 0));
        vo.setHasCredit(order.getCreditAmount() != null && order.getCreditAmount() > 0);
        vo.setOpenedByName(userName(order.getOpenedBy(), names));
        vo.setStaffName(order.getStaffId() == null ? null : userName(order.getStaffId(), names));
        vo.setPrecheck(Boolean.TRUE.equals(order.getPrecheck()));
        boolean onTable = order.getOpenKey() != null;
        vo.setOnTable(onTable);
        vo.setSettled(order.getStatus() == BarOrderDO.STATUS_PAID && onTable);
        vo.setReopened(BarSettleService.inReopen(order));
        vo.setCanReopen(reopenable.contains(order.getId()));
        if (order.getStatus() != BarOrderDO.STATUS_PAID) {
            vo.setPayAmount(null);
            vo.setClosedAt(null);
        }
        return vo;
    }

    private List<BatchRespVO> toBatchVOs(List<BarOrderBatchDO> batches, Map<Long, BarOrderDO> orders, Map<Long, String> names) {
        return toBatchVOs(batches, orders, names, null);
    }

    private List<BatchRespVO> toBatchVOs(List<BarOrderBatchDO> batches, Map<Long, BarOrderDO> orders, Map<Long, String> names, OrderPayContext payCtx) {
        List<BarOrderItemDO> all = orderService.getItemListByBatchIds(batches.stream().map(BarOrderBatchDO::getId).toList());
        Map<Long, List<BarOrderItemDO>> items = all.stream().collect(Collectors.groupingBy(BarOrderItemDO::getBatchId));
        Set<Long> orderIds = batches.stream().map(BarOrderBatchDO::getOrderId).collect(Collectors.toSet());
        // 团购套餐那一行已经收了几张券 + 0.9.6 #17 已核销券码列表：有套餐才去查，这几张单一次查完
        boolean hasSet = all.stream().anyMatch(i -> BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_SET);
        Map<Long, Integer> coupons = hasSet ? couponQuery.recordedByItem(orderIds) : Map.of();
        Map<Long, List<String>> couponCodesMap = hasSet ? couponQuery.codesByItem(orderIds) : Map.of();
        Map<Long, List<BarVoidRequestDO>> pendingByOrder = voidApprovalService.pendingByOrderIds(orderIds);
        Map<Long, BarVoidRequestDO> pendingByItem = new HashMap<>();
        pendingByOrder.values().forEach(list -> list.forEach(r -> {
            for (Long pid : BarVoidApprovalService.coveredItemIds(r)) {
                pendingByItem.putIfAbsent(pid, r);
            }
        }));
        Map<Long, String> paidMethods = all.stream().anyMatch(i -> Boolean.TRUE.equals(i.getPaidMark()))
                ? payService.paidMethodsByItem(orderIds)
                : Map.of();
        // 0.9.11 #6 查出哪几行赠饮来自 1K 系统商品券（仅在存在赠品/退赠品时查，零多余开销）
        List<Long> giftItemIds = all.stream()
                .filter(i -> (i.getGiftQuantity() != null && i.getGiftQuantity() > 0)
                        || (i.getVoidGiftQuantity() != null && i.getVoidGiftQuantity() > 0))
                .map(BarOrderItemDO::getId).filter(Objects::nonNull).toList();
        Map<Long, String> memberCoupons = giftItemIds.isEmpty() ? Map.of() : memberCouponService.codesByUsedItemIds(giftItemIds);
        Map<Long, String> unitByProduct = productUnitMap(all.stream().map(BarOrderItemDO::getProductId).toList());
        Map<Long, String> unitBySku = skuUnitMap(all.stream().map(BarOrderItemDO::getSkuId).toList());
        // 1.5.0 #1 + 1.5.3 #4 + 1.6.0 #11（L2 P1-1/P1-2）：统计每个订单走整单合付的有效批次集合、每行商品折后净额映射、
        // 代金券常规净额映射（仅 KIND_NORMAL）与整单实付分摊权重映射（含未核券 KIND_SET，严格剔除 prepayCanceled 已取消批次）
        Set<Long> canceledBatchIds = new HashSet<>();
        for (BarOrderBatchDO b : batches) {
            if (b != null && b.getId() != null && Boolean.TRUE.equals(b.getPrepayCanceled())) {
                canceledBatchIds.add(b.getId());
            }
        }
        Map<Long, Set<Long>> wholePayBatchIdsByOrder = new HashMap<>();
        Map<Long, Long> itemNetById = new HashMap<>();
        Map<Long, Long> batchUnmarkedNormalNetByBatchId = new HashMap<>();
        Map<Long, Long> batchUnmarkedPayWeightByBatchId = new HashMap<>();
        if (payCtx != null) {
            for (BarOrderItemDO it : all) {
                if (it == null || it.getId() == null) continue;
                if (it.getBatchId() != null && canceledBatchIds.contains(it.getBatchId())) continue;
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) continue;
                int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
                int gift = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
                int charged = Math.max(0, left - gift);
                if (charged <= 0) continue;
                int unit = it.getUnitPrice() == null ? 0 : it.getUnitPrice();
                long lineNet = kind == BarOrderItemDO.KIND_SET
                        ? Math.multiplyExact((long) unit, (long) charged)
                        : Math.max(0L, Math.multiplyExact((long) unit, (long) charged)
                                - (it.getPromoOff() == null ? 0L : it.getPromoOff())
                                - (it.getMemberPriceOff() == null ? 0L : it.getMemberPriceOff()));
                itemNetById.put(it.getId(), lineNet);
                if (it.getBatchId() != null) {
                    if (kind == BarOrderItemDO.KIND_NORMAL && !Boolean.TRUE.equals(it.getPaidMark())) {
                        batchUnmarkedNormalNetByBatchId.merge(it.getBatchId(), lineNet, Long::sum);
                        batchUnmarkedPayWeightByBatchId.merge(it.getBatchId(), lineNet, Long::sum);
                    } else if (kind == BarOrderItemDO.KIND_SET) {
                        int usedC = Math.min(charged, coupons.getOrDefault(it.getId(), 0));
                        if (charged > usedC) {
                            long unredeemedSetNet = Math.multiplyExact((long) unit, (long) (charged - usedC));
                            batchUnmarkedPayWeightByBatchId.merge(it.getBatchId(), unredeemedSetNet, Long::sum);
                        }
                    }
                }
            }
            for (BarOrderBatchDO b : batches) {
                if (Boolean.TRUE.equals(b.getPrepayCanceled())) {
                    continue;
                }
                List<BarOrderItemDO> biList = items.getOrDefault(b.getId(), List.of());
                boolean hasUnmarkedCharged = false;
                for (BarOrderItemDO it : biList) {
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    if (kind == BarOrderItemDO.KIND_IN_SET) continue;
                    int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
                    int gift = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
                    int charged = Math.max(0, left - gift);
                    if (charged <= 0) continue;
                    if (kind == BarOrderItemDO.KIND_SET) {
                        if (coupons.getOrDefault(it.getId(), 0) < charged) {
                            hasUnmarkedCharged = true;
                            break;
                        }
                    } else if (!Boolean.TRUE.equals(it.getPaidMark())) {
                        hasUnmarkedCharged = true;
                        break;
                    }
                }
                if (hasUnmarkedCharged && b.getId() != null) {
                    wholePayBatchIdsByOrder.computeIfAbsent(b.getOrderId(), k -> new LinkedHashSet<>()).add(b.getId());
                }
            }
        }
        // 1.6.0 #11：两阶段构造 BatchRespVO，先识别独立代金券全覆批次，再按剩余整单合付批次精确核算每批 paidAmount（抹零/折扣/多批合付零重复计算、零舍入漂移）
        record BatchDraft(
                BarOrderBatchDO batch,
                BatchRespVO vo,
                BarOrderDO order,
                boolean orderPaid,
                boolean batchSettled,
                boolean hasAnyCharged,
                boolean allChargedDirectlyMarked,
                Set<Long> batchItemIds,
                LinkedHashSet<String> methodLabels,
                int rawPaidSum,
                BatchPayBuild preScopedBuild
        ) {}
        List<BatchDraft> drafts = new ArrayList<>(batches.size());
        Map<Long, Set<Long>> scopedCoveredBatchIdsByOrder = new HashMap<>();
        for (BarOrderBatchDO batch : batches) {
            BatchRespVO vo = BeanUtils.toBean(batch, BatchRespVO.class);
            vo.setMade(Boolean.TRUE.equals(batch.getMade()));
            vo.setBackfill(Boolean.TRUE.equals(batch.getBackfill()));
            vo.setSelfOrder(Boolean.TRUE.equals(batch.getSelfOrder()));
            vo.setPrepayPending(Boolean.TRUE.equals(batch.getPrepayPending()));
            vo.setPrepayCanceled(Boolean.TRUE.equals(batch.getPrepayCanceled()));
            vo.setPrepayExpireAt(batch.getPrepayExpireAt());
            boolean batchSettled = Boolean.TRUE.equals(batch.getSettledMark());
            vo.setSettledMark(batchSettled);
            vo.setOrderedByName(userName(batch.getOrderedBy(), names));
            BarOrderDO order = orders.get(batch.getOrderId());
            vo.setTableNo(order != null ? order.getTableNo() : "");
            List<BarOrderItemDO> bItems = items.getOrDefault(batch.getId(), List.of());
            // 0.9.11 Bug#5 & 1.4.0 #4（Helium P0-1）：后端整数分汇总本批次已结金额、未结金额（采信 batch.settledMark 但不污染 item.paidMark）
            int paidSum = 0;
            int unpaidSum = 0;
            boolean hasAnyCharged = false;
            boolean allChargedDirectlyMarked = true;
            Set<Long> batchItemIds = new HashSet<>();
            java.util.LinkedHashSet<String> methodLabels = new java.util.LinkedHashSet<>();
            boolean orderPaid = order != null && order.getStatus() != null && order.getStatus() == BarOrderDO.STATUS_PAID;
            for (BarOrderItemDO it : bItems) {
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                if (it.getId() != null) {
                    batchItemIds.add(it.getId());
                }
                int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
                int gift = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
                int charged = Math.max(0, left - gift);
                if (charged <= 0) {
                    continue;
                }
                hasAnyCharged = true;
                int unit = it.getUnitPrice() == null ? 0 : it.getUnitPrice();
                if (kind == BarOrderItemDO.KIND_SET) {
                    int usedC = Math.min(charged, coupons.getOrDefault(it.getId(), 0));
                    if (usedC > 0) {
                        paidSum += Math.multiplyExact(unit, usedC);
                        methodLabels.add("团购已核");
                    }
                    if (charged > usedC) {
                        unpaidSum += Math.multiplyExact(unit, charged - usedC);
                        allChargedDirectlyMarked = false;
                    }
                } else {
                    int promoOff = it.getPromoOff() == null ? 0 : it.getPromoOff();
                    int memberOff = it.getMemberPriceOff() == null ? 0 : it.getMemberPriceOff();
                    int net = Math.max(0, Math.multiplyExact(unit, charged) - promoOff - memberOff);
                    if (Boolean.TRUE.equals(it.getPaidMark())) {
                        paidSum += net;
                        String pm = paidMethods.get(it.getId());
                        String lbl = paidMethodLabel(pm);
                        if (lbl != null) {
                            methodLabels.add(lbl);
                        }
                    } else if (orderPaid || batchSettled) {
                        paidSum += net;
                        allChargedDirectlyMarked = false;
                    } else {
                        unpaidSum += net;
                        allChargedDirectlyMarked = false;
                    }
                }
            }
            vo.setPaidAmount(paidSum);
            vo.setUnpaidAmount(unpaidSum);
            vo.setItems(bItems.stream()
                    .map(i -> toItemVO(i, coupons, couponCodesMap, pendingByItem, paidMethods, memberCoupons, names, unitByProduct, unitBySku)).toList());
            BatchPayBuild preScoped = null;
            if (payCtx != null && hasAnyCharged && !Boolean.TRUE.equals(batch.getPrepayCanceled())
                    && (orderPaid || batchSettled) && !allChargedDirectlyMarked) {
                Set<Long> orderWholeBatchIds = wholePayBatchIdsByOrder.getOrDefault(batch.getOrderId(), Set.of());
                BatchPayBuild candidate = buildBatchPayDetails(order, batch.getOrderId(), batch.getId(), batchItemIds,
                        true, false, orderWholeBatchIds, orderWholeBatchIds, canceledBatchIds,
                        itemNetById, batchUnmarkedNormalNetByBatchId, payCtx);
                if (candidate.scopedCovered()) {
                    preScoped = candidate;
                    if (batch.getId() != null) {
                        scopedCoveredBatchIdsByOrder.computeIfAbsent(batch.getOrderId(), k -> new LinkedHashSet<>()).add(batch.getId());
                    }
                }
            }
            drafts.add(new BatchDraft(batch, vo, order, orderPaid, batchSettled, hasAnyCharged,
                    allChargedDirectlyMarked, batchItemIds, methodLabels, paidSum, preScoped));
        }

        List<BatchRespVO> result = new ArrayList<>(drafts.size());
        for (BatchDraft d : drafts) {
            BarOrderBatchDO batch = d.batch();
            BatchRespVO vo = d.vo();
            if (payCtx != null && d.hasAnyCharged() && !Boolean.TRUE.equals(batch.getPrepayCanceled())) {
                Set<Long> orderWholeBatchIds = wholePayBatchIdsByOrder.getOrDefault(batch.getOrderId(), Set.of());
                Set<Long> scopedCovered = scopedCoveredBatchIdsByOrder.getOrDefault(batch.getOrderId(), Set.of());
                Set<Long> remainingWholeBatchIds = new LinkedHashSet<>();
                for (Long bid : orderWholeBatchIds) {
                    if (!scopedCovered.contains(bid)) {
                        remainingWholeBatchIds.add(bid);
                    }
                }
                BatchPayBuild bpb = d.preScopedBuild() != null
                        ? d.preScopedBuild()
                        : buildBatchPayDetails(d.order(), batch.getOrderId(), batch.getId(), d.batchItemIds(),
                                d.orderPaid() || d.batchSettled(), d.allChargedDirectlyMarked(),
                                orderWholeBatchIds, remainingWholeBatchIds, canceledBatchIds,
                                itemNetById, batchUnmarkedNormalNetByBatchId, payCtx);
                vo.setPayDetails(bpb.details());
                vo.setWholeOrderPay(bpb.wholeOrderPay());
                String sumLbl = summarizePayDetails(bpb.details());
                vo.setPaidMethodSummary(sumLbl != null ? sumLbl : (d.methodLabels().isEmpty() ? null : String.join("+", d.methodLabels())));
                // v1.7.0 #4 & #6（+ L3 Helium P1-8 / Carbon P1-2）：仅汇总可原位改渠道的线下收款 ID（与全渠道 paymentIds 解耦）
                List<Long> chPayIds = new ArrayList<>();
                for (PayDetailLineVO pd : bpb.details()) {
                    if (pd != null && Boolean.TRUE.equals(pd.getChangeableOffline()) && pd.getChangeablePaymentIds() != null) {
                        for (Long pid : pd.getChangeablePaymentIds()) {
                            if (pid != null && !chPayIds.contains(pid)) {
                                chPayIds.add(pid);
                            }
                        }
                    }
                }
                vo.setHasChangeableOffline(!chPayIds.isEmpty());
                vo.setChangeablePaymentIds(chPayIds);
                if (bpb.primaryCreditTab() != null) {
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO pct = bpb.primaryCreditTab();
                    vo.setCreditTabId(pct.getId());
                    vo.setCreditTabStatus(pct.getStatus());
                    vo.setCreditStaffName(pct.getSigner());
                    vo.setCreditTabAmount(pct.getAmount());
                    vo.setCreditRepaid(Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(pct.getStatus()));
                } else {
                    vo.setCreditTabId(null);
                    vo.setCreditTabStatus(null);
                    vo.setCreditStaffName(null);
                    vo.setCreditTabAmount(null);
                    vo.setCreditRepaid(false);
                }
                // 1.6.0 #11（L2 P1-1/P2-2）：已结批次/已付按品批次的 paidAmount 严格对齐对应支付方式的实际付款金额（抹零/折扣/0元减免/直付全退归零/含未核券团购多批合付分摊）
                int detailTotalFen = sumPayDetailAmounts(bpb.details());
                if (d.allChargedDirectlyMarked()) {
                    vo.setPaidAmount(detailTotalFen);
                } else if (d.orderPaid() || d.batchSettled()) {
                    if (bpb.scopedCovered()) {
                        if (bpb.scopedBatchUnion().size() <= 1) {
                            vo.setPaidAmount(detailTotalFen);
                        } else {
                            int share = allocateFenByWeight(bpb.scopedVoucherSum(), bpb.scopedBatchUnion(),
                                    batchUnmarkedNormalNetByBatchId, batch.getId());
                            vo.setPaidAmount(bpb.directPaySum() + share);
                        }
                    } else if (!bpb.wholeOrderPay()) {
                        vo.setPaidAmount(detailTotalFen);
                    } else {
                        int sharedPool = Math.max(0, detailTotalFen - bpb.directPaySum());
                        int share = allocateFenByWeight(sharedPool, remainingWholeBatchIds,
                                batchUnmarkedPayWeightByBatchId, batch.getId());
                        vo.setPaidAmount(bpb.directPaySum() + share);
                    }
                } else if (!bpb.details().isEmpty()) {
                    vo.setPaidAmount(detailTotalFen);
                }
            } else {
                vo.setPayDetails(List.of());
                vo.setWholeOrderPay(false);
                vo.setHasChangeableOffline(false);
                vo.setChangeablePaymentIds(List.of());
                vo.setCreditRepaid(false);
                vo.setPaidMethodSummary(d.methodLabels().isEmpty() ? null : String.join("+", d.methodLabels()));
            }
            result.add(vo);
        }
        return result;
    }

    /** 1.5.0 #1 + v1.7.0 #4/#6：单次批量预取多张订单的收款流水、会员本赠净拆、已核销门店代金券、挂账明细与当前班次 ID（0 N+1） */
    private record OrderPayContext(
            Map<Long, List<BarPaymentDO>> paymentsByOrder,
            Map<Long, int[]> memberSplitByPayId,
            Map<Long, List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult>> vouchersByOrder,
            Map<Long, Integer> creditsByOrder,
            Map<Long, List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>> activeCreditTabsByOrder,
            Long currentOpenShiftId) {
        int voucherOffOf(Long orderId) {
            if (orderId == null) return 0;
            int sum = 0;
            for (cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult v : vouchersByOrder.getOrDefault(orderId, List.of())) {
                sum += Math.max(0, v.actualDiscount());
            }
            return sum;
        }
        int creditOf(Long orderId) {
            return orderId == null ? 0 : Math.max(0, creditsByOrder.getOrDefault(orderId, 0));
        }
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> creditTabsOf(Long orderId) {
            return orderId == null ? List.of() : activeCreditTabsByOrder.getOrDefault(orderId, List.of());
        }
        boolean hasRepaidCredit(Long orderId) {
            return creditTabsOf(orderId).stream().anyMatch(t ->
                    Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(t.getStatus()));
        }
    }

    private record BatchPayBuild(
            List<PayDetailLineVO> details,
            boolean wholeOrderPay,
            boolean scopedCovered,
            int directPaySum,
            int scopedVoucherSum,
            Set<Long> scopedBatchUnion,
            cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO primaryCreditTab
    ) {}

    private static int sumPayDetailAmounts(List<PayDetailLineVO> details) {
        if (details == null || details.isEmpty()) {
            return 0;
        }
        int sum = 0;
        for (PayDetailLineVO d : details) {
            if (d != null && d.getAmount() != null) {
                sum += Math.max(0, d.getAmount());
            }
        }
        return sum;
    }

    /** 1.6.0 #11：最大余数法整数分确定性分摊（按 batchId 升序破平），确保多批次合付总额 100% 守恒、零舍入漂移 */
    private static int allocateFenByWeight(int totalFen, Set<Long> groupBatchIds,
                                           Map<Long, Long> weightByBatchId, Long targetBatchId) {
        if (totalFen <= 0 || groupBatchIds == null || groupBatchIds.isEmpty() || targetBatchId == null
                || !groupBatchIds.contains(targetBatchId)) {
            return 0;
        }
        List<Long> ids = groupBatchIds.stream().filter(Objects::nonNull).sorted().toList();
        if (ids.isEmpty()) {
            return 0;
        }
        if (ids.size() == 1) {
            return ids.get(0).equals(targetBatchId) ? totalFen : 0;
        }
        int n = ids.size();
        long[] weights = new long[n];
        long weightSum = 0L;
        for (int i = 0; i < n; i++) {
            long w = Math.max(0L, weightByBatchId.getOrDefault(ids.get(i), 0L));
            weights[i] = w;
            weightSum += w;
        }
        if (weightSum <= 0L) {
            Arrays.fill(weights, 1L);
            weightSum = n;
        }
        long[] floors = new long[n];
        long[] rems = new long[n];
        long floorSum = 0L;
        for (int i = 0; i < n; i++) {
            long num = (long) totalFen * weights[i];
            floors[i] = num / weightSum;
            rems[i] = num % weightSum;
            floorSum += floors[i];
        }
        int remain = (int) Math.max(0L, (long) totalFen - floorSum);
        if (remain > 0) {
            Integer[] idx = new Integer[n];
            for (int i = 0; i < n; i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> {
                int cmp = Long.compare(rems[b], rems[a]);
                return cmp != 0 ? cmp : Long.compare(ids.get(a), ids.get(b));
            });
            for (int k = 0; k < Math.min(remain, n); k++) {
                floors[idx[k]]++;
            }
        }
        for (int i = 0; i < n; i++) {
            if (ids.get(i).equals(targetBatchId)) {
                return (int) floors[i];
            }
        }
        return 0;
    }

    private OrderPayContext loadOrderPayContext(Collection<Long> orderIds, Map<Long, Integer> preloadedCredits) {
        if (orderIds == null || orderIds.isEmpty()) {
            return new OrderPayContext(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), null);
        }
        Map<Long, List<BarPaymentDO>> paymentsByOrder = payService.receivedPaymentsByOrderIds(orderIds);
        List<Long> memberPayIds = new ArrayList<>();
        for (List<BarPaymentDO> list : paymentsByOrder.values()) {
            for (BarPaymentDO p : list) {
                if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod()) && p.getId() != null) {
                    memberPayIds.add(p.getId());
                }
            }
        }
        Map<Long, int[]> memberSplits = memberPayIds.isEmpty() ? Map.of() : payService.memberNetSplitByPaymentIds(memberPayIds);
        Map<Long, List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult>> vouchers =
                memberCouponService.listUsedVouchersByOrderIds(orderIds);
        Map<Long, List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>> activeTabs =
                payService.activeCreditTabsByOrderIds(orderIds);
        Map<Long, Integer> credits;
        if (preloadedCredits != null) {
            credits = preloadedCredits;
        } else {
            credits = new HashMap<>();
            activeTabs.forEach((oid, tabs) -> {
                int u = tabs.stream()
                        .filter(t -> Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus()))
                        .mapToInt(t -> t.getAmount() == null ? 0 : Math.max(0, t.getAmount()))
                        .sum();
                if (u > 0) {
                    credits.put(oid, u);
                }
            });
        }
        Long curShiftId = payService.currentOpenShiftId();
        return new OrderPayContext(paymentsByOrder, memberSplits, vouchers, credits, activeTabs, curShiftId);
    }

    private List<PayDetailLineVO> buildOrderPayDetails(Long orderId, OrderPayContext ctx, int unpaidCredit) {
        if (orderId == null || ctx == null) {
            return List.of();
        }
        return aggregatePayDetails(
                ctx.paymentsByOrder().getOrDefault(orderId, List.of()),
                Map.of(),
                ctx.memberSplitByPayId(),
                ctx.vouchersByOrder().getOrDefault(orderId, List.of()),
                Math.max(0, unpaidCredit),
                List.of(),
                ctx.currentOpenShiftId(),
                false
        );
    }

    private BatchPayBuild buildBatchPayDetails(BarOrderDO order, Long orderId, Long batchId, Set<Long> batchItemIds, boolean batchSettledOrOrderPaid,
                                               boolean allChargedDirectlyMarked, Set<Long> orderWholeBatchIds, Set<Long> remainingWholeBatchIds,
                                               Set<Long> canceledBatchIds,
                                               Map<Long, Long> itemNetById, Map<Long, Long> batchUnmarkedNormalNetByBatchId,
                                               OrderPayContext ctx) {
        boolean multiWholeBatches = remainingWholeBatchIds != null && remainingWholeBatchIds.size() > 1;
        boolean blockOfflineChange = order != null && Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())
                && ctx.hasRepaidCredit(orderId);
        List<BarPaymentDO> allPays = ctx.paymentsByOrder().getOrDefault(orderId, List.of());
        List<BarPaymentDO> directPays = new ArrayList<>();
        Map<Long, Integer> directAllocByPayId = new HashMap<>();
        List<BarPaymentDO> wholePays = new ArrayList<>();
        long wholePaysNetSum = 0L;
        for (BarPaymentDO p : allPays) {
            int net = Math.max(0, (p.getAmount() == null ? 0 : p.getAmount()) - (p.getRefundedAmount() == null ? 0 : p.getRefundedAmount()));
            if (net <= 0) continue;
            List<Long> marks = BarPayService.parseMarkItemIdList(p.getMarkItems());
            boolean isGrouponItem = Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(p.getMethod()) && p.getGrouponItemId() != null;
            if (!marks.isEmpty()) {
                int alloc = BarPayService.allocateCrossBatchMarkPay(net, marks, batchItemIds, itemNetById);
                if (alloc > 0) {
                    directPays.add(p);
                    if (alloc != net && p.getId() != null) {
                        directAllocByPayId.put(p.getId(), alloc);
                    }
                }
            } else if (isGrouponItem) {
                if (batchItemIds.contains(p.getGrouponItemId())) {
                    directPays.add(p);
                }
            } else {
                wholePays.add(p);
                wholePaysNetSum += net;
            }
        }
        // v1.7.0 #6：将订单有效挂账拆分为「本批按单挂账（directCreditTabs）」与「整单挂账（wholeCreditTabs）」
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> allOrderTabs = ctx.creditTabsOf(orderId);
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> directCreditTabs = new ArrayList<>();
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> wholeCreditTabs = new ArrayList<>();
        int wholeUnpaidCreditSum = 0;
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO ct : allOrderTabs) {
            if (ct == null) continue;
            boolean isScoped = ct.getBatchId() != null || (ct.getMarkItems() != null && !ct.getMarkItems().isBlank());
            if (isScoped) {
                boolean hit = batchId != null && batchId.equals(ct.getBatchId());
                if (!hit && ct.getMarkItems() != null && !ct.getMarkItems().isBlank()) {
                    for (Long mid : BarPayService.parseMarkItemIdList(ct.getMarkItems())) {
                        if (batchItemIds.contains(mid)) {
                            hit = true;
                            break;
                        }
                    }
                }
                if (hit) {
                    directCreditTabs.add(ct);
                }
            } else {
                wholeCreditTabs.add(ct);
                if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID).equals(ct.getStatus())) {
                    wholeUnpaidCreditSum += ct.getAmount() == null ? 0 : Math.max(0, ct.getAmount());
                }
            }
        }
        // L3 Carbon R2 P1-2：整单老挂账在 v1.6.0+ 登记回款时不写 bar_payment（repaidPaymentId == null），必须纳入 wholeActiveCreditSum 防金额归零 ¥0.00
        int wholeActiveCreditSum = wholeUnpaidCreditSum;
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO wt : wholeCreditTabs) {
            if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(wt.getStatus())
                    && wt.getRepaidPaymentId() == null) {
                wholeActiveCreditSum += wt.getAmount() == null ? 0 : Math.max(0, wt.getAmount());
            }
        }
        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO primaryDirectTab = directCreditTabs.stream()
                .filter(t -> Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus()))
                .findFirst().orElse(directCreditTabs.isEmpty() ? null : directCreditTabs.get(0));
        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO primaryWholeTab = wholeCreditTabs.stream()
                .filter(t -> Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus()))
                .findFirst().orElse(wholeCreditTabs.isEmpty() ? null : wholeCreditTabs.get(0));

        int directPaySum = (directPays.isEmpty() && directCreditTabs.isEmpty()) ? 0
                : sumPayDetailAmounts(aggregatePayDetails(directPays, directAllocByPayId, ctx.memberSplitByPayId(),
                        List.of(), 0, directCreditTabs, ctx.currentOpenShiftId(), blockOfflineChange));
        if (allChargedDirectlyMarked && (!directPays.isEmpty() || !directCreditTabs.isEmpty())) {
            List<PayDetailLineVO> lines = aggregatePayDetails(directPays, directAllocByPayId, ctx.memberSplitByPayId(),
                    List.of(), 0, directCreditTabs, ctx.currentOpenShiftId(), blockOfflineChange);
            return new BatchPayBuild(lines, false, false, directPaySum, 0, Set.of(), primaryDirectTab);
        }
        if (batchSettledOrOrderPaid) {
            List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult> allOrderVouchers =
                    ctx.vouchersByOrder().getOrDefault(orderId, List.of());
            List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult> batchVouchers = new ArrayList<>();
            long scopedVoucherSum = 0L;
            Set<Long> scopedBatchUnion = new LinkedHashSet<>();
            for (cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult v : allOrderVouchers) {
                List<Long> scope = v.usedBatchIds();
                if (scope == null || scope.isEmpty()) {
                    batchVouchers.add(v);
                } else if (batchId != null && scope.contains(batchId)) {
                    batchVouchers.add(v);
                    scopedVoucherSum += Math.max(0, v.actualDiscount());
                    for (Long sbid : scope) {
                        if (sbid != null && (canceledBatchIds == null || !canceledBatchIds.contains(sbid))) {
                            scopedBatchUnion.add(sbid);
                        }
                    }
                }
            }
            long scopedTargetNet = 0L;
            for (Long sbid : scopedBatchUnion) {
                scopedTargetNet += batchUnmarkedNormalNetByBatchId.getOrDefault(sbid, 0L);
            }
            long otherTargetNet = 0L;
            boolean hasOtherWholeBatch = false;
            if (orderWholeBatchIds != null) {
                for (Long bid : orderWholeBatchIds) {
                    if (!scopedBatchUnion.contains(bid)) {
                        hasOtherWholeBatch = true;
                        otherTargetNet += batchUnmarkedNormalNetByBatchId.getOrDefault(bid, 0L);
                    }
                }
            }
            int rate = (order != null && order.getDiscountRate() != null && order.getDiscountRate() > 0 && order.getDiscountRate() < 100)
                    ? order.getDiscountRate() : 100;
            long discountedScopedNet = rate < 100 ? (scopedTargetNet * rate + 50L) / 100L : scopedTargetNet;
            long discountedOtherNet = rate < 100 ? (otherTargetNet * rate + 50L) / 100L : otherTargetNet;
            long orderReduceWipe = order == null ? 0L
                    : Math.max(0L, (order.getReduceAmount() == null ? 0L : order.getReduceAmount())
                            + (order.getAutoWipeOff() == null ? 0L : order.getAutoWipeOff()));
            int credit = wholeUnpaidCreditSum;
            long wholeAndCreditSum = wholePaysNetSum + wholeActiveCreditSum;
            boolean coveredExactly = scopedVoucherSum >= discountedScopedNet;
            boolean coveredWithOrderOff = orderReduceWipe > 0L
                    && scopedVoucherSum >= Math.max(0L, discountedScopedNet - orderReduceWipe)
                    && wholeAndCreditSum <= discountedOtherNet;
            boolean fullyCoveredByScopedVouchers = scopedVoucherSum > 0L
                    && discountedScopedNet > 0L
                    && (coveredExactly || coveredWithOrderOff)
                    && (wholeAndCreditSum == 0L || hasOtherWholeBatch);
            if (fullyCoveredByScopedVouchers) {
                List<PayDetailLineVO> lines = aggregatePayDetails(directPays, directAllocByPayId, ctx.memberSplitByPayId(),
                        batchVouchers, 0, directCreditTabs, ctx.currentOpenShiftId(), blockOfflineChange);
                return new BatchPayBuild(lines, scopedBatchUnion.size() > 1, true, directPaySum, (int) Math.min(Integer.MAX_VALUE, scopedVoucherSum), scopedBatchUnion, primaryDirectTab);
            }
            List<BarPaymentDO> combined = new ArrayList<>(directPays);
            combined.addAll(wholePays);
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> combinedCreditTabs = new ArrayList<>(directCreditTabs);
            // L3 Carbon R2 P1-2：整单老挂账同步纳入未回款与 v1.6.0+ 无 bar_payment 的已回款条目，确保桌台卡片与订单已收金额绝不归零
            for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO wt : wholeCreditTabs) {
                boolean isUnpaid = Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_UNPAID).equals(wt.getStatus());
                boolean isRepaidNoPay = Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(wt.getStatus())
                        && wt.getRepaidPaymentId() == null;
                if (isUnpaid || isRepaidNoPay) {
                    combinedCreditTabs.add(wt);
                }
            }
            int fallbackCredit = combinedCreditTabs.isEmpty() ? credit : 0;
            List<PayDetailLineVO> lines = aggregatePayDetails(combined, directAllocByPayId, ctx.memberSplitByPayId(),
                    batchVouchers, fallbackCredit, combinedCreditTabs, ctx.currentOpenShiftId(), blockOfflineChange);
            boolean isWhole = multiWholeBatches && (!wholePays.isEmpty() || !batchVouchers.isEmpty() || wholeActiveCreditSum > 0);
            cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO primaryTab = primaryDirectTab != null ? primaryDirectTab : primaryWholeTab;
            return new BatchPayBuild(lines, isWhole, false, directPaySum, 0, Set.of(), primaryTab);
        }
        // 未结批次但有部分按品付/团购核销/按品挂账
        if (!directPays.isEmpty() || !directCreditTabs.isEmpty()) {
            List<PayDetailLineVO> lines = aggregatePayDetails(directPays, directAllocByPayId, ctx.memberSplitByPayId(),
                    List.of(), 0, directCreditTabs, ctx.currentOpenShiftId(), blockOfflineChange);
            return new BatchPayBuild(lines, false, false, directPaySum, 0, Set.of(), primaryDirectTab);
        }
        return new BatchPayBuild(List.of(), false, false, 0, 0, Set.of(), null);
    }

    private static List<PayDetailLineVO> aggregatePayDetails(
            List<BarPaymentDO> payments,
            Map<Long, int[]> memberSplits,
            List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult> vouchers,
            int unpaidCredit) {
        return aggregatePayDetails(payments, Map.of(), memberSplits, vouchers, unpaidCredit, List.of(), null, false);
    }

    private static List<PayDetailLineVO> aggregatePayDetails(
            List<BarPaymentDO> payments,
            Map<Long, Integer> allocatedNetOverride,
            Map<Long, int[]> memberSplits,
            List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult> vouchers,
            int unpaidCredit,
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> explicitCreditTabs,
            Long currentOpenShiftId,
            boolean blockOfflineChange) {
        List<PayDetailLineVO> out = new ArrayList<>();
        // 1) 门店代金券置于首位（纯优惠抵扣，严禁计入营业实收；让混合付摘要自然呈现「代金券+微信」）
        if (vouchers != null && !vouchers.isEmpty()) {
            int vTotal = 0;
            List<String> vCodes = new ArrayList<>();
            LinkedHashSet<String> vNames = new LinkedHashSet<>();
            for (cn.iocoder.yudao.module.bar.service.BarMemberCouponService.VoucherRedeemResult v : vouchers) {
                int off = Math.max(0, v.actualDiscount());
                if (off <= 0) continue;
                vTotal += off;
                if (v.code() != null && !v.code().isBlank() && !vCodes.contains(v.code().trim())) {
                    vCodes.add(v.code().trim());
                }
                if (v.name() != null && !v.name().isBlank()) {
                    vNames.add(v.name().trim());
                }
            }
            if (vTotal > 0) {
                PayDetailLineVO vLine = new PayDetailLineVO();
                vLine.setMethod(91);
                vLine.setLabel("代金券");
                vLine.setAmount(vTotal);
                vLine.setPaidAmount(vTotal);
                vLine.setRefundedAmount(0);
                vLine.setVoucher(true);
                vLine.setGroupon(false);
                vLine.setCredit(false);
                vLine.setMemberCard(false);
                vLine.setCodes(vCodes);
                vLine.setVoucherNames(vNames.isEmpty() ? null : String.join("、", vNames));
                out.add(vLine);
            }
        }
        // 2) 各真实支付渠道按 (method, payMethodId, label) 聚合并做会员本赠精确拆解 + 收集本班可改现金/自定义收款 ID
        Map<String, PayDetailLineVO> byChannel = new LinkedHashMap<>();
        if (payments != null) {
            for (BarPaymentDO p : payments) {
                if (p == null) continue;
                int rawPaid = Math.max(0, p.getAmount() == null ? 0 : p.getAmount());
                int rawRef = Math.max(0, p.getRefundedAmount() == null ? 0 : p.getRefundedAmount());
                int rawNet = Math.max(0, rawPaid - rawRef);
                Integer overrideNet = (allocatedNetOverride != null && p.getId() != null) ? allocatedNetOverride.get(p.getId()) : null;
                int net = overrideNet != null ? Math.max(0, overrideNet) : rawNet;
                if (net <= 0) continue;
                int paid = overrideNet != null ? net : rawPaid;
                int ref = overrideNet != null ? 0 : rawRef;
                int m = p.getMethod() == null ? BarPaymentDO.METHOD_CUSTOM : p.getMethod();
                boolean isGroup = m == BarPaymentDO.METHOD_GROUPON;
                boolean isMember = m == BarPaymentDO.METHOD_MEMBER;
                boolean canChangeThisPay = !blockOfflineChange
                        && (m == BarPaymentDO.METHOD_CASH || m == BarPaymentDO.METHOD_CUSTOM)
                        && rawRef == 0
                        && !"预订定金".equals(p.getRemark())
                        && currentOpenShiftId != null
                        && currentOpenShiftId.equals(p.getShiftId());
                String lbl = cn.iocoder.yudao.module.bar.service.BarPayMethodService.displayName(
                        p.getPayMethodName(), m, p.getGrouponPlatform());
                if (lbl == null || lbl.isBlank()) {
                    lbl = isGroup ? "团购券" : isMember ? "会员卡" : "其他支付";
                }
                String key = p.getPayMethodId() != null ? ("id:" + p.getPayMethodId()) : ("m:" + m + ":" + lbl);
                PayDetailLineVO line = byChannel.get(key);
                if (line == null) {
                    line = new PayDetailLineVO();
                    line.setMethod(m);
                    line.setPayMethodId(isGroup ? null : p.getPayMethodId());
                    line.setLabel(lbl);
                    line.setAmount(0);
                    line.setPaidAmount(0);
                    line.setRefundedAmount(0);
                    line.setVoucher(false);
                    line.setGroupon(isGroup);
                    line.setCredit(false);
                    line.setMemberCard(isMember);
                    line.setChangeableOffline(false);
                    if (isMember) {
                        line.setMemberPrincipal(0);
                        line.setMemberGift(0);
                    }
                    byChannel.put(key, line);
                }
                line.setAmount(line.getAmount() + net);
                line.setPaidAmount(line.getPaidAmount() + paid);
                line.setRefundedAmount(line.getRefundedAmount() + ref);
                // L3 Helium P1-8 / Carbon P1-2：全渠道始终填充 line.paymentIds 供前端构建完整 settledPayIds 隔离他单；changeablePaymentIds 仅收本班可改现金/自定义
                if (p.getId() != null) {
                    if (line.getPaymentIds() == null) {
                        line.setPaymentIds(new ArrayList<>());
                    }
                    if (!line.getPaymentIds().contains(p.getId())) {
                        line.getPaymentIds().add(p.getId());
                    }
                }
                if (canChangeThisPay && p.getId() != null) {
                    line.setChangeableOffline(true);
                    if (line.getChangeablePaymentIds() == null) {
                        line.setChangeablePaymentIds(new ArrayList<>());
                    }
                    if (!line.getChangeablePaymentIds().contains(p.getId())) {
                        line.getChangeablePaymentIds().add(p.getId());
                    }
                }
                if (isMember) {
                    int[] split = BarPayService.alignMemberSplit(net, p.getId() == null ? null : memberSplits.get(p.getId()));
                    line.setMemberPrincipal((line.getMemberPrincipal() == null ? 0 : line.getMemberPrincipal()) + split[0]);
                    line.setMemberGift((line.getMemberGift() == null ? 0 : line.getMemberGift()) + split[1]);
                }
                if (isGroup && Integer.valueOf(BarPaymentDO.COUPON_ACTIVE).equals(p.getCouponActive())
                        && p.getCouponCode() != null && !p.getCouponCode().isBlank()) {
                    if (line.getCodes() == null) {
                        line.setCodes(new ArrayList<>());
                    }
                    String code = p.getCouponCode().trim();
                    if (!line.getCodes().contains(code)) {
                        line.getCodes().add(code);
                    }
                }
            }
        }
        List<PayDetailLineVO> channelRows = new ArrayList<>(byChannel.values());
        channelRows.sort((a, b) -> Integer.compare(b.getAmount(), a.getAmount()));
        out.addAll(channelRows);
        // 3) 挂账明细（优先逐笔透出 batch-scoped 挂账，兼容老整单挂账聚合）
        if (explicitCreditTabs != null && !explicitCreditTabs.isEmpty()) {
            for (cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO ct : explicitCreditTabs) {
                int amt = ct.getAmount() == null ? 0 : Math.max(0, ct.getAmount());
                if (amt <= 0) continue;
                boolean repaid = Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID).equals(ct.getStatus());
                PayDetailLineVO cLine = new PayDetailLineVO();
                cLine.setMethod(6);
                cLine.setLabel(repaid ? "挂账(已回)" : "挂账");
                cLine.setAmount(amt);
                cLine.setPaidAmount(amt);
                cLine.setRefundedAmount(0);
                cLine.setVoucher(false);
                cLine.setGroupon(false);
                cLine.setCredit(!repaid);
                cLine.setCreditRepaid(repaid);
                cLine.setCreditTabId(ct.getId());
                cLine.setCreditTabStatus(ct.getStatus());
                cLine.setCreditStaffName(ct.getSigner());
                cLine.setMemberCard(false);
                out.add(cLine);
            }
        } else if (unpaidCredit > 0) {
            PayDetailLineVO cLine = new PayDetailLineVO();
            cLine.setMethod(6);
            cLine.setLabel("挂账");
            cLine.setAmount(unpaidCredit);
            cLine.setPaidAmount(unpaidCredit);
            cLine.setRefundedAmount(0);
            cLine.setVoucher(false);
            cLine.setGroupon(false);
            cLine.setCredit(true);
            cLine.setCreditRepaid(false);
            cLine.setMemberCard(false);
            out.add(cLine);
        }
        return out;
    }

    private static String summarizePayDetails(List<PayDetailLineVO> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        for (PayDetailLineVO d : details) {
            if (d != null && d.getLabel() != null && !d.getLabel().isBlank()) {
                labels.add(d.getLabel().trim());
            }
        }
        return labels.isEmpty() ? null : String.join("+", labels);
    }

    private static String paidMethodLabel(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.trim()) {
            case "wx" -> "微信";
            case "ali" -> "支付宝";
            case "cash" -> "现金";
            case "card", "member" -> "会员卡";
            case "cash+wx" -> "现金+微信";
            case "cash+ali" -> "现金+支付宝";
            case "mix" -> "组合付";
            case "credit" -> "挂账";
            default -> raw.trim();
        };
    }

    /** 一样明细。kind 空的（老数据）当单点；套餐那一行多回已经收了几张还有效的套餐券与券码列表，别的是空 */
    private ItemRespVO toItemVO(BarOrderItemDO item, Map<Long, Integer> coupons, Map<Long, List<String>> couponCodesMap,
                                Map<Long, BarVoidRequestDO> pendingByItem, Map<Long, String> paidMethods,
                                Map<Long, String> memberCoupons, Map<Long, String> names,
                                Map<Long, String> unitByProduct, Map<Long, String> unitBySku) {
        ItemRespVO vo = BeanUtils.toBean(item, ItemRespVO.class);
        vo.setUnitName(resolveOrderItemUnit(item, unitByProduct, unitBySku, false));
        vo.setUnitRatio(item.getUnitRatio() != null && item.getUnitRatio() >= 1 ? item.getUnitRatio() : 1);
        int kind = BarOrderItemDO.kindOf(item.getKind());
        vo.setKind(kind);
        vo.setCouponCount(kind == BarOrderItemDO.KIND_SET ? coupons.getOrDefault(item.getId(), 0) : null);
        vo.setCouponCodes(kind == BarOrderItemDO.KIND_SET ? couponCodesMap.getOrDefault(item.getId(), List.of()) : null);
        vo.setPaidMethod(Boolean.TRUE.equals(item.getPaidMark()) ? paidMethods.get(item.getId()) : null);
        String mcCode = memberCoupons.get(item.getId());
        vo.setMemberCoupon(mcCode != null);
        vo.setMemberCouponCode(mcCode);
        List<cn.iocoder.yudao.module.bar.service.BarRecipeService.RecipeSnap> snaps =
                cn.iocoder.yudao.module.bar.service.BarRecipeService.parseSnapshot(item.getRecipeSnapshot());
        vo.setRecipeSnaps(snaps);
        vo.setRecipeText(recipeTextOf(snaps));
        // 0.6.7 开台例送的那一行：单价 0、整行算送的；靠这两栏跟员工手动送的分开
        vo.setOpenGift(Boolean.TRUE.equals(item.getOpenGift()));
        vo.setGiftSource(Boolean.TRUE.equals(item.getOpenGift()) ? cn.iocoder.yudao.module.bar.service.BarOpenGiftService.SOURCE : null);
        BarVoidRequestDO req = pendingByItem.get(item.getId());
        if (req != null) {
            vo.setPendingVoidQty(req.getQuantity());
            vo.setPendingVoidRequestId(req.getId());
            vo.setPendingVoidReason(req.getReason());
            vo.setPendingVoidPart(req.getPart());
            vo.setPendingVoidByName(userName(req.getApplicantId(), names));
            vo.setPendingReqType(BarVoidRequestDO.typeOf(req.getReqType()));
            if (BarVoidRequestDO.typeOf(req.getReqType()) == BarVoidRequestDO.TYPE_SWAP) {
                vo.setPendingSwapProductName(req.getSwapProductName());
                vo.setPendingSwapQty(req.getSwapQuantity());
                vo.setPendingSwapDiffAmount(req.getSwapDiffAmount());
            }
        }
        vo.setSwapDiffPending(Boolean.TRUE.equals(item.getSwapDiffPending()));
        vo.setSwapDiffAmount(item.getSwapDiffAmount());
        vo.setSwapRequestId(item.getSwapRequestId());
        return vo;
    }

    /** 一条退单或赠送，照交班单里的样子。order 是它那张单（取桌号），name 按编号取员工的名字 */
    public static AdjustLine toAdjustLine(BarOrderAdjustDO a, BarOrderDO order, Function<Long, String> name) {
        AdjustLine line = new AdjustLine();
        line.setId(a.getId());
        line.setOrderId(a.getOrderId());
        line.setTableNo(order != null ? order.getTableNo() : "");
        line.setType(a.getType());
        line.setProductName(a.getProductName());
        line.setQuantity(a.getQuantity());
        line.setAmount(a.getAmount());
        line.setReason(a.getReason());
        line.setPromo(a.getPromoId() != null);
        // 按预设优惠送的（和退掉这种送的）：当时那条优惠的名字（老记录没记名字的从原因里取）
        line.setPromoName(a.getPromoName() != null ? a.getPromoName() : BarAdjustService.promoNameOf(a));
        line.setFromGift(Boolean.TRUE.equals(a.getFromGift()));
        line.setSplitOf(a.getSplitOf());
        // 出品后退；退单时被改成"未出品"的，记下是谁改的
        line.setAfterMade(Boolean.TRUE.equals(a.getAfterMade()));
        line.setMadeSetByName(a.getMadeSetBy() == null ? null : name.apply(a.getMadeSetBy()));
        line.setOperatorName(name.apply(a.getOperatedBy()));
        line.setProxyBy(a.getProxyBy());
        line.setProxyByName(a.getProxyBy() == null ? null : name.apply(a.getProxyBy()));
        line.setOperatedAt(a.getOperatedAt());
        return line;
    }

    /** 一笔退款，照交班单里的样子。order 是它那张单（取桌号），name 按编号取员工的名字 */
    public static RefundLine toRefundLine(BarRefundDO r, BarOrderDO order, Function<Long, String> name) {
        return fillRefundLine(new RefundLine(), r, order, name);
    }

    /**
     * 今日订单里的一笔退款：照交班单的样子，退的是团购券的多写是哪种、哪个平台、哪个项目（从它退的那一笔收款上取）。
     * payment 是它退的那一笔收款，不是团购券或取不到的是空
     */
    private static DayRefundLine toDayRefundLine(BarRefundDO r, BarOrderDO order, BarPaymentDO payment, Function<Long, String> name) {
        DayRefundLine line = fillRefundLine(new DayRefundLine(), r, order, name);
        if (payment != null && Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(payment.getMethod())) {
            line.setGrouponType(payment.getGrouponType());
            line.setGrouponPlatform(payment.getGrouponPlatform());
            line.setGrouponName(payment.getGrouponName());
            line.setPayMethodName(cn.iocoder.yudao.module.bar.service.BarPayMethodService.displayName(
                    r.getPayMethodName(), r.getMethod(), payment.getGrouponPlatform()));
        }
        return line;
    }

    private static <T extends RefundLine> T fillRefundLine(T line, BarRefundDO r, BarOrderDO order, Function<Long, String> name) {
        line.setId(r.getId());
        line.setOrderId(r.getOrderId());
        line.setTableNo(order != null ? order.getTableNo() : "");
        line.setMethod(r.getMethod());
        line.setPayMethodName(cn.iocoder.yudao.module.bar.service.BarPayMethodService.displayName(
                r.getPayMethodName(), r.getMethod(), null));
        line.setAmount(r.getAmount());
        line.setReason(r.getReason());
        line.setAfterSettle(Boolean.TRUE.equals(r.getAfterSettle()));
        line.setRefundedByName(name.apply(r.getRefundedBy()));
        line.setRefundedAt(r.getRefundedAt());
        return line;
    }

    // ========== 收的数据 ==========

    @Data
    public static class OpenReqVO {
        @NotNull(message = "请选桌台")
        private Long tableId;
        @NotNull(message = "请填人数")
        @Min(value = 1, message = "人数至少是 1") @Max(value = 99, message = "人数最多 99")
        private Integer guests;
        /** 6.2 负责员工（这张桌的业绩归谁）。可以不带 */
        private Long staffId;
        /** 6.2 熟客手机尾号（4 位数字）和称呼。可以不带 */
        private String customerTail;
        private String customerName;
        /** 0.7.3 #9 开台/预订客人 11 位手机号（可选，用于取酒默认查该号存酒） */
        @Size(max = 20, message = "手机号格式不正确")
        private String reservePhone;
        /** 6.2 低消，单位：分。0 或不带是没有 */
        private Integer minSpend;
        @Size(max = 200, message = "备注最多 200 字")
        private String remark;
    }

    @Data
    public static class UpdateOpenInfoReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        private Boolean updateStaff;
        private Long staffId;
        private String customerName;
        private String customerTail;
        /** 0.9.5 #8 客人 11 位手机号：不带是不改，空串是清掉 */
        @Size(max = 20, message = "手机号格式不正确")
        private String reservePhone;
        @Min(value = 1, message = "人数至少是 1") @Max(value = 99, message = "人数最多 99")
        private Integer guests;
        private Integer minSpend;
        @Size(max = 200, message = "备注最多 200 字")
        private String remark;
    }

    @Data
    public static class SubOpenReqVO {
        @NotNull(message = "编号不能为空")
        private Long id;
        @Min(value = 1, message = "人数至少是 1") @Max(value = 99, message = "人数最多 99")
        private Integer guests;
        private Boolean updateStaff;
        private Long staffId;
        private String customerName;
        private String customerTail;
        @Size(max = 20, message = "手机号格式不正确")
        private String reservePhone;
        private Integer minSpend;
        @Size(max = 200, message = "备注最多 200 字")
        private String remark;
    }

    @Data
    public static class IdReqVO {
        @NotNull(message = "编号不能为空")
        private Long id;
    }

    @Data
    public static class OrderIdReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
    }

    @Data
    public static class PlaceReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotEmpty(message = "还没选酒")
        @Size(max = 100, message = "一次最多点 100 样")
        @Valid
        private List<PlaceItemVO> items;
        @Size(max = 200, message = "备注最多 200 个字")
        private String remark;
        /** 操作编号，同一个编号只下一次单。可以不带 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        /** 补单：反结账时从结账页下的这一轮，直接算已出品。只有反结账中的单认 */
        private Boolean backfill;
        /** 0.9.6 #4 先付后出票未结批次（点单页点「结账付款」时传 true） */
        private Boolean prepay;
    }

    @Data
    public static class QuickPlaceReqVO {
        @NotEmpty(message = "至少点一样")
        @Size(max = 50, message = "一次最多点 50 样")
        @Valid
        private List<PlaceItemVO> items;
        @Size(max = 200, message = "备注最多 200 个字")
        private String remark;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class QuickPlaceRespVO {
        private Long orderId;
        private Long batchId;
        private String tableNo;
    }

    @Data
    public static class CancelPrepayBatchReqVO {
        @NotNull(message = "请指定要取消的未结订单批次")
        private Long batchId;
    }

    @Data
    public static class UpdateBatchOrderedByReqVO {
        @NotNull(message = "批次编号不能为空")
        private Long batchId;
        @NotNull(message = "下单人不能为空")
        private Long orderedBy;
    }

    /**
     * 一样：一款酒（productId、规格），或者一份团购套餐（grouponId、任选的组挑了哪几杯），两样只能填一样（服务里查）。
     * 注意：这里故意没有价格。价格由后端自己算（酒按酒单，套餐按团购项目上的团购价），前端传什么都不认
     */
    @Data
    public static class PlaceItemVO {
        /** 哪款酒。点团购套餐时不填 */
        private Long productId;
        /** 1.0.5 Batch 1：所选规格 SKU ID（可空兼容老端） */
        private Long skuId;
        /** 团购套餐：哪个团购项目。点酒时不填 */
        private Long grouponId;
        @NotNull(message = "请填数量")
        @Min(value = 1, message = "数量至少是 1") @Max(value = BarOrderService.MAX_ITEM_QUANTITY, message = "数量最多 99999")
        private Integer quantity;
        @Valid
        private List<SpecVO> specs;
        /** 1.0.5 Batch 3：选中的做法选项 ID 列表（null=按默认做法自动填充；[]表示明确不选非必选做法） */
        @Size(max = 50, message = "做法选得太多了")
        private List<Long> recipeOptionIds;
        /** 1.0.5 Batch 4B：店内商品套餐换品组选品列表（空则按默认配置下单） */
        @Size(max = 20, message = "换品组选得太多了")
        private List<cn.iocoder.yudao.module.bar.service.BarComboService.ComboPickGroupReq> comboPicks;
        /** 6.2 挂起：先下单、晚点再叫吧台做 */
        private Boolean hold;
        /** 团购套餐里任选的组挑了哪几杯，只给任选的组 */
        @Size(max = 200, message = "任选挑得太多了")
        @Valid
        private List<PickVO> picks;
        /** 1.1.2 #10：点促销品时选定的促销员 userId（可空） */
        private Long promoterId;
    }

    /** 套餐里任选的一组挑了一款 */
    @Data
    public static class PickVO {
        /** 第几组：从 0 数起，跟 /bar/groupon/list 回的 contents 的顺序一样 */
        @NotNull(message = "任选挑得不对")
        @Min(value = 0, message = "任选挑得不对")
        private Integer line;
        @NotNull(message = "任选挑得不对")
        private Long productId;
        /** 每份套餐里挑几杯 */
        @NotNull(message = "任选挑得不对")
        @Min(value = 1, message = "任选挑得不对") @Max(value = 20, message = "任选挑得不对")
        private Integer quantity;
    }

    @Data
    public static class SpecVO {
        @NotBlank(message = "规格不完整")
        private String group;
        @NotBlank(message = "规格不完整")
        private String option;
    }

    @Data
    public static class AdjustReqVO {
        @NotNull(message = "请选是哪样酒")
        private Long itemId;
        @NotNull(message = "请填数量")
        @Min(value = 1, message = "数量至少是 1")
        private Integer quantity;
        @NotBlank(message = "请选原因")
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
        /** 操作编号，同一个编号只做一次。可以不带 */
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        /** 退单退哪种：charged 先退收钱的、不够再退送的（不填就是它）；gift 只退送出去的那几份。赠送不用填 */
        @Pattern(regexp = "charged|gift", message = "退哪种只能选正价或赠送")
        private String part;
        /** 这一轮已出品、不是补单时：记为还没做（这次不算出品后退，记下是谁改的）。别的时候传了也不管。12-09 以前只有反结账中能用 */
        private Boolean notMade;
        /** 1.0.5 Batch 2 (7A)：退单是否回补数量估清（未出品默认回补，已出品默认不回补，仅店长显式传 true 才补） */
        private Boolean restoreSoldout;
        /** v1.7.0 #1.4：可选，结账页选人赠送时指定赠酒归属员工 userId */
        private Long giftStaffUserId;
    }

    @Data
    public static class AppendBatchReqVO {
        @NotNull(message = "请选要追加的订单批次")
        private Long batchId;
        @NotEmpty(message = "请至少点一样酒")
        @Valid
        private List<PlaceItemVO> items;
        @Size(max = 100, message = "备注最多 100 个字")
        private String remark;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class CancelBatchReqVO {
        @NotNull(message = "请选要取消的订单批次")
        private Long batchId;
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
    }

    @Data
    public static class CancelBatchRespVO {
        /** canceled=未出票直消 / voided=有权直退整批 / pending=提交整批退品审批 */
        private String mode;
        private Integer count;
        private List<Long> requestIds;
    }

    @Data
    public static class EligibleGiftStaffVO {
        private Long userId;
        private String name;
        private String staffNo;
        private Boolean owner;
        private Boolean unlimited;
        private Integer shiftCap;
        private Integer shiftUsed;
        private Integer shiftLeft;
        private Integer monthlyCap;
        private Integer monthlyUsed;
        private Integer monthlyLeft;
        private Integer effectiveLeft;
        private Boolean productAllowed;
        /** L3 Carbon P1-3：hideGiftAmount 遮罩态仍可由后端直接返回额度是否充足布尔位 */
        private Boolean quotaEnough;
        private Boolean quotaMasked;
    }

    @Data
    public static class PreviewReqVO {
        @NotNull(message = "请选是哪样酒")
        private Long itemId;
        /** 1 退单 2 赠送 */
        @NotNull(message = "请选退单还是赠送")
        @Min(value = 1, message = "没有这种操作")
        @Max(value = 2, message = "没有这种操作")
        private Integer type;
        @NotNull(message = "请填数量")
        @Min(value = 1, message = "数量至少是 1")
        private Integer quantity;
        /** 同退单的 part */
        @Pattern(regexp = "charged|gift", message = "退哪种只能选正价或赠送")
        private String part;
        /** 同退单的 notMade */
        private Boolean notMade;
    }

    @Data
    public static class MoveReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotNull(message = "请选桌台")
        private Long tableId;
    }

    @Data
    public static class MergeReqVO {
        @NotNull(message = "请选要并走的单")
        private Long fromId;
        @NotNull(message = "请选并到哪张单")
        private Long toId;
    }

    @Data
    public static class TransferBatchReqVO {
        @NotNull(message = "请选要转走的订单")
        private Long batchId;
        /** 目标空台编号（转到空台自动开单时传） */
        private Long targetTableId;
        /** 目标在座订单编号（转到在座桌台时传） */
        private Long targetOrderId;
    }

    /** 一键清台 */
    @Data
    public static class ClearAllReqVO {
        /** 点第二下"确认清台 N 桌"时看到的那几张已结清没清台的单（桌台列表里 settled 的）。不带是所有已结清没清台的 */
        @Size(max = 500, message = "一次最多清 500 桌")
        private List<Long> orderIds;
    }

    // ========== 回的数据 ==========

    @Data
    public static class OrderRespVO {
        private Long id;
        private Long tableId;
        private String tableNo;
        private Integer guests;
        /** 0 进行中（反结账中的也是 0） 1 已结账（结清了还没清台） */
        private Integer status;
        private Long openedBy;
        private String openedByName;
        private String remark;
        private LocalDateTime openedAt;
        /** 6.2 负责员工（这张桌的业绩归谁）。没指定是空 */
        private Long staffId;
        private String staffName;
        /** 6.2 熟客手机尾号、称呼、这是第几次来（以前结清过几张加一）。没填尾号都是空 */
        private String customerTail;
        /** 0.7.3 #9 预订/开台登记手机号（P0-4：非店主清空，仅回尾号和标记） */
        private String reservePhone;
        private String reservePhoneTail;
        private Boolean hasReservePhone;
        private String customerName;
        private Integer visitNo;
        /** 6.2 待买单 */
        private Boolean precheck;
        /** 6.2 签单还没回款的，单位：分 */
        private Integer creditAmount;
        /** 6.2 搭台：这张桌上的第几张子单。主单是 0 */
        private Integer subNo;
        /** 6.2 预订定金带进来多少（已经在已收里），单位：分；1 预订到店开的单 */
        private Integer depositAmount;
        /** 1.1.0 Batch 2：金额隐私遮罩标记与独立业务状态位（防遮罩置 0 误伤前端待收款/待退款/低消差判定） */
        private Boolean amountMasked;
        private Boolean topupMasked;
        private Boolean giftMasked;
        private Boolean hasUnpaid;
        private Boolean hasOverpaid;
        private Boolean hasMinDiff;
        private Boolean hasPaid;
        private Boolean hasCredit;
        private Integer reserveKind;
        /** 6.2 客人扫码自己开的桌（没有负责员工时桌台上显示待认领） */
        private Boolean selfOpened;
        /** 6.2 低消（分，0 是没有）、免没免、现在的低消补差（已经含在应收、还差里） */
        private Integer minSpend;
        private Boolean minWaived;
        private Integer minDiff;
        /** 6.2 搭过台的桌：整桌的低消、整桌已消费（已经结清离桌的子单也算），单位：分。没搭过台是空 */
        private Integer sitMinSpend;
        private Integer sitSpend;
        /** 6.2 联台：真的联着的那张单（两张都占着桌、互相指着）和它的桌号。没有是空。只有桌台列表（open-list）回 */
        private Long linkedOrderId;
        private String linkedTableNo;
        /** 这张单现在的金额（合计），单位：分 */
        private Integer amount;
        /**
         * 应收，单位：分：打折、减免、预设优惠、抹零、团购优惠都扣掉以后客人要付的，跟结账页同一个算法（BarPayService.quote）。
         * 已结清的是结清时记下的应收（跟 payAmount 一样）。桌台格子、换桌并台选桌面板上写这个数
         */
        private Integer payable;
        /** 还差多少没收（算上优惠和已经收的），单位：分。已结清的是 0；反结账中多收时是负数 */
        private Integer unpaid;
        /** 0.8.0 #5 退品审核后产生的待退金额（多收部分，单位：分），>0 时须手动按原渠道退清方可清台 */
        private Integer overpaid;
        /** 一共点了几份 */
        private Integer itemCount;
        /**
         * 还有几轮没出品（吧台待办）：只算占着桌的单，含这张桌上接新单之前那几张单上没出品的；不占桌的（清了台的、反结账中不占桌的）是 0。
         * 桌台页"待出品 N 桌"、老板待办、清台前"N 轮待出品 · 确认清台"都用它
         */
        private Integer pendingBatchCount;
        /**
         * 营业日在最近 7 天以内（今天往前 7 天，含今天，跟今日订单一样）：进行中的（含反结账中）都是；已结清的看结清那天。
         * 在单上存酒只认这种单，"存酒"入口只对它出现
         */
        /** 0.6.0 外场呼了吧台来收现金、吧台还没确认入箱（只有桌台列表带） */
        private Boolean cashCall;
        /** 0.7.2 待审批退品数（>0 时标「审」且拦结账） */
        private Integer pendingVoidCount;
        private Boolean recent;
        /** 占着这张桌：进行中的，或者结清了还没清台的 */
        private Boolean onTable;
        /** 已结清、还没清台 */
        private Boolean settled;
        /** 1.5.0 L3+ UX-2：是否已满足清台条件（复用 classifyOrderForClear，含代金券抵清留桌的 STATUS_OPEN 单） */
        private Boolean clearReady;
        /** 反结账中 */
        private Boolean reopened;
        /** 已结清的单，现在登录的人能不能反结账（给界面藏按钮；真做时以后端的判断为准） */
        private Boolean canReopen;
        /** 已结清的应收，单位：分。进行中的是空 */
        private Integer payAmount;
        /** 已收 = 收到的 − 退掉的，单位：分 */
        private Integer paid;
        /** 结清的时间。进行中的是空 */
        private LocalDateTime closedAt;
    }

    @Data
    public static class OrderDetailRespVO {
        private Long id;
        private Long tableId;
        private String tableNo;
        private Integer guests;
        private Integer status;
        private Long openedBy;
        private String openedByName;
        /** 0.9.5 #1 业绩归谁（营销 / 负责人）。没指定是空；翻台历史单顶上写这个名字 */
        private Long staffId;
        private String staffName;
        private String remark;
        private LocalDateTime openedAt;
        private Integer amount;
        /** 应收，同桌台列表的 payable */
        private Integer payable;
        private Integer unpaid;
        private Integer overpaid;
        private Integer itemCount;
        /** 同桌台列表的 pendingBatchCount：只算占着桌的，含接新单之前那几张的，不占桌的是 0 */
        private Integer pendingBatchCount;
        /** 同桌台列表的 recent */
        private Boolean recent;
        private Boolean onTable;
        private Boolean settled;
        private Boolean reopened;
        private Boolean canReopen;
        private List<BatchRespVO> batches;
        /** 0.9.3 #13 "充值"栏：这一桌这张单开着那段时间里的会员充值（撤回的带 undone，界面画灰杠）。只有 /get 回 */
        private List<TopupLine> topups;
        /** 0.9.3 #13 "赠送"栏：本单送出去的（含开台例送、送了又退的份数）。只有 /get 回 */
        private List<GiftLine> gifts;
        /** 0.9.3 #13 三栏标题上的汇总（分）：充值本金合计（撤回的不算）、赠送原价合计（送了又退的 voided 行不算） */
        private Integer topupAmount;
        private Integer giftAmount;
        /** 1.1.0 Batch 2 Helium P0-3/P1-7：详情遮罩标志与独立业务状态位 */
        private Boolean amountMasked;
        private Boolean topupMasked;
        private Boolean giftMasked;
        private Boolean hasUnpaid;
        private Boolean hasOverpaid;
        private Boolean hasMinDiff;
        private Boolean hasPaid;
        private Boolean hasCredit;
        /** 1.5.0 #1：订单级结构化支付明细（含各渠道净已付、会员本赠拆分、门店代金券实抵与券码；代金券纯优惠不计实收） */
        private Integer voucherOff;
        private String paySummary;
        private List<PayDetailLineVO> payDetails;
    }

    /** 1.1.0 Batch 2 Helium P0-3：统一对 /get 与 /open-details 执行金额隐私脱敏 */
    private static void applyDetailMask(OrderDetailRespVO vo, BarPermService.Perms cp) {
        if (vo == null || cp == null || cp.isOwner() || cp.getExtPerms() == null) {
            return;
        }
        BarPermService.ExtPerms ext = cp.getExtPerms();
        boolean maskOrd = Boolean.TRUE.equals(ext.getHideOrderAmount());
        boolean maskTp = Boolean.TRUE.equals(ext.getHideTopupAmount());
        boolean maskGf = Boolean.TRUE.equals(ext.getHideGiftAmount());
        if (maskOrd) {
            vo.setAmountMasked(true);
            vo.setAmount(0);
            vo.setPayable(0);
            vo.setUnpaid(0);
            vo.setOverpaid(0);
            vo.setVoucherOff(0);
            vo.setPayDetails(List.of());
            if (vo.getBatches() != null) {
                for (BatchRespVO b : vo.getBatches()) {
                    b.setAmount(0);
                    b.setPaidAmount(0);
                    b.setUnpaidAmount(0);
                    b.setPayDetails(List.of());
                    if (b.getCreditTabAmount() != null) {
                        b.setCreditTabAmount(0);
                    }
                    if (b.getItems() != null) {
                        for (ItemRespVO it : b.getItems()) {
                            it.setUnitPrice(0);
                            it.setOrigUnitPrice(0);
                            it.setMemberUnitPrice(null);
                            it.setMemberPriceOff(0);
                            it.setRecipeExtraUnit(0);
                            it.setAmount(0);
                            it.setPromoOff(0);
                            it.setPendingSwapDiffAmount(null);
                            it.setSwapDiffAmount(null);
                        }
                    }
                }
            }
        }
        if (maskTp) {
            vo.setTopupMasked(true);
            vo.setTopupAmount(0);
            if (vo.getTopups() != null) {
                for (TopupLine tp : vo.getTopups()) {
                    tp.setPrincipal(0);
                    tp.setGift(0);
                }
            }
        }
        if (maskGf) {
            vo.setGiftMasked(true);
            vo.setGiftAmount(0);
            if (vo.getGifts() != null) {
                for (GiftLine g : vo.getGifts()) {
                    g.setUnitPrice(0);
                    g.setAmount(0);
                }
            }
        }
    }

    /** 0.9.3 #13 订单详情"充值"栏的一笔。金额单位是分 */
    @Data
    public static class TopupLine {
        /** 同 txnId（前端列表的键） */
        private Long id;
        private Long txnId;
        /** 本金 */
        private Integer principal;
        /** 赠送 */
        private Integer gift;
        /** 1 微信 2 支付宝 3 现金 90 自定义 */
        private Integer payMethod;
        /** 1.3.0 Slice 3：真实支付方式名称 */
        private String payMethodName;
        /** 业绩归属员工 */
        private Long staffId;
        private String staffName;
        private String cardName;
        private String phoneTail;
        private LocalDateTime at;
        /** 后来被撤回了 */
        private Boolean undone;
    }

    /** 0.9.3 #13 订单详情"赠送"栏的一行。金额单位是分 */
    @Data
    public static class GiftLine {
        private Long itemId;
        /** 酒名（同 productName） */
        private String name;
        private String productName;
        private String unitName;
        private String skuName;
        private Boolean isCombo;
        private String specText;
        /** 1.0.9 #11：下单所选做法文案（如 "少冰 · +Shot +¥20"） */
        private String recipeText;
        private Integer unitPrice;
        /** 几份 */
        private Integer quantity;
        /** 原价 = 单价 × 份数 */
        private Integer amount;
        /** 这几份是送了又退掉的（界面画灰杠，不算进 giftAmount） */
        private Boolean voided;
        /** 开台例送 */
        private Boolean openGift;
        /** 0.9.11 #6 1K 系统商品券核销赠送 */
        private Boolean memberCoupon;
        private String memberCouponCode;
    }

    /** 今日订单的一行：一次结清，或者一次反结账。金额单位是分 */
    @Data
    public static class ClosedOrderRespVO {
        /** 订单编号，点进去看这张单用 */
        private Long id;
        /** 这条结清（反结账）记录的编号 */
        private Long settleId;
        /** settle 结清、reopen 反结账 */
        private String kind;
        private String tableNo;
        private Integer guests;
        private String openedByName;
        /** 谁结清的、谁反结账的。老数据是空 */
        private String operatorName;
        /** 这条记录的时间（结清或反结账的时间） */
        private LocalDateTime closedAt;
        /** 应收 */
        private Integer payAmount;
        /** 结清行：这次结清之后退掉的；反结账行：0 */
        private Integer refundAmount;
        /** 结清行 = 应收 − 之后退掉的；反结账行 = −应收 */
        private Integer amount;
        /** 这次结清后来被反结账了 */
        private Boolean reopened;
        /** 6.2：这张单收到的钱是哪几种方式（1 微信 2 支付宝 3 现金 4 团购券），钱多的在前。是现在的样子，不是结清那一刻的 */
        private List<Integer> methods;
        /** 1.3.0 Slice 3：收款方式真实名称列表（区分美团券/抖音券/自定义方式，金额多的在前） */
        private List<String> methodNames;
        /** 6.2：签单的那一行签了多少，单位：分（不在这一行的实收里）。没有是 0 */
        private Integer credit;
        /** 0.6.9：原位全退冲回时作废掉的签单金额，单位：分。没有是 0 */
        private Integer voidedCredit;
        /** 6.2：签单的那一行，钱后来真回了款（作废的不算）。回款那天另有一行 */
        private Boolean creditRepaid;
        /** 6.2：1 预订到店开的单 2 爽约没收定金记成的单（只有钱、没有酒）。普通的是 0 */
        private Integer reserveKind;
        /** 1.1.0 Batch 2：消费订单金额遮罩标记 */
        private Boolean amountMasked;
        /** 6.2：结清那一刻单上收钱的几行（酒名、几份、多少钱），订单详情直接用 */
        private List<ClosedLine> lines;
        /** 1.0.2 #6 物理桌台编号（用于今日订单详情直接复台） */
        private Long tableId;
        /** 1.0.2 #6 营销姓名（与 openedByName 下单人分离，空串表示自来客） */
        private String staffName;
        /** 1.0.2 #6 下单/开台时间（用于按下单顺序排序） */
        private LocalDateTime openedAt;
        /** 1.0.2 #6 是否允许在订单详情直接复台 */
        private Boolean canReopenTable;
        private String reopenBlockReason;
        /** 1.0.2 #6 是否关联在柜或待审存酒 */
        private Boolean hasActiveWine;
        /** 1.0.2 #6 精确各支付方式可退明细（单位：分） */
        private List<MethodBreakdownVO> methodBreakdown;
        /** 1.5.0 #1：已核销门店代金券抵扣总额（分，纯优惠不计实收）与结构化支付方式详情 */
        private Integer voucherOff;
        private List<PayDetailLineVO> payDetails;
        /** 1.5.0 Carbon P0-1：是否已整单全退冲回（兼容纯代金券 0 实收结清后原位全退释放代金券场景） */
        private Boolean fullReversed;
        /** 1.6.0 #16/#17：所属营业日、是否当前营业日、营销/下单人 ID、整单退款权限与修改归属权限 */
        private String bizDate;
        private Boolean isCurrentBizDay;
        private Long staffId;
        private Long openedBy;
        private Boolean canRefundAll;
        private String refundBlockReason;
        private Boolean canEditAttribution;
        /** v1.7.0 #2：是否已清台离桌（open_key == null）；false 表示虽已结清但仍留在桌上未清台 */
        private Boolean cleared;
    }

    /** v1.7.0 #2：订单报表三栏（订单待收 / 订单已收 / 已清台）统一响应 */
    @Data
    public static class OrderReportTabsRespVO {
        private String bizDate;
        private String currentBizDate;
        private Boolean isCurrentBizDay;
        private List<ReportOrderItemVO> pendingItems;
        private List<ReportOrderItemVO> paidItems;
        private List<ClosedOrderRespVO> clearedOrders;
    }

    /** v1.7.0 #2：订单待收 / 订单已收 单笔订单（批次）明细行，金额单位均为整数分 */
    @Data
    public static class ReportOrderItemVO {
        private String rowKey;
        private String tab;
        private Long orderId;
        private Long batchId;
        private Integer batchNo;
        private Long settleId;
        private Long tableId;
        private String tableNo;
        private Boolean quickOrder;
        private Boolean cleared;
        private Boolean onTable;
        private Integer orderStatus;
        private String orderNo5;
        private String bizDate;
        private Boolean isCurrentBizDay;
        private LocalDateTime openedAt;
        private LocalDateTime paidAt;
        private Long staffId;
        private String staffName;
        private Long orderedBy;
        private String orderedByName;
        private Boolean selfOrder;
        private Integer itemCount;
        private Integer amount;
        private Integer paidAmount;
        private Integer revenueAmount;
        private Integer unpaidAmount;
        private Integer refundAmount;
        private Integer creditAmount;
        private Integer voidedCredit;
        private Boolean creditUnpaid;
        private Boolean creditRepaid;
        private Boolean countedInRevenue;
        private Integer voucherOff;
        private Boolean reversed;
        private Boolean prepayPending;
        private Boolean cashCall;
        private Integer pendingVoidCount;
        private Integer reserveKind;
        private String tag;
        private List<Integer> methods;
        private List<String> methodNames;
        private String paySummary;
        private List<PayDetailLineVO> payDetails;
        private Boolean wholeOrderPay;
        private Boolean canEditAttribution;
        private Boolean amountMasked;
        private Integer orderBatchCount;
        private List<ClosedLine> lines;
    }

    @Data
    public static class UpdateOrderAttributionReqVO {
        @jakarta.validation.constraints.NotNull(message = "订单编号不能为空")
        private Long orderId;
        private Boolean updateStaff;
        private Long staffId;
        private Boolean updateOrderedBy;
        private Long orderedBy;
        private Long batchId;
    }

    /** 1.5.0 #1：结构化支付与代金券详情行（金额单位均为整数分） */
    @Data
    public static class PayDetailLineVO {
        /** 1微信 2支付宝 3现金 4团购券 5会员卡 6签单挂账 90自定义 91门店代金券 */
        private Integer method;
        private Long payMethodId;
        private String label;
        /** 该渠道净已付（或代金券实抵/未回签单）金额，单位：分 */
        private Integer amount;
        private Integer paidAmount;
        private Integer refundedAmount;
        private Boolean voucher;
        private Boolean groupon;
        private Boolean credit;
        private Boolean memberCard;
        /** 仅 memberCard=true 有值：会员卡本金净扣、赠金净扣（分，两者之和严格等于 amount） */
        private Integer memberPrincipal;
        private Integer memberGift;
        /** 关联券码（门店代金券码或团购券码） */
        private List<String> codes;
        /** 门店代金券名称摘要 */
        private String voucherNames;
        /** v1.7.0 #1.1/#4（L3 Helium P1-8）：paymentIds 含该渠道全部关联收款 ID，changeablePaymentIds 仅含本班可改现金/自定义收款 ID */
        private List<Long> paymentIds;
        private List<Long> changeablePaymentIds;
        private Boolean changeableOffline;
        /** v1.7.0 #6：挂账记录追踪字段 */
        private Long creditTabId;
        private Integer creditTabStatus;
        private String creditStaffName;
        private Boolean creditRepaid;
    }

    @Data
    public static class ClearBatchReqVO {
        @Size(max = 500, message = "一次最多清 500 桌")
        private List<Long> tableIds;
    }

    @Data
    public static class MethodBreakdownVO {
        private Integer method;
        private Long payMethodId;
        private String label;
        private Integer paidAmount;
        private Integer refundedAmount;
        private Integer refundableAmount;
        private Boolean online;
        private Boolean countInRev;
        private Boolean groupon;
        private Boolean credit;
    }

    @Data
    public static class ClosedLine {
        private String name;
        private Integer quantity;
        private Integer amount;
        /** 1.0.9 #11：下单所选做法文案（无做法时不序列化，保持历史接口向后兼容） */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private String recipeText;
        /** 1.1.2 #4：商品自定义单位与套餐标记（零破坏历史结构） */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private String unitName;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private String skuName;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private Boolean isCombo;
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        private Boolean isGroupPkg;
    }

    private static String recipeTextOf(List<cn.iocoder.yudao.module.bar.service.BarRecipeService.RecipeSnap> snaps) {
        if (snaps == null || snaps.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (cn.iocoder.yudao.module.bar.service.BarRecipeService.RecipeSnap rs : snaps) {
            if (rs == null || rs.getOptionName() == null || rs.getOptionName().isBlank()) {
                continue;
            }
            int extra = rs.getExtraPrice() == null ? 0 : rs.getExtraPrice();
            if (extra > 0) {
                String y = (extra % 100 == 0) ? String.valueOf(extra / 100) : String.format(java.util.Locale.ROOT, "%.2f", extra / 100.0).replaceAll("0+$", "").replaceAll("\\.$", "");
                parts.add(rs.getOptionName().trim() + " +¥" + y);
            } else {
                parts.add(rs.getOptionName().trim());
            }
        }
        return String.join(" · ", parts);
    }

    /** 某个营业日的退单、赠送、退款明细，晚的在前 */
    @Data
    public static class DayLogRespVO {
        private List<AdjustLine> adjusts;
        private List<DayRefundLine> refunds;
        /**
         * 这一天的手动赠送：几份、多少钱，扣掉送了又退的（那杯算退单），跟老板工作台"赠送"那一格一样（整改 D）。
         * 送在前一天、退在这一天的是负的。按优惠送的不在里面
         */
        private Integer giftCount;
        private Integer giftAmount;
        /** 这一天按预设优惠送了几次（送了又退不减） */
        private Integer promoGiftTimes;
    }

    /** 今日订单里的一笔退款：交班单那几样，退的是团购券的再多三样。不是团购券的（或者以前没记的）这三样是空 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class DayRefundLine extends RefundLine {
        /** 团购券怎么记的：1 套餐 2 代金券 3 手填 */
        private Integer grouponType;
        /** 1 美团 2 抖音。以前记的团购券是空（平台未记） */
        private Integer grouponPlatform;
        /** 记的时候团购项目的名字。手填的是空 */
        private String grouponName;
    }

    /** 退单、赠送的预览。金额单位都是分 */
    @Data
    public static class PreviewRespVO {
        /** 做得了没有 */
        private Boolean ok;
        /** 做不了的原因（跟真做时报的那一句一样）。做得了是空 */
        private String message;
        /** 原来的应收 */
        private Integer payableBefore;
        /** 退后（送后）应收 */
        private Integer payableAfter;
        /** 这次退单算出品后退 */
        private Boolean afterMade;
        /** 几句说明：出品后退、减免降到 ¥6.80、满减封顶、满减不满 ¥300 */
        private List<String> notes;
    }

    /** 我这一班还能送多少。金额单位都是分 */
    @Data
    public static class GiftQuotaRespVO {
        /** 岗位的每班上限。空是不限（店主也是空） */
        private Integer cap;
        /** 这一班我手动送出去、还没被退掉的，按原价。预设优惠送的不算 */
        private Integer used;
        /** 还能送多少 = cap − used，不小于 0。不限是空 */
        private Integer left;
        /** 进行中那一班的营业日，形如 2026-11-29。没有进行中的班是空 */
        private String bizDate;
        /** 那一班过了第二天早上 6 点还没交（额度是这几晚合用的） */
        private Boolean overdue;
        /** 1.1.0 Batch 2：月度赠额上限/已用/剩余（分） */
        private Integer monthlyCap;
        private Integer monthlyUsed;
        private Integer monthlyLeft;
    }

    @Data
    public static class BatchRespVO {
        private Long id;
        private Long orderId;
        private String tableNo;
        private Integer batchNo;
        private String remark;
        private Integer itemCount;
        /** 这一轮的金额，单位：分 */
        private Integer amount;
        /** 0.9.11 Bug#5 这一轮已结清金额与未结金额（单位：分）及已结支付方式摘要 */
        private Integer paidAmount;
        private Integer unpaidAmount;
        private String paidMethodSummary;
        /** 1.5.0 #1：本批次结构化支付方式详情及是否随整单合付 */
        private List<PayDetailLineVO> payDetails;
        private Boolean wholeOrderPay;
        private Boolean made;
        /** 反结账时从结账页"补单"下的这一轮：补记账，直接算已出品 */
        private Boolean backfill;
        /** 6.2 客人扫码自己点的这一轮 */
        private Boolean selfOrder;
        /** 0.8.0 #9 并台来源桌号（仅被并过来的轮次有值） */
        private String mergedFromTable;
        /** 0.9.6 #4 先付后出票未结状态与超时自动取消时间 */
        private Boolean prepayPending;
        private Boolean prepayCanceled;
        private LocalDateTime prepayExpireAt;
        /** 1.4.0 #4（Helium P0-1）：整单/后结已结清标记（复台保持已结，不污染 item.paidMark） */
        private Boolean settledMark;
        /** v1.7.0 #4：本批次是否存在当班可原位改现金/自定义支付方式的收款 */
        private Boolean hasChangeableOffline;
        private List<Long> changeablePaymentIds;
        /** v1.7.0 #6：本批次关联的挂账信息（供桌台卡片渲染「撤销」按钮与状态） */
        private Long creditTabId;
        private Integer creditTabStatus;
        private String creditStaffName;
        private Integer creditTabAmount;
        private Boolean creditRepaid;
        private Long orderedBy;
        private String orderedByName;
        private LocalDateTime orderedAt;
        private List<ItemRespVO> items;
    }

    @Data
    public static class ItemRespVO {
        private Long id;
        /** 6.2 挂起（先下单、晚点再叫吧台做）、催单的时间 */
        private Boolean held;
        private LocalDateTime rushedAt;
        /** 6.2 按品分账付过了 */
        private Boolean paidMark;
        /** 0.8.0 #3 按品分账实付方式（cash / wx / ali / card / cash+wx / cash+ali / mix） */
        private String paidMethod;
        /** 6.2 跨桌赠酒：来自谁、附言。不是赠酒是空 */
        private String crossFrom;
        private String crossNote;
        /** 0 单点（含店内商品套餐父行） 1 团购套餐（这一行带钱，不算出品份数） 2 套餐里的一杯（出品用，金额 0，只画在它的套餐下面） */
        private Integer kind;
        /** 1.0.5 Batch 4B：是否店内商品套餐父行 */
        private Boolean isCombo;
        /** 1.0.5 Batch 4B：店内套餐分组与选品快照 JSON */
        private String comboSnapshot;
        /** 套餐里的一杯：属于哪一行套餐 */
        private Long parentId;
        /** 团购套餐那一行：哪个团购项目 */
        private Long grouponId;
        /** 团购套餐那一行：1 美团 2 抖音 */
        private Integer grouponPlatform;
        /** 套餐里的一杯：每份套餐里有几杯 */
        private Integer setQty;
        /** 团购套餐那一行：已经收了几张还有效的套餐券。别的行是空 */
        private Integer couponCount;
        /** 0.9.6 #17 团购套餐那一行：已核销的有效券码列表 */
        private List<String> couponCodes;
        /** 哪款酒。团购套餐那一行是 0 */
        private Long productId;
        /** 1.0.5 Batch 1：所选多规格 SKU ID 与名称 */
        private Long skuId;
        private String skuName;
        /** 1.1.2 #4：商品档案自定义单位（如 瓶/扎/份/套） */
        private String unitName;
        /** 1.1.4 #1：与基准单位（支/瓶）的换算倍率（如 1 打 = 12，默认 1） */
        private Integer unitRatio;
        /** 酒名；团购套餐那一行是套餐的名字 */
        private String productName;
        private String picUrl;
        /** 选的规格；团购套餐那一行是内容摘要（"金汤力 · 莫吉托 · 盐烤坚果"） */
        private String specText;
        /** 单价（含规格加价与做法加价），单位：分。团购套餐那一行是团购价；套餐里的杯是 0 */
        private Integer unitPrice;
        /** 1.0.5 Batch 3：下单时 SKU 原底价（分，不含做法加价） */
        private Integer origUnitPrice;
        /** 1.0.5 Batch 4A：下单时 SKU 会员价快照（分）、已生效会员价优惠（分）、会员卡限卡策略（0/1/2/3） */
        private Integer memberUnitPrice;
        private Integer memberPriceOff;
        private Integer memberPayPolicy;
        /** 1.0.5 Batch 3：每份做法加价合计（分） */
        private Integer recipeExtraUnit;
        /** 1.0.5 Batch 3：下单做法不可变快照列表 */
        private List<cn.iocoder.yudao.module.bar.service.BarRecipeService.RecipeSnap> recipeSnaps;
        /** 1.0.9 #11：下单所选做法汇总文案 */
        private String recipeText;
        /** 点了几份。套餐里的杯 = 每份几杯 × 点了几份套餐 */
        private Integer quantity;
        /** 退掉了几份 */
        private Integer voidQuantity;
        /** 退掉的里面有几份是出品后退的（整改 D）。团购套餐那一行是 0，记在下面几杯上 */
        private Integer voidMadeQuantity;
        /** 0.9.0 #2 退掉的里面原本是赠品的份数 */
        private Integer voidGiftQuantity;
        /** 送了几份 */
        private Integer giftQuantity;
        /** 金额 = 单价 × 要收钱的份数，单位：分 */
        private Integer amount;
        /** 被预设优惠（打折、满减）让掉多少，单位：分（整改 D）。不在时段、不在范围的，套餐那一行和杯都是 0 */
        private Integer promoOff;
        /** 谁点的。客人自己扫码点的是空 */
        private Long orderedBy;
        /** 1.5.0 L3+ P2-B：下单时是否计入点单业绩快照（默认 true，供前端改下单人确认卡 0 分对齐后端口径） */
        private Boolean countOrderPerf;
        /** 1.1.2 #10：促销员 userId 与姓名快照（可空） */
        private Long promoterId;
        private String promoterName;
        /** 0.6.7 开台例送的那一行（店里的规则送的）：单价 0、giftQuantity = quantity、金额 0 */
        private Boolean openGift;
        /** 0.6.7 送的来源：开台例送的那一行是"开台例送"，别的是空 */
        private String giftSource;
        /** 0.9.11 #6 1K 系统商品券核销赠送标记与券码 */
        private Boolean memberCoupon;
        private String memberCouponCode;
        /** 0.7.2 #4/#5 待审批退品信息（有值时保留原位并标「审」） */
        private Integer pendingVoidQty;
        private Long pendingVoidRequestId;
        private String pendingVoidReason;
        private String pendingVoidPart;
        private String pendingVoidByName;
        /** 0.9.0 #4/#9 待审批类型：1退品 2换品 3超额赠送 */
        private Integer pendingReqType;
        private String pendingSwapProductName;
        private Integer pendingSwapQty;
        private Integer pendingSwapDiffAmount;
        /** 0.9.0 #9 高价换品待补差状态 */
        private Boolean swapDiffPending;
        private Integer swapDiffAmount;
        private Long swapRequestId;
    }

    @Data
    public static class GiftItemsReqVO {
        @NotEmpty(message = "请先勾选要赠送的商品")
        private List<Long> itemIds;
        @NotBlank(message = "请选原因")
        @Size(max = 50, message = "原因最多 50 个字")
        private String reason;
        @Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        /** v1.7.0 #1.4：可选，结账页选人赠送时指定赠酒归属员工 userId */
        private Long giftStaffUserId;
    }

    @Data
    public static class VoidSubmitReqVO {
        @NotNull(message = "请选商品")
        private Long itemId;
        private Integer quantity;
        @NotBlank(message = "请填写或选择退品原因")
        @Size(max = 50, message = "原因最多 50 字")
        private String reason;
        private String part;
        private String requestId;
        /** 0.9.2 #6 有退款权人员确认后一步直接原路退款 */
        private Boolean autoRefund;
        /** 可选：组合支付时手动指定各支付流水的退款金额（分） */
        private List<RefundSplitVO> refundSplits;
        /** 1.0.5 Batch 2 (7A)：有管理权直退已出品商品时是否回补数量估清（默认 false） */
        private Boolean restoreSoldout;
    }

    @Data
    public static class RefundSplitVO {
        @NotNull(message = "请选原收款流水")
        private Long paymentId;
        @NotNull(message = "请填退款金额")
        @Min(value = 1, message = "退款金额须大于 0")
        private Integer amount;
    }

    @Data
    public static class VoidSubmitRespVO {
        /** voided_refunded 直接退并退款 | voided 直接已退 | pending 待审批(审) */
        private String mode;
        private Long requestId;
        private Integer refundedAmount;
    }

    @Data
    public static class VoidApproveReqVO {
        @NotNull(message = "请选审批单")
        private Long requestId;
        @NotNull(message = "请选通过或驳回")
        private Boolean approve;
        @Size(max = 100, message = "备注最多 100 字")
        private String note;
        /** 1.0.5 Batch 2 (7A)：审批通过已出品退单时是否回补数量估清（默认 false，需管理权） */
        private Boolean restoreSoldout;
    }

    @Data
    public static class GrouponScanReqVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotBlank(message = "请输入团购核销码")
        private String code;
        private Long grouponId;
        /** 0.9.6 #16 可选：指定抵扣本单已点待核销的团购套餐明细编号（不重复下单） */
        private Long targetItemId;
        /** 1.0.13 #10 可选：多张系统商品券批量单事务核销 */
        private List<String> codes;
        /** 1.0.13 #6 可选：系统商品券含可选店内套餐时的换品选择 */
        private List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.ItemComboPickReq> itemPicks;
        /** 1.1.3 #12 可选：系统商品券含单品自选组时的选品选择 */
        private List<cn.iocoder.yudao.module.bar.service.BarMemberCouponService.GroupPickReq> groupPicks;
        /** 1.0.13 #6 可选：美团/抖音团购套餐含任选组时的换品选择 */
        private List<BarOrderService.Pick> picks;
        private String requestId;
    }

    @Data
    public static class GrouponScanRespVO {
        private Long itemId;
        private Long grouponId;
        private String grouponName;
        private Integer price;
        private Integer platform;
        /** groupon（美团/抖音团购） | member_coupon（系统赠送商品券） */
        private String kind;
    }

    @Data
    public static class ReopenCandidateVO {
        private Long orderId;
        private String orderNo5;
        private String tableNo;
        /** 1.0.1 PM-Bug#3 + Helium P2-#5：原拼台序号、是否归回同组及精确落位预告 */
        private Integer subNo;
        private Boolean sameSitGroup;
        private String previewTableNo;
        private Integer previewSubNo;
        private LocalDateTime openedAt;
        private LocalDateTime closedAt;
        private String staffName;
        private String customerName;
        private String customerTail;
        private Integer guests;
        private Integer amount;
        private Integer payAmount;
        /** 1.4.0 #20（K3）：未回款签单额与挂账人（供复台二次确认提示） */
        private Integer creditAmount;
        private Boolean hasUnpaidCredit;
        private String creditSigner;
        private String remark;
        private List<String> itemsSummary;
    }

    @Data
    public static class ReopenTableReqVO {
        @NotNull(message = "请选要复台的账单")
        private Long orderId;
        private Long tableId;
    }

    @Data
    public static class ReopenTableRespVO {
        private Long orderId;
        private Long tableId;
        private String tableNo;
        private Boolean spawnedTemp;
    }

}
