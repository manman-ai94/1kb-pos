package cn.iocoder.yudao.module.bar.controller.admin.sub;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubBillDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubDO;
import cn.iocoder.yudao.module.bar.service.BarMonthlyWaiverJob;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSubscriptionService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.YearMonth;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SUB_MONTH_INVALID;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 1.0.0 Batch 2（3A + 4C + 5A）：门店订阅状态、独立 H5 自助续期（平台主商户号）、平台配置/人工补录/月度免单考核接口。
 */
@Tag(name = "酒吧 - 商业订阅与流水免单")
@RestController
@RequestMapping("/bar/sub")
@Validated
public class BarSubController {

    @Resource
    private BarSubscriptionService subscriptionService;
    @Resource
    private BarMonthlyWaiverJob monthlyWaiverJob;
    @Resource
    private BarPermService permService;
    @Resource
    private TenantService tenantService;

    @GetMapping("/status")
    @Operation(summary = "当前门店商业订阅状态、到期时间、本月真实通道免单进度与近期账单（店主/管理/看营业数可见）")
    public CommonResult<BarSubscriptionService.StatusVO> status() {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isCanAdmin() && !p.isCanSeeSales()) {
            permService.requireAdmin();
        }
        return success(subscriptionService.statusForShop(TenantContextHolder.getRequiredTenantId()));
    }

    @PostMapping("/checkout")
    @Operation(summary = "5A 独立 H5 / PC 网页自助缴费下单（收进平台自有主商户号 biz_scene=3；iOS 小程序严禁调用展示）")
    public CommonResult<BarSubscriptionService.CheckoutResult> checkout(@Valid @RequestBody CheckoutReqVO reqVO) {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isCanAdmin()) {
            permService.requireAdmin();
        }
        int kind = reqVO.getKind() == null ? BarShopSubBillDO.KIND_AI_MONTHLY : reqVO.getKind();
        int periods = reqVO.getPeriods() == null ? 1 : reqVO.getPeriods();
        return success(subscriptionService.createSaasCheckout(
                TenantContextHolder.getRequiredTenantId(), kind, periods, reqVO.getRequestId()));
    }

    @GetMapping("/bill-status")
    @Operation(summary = "查询 H5 自助缴费账单支付状态（可选安全触发一次主动查单）")
    public CommonResult<BarSubscriptionService.BillStatusVO> billStatus(
            @RequestParam("billId") Long billId,
            @RequestParam(value = "sync", required = false, defaultValue = "false") boolean sync) {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isCanAdmin()) {
            permService.requireAdmin();
        }
        return success(subscriptionService.billStatus(TenantContextHolder.getRequiredTenantId(), billId, sync));
    }

    // ========== 平台运维接口（仅 super_admin） ==========

    @PostMapping("/platform/init-trial")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "平台为门店初始化 5 天全功能免费试用（含基础年费最低 ¥2,000 校验）")
    public CommonResult<BarShopSubDO> platformInitTrial(@Valid @RequestBody InitTrialReqVO reqVO) {
        if (tenantService.getTenant(reqVO.getTenantId()) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        return success(subscriptionService.initNewShopTrial(
                reqVO.getTenantId(), reqVO.getRegisteredAt(), reqVO.getBaseAnnualFeeFen(), reqVO.getPlanType()));
    }

    @PostMapping("/platform/save")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "平台配置/调整门店销售方案、年费、有效期及单店免单月门槛覆写（如 80000 元）")
    public CommonResult<BarShopSubDO> platformSave(@Valid @RequestBody BarSubscriptionService.PlatformSaveReq reqVO) {
        if (reqVO.getTenantId() == null || tenantService.getTenant(reqVO.getTenantId()) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        return success(subscriptionService.platformSaveSub(reqVO));
    }

    @PostMapping("/platform/manual-renew")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "5A 兜底：平台对公人工补录续期（基础年费/月订阅/年费买断，基础年费不可低于 ¥2,000/年）")
    public CommonResult<BarShopSubBillDO> platformManualRenew(@Valid @RequestBody BarSubscriptionService.ManualRenewReq reqVO) {
        if (reqVO.getTenantId() == null || tenantService.getTenant(reqVO.getTenantId()) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        return success(subscriptionService.platformManualRenew(reqVO));
    }

    @GetMapping("/platform/global-threshold")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "查看平台全局默认月流水免单门槛（默认 6000000 分 = ¥60,000/月）")
    public CommonResult<Integer> platformGetThreshold() {
        return success(subscriptionService.getGlobalThresholdFen());
    }

    @PostMapping("/platform/global-threshold")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "修改平台全局默认月流水免单门槛（单位：分）")
    public CommonResult<Integer> platformSetThreshold(@Valid @RequestBody ThresholdReqVO reqVO) {
        return success(subscriptionService.setGlobalThresholdFen(reqVO.getThresholdFen()));
    }

    @PostMapping("/platform/run-waiver")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "平台手动触发指定月份的真实通道流水免单考核（支持单店或全量，幂等防重复免单）")
    public CommonResult<Object> platformRunWaiver(@Valid @RequestBody RunWaiverReqVO reqVO) {
        YearMonth ym = parseYm(reqVO.getBillingMonth());
        boolean incMock = Boolean.TRUE.equals(reqVO.getIncludeMock());
        if (reqVO.getTenantId() != null) {
            return success(subscriptionService.evaluateMonthlyWaiver(reqVO.getTenantId(), ym, incMock));
        }
        return success(monthlyWaiverJob.runForMonth(ym, incMock));
    }

    @GetMapping("/platform/shop-status")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "平台查看指定门店的商业订阅状态与免单进度")
    public CommonResult<BarSubscriptionService.StatusVO> platformShopStatus(@RequestParam("tenantId") Long tenantId) {
        if (tenantService.getTenant(tenantId) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        return success(subscriptionService.statusForShop(tenantId));
    }

    private static YearMonth parseYm(String s) {
        if (s == null || !s.trim().matches("\\d{4}-\\d{2}")) {
            throw exception(SUB_MONTH_INVALID);
        }
        try {
            return YearMonth.parse(s.trim());
        } catch (Exception e) {
            throw exception(SUB_MONTH_INVALID);
        }
    }

    @Data
    public static class CheckoutReqVO {
        private Integer kind;
        @Min(1)
        @Max(12)
        private Integer periods;
        @Size(max = 64)
        private String requestId;
    }

    @Data
    public static class InitTrialReqVO {
        @NotNull
        private Long tenantId;
        private LocalDateTime registeredAt;
        private Integer baseAnnualFeeFen;
        private String planType;
    }

    @Data
    public static class ThresholdReqVO {
        @NotNull
        @Min(100)
        private Integer thresholdFen;
    }

    @Data
    public static class RunWaiverReqVO {
        private Long tenantId;
        @NotNull
        private String billingMonth;
        /** 仅本机/联调验证可选，生产默认 false 严禁计入 mock */
        private Boolean includeMock;
    }

}
