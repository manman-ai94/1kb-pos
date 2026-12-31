package cn.iocoder.yudao.module.bar.controller.admin.shop;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarShopSettingService;
import cn.iocoder.yudao.module.bar.service.BarStaffService;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.permission.PermissionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 当前店铺、登录人，和门店设置。
 * 门店设置是核心（不属于任何增值模块）：登录了就能看（开班时备用金框里先填好固定备用金），只有店主能改。
 *
 * "我是谁"在平台带 visit-tenant-id 进店时（BarPermService.visiting）单独处理：平台账号不在这家店里，
 * 按这家店去查他的资料、角色都查不到（以前这里会空指针），查出来的答案也是错的。所以一进来先认出是不是进店，
 * 是的话名字不按店去查、不对他查角色，直接给"平台只读"（readOnly）：哪一页都能看，改的请求在 BarVisitGuard 就被拦下了。
 */
@Tag(name = "酒吧 - 当前店铺和登录人")
@RestController
@RequestMapping("/bar/shop")
@Validated
public class BarShopController {

    @Resource
    private TenantService tenantService;
    @Resource
    private AdminUserService userService;
    @Resource
    private PermissionService permissionService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPayCommissionService payCommissionService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPayChannelService payChannelService;

    @GetMapping("/me")
    @Operation(summary = "我是谁、在哪家店、是不是店主、能做什么、要不要先改密码")
    public CommonResult<MeRespVO> me() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        TenantDO tenant = tenantService.getTenant(TenantContextHolder.getRequiredTenantId());
        // 这家店刚被删掉（底座是打标记，查出来是空）：平台进店的浏览器里还记着它的编号，或者店里的人在删店后一分钟内
        // （底座对店铺的校验有一分钟缓存）。照常报"店铺不存在"，不要空指针成"系统异常"
        if (tenant == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        MeRespVO vo = new MeRespVO();
        vo.setShopId(tenant.getId());
        vo.setShopName(tenant.getName());
        // 1.6.0 #9：下发 6 位门店企业号供「我的」顶栏一键复制（平台只读进店或软冻结门店严格零写库）
        vo.setShopCode((permService.visiting() || shopSettingService.isFrozen())
                ? cn.hutool.core.util.StrUtil.nullToEmpty(shopSettingService.get().getShopCode())
                : shopSettingService.ensureShopCode());
        vo.setUserId(userId);
        // 平台进店时 current() 第一件事就认出来，回"平台只读"，不对平台账号查角色
        BarPermService.Perms perms = permService.current();
        if (permService.visiting()) {
            // 平台进店：只能看。名字到平台那边去查（不按这家店过滤）
            AdminUserDO user = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> userService.getUser(userId)));
            vo.setNickname(user == null ? "" : user.getNickname());
            vo.setOwner(false);
            vo.setPlatform(true);
            vo.setReadOnly(true);
            vo.setMustChangePassword(false);
        } else {
            AdminUserDO user = userService.getUser(userId);
            vo.setNickname(user == null ? "" : user.getNickname());
            vo.setOwner(perms.isOwner());
            vo.setPlatform(permissionService.hasAnyRoles(userId, "super_admin"));
            vo.setReadOnly(false);
            // 店主、平台没有员工行，不用查
            vo.setMustChangePassword(!vo.getOwner() && !vo.getPlatform() && staffService.mustChangePassword(userId));
        }
        vo.setPerms(perms);
        vo.setModules(moduleService.getEnabledList());
        vo.setModulesOff(moduleService.getDisabledList());
        vo.setMemberBalanceGrace(moduleService.isMemberBalanceGrace());
        vo.setBizDate(bizDayService.today().toString());
        vo.setAutoClearAfterPay(shopSettingService.autoClearAfterPay());
        vo.setUnpaidCancelMinutes(shopSettingService.unpaidCancelMinutes());
        vo.setShowTableAmount(shopSettingService.showTableAmount());
        vo.setTableColors(shopSettingService.tableColors());
        vo.setWipeMode(shopSettingService.wipeMode());
        vo.setLongPressEnterTable(shopSettingService.longPressEnterTable());
        vo.setFrozen(shopSettingService.isFrozen());
        vo.setFrozenReason(shopSettingService.frozenReason());
        vo.setOrphanCount((perms.isOwner() || perms.isCanRefund() || perms.isCanAdmin())
                ? payChannelService.pendingOrphanCountForCurrentShop() : 0L);
        return success(vo);
    }

    @GetMapping("/setting")
    @Operation(summary = "门店设置：固定备用金、付款后是否默认自动清台、未结订单自动取消分钟数、看板模块勾选。登录了就能看")
    public CommonResult<SettingVO> setting() {
        SettingVO vo = new SettingVO();
        vo.setFloatAmount(shopSettingService.fixedFloat());
        vo.setAutoClearAfterPay(shopSettingService.autoClearAfterPay());
        vo.setUnpaidCancelMinutes(shopSettingService.unpaidCancelMinutes());
        vo.setDashboardCards(shopSettingService.dashboardCards());
        return success(vo);
    }

    @PostMapping("/setting-save")
    @Operation(summary = "保存门店设置。只有店主")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> settingSave(@Valid @RequestBody SettingVO reqVO) {
        shopSettingService.saveFloat(reqVO.getFloatAmount());
        if (reqVO.getAutoClearAfterPay() != null) {
            shopSettingService.saveAutoClear(Boolean.TRUE.equals(reqVO.getAutoClearAfterPay()));
        }
        if (reqVO.getUnpaidCancelMinutes() != null) {
            shopSettingService.saveUnpaidCancelMinutes(reqVO.getUnpaidCancelMinutes());
        }
        return success(true);
    }

    @PostMapping("/auto-clear-save")
    @Operation(summary = "0.8.0 #14 保存「付款后是否默认自动清台」开关。只有店主")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> autoClearSave(@Valid @RequestBody AutoClearVO reqVO) {
        shopSettingService.saveAutoClear(Boolean.TRUE.equals(reqVO.getAutoClearAfterPay()));
        return success(true);
    }

    @PostMapping("/unpaid-cancel")
    @Operation(summary = "0.9.6 #4 保存「未结订单超时自动取消」分钟数（0=关闭，1-120=分钟）。仅店主或后台管理权")
    public CommonResult<Integer> unpaidCancelSave(@Valid @RequestBody UnpaidCancelVO reqVO) {
        permService.requireModule("未结订单超时取消设置", "param_set");
        shopSettingService.saveUnpaidCancelMinutes(reqVO.getMinutes());
        return success(shopSettingService.unpaidCancelMinutes());
    }

    @PostMapping("/dashboard-cards-save")
    @Operation(summary = "0.9.0 #11 保存老板看板自定义显示模块列表（仅店主）")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<Boolean> dashboardCardsSave(@RequestBody DashboardCardsVO reqVO) {
        shopSettingService.saveDashboardCards(reqVO == null ? null : reqVO.getCards());
        return success(true);
    }

    // ========== 0.9.3 支付方式计提（BarPayCommissionService） ==========

    @GetMapping("/pay-commission")
    @Operation(summary = "0.9.3 门店支付方式计提六个开关：wx、ali、cash、groupon、memberPrincipal、memberGift（true 计提）。登录了就能看；"
            + "没存过是默认（会员本金、会员赠送不计提，别的计提）")
    public CommonResult<PayCommissionVO> payCommission() {
        return success(PayCommissionVO.of(payCommissionService.current()));
    }

    @PostMapping("/pay-commission")
    @Operation(summary = "0.9.3 保存门店支付方式计提六个开关。只有店主。只影响之后结清的单（结清那一刻冻结），以前的账不动。回存好的样子")
    @PreAuthorize(BarRoles.OWNER)
    public CommonResult<PayCommissionVO> payCommissionSave(@Valid @RequestBody PayCommissionVO reqVO) {
        return success(PayCommissionVO.of(payCommissionService.save(reqVO.getWx(), reqVO.getAli(), reqVO.getCash(),
                reqVO.getGroupon(), reqVO.getMemberPrincipal(), reqVO.getMemberGift())));
    }

    /** 0.9.3 支付方式计提六个开关，true 是计提。保存时六项都要给；requestId 防连点（保存本身幂等） */
    @Data
    public static class PayCommissionVO {
        private Boolean wx;
        private Boolean ali;
        private Boolean cash;
        private Boolean groupon;
        private Boolean memberPrincipal;
        private Boolean memberGift;
        private String requestId;

        static PayCommissionVO of(cn.iocoder.yudao.module.bar.service.BarEffectivePerf.Rules r) {
            PayCommissionVO vo = new PayCommissionVO();
            vo.setWx(r.wx());
            vo.setAli(r.ali());
            vo.setCash(r.cash());
            vo.setGroupon(r.groupon());
            vo.setMemberPrincipal(r.memberPrincipal());
            vo.setMemberGift(r.memberGift());
            return vo;
        }
    }

    @Data
    public static class MeRespVO {
        private Long shopId;
        private String shopName;
        private Long userId;
        private String nickname;
        /** 是不是店主：店主能改店里的设置，店员只能看。平台进店时是假（看 readOnly） */
        private Boolean owner;
        /** 是不是平台管理员 */
        private Boolean platform;
        /** 只能看：平台带 visit-tenant-id 进店时是真，哪一页都能进、改的按钮都不显示 */
        private Boolean readOnly;
        /** 要先改密码：店主或管后台的人给他建账号、重设密码以后，他自己还没改过。改完才往下走（只在界面上管） */
        private Boolean mustChangePassword;
        /**
         * 我能做什么：岗位上的十样（退单、赠送、每班赠送、最多优惠到、退款、交班、看营业数、看账和提成、建优惠、后台管理），
         * 加岗位编号、岗位名、只读。平台进店时是"平台只读"（什么都看得到，readOnly）。界面按这个藏按钮，真正拦人的是后端
         */
        private BarPermService.Perms perms;
        /** 这家店开了哪些增值模块：wine 存酒取酒、perf 业绩和提成、output 出品数量统计……界面按这个决定显示哪些入口 */
        private java.util.List<String> modules;
        /**
         * 开通过、现在关着的模块（整改 E）。有的模块关了以后还能用一部分（存酒关了还能查能取），
         * 界面按这个留着入口、标"已停用"。从没开过的不在这里
         */
        private java.util.List<String> modulesOff;
        /** 今天的营业日，形如 2026-11-29：有进行中的班就是这一班的营业日，没有就是现在往前推 6 小时的日期 */
        private String bizDate;
        /** 0.8.0 #14 付款后是否默认自动清台（false=不默认清台留桌，true=付款后自动清台） */
        private Boolean autoClearAfterPay;
        /** 0.9.6 #4 未结订单超时自动取消分钟数（0=关闭，默认 10） */
        private Integer unpaidCancelMinutes;
        /** 1.0.0 Batch 1（2A）：本店待原路退回的孤儿单数量（老板/有退款权店长可见，供工作台显著提醒） */
        private Long orphanCount;
        /** 1.0.0 Batch 2（3A）：订阅到期但本店尚有正余额会员卡，仅放行查/扣卡消费/退卡（禁新开卡与新充值） */
        private Boolean memberBalanceGrace;
        /** 1.1.0 Batch 1：桌台金额展示总开关、6态自定义色、自动抹零模式、长按进桌开关 */
        private Boolean showTableAmount;
        private java.util.Map<String, String> tableColors;
        private Integer wipeMode;
        private Boolean longPressEnterTable;
        /** 1.2.0：平台软冻结状态与原因（冻结态仅支持只读查账与导出） */
        private Boolean frozen;
        private String frozenReason;
        /** 1.6.0 #9：6 位门店企业号（用于员工注册与「我的」顶栏一键复制） */
        private String shopCode;
    }

    /** 门店设置。金额单位是分 */
    @Data
    public static class SettingVO {
        /** 固定备用金：自动开班直接用它；手动开班时备用金框里先填好它。0 到 10 万元 */
        @NotNull(message = "请填固定备用金")
        @Min(value = 0, message = "固定备用金不能是负数")
        @Max(value = BarShopSettingService.FLOAT_MAX, message = "固定备用金最多 10 万元")
        private Integer floatAmount;
        /** 0.8.0 #14 付款后是否默认自动清台（可选） */
        private Boolean autoClearAfterPay;
        /** 0.9.6 #4 未结订单超时自动取消分钟数（0 到 120，可选） */
        @Min(value = 0, message = "不能小于 0 分钟")
        @Max(value = BarShopSettingService.UNPAID_CANCEL_MAX, message = "最多 120 分钟")
        private Integer unpaidCancelMinutes;
        /** 0.9.0 #11 看板勾选显示的模块列表（null=默认全显） */
        private java.util.List<String> dashboardCards;
    }

    @Data
    public static class AutoClearVO {
        @NotNull(message = "请选开还是关")
        private Boolean autoClearAfterPay;
    }

    @Data
    public static class UnpaidCancelVO {
        @NotNull(message = "请填分钟数")
        @Min(value = 0, message = "不能小于 0 分钟")
        @Max(value = BarShopSettingService.UNPAID_CANCEL_MAX, message = "最多 120 分钟")
        private Integer minutes;
    }

    @Data
    public static class DashboardCardsVO {
        private java.util.List<String> cards;
    }

}
