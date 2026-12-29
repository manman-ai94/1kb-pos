package cn.iocoder.yudao.module.bar.controller.admin.order;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarOrderService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import cn.iocoder.yudao.module.bar.service.BarVoidApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "酒吧 - 统一管理审批中心（退品 / 换品 / 超额赠送 / 审核记录）")
@RestController
@RequestMapping("/bar/approval")
@Validated
@BarRetryOnDeadlock
public class BarApprovalController {

    @Resource
    private BarVoidApprovalService approvalService;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarWineService wineService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarModuleService moduleService;

    @GetMapping("/summary")
    @Operation(summary = "0.9.0 #4 / 1.0.2 #5 待审批角标计数（总数 + 退品/换品/超额赠送/存酒入库）")
    public CommonResult<SummaryRespVO> summary() {
        BarVoidApprovalService.PendingSummary s = approvalService.pendingSummary();
        boolean wineEverOn = moduleService.everOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE);
        boolean wineNowOn = moduleService.isOn(cn.iocoder.yudao.module.bar.enums.BarModules.WINE);
        int wineCnt = wineEverOn ? wineService.pendingAuditCount() : 0;
        SummaryRespVO vo = new SummaryRespVO();
        vo.setTotal(s.total() + wineCnt);
        vo.setVoidCount(s.voidCount());
        vo.setSwapCount(s.swapCount());
        vo.setOverGiftCount(s.overGiftCount());
        vo.setWineCount(wineCnt);
        vo.setWineAuditRequired(wineEverOn && wineService.isAuditRequired());
        vo.setCanAuditWine(wineEverOn && wineService.canAuditWine());
        // 1.0.4 #3 (2A)：存酒入库审核权限已下沉至「员工与岗位」，管理审批页不再展示开关
        vo.setCanToggleWineAudit(false);
        return success(vo);
    }

    @GetMapping("/list")
    @Operation(summary = "0.9.0 #4 / 1.0.2 #5 审批列表：tab=pending（reqType=1/2/3/4）或 tab=history（审核记录含存酒）")
    public CommonResult<List<ApprovalRespVO>> list(
            @RequestParam(value = "tab", defaultValue = "pending") String tab,
            @RequestParam(value = "reqType", required = false) Integer reqType) {
        Map<Long, String> names = new HashMap<>();
        if ("pending".equals(tab) && Integer.valueOf(BarVoidRequestDO.TYPE_WINE_IN).equals(reqType)) {
            return success(wineService.pendingAuditWines().stream().map(w -> toWineApprovalVO(w, names)).toList());
        }
        List<BarVoidRequestDO> rows = approvalService.listApprovals(tab, reqType);
        List<ApprovalRespVO> out = new ArrayList<>();
        if (!rows.isEmpty()) {
            Set<Long> orderIds = rows.stream().map(BarVoidRequestDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
            Set<Long> itemIds = rows.stream().map(BarVoidRequestDO::getItemId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarOrderDO> orders = orderIds.isEmpty() ? Map.of()
                    : orderMapper.selectBatchIds(orderIds).stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
            Map<Long, BarOrderItemDO> items = itemIds.isEmpty() ? Map.of()
                    : itemMapper.selectBatchIds(itemIds).stream().collect(Collectors.toMap(BarOrderItemDO::getId, i -> i, (a, b) -> a));
            for (BarVoidRequestDO r : rows) {
                ApprovalRespVO vo = new ApprovalRespVO();
                vo.setId(r.getId());
                vo.setOrderId(r.getOrderId());
                BarOrderDO o = orders.get(r.getOrderId());
                vo.setTableNo(o != null ? o.getTableNo() : "");
                vo.setOrderNo(o != null && o.getId() != null ? String.format("%05d", o.getId() % 100000) : "");
                int rt = BarVoidRequestDO.typeOf(r.getReqType());
                vo.setReqType(rt);
                vo.setItemId(r.getItemId());
                vo.setQuantity(r.getQuantity());
                vo.setPart(r.getPart());
                vo.setReason(r.getReason());
                vo.setStatus(r.getStatus());
                vo.setApplicantId(r.getApplicantId());
                vo.setApplicantName(userName(r.getApplicantId(), names));
                vo.setAppliedAt(r.getAppliedAt());
                vo.setReviewerId(r.getReviewerId());
                vo.setReviewerName(r.getReviewerId() == null ? null : userName(r.getReviewerId(), names));
                vo.setReviewedAt(r.getReviewedAt());
                vo.setReviewNote(r.getReviewNote());

                BarOrderItemDO it = r.getItemId() == null ? null : items.get(r.getItemId());
                if (it != null) {
                    vo.setItemName(it.getProductName());
                    vo.setItemUnitPrice(it.getUnitPrice());
                    vo.setItemAmount((it.getUnitPrice() == null ? 0 : it.getUnitPrice()) * (r.getQuantity() == null ? 1 : r.getQuantity()));
                    vo.setPaidMark(Boolean.TRUE.equals(it.getPaidMark()));
                    vo.setIsGroupPkg(BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET);
                }
                if (rt == BarVoidRequestDO.TYPE_SWAP) {
                    vo.setSwapProductId(r.getSwapProductId());
                    vo.setSwapProductName(r.getSwapProductName());
                    vo.setSwapUnitPrice(r.getSwapUnitPrice());
                    vo.setSwapQuantity(r.getSwapQuantity());
                    vo.setSwapDiffAmount(r.getSwapDiffAmount());
                    vo.setSwapNewItemId(r.getSwapNewItemId());
                    BarVoidApprovalService.SwapPayload sp = BarVoidApprovalService.parseSwapPayload(r);
                    if (sp != null) {
                        vo.setSwapOldItems(sp.getOldItems());
                        vo.setSwapNewItems(sp.getNewItems());
                        if (sp.getOldTotal() != null) {
                            vo.setItemAmount(sp.getOldTotal());
                        }
                        if (sp.getOldItems() != null && sp.getOldItems().size() > 1) {
                            vo.setItemName(sp.getOldItems().stream()
                                    .map(x -> x.getProductName() + "×" + x.getQuantity())
                                    .collect(Collectors.joining("、")));
                        }
                    }
                } else if (rt == BarVoidRequestDO.TYPE_OVER_GIFT) {
                    vo.setOverGiftAmount(r.getOverGiftAmount());
                    if (r.getExtraJson() != null && !r.getExtraJson().isBlank()) {
                        try {
                            BarVoidApprovalService.OverGiftPayload p = JSONUtil.toBean(r.getExtraJson(), BarVoidApprovalService.OverGiftPayload.class);
                            vo.setOverGiftSummary(p.getSummary());
                        } catch (Exception ignored) {}
                    }
                    if (vo.getItemName() == null) {
                        vo.setItemName(vo.getOverGiftSummary() != null ? vo.getOverGiftSummary() : "超额赠送申请");
                    }
                }
                out.add(vo);
            }
        }
        if ("history".equals(tab) && (reqType == null || Integer.valueOf(BarVoidRequestDO.TYPE_WINE_IN).equals(reqType))) {
            wineService.historyAuditWines().forEach(w -> out.add(toWineApprovalVO(w, names)));
            out.sort(Comparator.comparing(ApprovalRespVO::getReviewedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(ApprovalRespVO::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        } else if ("pending".equals(tab) && reqType == null) {
            wineService.pendingAuditWines().forEach(w -> out.add(toWineApprovalVO(w, names)));
            out.sort(Comparator.comparing(ApprovalRespVO::getAppliedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(ApprovalRespVO::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        }
        return success(out);
    }

    private ApprovalRespVO toWineApprovalVO(cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO w, Map<Long, String> names) {
        ApprovalRespVO vo = new ApprovalRespVO();
        vo.setId(w.getId());
        vo.setOrderId(w.getOrderId());
        vo.setTableNo(w.getTableNo() != null && !w.getTableNo().isBlank() ? w.getTableNo() : "吧台存酒");
        vo.setReqType(BarVoidRequestDO.TYPE_WINE_IN);
        vo.setItemName(cn.iocoder.yudao.module.bar.service.BarWineService.nameOf(w));
        vo.setQuantity(1);
        vo.setReason(w.getLocker() != null && !w.getLocker().isBlank() ? "拟放格口 " + w.getLocker() : "待分配酒柜格口");
        // 统一前端状态码：0 待审 1 已通过 2 已驳回
        vo.setStatus(Objects.equals(w.getStatus(), cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO.STATUS_PENDING_AUDIT)
                ? BarVoidRequestDO.STATUS_PENDING
                : (Objects.equals(w.getStatus(), cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO.STATUS_REJECTED)
                ? BarVoidRequestDO.STATUS_REJECTED : BarVoidRequestDO.STATUS_APPROVED));
        vo.setApplicantId(w.getStoredBy());
        vo.setApplicantName(userName(w.getStoredBy(), names));
        vo.setAppliedAt(w.getStoredAt());
        vo.setReviewerId(w.getReviewerId());
        vo.setReviewerName(w.getReviewerId() == null ? null : userName(w.getReviewerId(), names));
        vo.setReviewedAt(w.getReviewedAt());
        vo.setReviewNote(w.getAuditNote());
        vo.setWineCustomerName(w.getCustomerName());
        vo.setWinePhoneTail(cn.iocoder.yudao.module.bar.service.BarWineService.tailOf(w.getCustomerPhone()));
        vo.setWineRemain(w.getRemain());
        vo.setWineRemainText(cn.iocoder.yudao.module.bar.service.BarWineService.remainText(w.getRemain() == null ? 100 : w.getRemain()));
        vo.setWineLocker(w.getLocker());
        vo.setWineExpireAt(w.getExpireAt() == null ? null : w.getExpireAt().toString());
        vo.setWinePhotoUrl(w.getPhotoUrl());
        return vo;
    }

    @PostMapping("/swap-submit")
    @Operation(summary = "0.9.0 #9 / 0.9.6 #7 提交已付款商品换品审批（支持 1 换多 / 多换多，新总价<原总价直接拦截）")
    public CommonResult<SubmitRespVO> submitSwap(@Valid @RequestBody SwapSubmitReqVO reqVO) {
        List<Long> oldIds = (reqVO.getItemIds() != null && !reqVO.getItemIds().isEmpty())
                ? reqVO.getItemIds()
                : (reqVO.getItemId() == null ? List.of() : List.of(reqVO.getItemId()));
        List<BarVoidApprovalService.SwapTarget> targets = (reqVO.getNewItems() != null && !reqVO.getNewItems().isEmpty())
                ? reqVO.getNewItems().stream()
                    .map(x -> new BarVoidApprovalService.SwapTarget(x.getProductId(), x.getQuantity()))
                    .toList()
                : (reqVO.getNewProductId() == null ? List.of()
                    : List.of(new BarVoidApprovalService.SwapTarget(reqVO.getNewProductId(), reqVO.getNewQuantity())));
        BarVoidApprovalService.SubmitResult r = approvalService.submitSwap(oldIds, targets, reqVO.getReason());
        return success(new SubmitRespVO(r.mode(), r.requestId()));
    }

    @PostMapping("/over-gift-submit")
    @Operation(summary = "0.9.0 #4 提交超额赠送审批（支持已有商品改赠或赠送点单新选）")
    public CommonResult<SubmitRespVO> submitOverGift(@Valid @RequestBody OverGiftSubmitReqVO reqVO) {
        List<BarOrderService.PlaceItem> placeItems = reqVO.getItems() == null ? null
                : BeanUtils.toBean(reqVO.getItems(), BarOrderService.PlaceItem.class);
        BarVoidApprovalService.SubmitResult r = approvalService.submitOverGift(
                reqVO.getOrderId(), reqVO.getItemIds(), placeItems, reqVO.getReason());
        return success(new SubmitRespVO(r.mode(), r.requestId()));
    }

    @PostMapping("/review")
    @Operation(summary = "0.9.0 #4 / 1.0.2 #5 统一审核通过或驳回（退品/换品/超额赠送/存酒入库通用）")
    public CommonResult<Boolean> review(@Valid @RequestBody ReviewReqVO reqVO) {
        if (Integer.valueOf(BarVoidRequestDO.TYPE_WINE_IN).equals(reqVO.getReqType())) {
            wineService.reviewStoreAudit(reqVO.getRequestId(), Boolean.TRUE.equals(reqVO.getApprove()), reqVO.getNote());
            return success(true);
        }
        approvalService.review(reqVO.getRequestId(), Boolean.TRUE.equals(reqVO.getApprove()), reqVO.getNote(), reqVO.getRestoreSoldout());
        return success(true);
    }

    @PostMapping("/cancel-swap-diff")
    @Operation(summary = "0.9.0 #9 取消高价换品待补差，恢复原已付款商品")
    public CommonResult<Boolean> cancelSwapDiff(@Valid @RequestBody CancelSwapReqVO reqVO) {
        approvalService.cancelSwapDiff(reqVO.getItemId());
        return success(true);
    }

    private String userName(Long userId, Map<Long, String> cache) {
        if (userId == null) return "";
        return cache.computeIfAbsent(userId, staffNameService::getNickname);
    }

    @Data
    public static class SummaryRespVO {
        private int total;
        private int voidCount;
        private int swapCount;
        private int overGiftCount;
        /** 1.0.2 #5 存酒入库待审核数 */
        private int wineCount;
        private Boolean wineAuditRequired;
        private Boolean canAuditWine;
        /** 1.0.2 P2-#4 仅当存酒模块当前开启且具备管理权时展示审核开关，停用模块时只允许清零历史待审单 */
        private Boolean canToggleWineAudit;
    }

    @Data
    public static class SubmitRespVO {
        private final String mode;
        private final Long requestId;
    }

    @Data
    public static class SwapTargetVO {
        @NotNull(message = "请选要换购的新商品")
        private Long productId;
        @Min(value = 1, message = "数量至少为 1")
        @Max(value = BarOrderService.MAX_ITEM_QUANTITY, message = "数量最多 99999")
        private Integer quantity = 1;
    }

    @Data
    public static class SwapSubmitReqVO {
        /** 兼容旧单品换品入参 */
        private Long itemId;
        /** 0.9.6 #7 多原品换品：选中 1 件或多件原已付商品编号 */
        private List<Long> itemIds;
        /** 兼容旧单品换品入参 */
        private Long newProductId;
        @Min(value = 1, message = "数量至少为 1")
        @Max(value = BarOrderService.MAX_ITEM_QUANTITY, message = "数量最多 99999")
        private Integer newQuantity = 1;
        /** 0.9.6 #7 多新品换品：目标新商品及数量列表 */
        @Valid
        private List<SwapTargetVO> newItems;
        @NotBlank(message = "请填写或选择换品原因")
        @Size(max = 50, message = "原因最多 50 字")
        private String reason;
    }

    @Data
    public static class OverGiftSubmitReqVO {
        @NotNull(message = "请传订单编号")
        private Long orderId;
        private List<Long> itemIds;
        private List<BarOrderController.PlaceItemVO> items;
        @NotBlank(message = "请填写超额赠送原因")
        @Size(max = 50, message = "原因最多 50 字")
        private String reason;
    }

    @Data
    public static class ReviewReqVO {
        @NotNull(message = "请传审批单编号")
        private Long requestId;
        /** 1.0.2 #5 审批类型：4=存酒入库审核（挂 bar_wine 防跨表 ID 冲突），其余走 bar_void_request */
        private Integer reqType;
        @NotNull(message = "请指明通过或驳回")
        private Boolean approve;
        @Size(max = 100, message = "审核备注最多 100 字")
        private String note;
        /** 1.0.5 Batch 2 (7A)：退品审批通过时是否回补数量估清（已出品默认不回补，店长勾选才补） */
        private Boolean restoreSoldout;
    }

    @Data
    public static class CancelSwapReqVO {
        @NotNull(message = "请传待补差商品明细编号")
        private Long itemId;
    }

    @Data
    public static class ApprovalRespVO {
        private Long id;
        private Long orderId;
        private String tableNo;
        private String orderNo;
        private Integer reqType;
        private Long itemId;
        private String itemName;
        private Integer itemUnitPrice;
        private Integer itemAmount;
        private Integer quantity;
        private String part;
        private Boolean paidMark;
        private Boolean isGroupPkg;
        private String reason;
        private Integer status;
        private Long applicantId;
        private String applicantName;
        private LocalDateTime appliedAt;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String reviewNote;
        private Long swapProductId;
        private String swapProductName;
        private Integer swapUnitPrice;
        private Integer swapQuantity;
        private Integer swapDiffAmount;
        private Long swapNewItemId;
        private List<BarVoidApprovalService.SwapOldEntry> swapOldItems;
        private List<BarVoidApprovalService.SwapNewEntry> swapNewItems;
        private Integer overGiftAmount;
        private String overGiftSummary;
        /** 1.0.2 #5 存酒入库审核扩展字段（守 P0-4 绝不下发完整手机号，只给尾号） */
        private String wineCustomerName;
        private String winePhoneTail;
        private Integer wineRemain;
        private String wineRemainText;
        private String wineLocker;
        private String wineExpireAt;
        private String winePhotoUrl;
    }

}
