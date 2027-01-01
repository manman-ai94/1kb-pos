package cn.iocoder.yudao.module.bar.controller.admin.onboarding;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.controller.admin.auth.BarAuthController;
import cn.iocoder.yudao.module.bar.service.BarAiOnboardingVisionService;
import cn.iocoder.yudao.module.bar.service.BarOnboardingService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSmsCodeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.0.0 Batch 4（8A）：30 秒零人工开店注册 + AI 拍酒单/报桌号预览核价一键导入接口。
 */
@Tag(name = "酒吧 - AI 零人工自助开店")
@RestController
@RequestMapping("/bar/onboarding")
@Validated
public class BarOnboardingController {

    @Resource
    private BarOnboardingService onboardingService;
    @Resource
    private BarPermService permService;

    @PostMapping("/sms-send")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "30 秒开店发送注册短信验证码")
    public CommonResult<BarSmsCodeService.SendResult> smsSend(@Valid @RequestBody SmsReq req, HttpServletRequest request) {
        return success(onboardingService.sendRegisterSms(req.getPhone(), BarAuthController.clientIp(request)));
    }

    @PostMapping("/register")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "smsCode", "accessToken", "refreshToken"})
    @Operation(summary = "30 秒手机号自助开店（自动初始化「店铺」套餐、3个默认岗位、5天全功能试用、代理锁绑与登录态）")
    public CommonResult<BarOnboardingService.RegisterResp> register(@Valid @RequestBody BarOnboardingService.RegisterReq req,
                                                                    HttpServletRequest request) {
        return success(onboardingService.registerShop30s(req, BarAuthController.clientIp(request)));
    }

    @PostMapping("/menu-preview")
    @Operation(summary = "AI 拍纸质酒单/粘贴文本解析预览（Java BigDecimal 精确转分并标红异常价）")
    public CommonResult<BarAiOnboardingVisionService.MenuPreviewResult> menuPreview(@RequestBody MenuPreviewReq req) {
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly() || !permService.canModule("goods")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "商品AI导入");
        }
        return success(onboardingService.previewMenu(
                TenantContextHolder.getRequiredTenantId(),
                req == null ? null : req.getRawText(),
                req == null ? null : req.getImageBase64()));
    }

    @PostMapping("/menu-confirm")
    @Operation(summary = "老板核对确认后单事务一键导入酒单（同名商品跳过不覆盖，拦截异常价）")
    public CommonResult<BarOnboardingService.MenuImportResult> menuConfirm(@Valid @RequestBody MenuConfirmReq req) {
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly() || !permService.canModule("goods")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "商品AI导入");
        }
        return success(onboardingService.confirmMenuImport(TenantContextHolder.getRequiredTenantId(), req.getItems()));
    }

    @PostMapping("/tables-preview")
    @Operation(summary = "AI 口述/手打桌台布局解析预览")
    public CommonResult<BarAiOnboardingVisionService.TablePreviewResult> tablesPreview(@Valid @RequestBody TablePreviewReq req) {
        permService.requireAdmin();
        return success(onboardingService.previewTables(TenantContextHolder.getRequiredTenantId(), req.getRawText()));
    }

    @PostMapping("/tables-confirm")
    @Operation(summary = "老板核对确认后单事务一键导入区域与桌台（同号桌跳过不覆盖）")
    public CommonResult<BarOnboardingService.TableImportResult> tablesConfirm(@Valid @RequestBody TableConfirmReq req) {
        permService.requireAdmin();
        return success(onboardingService.confirmTablesImport(TenantContextHolder.getRequiredTenantId(), req.getTables()));
    }

    @Data
    public static class SmsReq {
        @NotBlank(message = "请填手机号")
        private String phone;
    }

    @Data
    public static class MenuPreviewReq {
        private String rawText;
        private String imageBase64;
    }

    @Data
    public static class MenuConfirmReq {
        @NotEmpty(message = "请至少确认一款商品")
        private List<BarOnboardingService.MenuConfirmItem> items;
    }

    @Data
    public static class TablePreviewReq {
        @NotBlank(message = "请输入区域和桌台描述")
        private String rawText;
    }

    @Data
    public static class TableConfirmReq {
        @NotEmpty(message = "请至少确认一张桌台")
        private List<BarOnboardingService.TableConfirmItem> tables;
    }
}
