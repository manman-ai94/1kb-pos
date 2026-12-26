package cn.iocoder.yudao.module.bar.controller.admin.stock;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStockSupplierDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStockWarehouseDO;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarStockService;
import cn.iocoder.yudao.module.bar.service.BarWineRecycleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.1.0 Batch 3：酒水进销存五件套控制器（库存总览 / 采购入库 / 商品出库 / 库存盘点 / 回收酒水）。
 */
@Tag(name = "酒吧 - 酒水进销存与回收酒水")
@RestController
@RequestMapping("/bar")
@Validated
@BarRetryOnDeadlock
public class BarStockController {

    @Resource
    private BarStockService stockService;
    @Resource
    private BarWineRecycleService recycleService;

    // ========== 库房 & 供应商 ==========

    @GetMapping("/stock/warehouses")
    @Operation(summary = "库房列表（小店自动静默预置默认总库房）")
    public CommonResult<List<BarStockWarehouseDO>> warehouses() {
        return success(stockService.listWarehouses());
    }

    @GetMapping("/stock/suppliers")
    @Operation(summary = "供应商列表")
    public CommonResult<List<BarStockSupplierDO>> suppliers() {
        return success(stockService.listSuppliers());
    }

    @PostMapping("/stock/supplier/save")
    @Operation(summary = "新增或编辑供应商")
    public CommonResult<Long> saveSupplier(@Valid @RequestBody SupplierSaveVO req) {
        return success(stockService.saveSupplier(req.getId(), req.getName(), req.getContact(), req.getPhone(), req.getRemark()));
    }

    @PostMapping("/stock/supplier/delete")
    @Operation(summary = "删除供应商")
    public CommonResult<Boolean> deleteSupplier(@Valid @RequestBody IdVO req) {
        stockService.deleteSupplier(req.getId());
        return success(true);
    }

    // ========== 库存总览 / 流水穿透 / 一键进货 ==========

