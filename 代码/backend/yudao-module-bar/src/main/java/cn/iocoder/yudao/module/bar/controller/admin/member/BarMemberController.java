package cn.iocoder.yudao.module.bar.controller.admin.member;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarMemberCouponService;
import cn.iocoder.yudao.module.bar.service.BarMemberPresetService;
import cn.iocoder.yudao.module.bar.service.BarMemberService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPayService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSmsCodeService;
import cn.iocoder.yudao.module.bar.service.BarStaffNameService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 会员储值（0.6.0，增值模块 member）。规矩见 BarMemberService。
 * 每个接口第一行查模块；看卡、建卡、充值、撤回、扣卡都要"经手现金和挂账"。金额单位都是分。
 * 带死锁重做：每个写接口只调一次服务、一个事务做完。
 */
@Tag(name = "酒吧 - 会员储值")
@RestController
@RequestMapping("/bar/member")
public class BarMemberController {

    @Resource
    private BarMemberService memberService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarMemberPresetService presetService;
    @Resource
    private BarMemberCouponService couponService;
    @Resource
    private BarSmsCodeService smsCodeService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarOrderService orderService;

    @GetMapping("/find")
    @Operation(summary = "按手机号找会员卡。没有回空。0.9.5 #8 也可以只带 orderId：用这张单开台/预订登记的 11 位手机号找（前端拿不到完整号码时用）")
    public CommonResult<CardVO> find(@RequestParam(value = "phone", required = false) String phone,
                                     @RequestParam(value = "orderId", required = false) Long orderId) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员卡");
        String p = phone == null ? "" : phone.trim();
        if (p.isEmpty() && orderId != null) {
            // 单是按门店查的（别的店的单查不到）；只认登记的完整 11 位号，只留 4 位尾号的不查（尾号会撞人，不能拿来扣卡）
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO order = orderService.getOrder(orderId);
            String rp = order == null || order.getReservePhone() == null ? "" : order.getReservePhone().trim();
            if (!rp.matches("1\\d{10}")) {
                return success(null);
            }
            p = rp;
        }
        return success(toVO(memberService.find(p)));
    }

    @GetMapping("/list")
    @Operation(summary = "会员卡列表：q 是手机号、尾号或称呼的一部分，不填是全部；最近动过的在前，最多 200 张")
    public CommonResult<List<CardVO>> list(@RequestParam(value = "q", required = false) String q) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员卡");
        return success(memberService.list(q).stream().map(BarMemberController::toVO).toList());
    }

    @GetMapping("/txns")
    @Operation(summary = "一张卡的流水，新的在前，最多 200 条")
    public CommonResult<List<TxnVO>> txns(@RequestParam("cardId") Long cardId) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员卡");
        Map<Long, String> names = new HashMap<>();
        return success(memberService.txns(cardId).stream().map(t -> {
            TxnVO vo = new TxnVO();
            vo.setId(t.getId());
            vo.setType(t.getType());
            vo.setPrincipalDelta(t.getPrincipalDelta());
            vo.setGiftDelta(t.getGiftDelta());
            vo.setPayMethod(t.getPayMethod());
            vo.setOrderId(t.getOrderId());
            vo.setUndone(Boolean.TRUE.equals(t.getUndone()));
            vo.setUndoStatus(t.getUndoStatus() == null ? (Boolean.TRUE.equals(t.getUndone()) ? 2 : 0) : t.getUndoStatus());
            vo.setOperatedAt(t.getOperatedAt());
            vo.setNote(t.getNote());
            vo.setWho(t.getOperatorId() == null ? null : names.computeIfAbsent(t.getOperatorId(), staffNameService::getNickname));
            vo.setStaffId(t.getStaffId());
            vo.setStaffName(t.getStaffId() == null ? null : names.computeIfAbsent(t.getStaffId(), staffNameService::getNickname));
            vo.setTableNo(t.getTableNo());
            return vo;
        }).toList());
    }

    @PostMapping("/topup")
    @Operation(summary = "充值（没有卡就建卡）。回这一笔流水的编号。充值不算酒水实收；现金的算进这一班的应有现金。"
            + "0.6.4：本金算业绩归属员工（staffId，不传是自己）的业绩和提成；桌台内充卡带 tableNo")
    public CommonResult<Long> topup(@Valid @RequestBody TopupVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("会员充值");
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> memberService.topup(reqVO.getPhone(), reqVO.getName(), reqVO.getPrincipal(), reqVO.getGift(), reqVO.getPayMethod(),
                        reqVO.getStaffId(), reqVO.getTableNo(), BarOrderController.requestId(reqVO.getRequestId()))));
    }

    @PostMapping("/topup-channel-create")
    @Operation(summary = "1.0.0 Batch 2（4C）：通过真实支付通道发起扫码会员储值下单（biz_scene=2，到账后自动入卡并计入免单达标流水）")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarPayChannelService.OrderResult> topupChannelCreate(@Valid @RequestBody TopupVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("会员充值");
        return success(memberService.topupChannelCreate(reqVO.getPhone(), reqVO.getName(), reqVO.getPrincipal(), reqVO.getGift(),
                reqVO.getPayMethod(), reqVO.getStaffId(), reqVO.getTableNo(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/topup-undo")
    @Operation(summary = "撤回一笔充值：卡里的本金、赠送都还够这一笔的数才撤得了。要有退款权限；记进风控日志（3A：老会员余额保护期允许退卡）")
    public CommonResult<Long> topupUndo(@Valid @RequestBody UndoVO reqVO) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("撤回充值");
        // 撤回充值是把收进来的钱退出去：跟退款一个权限（岗位上没开"退款"的收银员撤不了），撤了的记进风控日志
        permService.requireRefund();
        return success(memberService.undoTopup(reqVO.getTxnId(), reqVO.getReason(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @GetMapping("/today-topups")
    @Operation(summary = "0.7.1 #15 本营业日有效充值单（可按桌号筛选），未开会员模块回空表")
    public CommonResult<List<TableTopupVO>> todayTopups(@RequestParam(value = "tableNo", required = false) String tableNo) {
        if (!moduleService.isOn(BarModules.MEMBER)) {
            return success(List.of());
        }
        List<BarMemberTxnDO> list = memberService.todayTopups(tableNo);
        if (list.isEmpty()) {
            return success(List.of());
        }
        java.util.Set<Long> cardIds = list.stream().map(BarMemberTxnDO::getCardId).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        Map<Long, BarMemberCardDO> cards = memberService.cardsByIds(cardIds);
        Map<Long, String> names = new HashMap<>();
        boolean owner = permService.current().isOwner();
        return success(list.stream().map(t -> {
            TableTopupVO vo = new TableTopupVO();
            vo.setId(t.getId());
            vo.setCardId(t.getCardId());
            BarMemberCardDO card = cards.get(t.getCardId());
            // P0-4：非店主严禁下发完整 11 位手机号，仅回尾号
            vo.setPhone(owner && card != null ? card.getPhone() : null);
            vo.setPhoneTail(card == null ? null : card.getPhoneTail());
            vo.setCardName(card == null ? null : card.getName());
            vo.setPrincipalDelta(t.getPrincipalDelta());
            vo.setGiftDelta(t.getGiftDelta());
            vo.setPayMethod(t.getPayMethod());
            vo.setStaffId(t.getStaffId());
            Long whoId = t.getStaffId() != null ? t.getStaffId() : t.getOperatorId();
            vo.setStaffName(whoId == null ? null : names.computeIfAbsent(whoId, staffNameService::getNickname));
            vo.setTableNo(t.getTableNo());
            vo.setOperatedAt(t.getOperatedAt());
            vo.setUndone(Boolean.TRUE.equals(t.getUndone()));
            vo.setUndoStatus(t.getUndoStatus() == null ? (Boolean.TRUE.equals(t.getUndone()) ? 2 : 0) : t.getUndoStatus());
            return vo;
        }).toList());
    }

    @PostMapping("/sms-send")
    @Operation(summary = "0.7.1 发送 6 位验证码（会员扣卡/取酒通用，体验期回测试码）")
    public CommonResult<SmsSendRespVO> smsSend(@Valid @RequestBody SmsSendReqVO reqVO) {
        BarSmsCodeService.SendResult r = smsCodeService.send(reqVO.getScene(), reqVO.getPhone());
        SmsSendRespVO vo = new SmsSendRespVO();
        vo.setExpiresIn(r.expiresIn());
        vo.setMockCode(r.mockCode());
        return success(vo);
    }

    @PostMapping("/sms-verify")
    @Operation(summary = "0.7.1 校验 6 位验证码")
    public CommonResult<Boolean> smsVerify(@Valid @RequestBody SmsVerifyReqVO reqVO) {
        smsCodeService.verify(reqVO.getScene(), reqVO.getPhone(), reqVO.getCode());
        return success(true);
    }

    @PostMapping("/pay")
    @Operation(summary = "扣卡结账：从会员卡里收这张单单点部分的钱（最多收到还差的数），记成一笔方式 5 的收款。回这笔收款的编号（3A：余额保护期照常可扣卡）")
    public CommonResult<Long> pay(@Valid @RequestBody PayVO reqVO) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("会员卡扣款");
        // P1-5：生产环境（!mockEnabled）或显式 requireSms=true 时强制校验 6 位短信验证码，且放到 payMember 幂等检查之后，避免弱网重试误报验证码失效
        boolean needSms = !smsCodeService.isMockEnabled()
                || Boolean.TRUE.equals(reqVO.getRequireSms())
                || (reqVO.getSmsCode() != null && !reqVO.getSmsCode().isBlank());
        Runnable verifyHook = !needSms ? null : () -> {
            BarMemberCardDO card = memberService.get(reqVO.getCardId());
            if (card != null && card.getPhone() != null && !card.getPhone().isBlank()) {
                smsCodeService.verify("member_pay", card.getPhone(), reqVO.getSmsCode());
            }
        };
        if (reqVO.getItemIds() != null && !reqVO.getItemIds().isEmpty()) {
            return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                    () -> payService.payMemberItems(reqVO.getOrderId(), reqVO.getCardId(), reqVO.getAmount(),
                            reqVO.getItemIds(), BarOrderController.requestId(reqVO.getRequestId()), verifyHook)));
        }
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> payService.payMember(reqVO.getOrderId(), reqVO.getCardId(), reqVO.getAmount(),
                        Boolean.TRUE.equals(reqVO.getClearTable()), BarOrderController.requestId(reqVO.getRequestId()), verifyHook)));
    }

    @PostMapping("/apply-price")
    @Operation(summary = "1.0.5 Batch 4A（3A 结账动态会员价）：绑定或取消绑定会员卡启用动态会员价（cardId 传空取消；不打折做法加价，与预设优惠取更低不叠加）")
    public CommonResult<BarPayService.Quote> applyPrice(@Valid @RequestBody ApplyPriceVO reqVO) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("启用会员价");
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> payService.applyMemberPrice(reqVO.getOrderId(), reqVO.getCardId())));
    }

    @GetMapping("/pay-preview")
    @Operation(summary = "1.0.5 Batch 4A（3A + 4A 会员卡结账预览）：返回 4 桶上限、卡余额下的最大可刷额、默认先本后赠拆分及会员价省额")
    public CommonResult<BarPayService.MemberPayPreview> payPreview(
            @RequestParam("orderId") Long orderId,
            @RequestParam(value = "cardId", required = false) Long cardId,
            @RequestParam(value = "itemIds", required = false) List<Long> itemIds) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("会员卡扣款");
        return success(payService.previewMemberPay(orderId, cardId, itemIds));
    }

    // ========== 0.6.6 充卡快捷档位（只是充值面板上的快捷按钮，不改充值怎么算钱；规矩见 BarMemberPresetService） ==========

    @GetMapping("/presets")
    @Operation(summary = "充卡快捷档位，按本金从小到大（0.9.2 #3 含每档附赠的系统商品券）。能经手现金的人能看")
    public CommonResult<List<PresetVO>> presets() {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("看会员卡");
        return success(presetService.list().stream().map(p -> {
            PresetVO vo = new PresetVO();
            vo.setPrincipal(p.principal());
            vo.setGift(p.gift());
            vo.setTag(p.tag() == null ? "" : p.tag());
            vo.setGiftCoupons(p.giftCoupons() == null ? List.of() : p.giftCoupons().stream().map(c -> {
                CouponDefVO cv = new CouponDefVO();
                cv.setProductId(c.productId());
                cv.setProductName(c.productName());
                cv.setQuantity(c.quantity());
                cv.setValidDays(c.validDays());
                return cv;
            }).toList());
            return vo;
        }).toList());
    }

    @PostMapping("/presets-save")
    @Operation(summary = "保存充卡快捷档位：整表替换，1 到 6 档，本金不重复，支持每档配赠送商品券。只有店主能改")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> presetsSave(@Valid @RequestBody PresetSaveVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        presetService.save(reqVO.getPresets().stream()
                .map(p -> {
                    List<BarMemberPresetService.CouponDef> defs = p == null || p.getGiftCoupons() == null ? List.of()
                            : p.getGiftCoupons().stream()
                            .filter(c -> c != null && c.getProductId() != null && c.getQuantity() != null && c.getQuantity() > 0)
                            .map(c -> new BarMemberPresetService.CouponDef(
                                    c.getProductId(),
                                    c.getProductName(),
                                    c.getQuantity(),
                                    c.getValidDays() == null ? 0 : c.getValidDays()))
                            .toList();
                    return new BarMemberPresetService.Preset(
                            p == null || p.getPrincipal() == null ? -1 : p.getPrincipal(),
                            p == null || p.getGift() == null ? -1 : p.getGift(),
                            p == null ? null : p.getTag(),
                            defs);
                })
                .toList());
        return success(true);
    }

    @GetMapping("/coupons")
    @Operation(summary = "0.9.2 #4 按完整 11 位手机号查询会员名下可用系统商品券（需收银权限，供桌台「验券」弹窗一键核销）")
    public CommonResult<List<MemberCouponVO>> coupons(
            @RequestParam("phone") String phone,
            @RequestParam(value = "all", required = false) Boolean all) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("查会员商品券");
        return success(couponService.listByPhone(phone, !Boolean.TRUE.equals(all)).stream().map(c -> {
            MemberCouponVO vo = new MemberCouponVO();
            vo.setId(c.getId());
            vo.setTopupTxnId(c.getTopupTxnId());
            vo.setPhoneTail(c.getPhone() != null && c.getPhone().length() >= 4 ? c.getPhone().substring(c.getPhone().length() - 4) : "");
            vo.setCode(c.getCode());
            vo.setProductId(c.getProductId());
            vo.setProductName(c.getProductName());
            vo.setQuantity(c.getQuantity());
            vo.setStatus(c.getStatus());
            vo.setExpireDate(c.getExpireDate());
            return vo;
        }).toList());
    }

    private static CardVO toVO(BarMemberCardDO c) {
        if (c == null) {
            return null;
        }
        CardVO vo = new CardVO();
        vo.setId(c.getId());
        vo.setPhone(c.getPhone());
        vo.setPhoneTail(c.getPhoneTail());
        vo.setName(c.getName());
        vo.setPrincipalBalance(c.getPrincipalBalance());
        vo.setGiftBalance(c.getGiftBalance());
        vo.setBalance(c.getPrincipalBalance() + c.getGiftBalance());
        vo.setTotalTopup(c.getTotalTopup());
        vo.setTotalSpend(c.getTotalSpend());
        vo.setStatus(c.getStatus());
        return vo;
    }

    @Data
    public static class CardVO {
        private Long id;
        private String phone;
        private String phoneTail;
        private String name;
        private Integer principalBalance;
        private Integer giftBalance;
        /** 本金加赠送 */
        private Integer balance;
        private Integer totalTopup;
        private Integer totalSpend;
        private Integer status;
    }

    @Data
    public static class TxnVO {
        private Long id;
        /** 1 充值 2 消费扣卡 3 退款退回卡里 4 充值撤回 */
        private Integer type;
        private Integer principalDelta;
        private Integer giftDelta;
        private Integer payMethod;
        private Long orderId;
        private Boolean undone;
        /** 0 正常 1 通道原路退款中 2 已撤销 */
        private Integer undoStatus;
        private LocalDateTime operatedAt;
        private String note;
        private String who;
        /** 0.6.4 充值、撤回：业绩归属员工和他的名字；在哪一桌充的（无桌散充是空） */
        private Long staffId;
        private String staffName;
        private String tableNo;
    }

    @Data
    public static class TopupVO {
        private String phone;
        private String name;
        /** 本金，分 */
        @NotNull(message = "请填充值金额")
        private Integer principal;
        /** 赠送，分。不填是 0 */
        private Integer gift;
        /** 1 微信 2 支付宝 3 现金 */
        @NotNull(message = "请选怎么收的钱")
        private Integer payMethod;
        /** 0.6.4 业绩归属员工：充值的本金算他的业绩和提成。不传就是现在登录的这个人；要是这家店的员工 */
        private Long staffId;
        /** 0.6.4 在哪一桌充的（桌台内充卡带桌号）。不传就是无桌散充 */
        private String tableNo;
        private String requestId;
    }

    @Data
    public static class CouponDefVO {
        private Long productId;
        private String productName;
        private Integer quantity;
        private Integer validDays;
    }

    @Data
    public static class MemberCouponVO {
        private Long id;
        private Long topupTxnId;
        private String phoneTail;
        private String code;
        private Long productId;
        private String productName;
        private Integer quantity;
        private Integer status;
        private java.time.LocalDate expireDate;
    }

    /** 一档：本金、赠送，单位：分 */
    @Data
    public static class PresetVO {
        private Integer principal;
        private Integer gift;
        /** 0.6.7 短标，最多 6 个字。读：没有是空串；存：可不传 */
        private String tag;
        /** 0.9.2 #3 本档附赠的系统商品券 */
        private List<CouponDefVO> giftCoupons;
    }

    @Data
    public static class PresetSaveVO {
        @NotNull(message = "请填充卡档位")
        private List<PresetVO> presets;
    }

    @Data
    public static class UndoVO {
        @NotNull(message = "请选哪一笔充值")
        private Long txnId;
        private String reason;
        private String requestId;
    }

    @Data
    public static class PayVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotNull(message = "请选会员卡")
        private Long cardId;
        @NotNull(message = "请填金额")
        private Integer amount;
        private Boolean clearTable;
        private String smsCode;
        /** 0.7.4 前端扣卡传 true 强制验码（生产环境默认强制） */
        private Boolean requireSms;
        /** 0.8.0 #13 按单/分账扣卡时传入勾选的商品明细 ID 列表（全额扣清即标「会员卡已付」，不默认清台） */
        private List<Long> itemIds;
        private String requestId;
    }

    @Data
    public static class ApplyPriceVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        /** 传空表示取消会员价 */
        private Long cardId;
    }

    @Data
    public static class TableTopupVO {
        private Long id;
        private Long cardId;
        private String phone;
        private String phoneTail;
        private String cardName;
        private Integer principalDelta;
        private Integer giftDelta;
        private Integer payMethod;
        private Long staffId;
        private String staffName;
        private String tableNo;
        private LocalDateTime operatedAt;
        /** 0.9.0 #1 是否已撤销（前端在充值页签以灰色划杠展示，不计入充值总额） */
        private Boolean undone;
        /** 0 正常 1 通道原路退款中 2 已撤销 */
        private Integer undoStatus;
    }

    @Data
    public static class SmsSendReqVO {
        @NotNull(message = "请填手机号")
        private String phone;
        private String scene;
    }

    @Data
    public static class SmsSendRespVO {
        private Integer expiresIn;
        private String mockCode;
    }

    @Data
    public static class SmsVerifyReqVO {
        @NotNull(message = "请填手机号")
        private String phone;
        private String scene;
        @NotNull(message = "请填验证码")
        private String code;
    }

}
