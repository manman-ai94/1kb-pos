package cn.iocoder.yudao.module.bar.controller.admin.module;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 增值模块的接口。看自己店开了哪些，谁都可以；给一家店开关模块，只有平台可以。
 */
@Tag(name = "酒吧 - 增值模块")
@RestController
@RequestMapping("/bar/module")
@Validated
public class BarModuleController {

    @Resource
    private BarModuleService moduleService;
    @Resource
    private TenantService tenantService;

    @GetMapping("/list")
    @Operation(summary = "所有的增值模块，和我这家店开了哪些")
    public CommonResult<List<ModuleVO>> list() {
        List<String> on = moduleService.getEnabledList();
        return success(BarModules.NAMES.entrySet().stream().map(e -> {
            ModuleVO vo = new ModuleVO();
            vo.setModule(e.getKey());
            vo.setName(e.getValue());
            vo.setEnabled(on.contains(e.getKey()));
            return vo;
        }).toList());
    }

    @PostMapping("/set")
    @Operation(summary = "平台给一家店开或关一个模块")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    public CommonResult<Boolean> set(@Valid @RequestBody SetVO reqVO) {
        if (tenantService.getTenant(reqVO.getTenantId()) == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        moduleService.set(reqVO.getTenantId(), reqVO.getModule(), reqVO.getEnabled());
        return success(true);
    }

    @GetMapping("/shop-list")
    @Operation(summary = "平台看某一家店开了哪些模块")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    public CommonResult<List<String>> shopList(@RequestParam("tenantId") Long tenantId) {
        return success(moduleService.getEnabledList(tenantId));
    }

    @Data
    public static class ModuleVO {
        private String module;
        private String name;
        private Boolean enabled;
    }

    @Data
    public static class SetVO {
        @NotNull(message = "请选店铺")
        private Long tenantId;
        @NotBlank(message = "请选模块")
        private String module;
        @NotNull(message = "请选开还是关")
        private Boolean enabled;
    }

}