    @GetMapping("/stock/overview")
    @Operation(summary = "库存总览（仅展示 manage_stock=1 商品；支持分类/搜索/负库存一键看/库存预警一键看）")
    public CommonResult<BarStockService.StockOverviewVO> overview(
            @RequestParam(value = "warehouseId", required = false) Long warehouseId,
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "onlyNegative", defaultValue = "false") boolean onlyNegative,
            @RequestParam(value = "onlyWarn", defaultValue = "false") boolean onlyWarn) {
        return success(stockService.overview(warehouseId, categoryId, keyword, onlyNegative, onlyWarn));
    }

    @GetMapping("/stock/ledger")
    @Operation(summary = "商品库存增减变动流水穿透查询（支持单据类型与单据时间筛选）")
    public CommonResult<PageResult<BarStockService.StockLedgerVO>> ledger(
            @RequestParam("productId") Long productId,
            @RequestParam(value = "warehouseId", required = false) Long warehouseId,
            @RequestParam(value = "docType", required = false) String docType,
            @RequestParam(value = "fromDate", required = false) LocalDate fromDate,
            @RequestParam(value = "toDate", required = false) LocalDate toDate,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "30") int pageSize) {
        return success(stockService.productLedger(productId, warehouseId, docType, fromDate, toDate, pageNo, pageSize));
    }

    @PostMapping("/stock/restock-from-warn")
    @Operation(summary = "一键进货：按库存预警缺口自动生成待审核 CG 采购入库单草稿")
    public CommonResult<BarStockService.DocActionResult> restockFromWarn(@RequestBody(required = false) RestockVO req) {
        return success(stockService.createRestockDraftFromWarn(
                req == null ? null : req.getWarehouseId(),
                req == null ? null : req.getRequestId()));
    }

    // ========== 出入库与盘点单据（11 前缀双审核状态机） ==========

    @GetMapping("/stock/doc/page")
    @Operation(summary = "分页查询库存单据（支持 docType / direction / status 筛选）")
    public CommonResult<PageResult<BarStockService.StockDocVO>> pageDocs(
            @RequestParam(value = "docType", required = false) String docType,
            @RequestParam(value = "direction", required = false) Integer direction,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return success(stockService.pageDocs(docType, direction, status, pageNo, pageSize));
    }

    @PostMapping("/stock/doc/create")
    @Operation(summary = "新建出入库单或盘点单（CG/TL/BY/TH/BS/LY/PD）；未审核绝不动库存")
    public CommonResult<BarStockService.DocActionResult> createDoc(@Valid @RequestBody DocCreateVO req) {
        List<BarStockService.DocItemCmd> items = req.getItems().stream()
                .map(i -> new BarStockService.DocItemCmd(i.getProductId(), i.getSkuId(), i.getQty(), i.getUnitPriceFen(), i.getTotalPriceFen()))
                .toList();
        java.time.LocalDateTime parsedDocTime = parseDocTime(req.getDocTime());
        return success(stockService.createDoc(new BarStockService.CreateDocCmd(
                req.getDocType(), req.getWarehouseId(), req.getSupplierId(), req.getRemark(),
                req.getRequestId(), req.getApproveImmediately(), parsedDocTime, items)));
    }

    @PostMapping("/stock/doc/update")
    @Operation(summary = "1.1.3 #9 编辑待审核的采购入库/商品出库单据（修改明细商品与数量，可选直接审核）")
    public CommonResult<BarStockService.DocActionResult> updateDoc(@Valid @RequestBody DocUpdateVO req) {
        Long targetId = req.getId() != null ? req.getId() : req.getDocId();
        if (targetId == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请指定要编辑的单据 ID");
        }
        List<BarStockService.DocItemCmd> items = req.getItems().stream()
                .map(i -> new BarStockService.DocItemCmd(i.getProductId(), i.getSkuId(), i.getQty(), i.getUnitPriceFen(), i.getTotalPriceFen()))
                .toList();
        java.time.LocalDateTime parsedDocTime = parseDocTime(req.getDocTime());
        return success(stockService.updateDoc(new BarStockService.UpdateDocCmd(
                targetId, req.getDocType(), req.getSupplierId(), req.getClearSupplier(), req.getRemark(),
                req.getApproveImmediately(), parsedDocTime, items)));
    }

    private static java.time.LocalDateTime parseDocTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().replace('T', ' ');
        if (s.length() == 10) s = s + " 00:00:00";
        else if (s.length() == 16) s = s + ":00";
        try {
            return java.time.LocalDateTime.parse(s, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("单据时间格式不正确（示例：2026-12-26 20:00）");
        }
    }

    @PostMapping("/stock/doc/approve")
    @Operation(summary = "审核库存单据（FOR UPDATE 锁防并发双审）")
    public CommonResult<Boolean> approveDoc(@Valid @RequestBody IdVO req) {
        stockService.approveDoc(req.getId());
        return success(true);
    }

    @PostMapping("/stock/doc/unapprove")
    @Operation(summary = "撤销审核库存单据（反向冲回库存并写冲回流水；HS 单同步释放关联回收明细）")
    public CommonResult<Boolean> unapproveDoc(@Valid @RequestBody IdVO req) {
        stockService.unapproveDoc(req.getId());
        return success(true);
    }

    @PostMapping("/stock/doc/cancel")
    @Operation(summary = "取消/作废待审库存单据")
    public CommonResult<Boolean> cancelDoc(@Valid @RequestBody IdVO req) {
        stockService.cancelDoc(req.getId());
        return success(true);
    }

    @GetMapping("/stock/check/variance")
    @Operation(summary = "1.1.2 #13d 盘亏盘盈分析查询（支持 varianceType=all/loss/gain 与分类 categoryId 筛选）")
    public CommonResult<BarStockService.CheckVarianceReportVO> checkVariance(
            @RequestParam(value = "docId", required = false) Long docId,
            @RequestParam(value = "fromDate", required = false) LocalDate fromDate,
            @RequestParam(value = "toDate", required = false) LocalDate toDate,
            @RequestParam(value = "varianceType", required = false) String varianceType,
            @RequestParam(value = "categoryId", required = false) Long categoryId) {
        return success(stockService.checkVarianceAnalysis(docId, fromDate, toDate, varianceType, categoryId));
    }

    // ========== 回收酒水闭环 ==========

    @GetMapping("/wine-recycle/products")
    @Operation(summary = "可回收酒水轻量列表（普通员工可用，严禁暴露成本与库存余额）")
    public CommonResult<List<BarWineRecycleService.RecycleProductOpt>> recycleProducts() {
        return success(recycleService.listRecyclableProducts());
    }

    @GetMapping("/wine-recycle/list")
    @Operation(summary = "回收酒水列表与个人提成汇总（按角色与部门数据范围 view_dept_ids 自动过滤）")
    public CommonResult<BarWineRecycleService.RecycleListVO> recycleList(
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "onlyMine", defaultValue = "false") boolean onlyMine) {
        return success(recycleService.list(status, onlyMine));
    }

    @PostMapping("/wine-recycle/submit")
    @Operation(summary = "提交回收酒水报批（有回收审核权直接置已审；无权限置待审）")
    public CommonResult<BarWineRecycleService.SubmitResult> recycleSubmit(@Valid @RequestBody RecycleSubmitVO req) {
        List<BarWineRecycleService.ItemCmd> items = req.getItems().stream()
                .map(i -> new BarWineRecycleService.ItemCmd(i.getProductId(), i.getQty()))
                .toList();
        return success(recycleService.submit(new BarWineRecycleService.SubmitCmd(
                req.getTableId(), req.getTableNo(), req.getOrderId(), req.getRemark(), req.getRequestId(), items)));
    }

    @PostMapping("/wine-recycle/approve")
    @Operation(summary = "审核通过回收酒水")
    public CommonResult<Boolean> recycleApprove(@Valid @RequestBody IdVO req) {
        recycleService.approve(req.getId());
        return success(true);
    }

    @PostMapping("/wine-recycle/unapprove")
    @Operation(summary = "撤销回收审核（若已生成 HS 入库单硬拦截防止库存虚增）")
    public CommonResult<Boolean> recycleUnapprove(@Valid @RequestBody IdVO req) {
        recycleService.unapprove(req.getId());
        return success(true);
    }

    @PostMapping("/wine-recycle/cancel")
    @Operation(summary = "取消待审回收单")
    public CommonResult<Boolean> recycleCancel(@Valid @RequestBody IdVO req) {
        recycleService.cancel(req.getId());
        return success(true);
    }

    @PostMapping("/wine-recycle/stock-in")
    @Operation(summary = "人工勾选全部或部分已审未入库回收明细生成 HS 回收入库单（FOR UPDATE 防与日结双入库）")
    public CommonResult<BarStockService.DocActionResult> recycleStockIn(@Valid @RequestBody RecycleStockInVO req) {
        return success(recycleService.stockInManual(req.getRecycleItemIds(), req.getWarehouseId(), req.getRequestId()));
    }

    // ========== VO ==========

    @Data
    public static class IdVO {
        @NotNull(message = "缺少单据编号")
        private Long id;
    }

    @Data
    public static class RestockVO {
        private Long warehouseId;
        private String requestId;
    }

    @Data
    public static class SupplierSaveVO {
        private Long id;
        @NotBlank(message = "请填写供应商名称")
        private String name;
        private String contact;
        private String phone;
        private String remark;
    }

    @Data
    public static class DocItemVO {
        @NotNull(message = "请选择商品")
        private Long productId;
        private Long skuId;
        @NotNull(message = "请填写数量")
        @Min(value = 0, message = "数量不能为负")
        @Max(value = 100000, message = "单行数量不能超过 100000")
        private Long qty;
        @Min(value = 0, message = "单价不能为负")
        @Max(value = 100000000, message = "单价过大")
        private Integer unitPriceFen;
        @Min(value = 0, message = "总价不能为负")
        @Max(value = 1000000000L, message = "总价过大")
        private Long totalPriceFen;
    }

    @Data
    public static class DocCreateVO {
        @NotBlank(message = "请指定单据类型")
        private String docType;
        private Long warehouseId;
        private Long supplierId;
        private String remark;
        private String requestId;
        private Boolean approveImmediately;
        /** 1.1.2 #13b：单据业务时间（yyyy-MM-dd HH:mm 或 yyyy-MM-dd HH:mm:ss，留空默认当前时刻） */
        private String docTime;
        @Valid
        @NotEmpty(message = "请至少添加 1 款商品")
        private List<DocItemVO> items;
    }

    @Data
    public static class DocUpdateVO {
        private Long id;
        private Long docId;
        private String docType;
        private Long supplierId;
        private Boolean clearSupplier;
        private String remark;
        private Boolean approveImmediately;
        private String docTime;
        @Valid
        @NotEmpty(message = "请至少保留 1 款商品")
        private List<DocItemVO> items;
    }

    @Data
    public static class RecycleItemVO {
        @NotNull(message = "请选择商品")
        private Long productId;
        @NotNull(message = "请填写数量")
        @Min(value = 1, message = "回收数量至少为 1")
        @Max(value = 10000, message = "单款回收数量不能超过 10000")
        private Integer qty;
    }

    @Data
    public static class RecycleSubmitVO {
        private Long tableId;
        private String tableNo;
        private Long orderId;
        private String remark;
        private String requestId;
        @Valid
        @NotEmpty(message = "请至少选择 1 款酒水")
        private List<RecycleItemVO> items;
    }

    @Data
    public static class RecycleStockInVO {
        @NotEmpty(message = "请至少勾选 1 条回收明细")
        private List<Long> recycleItemIds;
        private Long warehouseId;
        private String requestId;
    }
}
