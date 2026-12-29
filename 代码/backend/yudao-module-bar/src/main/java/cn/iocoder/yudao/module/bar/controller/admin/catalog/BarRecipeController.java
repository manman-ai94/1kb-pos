package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarRecipeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 商品做法管理接口（1.0.5 Batch 3）：
 * - 做法组列表（含组内做法与已关联商品ID，0 N+1）；
 * - 新增/修改/删除做法组、按分组批量关联商品（仅管理层 ADMIN）；
 * - 加价做法销量统计（按订单不可变快照聚合，绝不污染商品库）。
 */
@Tag(name = "酒吧 - 商品做法管理")
@RestController
@RequestMapping("/bar/recipe")
@BarRetryOnDeadlock
public class BarRecipeController {

    @Resource
    private BarRecipeService recipeService;

    @GetMapping("/list")
    @Operation(summary = "全部做法组（含组内选项与关联商品ID）")
    public CommonResult<List<BarRecipeService.RecipeGroupVO>> list() {
        return success(recipeService.listGroups());
    }

    @PostMapping("/save")
    @Operation(summary = "新增或修改做法组（含组内做法与可选关联商品）")
    @PreAuthorize("@barPermService.canModule('recipe')")
    public CommonResult<Long> save(@Valid @RequestBody BarRecipeService.SaveGroupReq req) {
        return success(recipeService.saveGroup(req));
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除做法组（不影响历史订单快照）")
    @PreAuthorize("@barPermService.canModule('recipe')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        recipeService.deleteGroup(id);
        return success(true);
    }

    @PostMapping("/delete")
    @Operation(summary = "删除做法组 POST 兼容入口（防小程序/代理层拦截 DELETE）")
    @PreAuthorize("@barPermService.canModule('recipe')")
    public CommonResult<Boolean> deleteByPost(@RequestParam("id") Long id) {
        recipeService.deleteGroup(id);
        return success(true);
    }

    @PostMapping("/bind-products")
    @Operation(summary = "按做法组批量关联商品")
    @PreAuthorize("@barPermService.canModule('recipe')")
    public CommonResult<Integer> bindProducts(@Valid @RequestBody BindProductsReqVO req) {
        return success(recipeService.bindGroupProducts(req.getGroupId(), req.getProductIds()));
    }

    @GetMapping("/sales-stats")
    @Operation(summary = "做法加价销量统计（1A：按订单不可变快照聚合，不污染商品库）")
    public CommonResult<List<BarRecipeService.RecipeSalesStatVO>> salesStats(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "paidOnly", required = false) Boolean paidOnly,
            @RequestParam(value = "days", required = false) Integer days) {
        return success(recipeService.salesStats(from, to, paidOnly, days));
    }

    @Data
    public static class BindProductsReqVO {
        @NotNull(message = "请选择做法组")
        private Long groupId;
        private List<Long> productIds;
    }

}
