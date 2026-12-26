package cn.iocoder.yudao.module.bar.controller.admin.onboarding;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.service.BarMerchantApplyService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarSensitiveFileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 4（7A + 8A）：敏感证照 AES-256-GCM 私有加密上传/短效看图 + 支付通道自助进件预审与法人扫码确认接口。
 * 严守权限隔离：普通店员/店长一律不得上传、查看或操作进件证照，仅限本店店主本人与平台管理员。
 */
@Tag(name = "酒吧 - 支付进件与敏感证照治理")
@RestController
@RequestMapping("/bar/kyc")
@Validated
public class BarMerchantApplyController {

    @Resource
    private BarSensitiveFileService sensitiveFileService;
    @Resource
    private BarMerchantApplyService merchantApplyService;
    @Resource
    private BarPermService permService;

    private void requireShopOwnerOnly() {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() || p.isReadOnly()) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
    }

    @PostMapping(value = "/file-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ApiAccessLog(requestEnable = false, responseEnable = false)
    @Operation(summary = "上传支付进件敏感证照（AES-256-GCM 私有加密，严禁入 bar_photo，仅本店店主）")
    public CommonResult<BarSensitiveFileService.UploadResult> uploadFile(
            @RequestParam("bizType") String bizType,
            @RequestParam("file") MultipartFile file) throws IOException {
        requireShopOwnerOnly();
        if (file == null || file.isEmpty()) {
            throw exception(SENSITIVE_FILE_TYPE_INVALID);
        }
        if (file.getSize() > BarSensitiveFileService.MAX_BYTES) {
            throw exception(SENSITIVE_FILE_TOO_BIG);
        }
        return success(sensitiveFileService.upload(
                TenantContextHolder.getRequiredTenantId(), bizType, file.getBytes()));
    }

    @GetMapping("/file-view")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(requestEnable = false, responseEnable = false, sanitizeKeys = {"sig"})
    @Operation(summary = "120 秒短效 HMAC 签名链接读取解密证照（严禁缓存、防篡改防跨店）")
    public ResponseEntity<byte[]> viewFile(@RequestParam("id") Long id,
                                           @RequestParam("tid") Long tenantId,
                                           @RequestParam("exp") long exp,
                                           @RequestParam("sig") String sig) {
        try {
            BarSensitiveFileService.DecryptedFile f = sensitiveFileService.loadBySignedToken(id, tenantId, exp, sig);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(f.mime()))
                    .cacheControl(CacheControl.noStore().mustRevalidate())
                    .header(HttpHeaders.PRAGMA, "no-cache")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(f.bytes());
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN).build();
        }
    }

    @PostMapping("/apply-save")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"legalIdNo", "bankNo", "creditCode", "legalName"})
    @Operation(summary = "保存/更新支付进件资料草稿（敏感字段 AES-GCM 加密存库、回脱敏串，仅本店店主）")
    public CommonResult<BarMerchantApplyService.ApplyDetailVO> saveApply(@Valid @RequestBody BarMerchantApplyService.SaveApplyReq req) {
        requireShopOwnerOnly();
        return success(merchantApplyService.saveDraft(TenantContextHolder.getRequiredTenantId(), req));
    }

    @GetMapping("/apply-detail")
    @Operation(summary = "查看本店进件进度与脱敏资料（含法人微信扫码意愿确认位 signUrl，仅本店店主或平台）")
    public CommonResult<BarMerchantApplyService.ApplyDetailVO> applyDetail() {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isReadOnly()) {
            throw exception(SENSITIVE_FILE_DENIED);
        }
        return success(merchantApplyService.getLatestForShop(TenantContextHolder.getRequiredTenantId()));
    }

    @PostMapping("/apply-precheck")
    @Operation(summary = "执行境内 OCR+规则进件资料预审（返回逐项红绿灯，仅本店店主）")
    public CommonResult<BarMerchantApplyService.PrecheckResult> precheck() {
        requireShopOwnerOnly();
        return success(merchantApplyService.precheck(TenantContextHolder.getRequiredTenantId()));
    }

    @PostMapping("/apply-submit")
    @Operation(summary = "预审通过后提交通道进件（返回法人微信扫码意愿确认位 signUrl，仅本店店主）")
    public CommonResult<BarMerchantApplyService.ApplyDetailVO> submit() {
        requireShopOwnerOnly();
        return success(merchantApplyService.submit(TenantContextHolder.getRequiredTenantId()));
    }

    @PostMapping("/apply-sync")
    @Operation(summary = "主动同步上游通道进件审核状态（通过则自动激活 Batch 1 门店特约号路由）")
    public CommonResult<BarMerchantApplyService.ApplyDetailVO> sync() {
        requireShopOwnerOnly();
        return success(merchantApplyService.syncStatus(TenantContextHolder.getRequiredTenantId()));
    }

    @GetMapping("/platform/list")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @ApiAccessLog(responseEnable = false)
    @Operation(summary = "1.2.0 平台跨租户分页查询特约商户进件申请单（严格脱敏）")
    public CommonResult<cn.iocoder.yudao.framework.common.pojo.PageResult<BarMerchantApplyService.PlatformApplySummaryVO>> platformList(
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return success(merchantApplyService.platformList(pageNo, pageSize, status, keyword));
    }

    @GetMapping("/platform/detail")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @ApiAccessLog(responseEnable = false)
    @Operation(summary = "1.2.0 平台跨租户查看进件详情与 120 秒短效加密证照看图链接（严禁明文入日志）")
    public CommonResult<BarMerchantApplyService.PlatformApplyDetailVO> platformDetail(
            @RequestParam("applyId") Long applyId) {
        return success(merchantApplyService.platformDetail(applyId));
    }

    @PostMapping("/platform/approve")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台确认通道过审并回写特约商户号（自动激活 Batch 1 bar_pay_merchant_route）")
    public CommonResult<BarMerchantApplyService.ApplyDetailVO> platformApprove(@Valid @RequestBody PlatformApproveReq req) {
        return success(merchantApplyService.platformApprove(req.getApplyId(), req.getSubMchId(), req.getChannelAppId()));
    }

    @Data
    public static class PlatformApproveReq {
        @NotNull(message = "请选择进件单")
        private Long applyId;
        @NotBlank(message = "请填特约商户号 sub_mch_id")
        private String subMchId;
        private String channelAppId;
    }
}
