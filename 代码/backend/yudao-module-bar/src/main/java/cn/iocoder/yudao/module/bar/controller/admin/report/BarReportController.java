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
 * 1.3.0 Slice 5A & 5B · 独立财务报表接口（营业报表 #6、商品售卖状况 #5、桌台状况 #9、服务员业绩表 #7、赠送报表 #8）。
 * 统一走 BarPermService.requireBoardData() + workbenchModules 白名单细权校验；
 * #5 自动套用员工分类范围 allowedCategoryIds；#7/#8 自动套用部门范围 viewDeptIds；#7 额外套用 canSeeBooks 提成隐私脱敏。
 */
@Tag(name = "酒吧 - 财务报表")
@RestController
@RequestMapping("/bar/report")
public class BarReportController {

    @Resource
    private BarReportService reportService;
    @Resource
    private cn.iocoder.yudao.module.bar.service.BarReportExtraService reportExtraService;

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

    @GetMapping("/waiter-perf")
    @Operation(summary = "#7 服务员业绩表：按营业日区间查询个人/团队(按部门)/无业绩服务员与实时阶梯+固定提成")
    public CommonResult<BarReportService.WaiterPerfReportVO> waiterPerf(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        return success(reportService.waiterPerfReport(fromDate, toDate));
    }

    @GetMapping("/waiter-perf/detail")
    @Operation(summary = "#7 服务员业绩下钻详情：按桌台分组展示该服务员点单商品、计提/不计提与单品固定提成明细")
    public CommonResult<BarReportService.WaiterPerfDetailVO> waiterPerfDetail(
            @RequestParam("staffId") Long staffId,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        return success(reportService.waiterPerfDetail(staffId, fromDate, toDate));
    }

    @GetMapping("/gifts")
    @Operation(summary = "#8 赠送报表：按人员汇总手动赠酒（含月度赠送限额）、按桌台聚合卡片与赠送占比/查看消费")
    public CommonResult<BarReportService.GiftReportVO> gifts(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        return success(reportService.giftReport(fromDate, toDate));
    }

    @GetMapping("/daily-summary")
    @Operation(summary = "1.4.0 #12 每日营业汇总表：默认近 7 天（上限 90 天），单次批量按营业日聚合营业额/实收/会员/6渠道")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarReportExtraService.DailySummaryReportVO> dailySummary(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate) {
        return success(reportExtraService.dailySummaryReport(fromDate, toDate));
    }

    @GetMapping("/promo")
    @Operation(summary = "1.4.0 #13 促销报表：4 维筛选、按桌台/按人员(个人+部门树)汇总促销金额与退款冲减后提成")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarReportExtraService.PromoReportVO> promo(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "tableNo", required = false) String tableNo,
            @RequestParam(value = "staffId", required = false) Long staffId,
            @RequestParam(value = "productId", required = false) Long productId) {
        return success(reportExtraService.promoReport(fromDate, toDate, tableNo, staffId, productId));
    }

    @GetMapping("/discount")
    @Operation(summary = "1.4.0 #14 优惠汇总表：折扣(实体代金券/折扣/抹零，0双算) + 礼券(发券与核销，含拉动消费)")
    public CommonResult<cn.iocoder.yudao.module.bar.service.BarReportExtraService.DiscountReportVO> discount(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return success(reportExtraService.discountReport(fromDate, toDate, keyword));
    }

}
