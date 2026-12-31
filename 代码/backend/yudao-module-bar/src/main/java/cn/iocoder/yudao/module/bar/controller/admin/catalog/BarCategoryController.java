package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarCategoryRespVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarCategorySaveReqVO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarCatalogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 酒单分类的接口。看人人能看；增改删要"后台管理"（店主或者岗位开了后台管理的人，BarRoles.ADMIN）。
 */
@Tag(name = "酒吧 - 酒单分类")
@RestController
@RequestMapping("/bar/category")
@Validated
public class BarCategoryController {

    @Resource
    private BarCatalogService catalogService;

    @PostMapping("/create")
    @Operation(summary = "新增分类")
    @PreAuthorize("@barPermService.canModule('category', 'goods')")
    public CommonResult<Long> create(@Valid @RequestBody BarCategorySaveReqVO reqVO) {
        return success(catalogService.createCategory(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改分类")
    @PreAuthorize("@barPermService.canModule('category')")
    public CommonResult<Boolean> update(@Valid @RequestBody BarCategorySaveReqVO reqVO) {
        catalogService.updateCategory(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除分类")
    @PreAuthorize("@barPermService.canModule('category')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        catalogService.deleteCategory(id);
        return success(true);
    }

    @PostMapping("/reorder")
    @Operation(summary = "1.1.2 #8：批量更新分类排序（拖拽/上下移动持久化）")
    @PreAuthorize("@barPermService.canModule('category')")
    public CommonResult<Boolean> reorder(@RequestBody @jakarta.validation.constraints.Size(max = 200, message = "分类数量过多") List<Long> categoryIds) {
        catalogService.reorderCategories(categoryIds);
        return success(true);
    }

    @GetMapping("/list")
    @Operation(summary = "分类列表，带每个分类的商品数")
    public CommonResult<List<BarCategoryRespVO>> list() {
        List<BarCategoryRespVO> list = BeanUtils.toBean(catalogService.getCategoryList(), BarCategoryRespVO.class);
        list.forEach(c -> {
            if (c.getAllowSale() == null) c.setAllowSale(true);
            if (c.getAllowQrOrder() == null) c.setAllowQrOrder(true);
            if (c.getManageStockVisible() == null) c.setManageStockVisible(true);
            if (c.getDisplayMode() == null || c.getDisplayMode() < cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO.DISPLAY_SMALL
                    || c.getDisplayMode() > cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO.DISPLAY_NO_IMG) {
                c.setDisplayMode(cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO.DISPLAY_SMALL);
            }
            c.setProductCount(catalogService.countProductByCategory(c.getId()));
        });
        return success(list);
    }

}
