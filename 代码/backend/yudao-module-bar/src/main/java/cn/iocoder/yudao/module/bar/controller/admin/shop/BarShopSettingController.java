package cn.iocoder.yudao.module.bar.controller.admin.shop;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSmsLogDO;
import cn.iocoder.yudao.module.bar.service.BarDeptService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarPhotoService;
import cn.iocoder.yudao.module.bar.service.BarShopSettingService;
import cn.iocoder.yudao.module.bar.service.BarSmsDispatchService;
import cn.iocoder.yudao.module.bar.service.BarStaffService;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.1.0 Batch 1：门店设置、经营参数升级、短信开关配置与短信发送记录控制器。
 * 核心业务逻辑全部收拢在 BarShopSettingService 与 BarSmsDispatchService。
 */
@Tag(name = "酒吧 - 门店设置与短信记录")
@RestController
@RequestMapping("/bar/shop-setting")
@Validated
public class BarShopSettingController {

    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarSmsDispatchService smsDispatchService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private TenantService tenantService;

    @GetMapping("/full")
    @Operation(summary = "读取完整门店设置（门面资料 + 经营参数 + 22项短信配置）")
    public CommonResult<BarShopSettingService.FullSettingDTO> getFull() {
        if (!permService.visiting()) {
            permService.requireModule("门店设置", "shop_set", "sms_log");
            shopSettingService.ensureShopCode();
            // 平台新建门店首次点开门店设置复制企业号时，顺手幂等补齐默认部门与预设职位，避免员工注册查店空选项
            deptService.ensureDefaultDept();
            staffService.getPositionList();
        }
        TenantDO tenant = tenantService.getTenant(TenantContextHolder.getRequiredTenantId());
        String fallbackName = tenant == null ? "" : tenant.getName();
        return success(shopSettingService.getFull(fallbackName));
    }

    @PostMapping("/profile")
    @Operation(summary = "保存门店门面资料（名称/简称/电话/地址坐标/营业星期时段/公告/证照图）")
    public CommonResult<Boolean> saveProfile(@RequestBody BarShopSettingService.ShopProfileDTO req) {
        permService.requireModule("门店资料", "shop_set");
        shopSettingService.saveProfile(req);
        return success(true);
    }

    @PostMapping("/params")
    @Operation(summary = "保存经营参数（自动抹零/开关/桌台6态颜色/定时清台与日结等）")
    public CommonResult<Boolean> saveParams(@RequestBody BarShopSettingService.ShopParamsDTO req) {
        // Helium P0-1 & Carbon P1-1：param_set 属 OWNER-only 模块，显式白名单仅含 shop_set 的非店主严禁越权改经营参数
        permService.requireModule("经营参数", "param_set");
        boolean isOwner = permService.current().isOwner();
        shopSettingService.saveParams(req, isOwner);
        return success(true);
    }

    @PostMapping("/sms-config")
    @Operation(summary = "保存全量 22 项短信开关与存酒到期提醒参数")
    public CommonResult<Boolean> saveSmsConfig(@RequestBody BarShopSettingService.SmsConfigDTO req) {
        permService.requireModule("短信配置", "sms_log");
        shopSettingService.saveSmsConfig(req);
        return success(true);
    }

    @PostMapping("/media-upload")
    @Operation(summary = "上传门店图片/门头照/LOGO/营业执照/食品经营许可证（复用 BarPhotoService 鉴权存取）")
    public CommonResult<MediaUploadRespVO> uploadMedia(@RequestParam("file") MultipartFile file) throws IOException {
        permService.requireModule("门店资料", "shop_set");
        BarPhotoService.checkSize(file.getSize());
        BarPhotoService.Saved saved = shopSettingService.uploadMediaPhoto(file.getBytes());
        MediaUploadRespVO vo = new MediaUploadRespVO();
        vo.setId(saved.id());
        vo.setUrl(saved.url());
        return success(vo);
    }

    @GetMapping("/sms-log/page")
    @Operation(summary = "分页查看门店短信发送记录（按类型/手机号后4位/状态筛选）")
    public CommonResult<PageResult<BarSmsLogDO>> pageSmsLogs(
            @RequestParam(value = "bizType", required = false) String bizType,
            @RequestParam(value = "phoneTail", required = false) String phoneTail,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "pageNo", defaultValue = "1") Integer pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") Integer pageSize) {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isReadOnly()) {
            if (BarPermService.hasExplicitWbModules(p)) {
                permService.requireModule("短信记录", "sms_log");
            } else if (!p.isCanAdmin() && !p.isCanSeeSales()) {
                permService.requireAdmin();
            }
        }
        return success(smsDispatchService.pageLogs(bizType, phoneTail, status, pageNo, pageSize, p.isOwner()));
    }

    @GetMapping("/sms-log/types")
    @Operation(summary = "获取短信记录业务类型筛选项")
    public CommonResult<List<Map<String, String>>> smsTypes() {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isReadOnly()) {
            if (BarPermService.hasExplicitWbModules(p)) {
                permService.requireModule("短信记录", "sms_log");
            } else if (!p.isCanAdmin() && !p.isCanSeeSales()) {
                permService.requireAdmin();
            }
        }
        return success(smsDispatchService.bizTypeOptions());
    }

    @Data
    public static class MediaUploadRespVO {
        private Long id;
        private String url;
    }
}
