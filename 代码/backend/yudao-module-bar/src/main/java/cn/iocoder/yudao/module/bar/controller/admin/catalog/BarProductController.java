package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductPageReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductRespVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarProductSaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.BarStatusReqVO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarCatalogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 商品的接口。看人人能看；增改删、改价、在售/沽清/下架要"后台管理"（店主或者岗位开了后台管理的人）；
 * 沽清、恢复在售（/sold-out）店里人人能点，只在在售和沽清之间切。平台进店时改的请求一律被 BarVisitGuard 拦下。
 */
@Tag(name = "酒吧 - 商品")
@RestController
@RequestMapping("/bar/product")
@Validated
public class BarProductController {

    @Resource
    private BarCatalogService catalogService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPermService permService;

    @PostMapping("/create")
    @Operation(summary = "新增商品")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Long> create(@Valid @RequestBody BarProductSaveReqVO reqVO) {
        return success(catalogService.createProduct(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改商品")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Boolean> update(@Valid @RequestBody BarProductSaveReqVO reqVO) {
        catalogService.updateProduct(reqVO);
        return success(true);
    }

    @PutMapping("/update-status")
    @Operation(summary = "改状态：在售、沽清、下架。要后台管理")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Boolean> updateStatus(@Valid @RequestBody BarStatusReqVO reqVO) {
        catalogService.updateProductStatus(reqVO.getId(), reqVO.getStatus());
        return success(true);
    }

    @PostMapping("/feature")
    @Operation(summary = "6.2 置顶到客人酒单、取消置顶（主理人推荐）。要能看营业数（老板看板上点的）")
    public CommonResult<Boolean> feature(@Valid @RequestBody FeatureVO reqVO) {
        permService.requireSeeSales();
        catalogService.setFeatured(reqVO.getId(), Boolean.TRUE.equals(reqVO.getOn()));
        return success(true);
    }

    @lombok.Data
    public static class FeatureVO {
        @jakarta.validation.constraints.NotNull(message = "请选哪款酒")
        private Long id;
        private Boolean on;
    }

    @PostMapping("/sold-out")
    @Operation(summary = "沽清或恢复在售。店里人人能点；下架的不行")
    public CommonResult<Boolean> soldOut(@Valid @RequestBody SoldOutVO reqVO) {
        catalogService.setSoldOut(reqVO.getId(), reqVO.getSoldOut());
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除商品")
    @PreAuthorize(BarRoles.ADMIN)
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        catalogService.deleteProduct(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "一款商品")
    public CommonResult<BarProductRespVO> get(@RequestParam("id") Long id) {
        return success(BeanUtils.toBean(catalogService.getProduct(id), BarProductRespVO.class));
    }

    @GetMapping("/page")
    @Operation(summary = "商品列表，分页")
    public CommonResult<PageResult<BarProductRespVO>> page(@Validated BarProductPageReqVO reqVO) {
        return success(BeanUtils.toBean(catalogService.getProductPage(reqVO), BarProductRespVO.class));
    }

    @Data
    public static class SoldOutVO {
        @NotNull(message = "请选是哪一款")
        private Long id;
        /** true 沽清，false 恢复在售 */
        @NotNull(message = "请选沽清还是在售")
        private Boolean soldOut;
    }

}
