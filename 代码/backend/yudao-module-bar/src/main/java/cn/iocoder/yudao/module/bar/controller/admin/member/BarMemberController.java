package cn.iocoder.yudao.module.bar.controller.admin.member;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCouponTemplateDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarCouponTemplateService;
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
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
    private BarCouponTemplateService couponTemplateService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarMemberLevelService levelService;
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
        boolean fromOrder = false;
        if (p.isEmpty() && orderId != null) {
            // 单是按门店查的（别的店的单查不到）；只认登记的完整 11 位号，只留 4 位尾号的不查（尾号会撞人，不能拿来扣卡）
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO order = orderService.getOrder(orderId);
            String rp = order == null || order.getReservePhone() == null ? "" : order.getReservePhone().trim();
            if (!rp.matches("1\\d{10}")) {
                return success(null);
            }
            p = rp;
            fromOrder = true;
        }
        // 1.0.10-rc2 P0-2：非店主通过 orderId 查卡严禁下发 11 位明文手机号，统一脱敏为 ****尾号
        boolean mask = fromOrder && !permService.current().isOwner();
        return success(toVO(memberService.find(p), mask));
    }

    @GetMapping("/list")
    @Operation(summary = "会员卡列表：q 是手机号、尾号或称呼的一部分，不填是全部；最近动过的在前，最多 200 张")
    public CommonResult<List<CardVO>> list(@RequestParam(value = "q", required = false) String q) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员卡");
        boolean owner = permService.current().isOwner();
        String qTrim = q == null ? "" : q.trim();
        return success(memberService.list(q, owner).stream().map(c -> toVO(c, !owner && !qTrim.equals(c.getPhone()))).toList());
    }

    @GetMapping("/txns")
    @Operation(summary = "一张卡的流水，新的在前，最多 200 条")
    public CommonResult<List<TxnVO>> txns(@RequestParam("cardId") Long cardId) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员卡");
        // Helium L3 P1-3：对齐显式 workbenchModules 白名单，拦截被剥夺全部会员模块的员工绕过 /txn-query 读取快照流水
        BarPermService.Perms cur = permService.current();
        if (!cur.isOwner() && !cur.isReadOnly()
                && BarPermService.hasExplicitWbModules(cur)
                && !BarPermService.hasWbModule(cur, "member_txn", "member_card", "member_list", "member_add", "topup")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "查看会员流水");
        }
        // Carbon L3 P1-1：职位开启 hideTopupAmount / hideOrderAmount 时同步遮罩变动金额与余额快照防差值反推
        BarPermService.ExtPerms ext = cur.getExtPerms();
        boolean hideTopup = !cur.isOwner() && ext != null && Boolean.TRUE.equals(ext.getHideTopupAmount());
        boolean hideOrder = !cur.isOwner() && ext != null && Boolean.TRUE.equals(ext.getHideOrderAmount());
        boolean hideBalance = hideTopup || hideOrder;
        Map<Long, String> names = new HashMap<>();
        List<BarMemberTxnDO> list = memberService.txns(cardId);
        // 1.0.13 #4：对缺少 tableNo 的历史消费/退款流水按 orderId 批量反查桌台号，确保交易流水消费记录完整显示桌台号
        List<Long> missingOids = list.stream()
                .filter(t -> t.getOrderId() != null && (t.getTableNo() == null || t.getTableNo().isBlank()))
                .map(BarMemberTxnDO::getOrderId)
                .distinct()
                .toList();
        Map<Long, String> orderTableMap = memberService.tableNosByOrderIds(missingOids);
        return success(list.stream().map(t -> {
            TxnVO vo = new TxnVO();
            vo.setId(t.getId());
            vo.setType(t.getType());
            int tp = t.getType() == null ? 0 : t.getType();
            boolean maskAmt = (hideTopup && (tp == BarMemberTxnDO.TYPE_TOPUP || tp == BarMemberTxnDO.TYPE_UNDO || tp == BarMemberTxnDO.TYPE_MIGRATION_INIT))
                    || (hideOrder && (tp == BarMemberTxnDO.TYPE_SPEND || tp == BarMemberTxnDO.TYPE_BACK));
            vo.setAmountMasked(maskAmt);
            vo.setBalanceMasked(hideBalance);
            vo.setPrincipalDelta(maskAmt ? 0 : t.getPrincipalDelta());
            vo.setGiftDelta(maskAmt ? 0 : t.getGiftDelta());
            vo.setPointsDelta(t.getPointsDelta() == null ? 0 : t.getPointsDelta());
            vo.setAfterPrincipal(hideBalance ? null : t.getAfterPrincipal());
            vo.setAfterGift(hideBalance ? null : t.getAfterGift());
            vo.setAfterBalance(!hideBalance && t.getAfterPrincipal() != null && t.getAfterGift() != null
                    ? (long) t.getAfterPrincipal() + (long) t.getAfterGift() : null);
            vo.setAfterPoints(t.getAfterPoints());
            vo.setPayMethod(t.getPayMethod());
            vo.setPayMethodId(t.getPayMethodId());
            vo.setPayMethodName(t.getPayMethodName());
            vo.setOrderId(t.getOrderId());
            vo.setUndone(Boolean.TRUE.equals(t.getUndone()));
            vo.setUndoStatus(t.getUndoStatus() == null ? (Boolean.TRUE.equals(t.getUndone()) ? 2 : 0) : t.getUndoStatus());
            vo.setOperatedAt(t.getOperatedAt());
            vo.setNote(t.getNote());
            vo.setWho(t.getOperatorId() == null ? null : names.computeIfAbsent(t.getOperatorId(), staffNameService::getNickname));
            vo.setStaffId(t.getStaffId());
            vo.setStaffName(t.getStaffId() == null ? null : names.computeIfAbsent(t.getStaffId(), staffNameService::getNickname));
            String tbl = (t.getTableNo() != null && !t.getTableNo().isBlank())
                    ? t.getTableNo()
                    : (t.getOrderId() != null ? orderTableMap.get(t.getOrderId()) : null);
            vo.setTableNo(tbl);
            return vo;
        }).toList());
    }

    @PostMapping("/topup")
    @Operation(summary = "充值（没有卡就建卡，1.0.9 #22 支持按 cardId 充值）。回这一笔流水的编号。充值不算酒水实收；现金的算进这一班的应有现金。"
            + "0.6.4：本金算业绩归属员工（staffId，不传是自己）的业绩和提成；桌台内充卡带 tableNo / 1.5.0 #6b tableOrderId")
    public CommonResult<Long> topup(@Valid @RequestBody TopupVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("会员充值");
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> memberService.topupByCardOrPhone(reqVO.getCardId(), reqVO.getPhone(), reqVO.getName(), reqVO.getPrincipal(), reqVO.getGift(), reqVO.getPayMethod(),
                        reqVO.getPayMethodId(), reqVO.getStaffId(), reqVO.getTableNo(), reqVO.getTableOrderId(), BarOrderController.requestId(reqVO.getRequestId()), reqVO.getPresetId())));
    }

    @PostMapping("/topup-channel-create")
    @Operation(summary = "1.0.0 Batch 2（4C）+ 1.0.9 P1-3 + 1.5.0 #6b：通过真实支付通道发起扫码会员储值下单（支持按 cardId 与 tableOrderId，biz_scene=2）")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarPayChannelService.OrderResult> topupChannelCreate(@Valid @RequestBody TopupVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("会员充值");
        return success(memberService.topupChannelCreate(reqVO.getCardId(), reqVO.getPhone(), reqVO.getName(), reqVO.getPrincipal(), reqVO.getGift(),
                reqVO.getPayMethod(), reqVO.getStaffId(), reqVO.getTableNo(), reqVO.getTableOrderId(), BarOrderController.requestId(reqVO.getRequestId()), reqVO.getPresetId()));
    }

    @PostMapping("/topup-undo")
    @Operation(summary = "1.5.0 #6a（K4 + P1-6）：恢复安全受控的当营业日桌台撤销充值（需 owner || (canRefund && canCash) 且未日结；通道 undo_status=1 续退放行）")
    public CommonResult<Long> topupUndo(@Valid @RequestBody UndoVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly()
                || (!perms.isOwner() && !(perms.isCanRefund() && perms.isCanCash()))) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "撤回会员充值");
        }
        return success(memberService.undoTopup(reqVO.getTxnId(), reqVO.getReason(), BarOrderController.requestId(reqVO.getRequestId())));
    }

    @PostMapping("/topup/transfer-table")
    @Operation(summary = "1.5.0 #6b（K4）：充值单转单至本店其他在桌订单（仅当营业日未撤销未日结，需 canCash）")
    public CommonResult<Boolean> topupTransferTable(@Valid @RequestBody TopupTransferVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("充值转单");
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            memberService.transferTopupTable(reqVO.getTxnId(), reqVO.getTargetOrderId());
            return true;
        });
        return success(true);
    }

    @PostMapping("/topup/update-staff")
    @Operation(summary = "1.5.0 #6c/#6d（K4）：修改当营业日未撤销未日结充值单的下单人（owner||canAdmin||canCash）或业绩归属（owner||canAdmin）")
    public CommonResult<Boolean> topupUpdateStaff(@Valid @RequestBody TopupUpdateStaffVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "修改充值单人员");
        }
        if (reqVO.getOperatorId() != null && !perms.isOwner() && !perms.isCanAdmin() && !perms.isCanCash()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "修改充值下单人");
        }
        if (reqVO.getStaffId() != null && !perms.isOwner() && !perms.isCanAdmin()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "修改充值业绩归属");
        }
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            memberService.updateTopupStaff(reqVO.getTxnId(), reqVO.getOperatorId(), reqVO.getStaffId());
            return true;
        });
        return success(true);
    }

    @GetMapping("/today-topups")
    @Operation(summary = "0.7.1 #15 / 1.5.0 #6b-d 本营业日有效充值单（可按桌号筛选，含 tableOrderId 与下单人/业绩归属），未开会员模块回空表")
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
        java.time.LocalDate currentBizDate = memberService.currentBizDate();
        java.util.Set<java.time.LocalDate> txnBizDates = list.stream().map(BarMemberTxnDO::getBizDate)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        java.util.Set<java.time.LocalDate> closedDates = memberService.closedBizDatesOf(txnBizDates);
        Map<Long, String> names = new HashMap<>();
        BarPermService.Perms curPerms = permService.current();
        boolean owner = curPerms != null && curPerms.isOwner();
        boolean hideTopupAmt = !owner && curPerms != null && curPerms.getExtPerms() != null
                && Boolean.TRUE.equals(curPerms.getExtPerms().getHideTopupAmount());
        return success(list.stream().map(t -> {
            TableTopupVO vo = new TableTopupVO();
            vo.setId(t.getId());
            vo.setCardId(t.getCardId());
            BarMemberCardDO card = cards.get(t.getCardId());
            // P0-4：非店主严禁下发完整 11 位手机号，仅回尾号
            vo.setPhone(owner && card != null ? card.getPhone() : null);
            vo.setPhoneTail(card == null ? null : card.getPhoneTail());
            vo.setCardName(card == null ? null : card.getName());
            // 1.5.0 Carbon P1-2：开启 hideTopupAmount 的岗位同步遮罩今日充值本金与赠金，防明文泄漏
            vo.setPrincipalDelta(hideTopupAmt ? 0 : t.getPrincipalDelta());
            vo.setGiftDelta(hideTopupAmt ? 0 : t.getGiftDelta());
            vo.setAmountMasked(hideTopupAmt);
            vo.setPayMethod(t.getPayMethod());
            vo.setPayMethodId(t.getPayMethodId());
            vo.setPayMethodName(t.getPayMethodName());
            vo.setOperatorId(t.getOperatorId());
            vo.setOperatorName(t.getOperatorId() == null ? null : names.computeIfAbsent(t.getOperatorId(), staffNameService::getNickname));
            vo.setStaffId(t.getStaffId());
            Long whoId = t.getStaffId() != null ? t.getStaffId() : t.getOperatorId();
            vo.setStaffName(whoId == null ? null : names.computeIfAbsent(whoId, staffNameService::getNickname));
            vo.setTableNo(t.getTableNo());
            vo.setTableOrderId(t.getTableOrderId());
            vo.setOperatedAt(t.getOperatedAt());
            vo.setUndone(Boolean.TRUE.equals(t.getUndone()));
            vo.setUndoStatus(t.getUndoStatus() == null ? (Boolean.TRUE.equals(t.getUndone()) ? 2 : 0) : t.getUndoStatus());
            // 1.5.0 L3+ UX-1：回传所属营业日、当营业日且未日结可操作态与不可操作原因
            java.time.LocalDate bd = t.getBizDate();
            vo.setBizDate(bd == null ? null : bd.toString());
            if (bd == null || !bd.equals(currentBizDate)) {
                vo.setMutable(false);
                vo.setImmutableReason("非当前营业日（" + (bd == null ? "未知" : bd) + "），不可操作");
            } else if (closedDates.contains(bd)) {
                vo.setMutable(false);
                vo.setImmutableReason("营业日 " + bd + " 已日结，不可操作");
            } else {
                vo.setMutable(true);
                vo.setImmutableReason(null);
            }
            return vo;
        }).toList());
    }

    @PostMapping("/sms-send")
    @Operation(summary = "0.7.1 发送 6 位验证码（仅限会员扣卡 member_pay / 取酒 wine_take；强制权限、场景白名单与 IP 限流）")
    public CommonResult<SmsSendRespVO> smsSend(@Valid @RequestBody SmsSendReqVO reqVO,
                                               jakarta.servlet.http.HttpServletRequest request) {
        String sc = (reqVO.getScene() == null || reqVO.getScene().isBlank())
                ? BarSmsCodeService.SCENE_MEMBER_PAY : reqVO.getScene().trim().toLowerCase();
        if (!BarSmsCodeService.SCENE_MEMBER_PAY.equals(sc) && !BarSmsCodeService.SCENE_WINE_TAKE.equals(sc)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SMS_SCENE_INVALID);
        }
        if (BarSmsCodeService.SCENE_MEMBER_PAY.equals(sc)) {
            moduleService.requireMemberReadOrSpend();
            permService.requireCash("会员验证码");
        } else {
            moduleService.require(cn.iocoder.yudao.module.bar.enums.BarModules.WINE);
        }
        String ph = reqVO.getPhone() == null ? "" : reqVO.getPhone().trim();
        if (!ph.matches("^1\\d{10}$") && reqVO.getCardId() != null && BarSmsCodeService.SCENE_MEMBER_PAY.equals(sc)) {
            BarMemberCardDO card = memberService.get(reqVO.getCardId());
            if (card == null || card.getPhone() == null || !card.getPhone().matches("^1\\d{10}$")) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("未找到该会员卡或手机号无效");
            }
            ph = card.getPhone();
        }
        if (!ph.matches("^1\\d{10}$")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请填完整的 11 位手机号");
        }
        String clientIp = cn.iocoder.yudao.module.bar.controller.admin.auth.BarAuthController.clientIp(request);
        BarSmsCodeService.SendResult r = smsCodeService.send(sc, ph, clientIp);
        SmsSendRespVO vo = new SmsSendRespVO();
        vo.setExpiresIn(r.expiresIn());
        vo.setMockCode(r.mockCode());
        return success(vo);
    }

    @PostMapping("/sms-verify")
    @Operation(summary = "0.7.1 校验 6 位验证码（仅限 member_pay / wine_take 场景）")
    public CommonResult<Boolean> smsVerify(@Valid @RequestBody SmsVerifyReqVO reqVO) {
        String sc = (reqVO.getScene() == null || reqVO.getScene().isBlank())
                ? BarSmsCodeService.SCENE_MEMBER_PAY : reqVO.getScene().trim().toLowerCase();
        if (!BarSmsCodeService.SCENE_MEMBER_PAY.equals(sc) && !BarSmsCodeService.SCENE_WINE_TAKE.equals(sc)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SMS_SCENE_INVALID);
        }
        if (BarSmsCodeService.SCENE_MEMBER_PAY.equals(sc)) {
            moduleService.requireMemberReadOrSpend();
            permService.requireCash("会员验证码");
        } else {
            moduleService.require(cn.iocoder.yudao.module.bar.enums.BarModules.WINE);
        }
        smsCodeService.verify(sc, reqVO.getPhone(), reqVO.getCode());
        return success(true);
    }

    @PostMapping("/pay")
    @Operation(summary = "扣卡结账：从会员卡里收这张单单点部分的钱（最多收到还差的数），记成一笔方式 5 的收款。回这笔收款的编号（3A：余额保护期照常可扣卡）")
    public CommonResult<Long> pay(@Valid @RequestBody PayVO reqVO) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("会员卡扣款");
        // P1-5：生产环境（!isCashierMockEnabled）或显式 requireSms=true 时强制校验 6 位短信验证码，且放到 payMember 幂等检查之后，避免弱网重试误报验证码失效
        boolean needSms = !smsCodeService.isCashierMockEnabled()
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
                            reqVO.getItemIds(), BarOrderController.requestId(reqVO.getRequestId()), verifyHook,
                            reqVO.getFromPrincipal(), reqVO.getFromGift())));
        }
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> payService.payMember(reqVO.getOrderId(), reqVO.getCardId(), reqVO.getAmount(),
                        Boolean.TRUE.equals(reqVO.getClearTable()), BarOrderController.requestId(reqVO.getRequestId()), verifyHook,
                        reqVO.getFromPrincipal(), reqVO.getFromGift())));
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
    @Operation(summary = "1.0.5 Batch 4A / 1.5.0 #3/#4（会员卡结账预览）：返回 4 桶上限、等级扣款顺序、允许扣本金区间 [minPrincipal, maxPrincipal] 与推荐拆扣（支持传入部分金额 amount 实时联动）")
    public CommonResult<BarPayService.MemberPayPreview> payPreview(
            @RequestParam("orderId") Long orderId,
            @RequestParam(value = "cardId", required = false) Long cardId,
            @RequestParam(value = "itemIds", required = false) List<Long> itemIds,
            @RequestParam(value = "amount", required = false) Integer amount) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("会员卡扣款");
        return success(payService.previewMemberPay(orderId, cardId, itemIds, amount));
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
    @Operation(summary = "0.9.2 #4 查询会员名下可用系统商品券/代金券（支持按 phone / cardId / topupTxnId / code 查询，含 allowCashier 字段）")
    public CommonResult<List<MemberCouponVO>> coupons(
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "cardId", required = false) Long cardId,
            @RequestParam(value = "topupTxnId", required = false) Long topupTxnId,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "all", required = false) Boolean all) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("查会员商品券");
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCouponDO> rawList;
        if (code != null && !code.isBlank()) {
            rawList = couponService.listByCode(code);
        } else if (topupTxnId != null) {
            rawList = couponService.listByTopupTxnId(topupTxnId);
        } else {
            String ph = phone == null ? "" : phone.trim();
            if (!ph.matches("^1\\d{10}$") && cardId != null) {
                BarMemberCardDO card = memberService.get(cardId);
                ph = card == null || card.getPhone() == null ? "" : card.getPhone().trim();
            }
            rawList = ph.isEmpty() ? List.of() : couponService.listByPhone(ph, !Boolean.TRUE.equals(all));
        }
        Map<Long, Boolean> allowCashierMap = new HashMap<>();
        boolean hasTpl = rawList.stream().anyMatch(c -> c.getTemplateId() != null);
        if (hasTpl) {
            for (BarCouponTemplateDO t : couponTemplateService.list(false)) {
                if (t.getId() != null) {
                    allowCashierMap.put(t.getId(), t.getAllowCashier() == null || t.getAllowCashier());
                }
            }
        }
        return success(rawList.stream().map(c -> {
            MemberCouponVO vo = new MemberCouponVO();
            vo.setId(c.getId());
            vo.setTopupTxnId(c.getTopupTxnId());
            vo.setTemplateId(c.getTemplateId());
            vo.setCouponType(c.getCouponType() == null ? 1 : c.getCouponType());
            vo.setFaceValue(c.getFaceValue() == null ? 0 : c.getFaceValue());
            vo.setThresholdMode(c.getThresholdMode() == null ? 0 : c.getThresholdMode());
            vo.setThresholdAmount(c.getThresholdAmount() == null ? 0 : c.getThresholdAmount());
            vo.setMaxPerTable(c.getMaxPerTable() == null ? 99 : c.getMaxPerTable());
            vo.setValidFrom(c.getValidFrom());
            vo.setAllowCashier(c.getTemplateId() == null ? Boolean.TRUE : allowCashierMap.getOrDefault(c.getTemplateId(), Boolean.TRUE));
            vo.setUsedDiscountAmount(c.getUsedDiscountAmount() == null ? 0 : c.getUsedDiscountAmount());
            vo.setPhoneTail(c.getPhone() != null && c.getPhone().length() >= 4 ? c.getPhone().substring(c.getPhone().length() - 4) : "");
            vo.setCode(c.getCode());
            vo.setProductId(c.getProductId());
            vo.setProductName(c.getProductName());
            vo.setQuantity(c.getQuantity());
            List<BarCouponTemplateService.TemplateGroup> parsedGroups = BarCouponTemplateService.parseGroups(c.getGroupsJson());
            List<BarCouponTemplateService.TemplateItem> parsedItems = BarCouponTemplateService.parseItems(
                    c.getItemsJson(), parsedGroups.isEmpty() ? c.getProductId() : null, c.getProductName(), c.getQuantity());
            vo.setItems(parsedItems.stream().map(bi -> {
                TemplateItemVO tiv = new TemplateItemVO();
                tiv.setProductId(bi.productId());
                tiv.setProductName(bi.productName());
                tiv.setQuantity(bi.quantity());
                return tiv;
            }).toList());
            vo.setGroups(toTemplateGroupVOs(parsedGroups));
            vo.setStatus(c.getStatus());
            vo.setExpireDate(c.getExpireDate());
            return vo;
        }).toList());
    }

    // ========== 1.0.6 Batch 3（#5 升级版充值方案 + #6 礼品券模板与代金券 0 实收核销） ==========

    @GetMapping("/plans")
    @Operation(summary = "1.0.6 #5 升级版充值方案列表（支持按方案/按比例、赠积分、三端开关、礼券模板，不限 6 档）")
    public CommonResult<List<PlanVO>> plans() {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("看会员卡");
        return success(presetService.listPlans().stream().map(p -> {
            PlanVO vo = new PlanVO();
            vo.setId(p.id());
            vo.setName(p.name());
            vo.setPresetType(p.presetType());
            vo.setPrincipal(p.principal());
            vo.setGift(p.gift());
            vo.setMinAmount(p.minAmount());
            vo.setMaxAmount(p.maxAmount());
            vo.setGiftRateBp(p.giftRateBp());
            vo.setGiftPoints(p.giftPoints());
            vo.setPointsRateBp(p.pointsRateBp());
            vo.setAllowCashier(p.allowCashier());
            vo.setAllowWaiter(p.allowWaiter());
            vo.setAllowMember(p.allowMember());
            vo.setTag(p.tag());
            vo.setGiftCoupons(p.giftCoupons().stream().map(c -> {
                CouponDefVO cv = new CouponDefVO();
                cv.setProductId(c.productId());
                cv.setProductName(c.productName());
                cv.setQuantity(c.quantity());
                cv.setValidDays(c.validDays());
                return cv;
            }).toList());
            vo.setGiftTemplates(p.giftTemplates().stream().map(t -> {
                TemplateDefVO tv = new TemplateDefVO();
                tv.setTemplateId(t.templateId());
                tv.setTemplateName(t.templateName());
                tv.setCouponType(t.couponType());
                tv.setQuantity(t.quantity());
                return tv;
            }).toList());
            return vo;
        }).toList());
    }

    @PostMapping("/plans-save")
    @Operation(summary = "1.0.6 #5 保存升级版充值方案（仅店主，最多 50 档）")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> plansSave(@Valid @RequestBody PlanSaveVO reqVO) {
        moduleService.require(BarModules.MEMBER);
        List<BarMemberPresetService.Plan> list = reqVO.getPlans().stream().map(p -> {
            List<BarMemberPresetService.CouponDef> cDefs = p.getGiftCoupons() == null ? List.of() : p.getGiftCoupons().stream()
                    .filter(c -> c != null && c.getProductId() != null && c.getQuantity() != null && c.getQuantity() > 0)
                    .map(c -> new BarMemberPresetService.CouponDef(c.getProductId(), c.getProductName(), c.getQuantity(), c.getValidDays() == null ? 0 : c.getValidDays()))
                    .toList();
            List<BarMemberPresetService.TemplateDef> tDefs = p.getGiftTemplates() == null ? List.of() : p.getGiftTemplates().stream()
                    .filter(t -> t != null && t.getTemplateId() != null && t.getQuantity() != null && t.getQuantity() > 0)
                    .map(t -> new BarMemberPresetService.TemplateDef(t.getTemplateId(), t.getTemplateName(), t.getCouponType() == null ? 1 : t.getCouponType(), t.getQuantity()))
                    .toList();
            return new BarMemberPresetService.Plan(
                    p.getId(),
                    p.getName(),
                    p.getPresetType() == null ? 1 : p.getPresetType(),
                    p.getPrincipal() == null ? 0 : p.getPrincipal(),
                    p.getGift() == null ? 0 : p.getGift(),
                    p.getMinAmount() == null ? 0 : p.getMinAmount(),
                    p.getMaxAmount(),
                    p.getGiftRateBp() == null ? 0 : p.getGiftRateBp(),
                    p.getGiftPoints() == null ? 0 : p.getGiftPoints(),
                    p.getPointsRateBp() == null ? 0 : p.getPointsRateBp(),
                    p.getAllowCashier() == null || p.getAllowCashier(),
                    p.getAllowWaiter() == null || p.getAllowWaiter(),
                    p.getAllowMember() == null || p.getAllowMember(),
                    p.getTag(),
                    cDefs,
                    tDefs
            );
        }).toList();
        presetService.savePlans(list);
        return success(true);
    }

    @GetMapping("/coupon-templates")
    @Operation(summary = "1.0.6 #6 礼品券模板列表（商品券 + 代金券）")
    public CommonResult<List<CouponTemplateVO>> couponTemplates(@RequestParam(value = "onlyEnabled", required = false) Boolean onlyEnabled) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("看礼品券模板");
        return success(couponTemplateService.list(Boolean.TRUE.equals(onlyEnabled)).stream().map(BarMemberController::toTemplateVO).toList());
    }

    @PostMapping("/coupon-template-save")
    @Operation(summary = "1.0.6 #6 / 1.0.10 今日-13 新增/修改礼品券模板（商品券支持多品打包全送）")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Long> couponTemplateSave(@Valid @RequestBody CouponTemplateSaveVO r) {
        moduleService.require(BarModules.MEMBER);
        List<BarCouponTemplateService.TemplateItem> itemList = r.getItems() == null ? null
                : r.getItems().stream()
                .filter(x -> x != null && x.getProductId() != null)
                .map(x -> new BarCouponTemplateService.TemplateItem(x.getProductId(), x.getProductName(), x.getQuantity() == null ? 1 : x.getQuantity()))
                .toList();
        List<BarCouponTemplateService.TemplateGroup> groupList = r.getGroups() == null ? null
                : r.getGroups().stream()
                .filter(g -> g != null && g.getItems() != null && !g.getItems().isEmpty())
                .map(g -> new BarCouponTemplateService.TemplateGroup(
                        g.getName(),
                        g.getPickQty() == null ? 1 : g.getPickQty(),
                        g.getItems().stream()
                                .filter(x -> x != null && x.getProductId() != null)
                                .map(x -> new BarCouponTemplateService.TemplateItem(x.getProductId(), x.getProductName(), x.getQuantity() == null ? 1 : x.getQuantity()))
                                .toList()))
                .toList();
        return success(couponTemplateService.save(new BarCouponTemplateService.SaveCmd(
                r.getId(), r.getName(), r.getCouponType(), r.getTotalStock(), r.getFaceValue(), r.getProductId(), itemList, groupList,
                r.getItemLimitMode(), r.getItemLimitJson(), r.getValidMode(), r.getValidStart(), r.getValidEnd(),
                r.getDelayValue(), r.getDelayUnit(), r.getValidDays(), r.getThresholdMode(), r.getThresholdAmount(),
                r.getMaxPerTable(), r.getAreaMode(), r.getAreaIds(), r.getAllowScan(), r.getAllowWaiter(), r.getAllowCashier(),
                r.getUsageNote(), r.getEnabled())));
    }

    @PostMapping("/coupon-issue")
    @Operation(summary = "1.0.10 今日-11 / 1.0.11 #15 管理员手工给单人或批量会员发券（锁库存 + ridKeeper 幂等 + ISSUE_MANUAL 审计源）")
    @PreAuthorize("@barPermService.canModule('member_coupon')")
    public CommonResult<Integer> couponIssue(@Valid @RequestBody CouponIssueVO r) {
        moduleService.require(BarModules.MEMBER);
        List<BarMemberPresetService.TemplateDef> defs = r.getItems() == null ? List.of()
                : r.getItems().stream()
                .filter(x -> x != null && x.getTemplateId() != null && x.getQuantity() != null && x.getQuantity() > 0)
                .map(x -> new BarMemberPresetService.TemplateDef(x.getTemplateId(), "", 1, x.getQuantity()))
                .toList();
        String rid = BarOrderController.requestId(r.getRequestId());
        if (r.getCardIds() != null && !r.getCardIds().isEmpty()) {
            int cnt = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                    () -> couponService.issueManualBatch(r.getCardIds(), defs, r.getReason(), rid));
            return success(cnt);
        }
        List<BarMemberCouponDO> issued = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> couponService.issueManual(r.getCardId(), defs, r.getReason(), rid));
        return success(issued.size());
    }

    @PostMapping("/coupon-template-toggle")
    @Operation(summary = "1.0.6 #6 启用/停用礼品券模板")
    @PreAuthorize("@barPermService.canModule('voucher')")
    public CommonResult<Boolean> couponTemplateToggle(@Valid @RequestBody CouponTemplateToggleVO r) {
        moduleService.require(BarModules.MEMBER);
        couponTemplateService.toggle(r.getId(), Boolean.TRUE.equals(r.getEnabled()));
        return success(true);
    }

    @PostMapping("/coupon-redeem-voucher")
    @Operation(summary = "1.0.6 #6 核销会员代金券（纯优惠抵扣，严禁计入实收！）")
    public CommonResult<BarMemberCouponService.VoucherRedeemResult> redeemVoucher(@Valid @RequestBody VoucherRedeemVO r) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("核销代金券");
        // Helium P1-8：渠道由服务端端点权威判定，禁止采信客户端伪造 channel
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> couponService.redeemVoucherToOrder(r.getOrderId(), r.getCode(), "cashier")));
    }

    @PostMapping("/coupon-redeem-voucher-batch")
    @Operation(summary = "1.0.13 #10 单事务原子批量核销多张门店代金券（防弱网半截断与 0 元烧券，严禁计入实收！）")
    public CommonResult<BarMemberCouponService.VoucherBatchRedeemResult> redeemVoucherBatch(@Valid @RequestBody VoucherRedeemBatchVO r) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("核销代金券");
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> couponService.redeemVoucherBatchToOrder(
                        r.getOrderId(), r.getCodes(), "cashier", Boolean.TRUE.equals(r.getConfirmOverflow()))));
    }

    @PostMapping("/coupon-unredeem-voucher")
    @Operation(summary = "1.0.6 #6 撤销本桌已核销代金券（需退款权或店主）")
    public CommonResult<Boolean> unredeemVoucher(@Valid @RequestBody VoucherUnredeemVO r) {
        moduleService.requireMemberReadOrSpend();
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            couponService.unredeemVoucher(r.getOrderId(), r.getCouponId());
            return true;
        });
        return success(true);
    }

    // ========== 1.0.6 Batch 4（#9 会员等级 V0-V9 / 卡片设置 / 积分调整） ==========

    @GetMapping("/levels")
    @Operation(summary = "1.0.6 #9 会员等级配置列表（V0-V9，默认内置 V0-V5）")
    public CommonResult<List<LevelVO>> levels() {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("看会员等级");
        return success(levelService.list().stream().map(lv -> {
            LevelVO vo = new LevelVO();
            vo.setId(lv.id());
            vo.setLevelCode(lv.levelCode());
            vo.setName(lv.name());
            vo.setSort(lv.sort());
            vo.setUpgradeMode(lv.upgradeMode());
            vo.setUpgradeThreshold(lv.upgradeThreshold());
            vo.setPriceType(lv.priceType());
            vo.setDiscountRate(lv.discountRate());
            vo.setDiscountMode(lv.discountMode());
            vo.setDiscountPromoId(lv.discountPromoId());
            vo.setDiscountPromoName(lv.discountPromoName());
            vo.setDiscountPromoRate(lv.discountPromoRate());
            vo.setDiscountPromoEnabled(lv.discountPromoEnabled());
            vo.setDeductMode(lv.deductMode());
            vo.setEnabled(lv.enabled());
            return vo;
        }).toList());
    }

    @PostMapping("/levels-save")
    @Operation(summary = "1.0.6 #9 / 1.5.0 #3 保存会员等级体系 V0-V9（含消费扣款优先顺序 deductMode，仅店主）")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> levelsSave(@Valid @RequestBody LevelSaveVO r) {
        moduleService.require(BarModules.MEMBER);
        List<cn.iocoder.yudao.module.bar.service.BarMemberLevelService.LevelItem> list = r.getLevels().stream()
                .map(x -> new cn.iocoder.yudao.module.bar.service.BarMemberLevelService.LevelItem(
                        x.getId(),
                        x.getLevelCode(),
                        x.getName(),
                        x.getSort() == null ? 0 : x.getSort(),
                        x.getUpgradeMode() == null ? 1 : x.getUpgradeMode(),
                        x.getUpgradeThreshold() == null ? 0 : x.getUpgradeThreshold(),
                        x.getPriceType() == null ? 0 : x.getPriceType(),
                        x.getDiscountRate() == null ? 100 : x.getDiscountRate(),
                        x.getDiscountMode() == null ? 0 : x.getDiscountMode(),
                        x.getDiscountPromoId(),
                        null,
                        null,
                        null,
                        x.getDeductMode() == null ? 1 : x.getDeductMode(),
                        x.getEnabled() == null || x.getEnabled()))
                .toList();
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            levelService.save(list);
            return true;
        });
        return success(true);
    }

    @PostMapping("/level-delete")
    @Operation(summary = "1.0.10 昨日-23 删除单个会员等级（禁删 V0 与已有会员占用等级，仅店主）")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> levelDelete(@Valid @RequestBody LevelDeleteVO r) {
        moduleService.require(BarModules.MEMBER);
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            levelService.deleteLevel(r.getLevelCode());
            return true;
        });
        return success(true);
    }

    @GetMapping("/txn-query")
    @Operation(summary = "1.0.10 今日-10 & 1.4.0 #9 会员交易记录多维筛选查询（限31天 + 类型/金额区间筛选 + 非店主脱敏 + 返回交易后余额快照与 undoStatus）")
    public CommonResult<List<BarMemberService.MemberTxnQueryRow>> txnQuery(
            @RequestParam(value = "startDate", required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate startDate,
            @RequestParam(value = "endDate", required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate endDate,
            @RequestParam(value = "customerName", required = false) String customerName,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "tableNo", required = false) String tableNo,
            @RequestParam(value = "staffId", required = false) Long staffId,
            @RequestParam(value = "waiterName", required = false) String waiterName,
            @RequestParam(value = "productName", required = false) String productName,
            @RequestParam(value = "txnType", required = false) String txnType,
            @RequestParam(value = "minAmountFen", required = false) Long minAmountFen,
            @RequestParam(value = "maxAmountFen", required = false) Long maxAmountFen) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("查会员交易记录");
        BarPermService.Perms cur = permService.current();
        if (!cur.isOwner() && !cur.isReadOnly()
                && BarPermService.hasExplicitWbModules(cur)
                && !BarPermService.hasWbModule(cur, "member_txn")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                    cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "查会员交易记录");
        }
        boolean isOwner = cur.isOwner();
        BarPermService.ExtPerms ext = cur.getExtPerms();
        boolean hideTopup = !isOwner && ext != null && Boolean.TRUE.equals(ext.getHideTopupAmount());
        boolean hideOrder = !isOwner && ext != null && Boolean.TRUE.equals(ext.getHideOrderAmount());
        return success(memberService.queryTxns(startDate, endDate, customerName, phone, tableNo, staffId, waiterName,
                productName, txnType, minAmountFen, maxAmountFen, isOwner, hideTopup, hideOrder));
    }

    @PostMapping("/card-update")
    @Operation(summary = "1.0.6 #9b / 1.0.11 #7 修改会员姓名 / 手机号（1A 仅管理员且同事务迁券）/ 等级 / 价格类型 / 折扣 / 停用启用")
    @PreAuthorize("@barPermService.canModule('member_card')")
    public CommonResult<Boolean> cardUpdate(@Valid @RequestBody CardUpdateVO r) {
        moduleService.require(BarModules.MEMBER);
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            memberService.updateCardProfile(r.getCardId(), r.getName(), r.getPhone(), r.getLevelCode(), r.getPriceType(), r.getDiscountRate(), r.getStatus());
            return true;
        });
        return success(true);
    }

    @PostMapping("/points-adjust")
    @Operation(summary = "1.0.6 #9b 手工调整会员积分（加/减，仅管理员或店主，不抵现金）")
    @PreAuthorize("@barPermService.canModule('member_card')")
    public CommonResult<Integer> pointsAdjust(@Valid @RequestBody PointsAdjustVO r) {
        moduleService.require(BarModules.MEMBER);
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> memberService.adjustPoints(r.getCardId(), r.getDelta(), r.getReason())));
    }

    @PostMapping("/create")
    @Operation(summary = "1.0.9 #22 / 1.0.10 昨日-24 仅办卡/新增会员（0 余额开卡；普通收银仅可办 V0，选非 V0 或定制折扣需管理员/店主）")
    public CommonResult<Long> create(@Valid @RequestBody CardCreateVO r) {
        moduleService.require(BarModules.MEMBER);
        permService.requireCash("办理会员卡");
        return success(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                () -> memberService.createCard(r.getPhone(), r.getName(), r.getLevelCode(), r.getPriceType(), r.getDiscountRate(), r.getCardNo())));
    }

    @PostMapping("/manual-consume")
    @Operation(summary = "1.0.9 #22 会员列表手工消费扣减余额（先本后赠，仅管理员/店主且可经手现金，绝不虚增收款）")
    @PreAuthorize("@barPermService.canModule('member_card')")
    public CommonResult<Long> manualConsume(@Valid @RequestBody ManualConsumeVO r) {
        moduleService.requireMemberReadOrSpend();
        permService.requireCash("会员余额扣减");
        return success(memberService.manualConsume(r.getCardId(), r.getAmount(), r.getReason(), BarOrderController.requestId(r.getRequestId())));
    }

    private static CardVO toVO(BarMemberCardDO c) {
        return toVO(c, false);
    }

    private static CardVO toVO(BarMemberCardDO c, boolean maskPhone) {
        if (c == null) {
            return null;
        }
        CardVO vo = new CardVO();
        vo.setId(c.getId());
        String ph = c.getPhone();
        if (maskPhone && ph != null && ph.length() >= 4) {
            // Carbon P0-3：非店主脱敏彻底隐去前 3 位号段，仅保留后 4 位防子串枚举
            vo.setPhone("****" + ph.substring(ph.length() - 4));
        } else {
            vo.setPhone(ph);
        }
        vo.setPhoneTail(c.getPhoneTail());
        vo.setCardNo(c.getCardNo());
        vo.setName(c.getName());
        vo.setPrincipalBalance(c.getPrincipalBalance());
        vo.setGiftBalance(c.getGiftBalance());
        vo.setBalance(c.getPrincipalBalance() + c.getGiftBalance());
        vo.setTotalTopup(c.getTotalTopup());
        vo.setTotalSpend(c.getTotalSpend());
        vo.setPoints(c.getPoints() == null ? 0 : c.getPoints());
        vo.setLevelCode(c.getLevelCode() == null ? "V0" : c.getLevelCode());
        vo.setPriceType(c.getPriceType() == null ? 1 : c.getPriceType());
        vo.setDiscountRate(c.getDiscountRate() == null ? 100 : c.getDiscountRate());
        vo.setStatus(c.getStatus());
        return vo;
    }

    private static CouponTemplateVO toTemplateVO(BarCouponTemplateDO t) {
        CouponTemplateVO vo = new CouponTemplateVO();
        vo.setId(t.getId());
        vo.setName(t.getName());
        vo.setCouponType(t.getCouponType() == null ? 1 : t.getCouponType());
        vo.setTotalStock(t.getTotalStock() == null ? 999999 : t.getTotalStock());
        vo.setIssuedCount(t.getIssuedCount() == null ? 0 : t.getIssuedCount());
        vo.setFaceValue(t.getFaceValue() == null ? 0 : t.getFaceValue());
        vo.setProductId(t.getProductId());
        vo.setProductName(t.getProductName());
        List<BarCouponTemplateService.TemplateGroup> parsedGroups = BarCouponTemplateService.parseGroups(t.getGroupsJson());
        vo.setItems(BarCouponTemplateService.parseItems(t.getItemsJson(), parsedGroups.isEmpty() ? t.getProductId() : null, t.getProductName(), 1)
                .stream().map(x -> {
                    TemplateItemVO iv = new TemplateItemVO();
                    iv.setProductId(x.productId());
                    iv.setProductName(x.productName());
                    iv.setQuantity(x.quantity());
                    return iv;
                }).toList());
        vo.setGroups(toTemplateGroupVOs(parsedGroups));
        vo.setItemLimitMode(t.getItemLimitMode() == null ? 0 : t.getItemLimitMode());
        vo.setItemLimitJson(t.getItemLimitJson());
        vo.setValidMode(t.getValidMode() == null ? 2 : t.getValidMode());
        vo.setValidStart(t.getValidStart());
        vo.setValidEnd(t.getValidEnd());
        vo.setDelayValue(t.getDelayValue() == null ? 0 : t.getDelayValue());
        vo.setDelayUnit(t.getDelayUnit() == null ? 1 : t.getDelayUnit());
        vo.setValidDays(t.getValidDays() == null ? 90 : t.getValidDays());
        vo.setThresholdMode(t.getThresholdMode() == null ? 0 : t.getThresholdMode());
        vo.setThresholdAmount(t.getThresholdAmount() == null ? 0 : t.getThresholdAmount());
        vo.setMaxPerTable(t.getMaxPerTable() == null ? 99 : t.getMaxPerTable());
        vo.setAreaMode(t.getAreaMode() == null ? 0 : t.getAreaMode());
        vo.setAreaIds(t.getAreaIdsJson() == null || t.getAreaIdsJson().isBlank() ? List.of() : cn.hutool.json.JSONUtil.toList(t.getAreaIdsJson(), Long.class));
        vo.setAllowScan(t.getAllowScan() == null || t.getAllowScan());
        vo.setAllowWaiter(t.getAllowWaiter() == null || t.getAllowWaiter());
        vo.setAllowCashier(t.getAllowCashier() == null || t.getAllowCashier());
        vo.setUsageNote(t.getUsageNote());
        vo.setEnabled(t.getEnabled() == null || t.getEnabled());
        return vo;
    }

    @Data
    public static class CardVO {
        private Long id;
        private String phone;
        private String phoneTail;
        private String cardNo;
        private String name;
        private Integer principalBalance;
        private Integer giftBalance;
        /** 本金加赠送 */
        private Integer balance;
        private Integer totalTopup;
        private Integer totalSpend;
        private Integer points;
        private String levelCode;
        private Integer priceType;
        private Integer discountRate;
        private Integer status;
    }

    @Data
    public static class TxnVO {
        private Long id;
        /** 1 充值 2 消费扣卡 3 退款退回卡里 4 充值撤回 5 手工积分调整 */
        private Integer type;
        private Integer principalDelta;
        private Integer giftDelta;
        private Integer pointsDelta;
        private Integer afterPrincipal;
        private Integer afterGift;
        private Long afterBalance;
        private Integer afterPoints;
        private Boolean amountMasked;
        private Boolean balanceMasked;
        private Integer payMethod;
        private Long payMethodId;
        private String payMethodName;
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
        /** 1.0.9 #22 可选：按会员卡 ID 充值（与 phone 二选一，非店主列表页不暴露完整号时使用） */
        private Long cardId;
        private String phone;
        private String name;
        /** 本金，分 */
        @NotNull(message = "请填充值金额")
        private Integer principal;
        /** 赠送，分。不填是 0 */
        private Integer gift;
        /** 1 微信 2 支付宝 3 现金 90 自定义（或直接传 payMethodId） */
        private Integer payMethod;
        /** 1.3.0 Slice 3：指定支付方式 ID（bar_pay_method.id） */
        private Long payMethodId;
        /** 0.6.4 业绩归属员工：充值的本金算他的业绩和提成。不传就是现在登录的这个人；要是这家店的员工 */
        private Long staffId;
        /** 0.6.4 在哪一桌充的（桌台内充卡带桌号）。不传就是无桌散充 */
        private String tableNo;
        /** 1.5.0 #6b 可选：强绑定的在桌订单 ID */
        private Long tableOrderId;
        /** 1.1.3 #7 可选：指定所选充值方案 ID，用于同金额多方案精确匹配赠送权益 */
        private Long presetId;
        private String requestId;
    }

    @Data
    public static class TopupTransferVO {
        @NotNull(message = "请选择充值单")
        private Long txnId;
        @NotNull(message = "请选择转单目标桌台")
        private Long targetOrderId;
    }

    @Data
    public static class TopupUpdateStaffVO {
        @NotNull(message = "请选择充值单")
        private Long txnId;
        private Long operatorId;
        private Long staffId;
    }

    @Data
    public static class CardCreateVO {
        @jakarta.validation.constraints.NotBlank(message = "请填 11 位手机号")
        private String phone;
        private String name;
        private String cardNo;
        private String levelCode;
        private Integer priceType;
        private Integer discountRate;
    }

    @Data
    public static class ManualConsumeVO {
        @NotNull(message = "请选会员卡")
        private Long cardId;
        @NotNull(message = "请填扣减金额")
        @Min(value = 1, message = "扣减金额至少 1 分")
        private Integer amount;
        private String reason;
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
        private Long templateId;
        private Integer couponType;
        private Integer faceValue;
        private Integer thresholdMode;
        private Integer thresholdAmount;
        private Integer maxPerTable;
        private LocalDateTime validFrom;
        private Boolean allowCashier;
        private Integer usedDiscountAmount;
        private String phoneTail;
        private String code;
        private Long productId;
        private String productName;
        private Integer quantity;
        /** 1.0.13 #5/#6：多品商品券完整商品列表（供前端展示套餐明细与可选套餐换品选择） */
        private List<TemplateItemVO> items;
        /** 1.1.3 #12：商品券单品自选组快照 */
        private List<TemplateGroupVO> groups;
        private Integer status;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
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
        /** 1.5.0 #4 可选：手动填写扣本金（分）与扣赠金（分），受后端四桶合法区间 [pMin, pMax] 强制约束 */
        private Integer fromPrincipal;
        private Integer fromGift;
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
        private Long payMethodId;
        private String payMethodName;
        private Long operatorId;
        private String operatorName;
        private Long staffId;
        private String staffName;
        private String tableNo;
        private Long tableOrderId;
        private LocalDateTime operatedAt;
        /** 0.9.0 #1 是否已撤销（前端在充值页签以灰色划杠展示，不计入充值总额） */
        private Boolean undone;
        /** 0 正常 1 通道原路退款中 2 已撤销 */
        private Integer undoStatus;
        /** 1.5.0 Carbon P1-2：当前岗位开启 hideTopupAmount 时置 true 并将本金/赠金置 0 */
        private Boolean amountMasked;
        /** 1.5.0 L3+ UX-1：充值单所属营业日（YYYY-MM-DD） */
        private String bizDate;
        /** 1.5.0 L3+ UX-1：是否允许撤销/转单/改人（当营业日且未日结） */
        private Boolean mutable;
        /** 1.5.0 L3+ UX-1：不可操作原因（mutable=false 时非空） */
        private String immutableReason;
    }

    @Data
    public static class SmsSendReqVO {
        private Long cardId;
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

    @Data
    public static class TemplateDefVO {
        private Long templateId;
        private String templateName;
        private Integer couponType;
        private Integer quantity;
    }

    @Data
    public static class PlanVO {
        private Long id;
        private String name;
        private Integer presetType;
        private Integer principal;
        private Integer gift;
        private Integer minAmount;
        private Integer maxAmount;
        private Integer giftRateBp;
        private Integer giftPoints;
        private Integer pointsRateBp;
        private Boolean allowCashier;
        private Boolean allowWaiter;
        private Boolean allowMember;
        private String tag;
        private List<CouponDefVO> giftCoupons;
        private List<TemplateDefVO> giftTemplates;
    }

    @Data
    public static class PlanSaveVO {
        @NotNull(message = "请传入充值方案列表")
        private List<PlanVO> plans;
    }

    @Data
    public static class TemplateItemVO {
        private Long productId;
        private String productName;
        private Integer quantity;
    }

    @Data
    public static class TemplateGroupVO {
        private String name;
        private Integer pickQty;
        private List<TemplateItemVO> items;
    }

    private static List<TemplateGroupVO> toTemplateGroupVOs(List<BarCouponTemplateService.TemplateGroup> groups) {
        if (groups == null || groups.isEmpty()) return List.of();
        return groups.stream().map(g -> {
            TemplateGroupVO gv = new TemplateGroupVO();
            gv.setName(g.name());
            gv.setPickQty(g.pickQty());
            gv.setItems(g.items().stream().map(x -> {
                TemplateItemVO iv = new TemplateItemVO();
                iv.setProductId(x.productId());
                iv.setProductName(x.productName());
                iv.setQuantity(x.quantity());
                return iv;
            }).toList());
            return gv;
        }).toList();
    }

    @Data
    public static class CouponIssueVO {
        private Long cardId;
        private List<Long> cardIds;
        @NotNull(message = "请选择要发放的礼券")
        private List<TemplateDefVO> items;
        private String reason;
        private String requestId;
    }

    @Data
    public static class LevelDeleteVO {
        @jakarta.validation.constraints.NotBlank(message = "请指定要删除的等级编码")
        private String levelCode;
    }

    @Data
    public static class CouponTemplateVO {
        private Long id;
        private String name;
        private Integer couponType;
        private Integer totalStock;
        private Integer issuedCount;
        private Integer faceValue;
        private Long productId;
        private String productName;
        private List<TemplateItemVO> items;
        private List<TemplateGroupVO> groups;
        private Integer itemLimitMode;
        private String itemLimitJson;
        private Integer validMode;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validStart;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validEnd;
        private Integer delayValue;
        private Integer delayUnit;
        private Integer validDays;
        private Integer thresholdMode;
        private Integer thresholdAmount;
        private Integer maxPerTable;
        private Integer areaMode;
        private List<Long> areaIds;
        private Boolean allowScan;
        private Boolean allowWaiter;
        private Boolean allowCashier;
        private String usageNote;
        private Boolean enabled;
    }

    @Data
    public static class CouponTemplateSaveVO {
        private Long id;
        @NotNull(message = "请填礼品券名称")
        private String name;
        private Integer couponType;
        private Integer totalStock;
        private Integer faceValue;
        private Long productId;
        private List<TemplateItemVO> items;
        private List<TemplateGroupVO> groups;
        private Integer itemLimitMode;
        private String itemLimitJson;
        private Integer validMode;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validStart;
        @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd")
        private java.time.LocalDate validEnd;
        private Integer delayValue;
        private Integer delayUnit;
        private Integer validDays;
        private Integer thresholdMode;
        private Integer thresholdAmount;
        private Integer maxPerTable;
        private Integer areaMode;
        private List<Long> areaIds;
        private Boolean allowScan;
        private Boolean allowWaiter;
        private Boolean allowCashier;
        private String usageNote;
        private Boolean enabled;
    }

    @Data
    public static class CouponTemplateToggleVO {
        @NotNull(message = "请选礼品券模板")
        private Long id;
        @NotNull(message = "请指定启停状态")
        private Boolean enabled;
    }

    @Data
    public static class VoucherRedeemVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotNull(message = "请输入券码")
        private String code;
        private String channel;
    }

    @Data
    public static class VoucherRedeemBatchVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @jakarta.validation.constraints.NotEmpty(message = "请至少选择 1 张代金券")
        private List<String> codes;
        private Boolean confirmOverflow;
    }

    @Data
    public static class VoucherUnredeemVO {
        @NotNull(message = "请选订单")
        private Long orderId;
        @NotNull(message = "请选代金券")
        private Long couponId;
    }

    @Data
    public static class LevelVO {
        private Long id;
        private String levelCode;
        private String name;
        private Integer sort;
        private Integer upgradeMode;
        private Integer upgradeThreshold;
        private Integer priceType;
        @Min(value = 10, message = "折扣须填 10~100（如 8.5 折请填 85）")
        @Max(value = 100, message = "折扣须填 10~100（如 8.5 折请填 85）")
        private Integer discountRate;
        /** 1.6.0 #14 折扣模式：0=固定会员折扣率 1=方案折扣(关联bar_promo) */
        private Integer discountMode;
        /** 1.6.0 #14 discountMode=1 时关联的活动折扣ID */
        private Long discountPromoId;
        private String discountPromoName;
        private Integer discountPromoRate;
        private Boolean discountPromoEnabled;
        /** 1.5.0 #3 消费扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例 */
        private Integer deductMode;
        private Boolean enabled;
    }

    @Data
    public static class LevelSaveVO {
        @Valid
        @NotNull(message = "请传入等级配置")
        private List<@Valid LevelVO> levels;
    }

    @Data
    public static class CardUpdateVO {
        @NotNull(message = "请选会员卡")
        private Long cardId;
        private String name;
        private String phone;
        private String levelCode;
        private Integer priceType;
        @Min(value = 10, message = "折扣须填 10~100（如 8.5 折请填 85）")
        @Max(value = 100, message = "折扣须填 10~100（如 8.5 折请填 85）")
        private Integer discountRate;
        private Integer status;
    }

    @Data
    public static class PointsAdjustVO {
        @NotNull(message = "请选会员卡")
        private Long cardId;
        @NotNull(message = "请填积分变动值")
        private Integer delta;
        private String reason;
    }

}
