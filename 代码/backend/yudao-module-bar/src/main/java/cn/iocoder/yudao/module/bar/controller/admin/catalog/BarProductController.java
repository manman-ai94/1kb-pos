package cn.iocoder.yudao.module.bar.controller.admin.catalog;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bar.controller.admin.catalog.vo.*;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarCatalogService;
import cn.iocoder.yudao.module.bar.service.BarPhotoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 商品的接口（1.0.5 Batch 1 升级：支持多规格 SKU、商品配图安全上传与精简批量调整）。
 */
@Tag(name = "酒吧 - 商品")
@RestController
@RequestMapping("/bar/product")
@Validated
@BarRetryOnDeadlock
public class BarProductController {

    @Resource
    private BarCatalogService catalogService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarPermService permService;
    @Resource
    private BarPhotoService photoService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarStandardCatalogService standardCatalogService;

    @PostMapping("/create")
    @Operation(summary = "新增商品")
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<Long> create(@Valid @RequestBody BarProductSaveReqVO reqVO) {
        return success(catalogService.createProduct(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "修改商品")
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<Boolean> update(@Valid @RequestBody BarProductSaveReqVO reqVO) {
        catalogService.updateProduct(reqVO);
        return success(true);
    }

    @PostMapping("/batch-update")
    @Operation(summary = "1.0.5 Batch 1：商品精简批量调整（分类/上下架/存酒/档口/开关）")
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<Integer> batchUpdate(@Valid @RequestBody BarProductBatchReqVO reqVO) {
        return success(catalogService.batchUpdateProducts(reqVO));
    }

    @PostMapping("/batch-promo")
    @Operation(summary = "1.1.2 #10a-c：批量设置促销品、促销员与促销提成（固定额/比例）")
    @PreAuthorize("@barPermService.canModule('promo_goods')")
    public CommonResult<Integer> batchPromo(@Valid @RequestBody BarProductPromoBatchReqVO reqVO) {
        return success(catalogService.batchUpdatePromoProducts(reqVO));
    }

    @PostMapping("/batch-cost")
    @Operation(summary = "1.1.2 #12d/#13c：批量设置商品进价（严格校验成本价查看/管理权）")
    public CommonResult<Integer> batchCost(@Valid @RequestBody BarProductCostBatchReqVO reqVO) {
        return success(catalogService.batchUpdateProductCosts(reqVO));
    }

    @PostMapping("/photo-upload")
    @Operation(summary = "1.0.5 Batch 1 & 1.5.0 #14：上传商品配图/分类图标（≤4MB，仅 JPG/PNG/WEBP，保存时由后端挂靠防图床滥用）")
    @PreAuthorize("@barPermService.canModule('goods', 'category')")
    public CommonResult<PhotoVO> photoUpload(@RequestParam("file") MultipartFile file) throws IOException {
        BarPhotoService.checkSize(file.getSize());
        BarPhotoService.Saved saved = photoService.save(BarPhotoDO.BIZ_PRODUCT, file.getBytes());
        PhotoVO vo = new PhotoVO();
        vo.setId(saved.id());
        vo.setUrl(saved.url());
        return success(vo);
    }

    @PutMapping("/update-status")
    @Operation(summary = "改状态：在售、沽清、下架。要后台管理或商品白名单")
    @PreAuthorize("@barPermService.canModule('goods')")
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

    @Data
    public static class FeatureVO {
        @NotNull(message = "请选哪款酒")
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
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        catalogService.deleteProduct(id);
        return success(true);
    }

    @GetMapping("/standard-catalog")
    @Operation(summary = "1.6.0 #12 获取系统预置标准酒吧商品库（自动标注本店已存在同名商品）")
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarStandardCatalogService.CatalogResp> standardCatalog() {
        return success(standardCatalogService.getCatalogForCurrentShop());
    }

    @PostMapping("/standard-catalog/import")
    @Operation(summary = "1.6.0 #12 从标准商品库勾选一键导入商品（自动建分类、跳过同名不覆盖）")
    @PreAuthorize("@barPermService.canModule('goods')")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarStandardCatalogService.ImportResp> importStandardCatalog(
            @Valid @RequestBody cn.iocoder.yudao.module.bar.service.BarStandardCatalogService.ImportReq reqVO) {
        return success(standardCatalogService.importSelected(reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "一款商品（含多规格 SKU）")
    public CommonResult<BarProductRespVO> get(@RequestParam("id") Long id) {
        return success(catalogService.getProductResp(id));
    }

    @GetMapping("/page")
    @Operation(summary = "商品列表，分页（含多规格 SKU）")
    public CommonResult<PageResult<BarProductRespVO>> page(@Validated BarProductPageReqVO reqVO) {
        return success(catalogService.getProductPageResp(reqVO));
    }

    @Data
    public static class SoldOutVO {
        @NotNull(message = "请选是哪一款")
        private Long id;
        /** true 沽清，false 恢复在售 */
        @NotNull(message = "请选沽清还是在售")
        private Boolean soldOut;
    }

    @Data
    public static class PhotoVO {
        private Long id;
        private String url;
    }

}
