package cn.iocoder.yudao.module.bar.controller.admin.report;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.service.BarReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.3.0 Slice 5A · 独立财务报表接口（营业报表 #6、商品售卖状况 #5、桌台状况 #9）。
 * 统一走 BarPermService.requireBoardData() 权限校验；商品售卖状况额外自动套用员工分类范围 allowedCategoryIds。
 */
@Tag(name = "酒吧 - 财务报表")
@RestController
@RequestMapping("/bar/report")
public class BarReportController {

    @Resource
    private BarReportService reportService;

    @GetMapping("/biz")
    @Operation(summary = "#6 营业报表：按任意营业日单日或区间（默认今日）查询营业额、实收渠道明细、会员充扣与未结/签单")
    public CommonResult<BarReportService.BizReportVO> biz(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        return success(reportService.bizReport(fromDate, toDate));
    }

    @GetMapping("/goods-sales")
    @Operation(summary = "#5 商品售卖状况：支持销售(单品/套餐)与出品(纯单品拆包)双模式，自动套用员工分类权限")
    public CommonResult<BarReportService.GoodsSalesReportVO> goodsSales(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "mode", required = false) String mode,
            @RequestParam(value = "itemType", required = false) String itemType) {
        return success(reportService.goodsSalesReport(fromDate, toDate, mode, itemType));
    }

    @GetMapping("/table-status")
    @Operation(summary = "#9 桌台状况：单日营业日（默认今日）9 项指标（消费/已付/待付/后结/开台率/翻台率）与区域桌台排行下钻")
    public CommonResult<BarReportService.TableStatusReportVO> tableStatus(
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "areaId", required = false) Long areaId) {
        return success(reportService.tableStatusReport(date, areaId));
    }

}
