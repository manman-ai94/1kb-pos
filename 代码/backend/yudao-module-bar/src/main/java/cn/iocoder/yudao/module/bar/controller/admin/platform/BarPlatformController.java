package cn.iocoder.yudao.module.bar.controller.admin.platform;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.service.BarPlatformService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.2.0 平台超管跨租户总览与软冻结接口（仅限 super_admin，且叠加 BarPlatformApiGuard 租户 1 守门）。
 */
@Tag(name = "酒吧 - 平台超管总控")
@RestController
@RequestMapping("/bar/platform")
@Validated
public class BarPlatformController {

    @Resource
    private BarPlatformService platformService;

    @GetMapping("/shops")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "跨租户分页汇总全平台门店：店主账号、开通模块、订阅到期、近7日通道净实收与占比、孤儿单数与软冻结状态")
    public CommonResult<PageResult<BarPlatformService.ShopOverviewVO>> shops(
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "frozen", required = false) Boolean frozen,
            @RequestParam(value = "includeMock", defaultValue = "false") boolean includeMock) {
        return success(platformService.pageShops(pageNo, pageSize, keyword, frozen, includeMock));
    }

    @PostMapping("/shop-freeze")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台软冻结或解冻指定门店（冻结态拦截业务写操作，放行只读查账与数据导出）")
    public CommonResult<BarPlatformService.ShopFreezeRespVO> shopFreeze(@Valid @RequestBody ShopFreezeReqVO reqVO) {
        return success(platformService.setShopFreeze(reqVO.getTenantId(), Boolean.TRUE.equals(reqVO.getFrozen()), reqVO.getReason()));
    }

    @Data
    public static class ShopFreezeReqVO {
        @NotNull(message = "请指定门店编号")
        private Long tenantId;
        @NotNull(message = "请指明冻结还是解冻")
        private Boolean frozen;
        @Size(max = 200, message = "原因最多 200 个字")
        private String reason;
    }
}
