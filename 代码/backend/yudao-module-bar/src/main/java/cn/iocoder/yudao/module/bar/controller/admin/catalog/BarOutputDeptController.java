package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarOutputDeptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.3.0 Slice 2：出品部门管理接口（增删改查 + 批量绑定/解绑商品；单商品仅归属 1 个出品部门）。
 */
@Tag(name = "酒吧 - 出品部门管理")
@RestController
@RequestMapping("/bar/output-dept")
@Validated
@BarRetryOnDeadlock
public class BarOutputDeptController {

    @Resource
    private BarOutputDeptService outputDeptService;

    @GetMapping("/list")
    @Operation(summary = "获取本店全部出品部门及关联商品 ID 列表")
    public CommonResult<List<BarOutputDeptService.OutputDeptVO>> list() {
        return success(outputDeptService.listAll());
    }

    @PostMapping("/create")
    @PreAuthorize("@barPermService.canModule('out_dept')")
    @Operation(summary = "新增出品部门")
    public CommonResult<Long> create(@Valid @RequestBody SaveVO req) {
        return success(outputDeptService.create(req.getName(), req.getSort(), req.getStatus()));
    }

    @PostMapping("/update")
    @PreAuthorize("@barPermService.canModule('out_dept')")
    @Operation(summary = "编辑出品部门")
    public CommonResult<Boolean> update(@Valid @RequestBody SaveVO req) {
        outputDeptService.update(req.getId(), req.getName(), req.getSort(), req.getStatus());
        return success(true);
    }

    @PostMapping("/delete")
    @PreAuthorize("@barPermService.canModule('out_dept')")
    @Operation(summary = "删除出品部门（自动解绑其名下商品）")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdVO req) {
        outputDeptService.delete(req.getId());
        return success(true);
    }

    @PostMapping("/bind-products")
    @PreAuthorize("@barPermService.canModule('out_dept')")
    @Operation(summary = "批量绑定商品到出品部门（单商品仅 1 个出品部门，默认整组同步，自动覆盖旧归属）")
    public CommonResult<Integer> bindProducts(@Valid @RequestBody BindProductsVO req) {
        boolean replace = req.getReplace() == null || Boolean.TRUE.equals(req.getReplace());
        return success(outputDeptService.bindProducts(req.getId(), req.getProductIds(), replace));
    }

    @PostMapping("/unbind-products")
    @PreAuthorize("@barPermService.canModule('out_dept')")
    @Operation(summary = "批量解绑商品的出品部门归属")
    public CommonResult<Integer> unbindProducts(@Valid @RequestBody UnbindProductsVO req) {
        return success(outputDeptService.unbindProducts(req.getId(), req.getProductIds()));
    }

    @Data
    public static class SaveVO {
        private Long id;
        @NotBlank(message = "请填写出品部门名称")
        @Size(max = 24, message = "出品部门名称最多 24 个字")
        private String name;
        private Integer sort;
        @Min(value = 0, message = "状态不对")
        @Max(value = 1, message = "状态不对")
        private Integer status;
    }

    @Data
    public static class IdVO {
        @NotNull(message = "请选择出品部门")
        private Long id;
    }

    @Data
    public static class BindProductsVO {
        @NotNull(message = "请选择出品部门")
        private Long id;
        @Size(max = 2000, message = "单次最多关联 2000 款商品")
        private List<Long> productIds;
        /** 默认 true：整组同步（取消勾选自动解绑）；false：增量追加绑定 */
        private Boolean replace;
    }

    @Data
    public static class UnbindProductsVO {
        /** 可选：传了仅解绑当前归属该出品部门的商品；不传则无条件清零这些商品的出品部门 */
        private Long id;
        @NotEmpty(message = "请选择要解绑的商品")
        @Size(max = 2000, message = "单次最多解绑 2000 款商品")
        private List<Long> productIds;
    }
}
