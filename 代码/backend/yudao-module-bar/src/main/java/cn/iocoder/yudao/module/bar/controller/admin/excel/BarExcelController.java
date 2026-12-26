package cn.iocoder.yudao.module.bar.controller.admin.excel;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.http.HttpUtils;
import cn.iocoder.yudao.module.bar.service.BarExcelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.2.0 Apache Fesod 流式 Excel 迁店导表与四大财务对账导出控制器（/bar/excel/**）。
 */
@Tag(name = "酒吧 - Apache Fesod Excel 迁店导表与财务导出")
@RestController
@RequestMapping("/bar/excel")
public class BarExcelController {

    private static final String XLSX_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Resource
    private BarExcelService excelService;

    @GetMapping("/{type}/template")
    @Operation(summary = "下载迁店导表标准 .xlsx 模板（menu / member / wine）")
    public void template(@PathVariable("type") String type, HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.buildTemplate(type);
        String name = switch (type.toLowerCase()) {
            case "menu" -> "1Kb-酒单SKU导入模板.xlsx";
            case "member" -> "1Kb-老店会员储值导入模板.xlsx";
            case "wine" -> "1Kb-老店在存酒台账导入模板.xlsx";
            default -> "1Kb-导表模板.xlsx";
        };
        writeXlsx(response, name, bytes);
    }

    @PostMapping("/{type}/preview")
    @Operation(summary = "流式解析并校验 .xlsx 文件（错误行/异常高价高额行自动置顶）")
    public CommonResult<BarExcelService.PreviewResp> preview(@PathVariable("type") String type,
                                                             @RequestParam("file") MultipartFile file) {
        return success(excelService.preview(type, file));
    }

    @PostMapping("/{type}/commit")
    @Operation(summary = "凭 requestId 幂等单事务原子入库（默认跳过同名商品/同手机号）")
    public CommonResult<BarExcelService.CommitResp> commit(@PathVariable("type") String type,
                                                           @RequestBody BarExcelService.CommitReq req) {
        return success(excelService.commit(type, req));
    }

    @GetMapping("/{type}/export")
    @Operation(summary = "导出本店当前酒单/会员/在存酒 .xlsx（防公式注入 + 权限脱敏）")
    public void exportBiz(@PathVariable("type") String type, HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.exportBizData(type);
        String name = switch (type.toLowerCase()) {
            case "menu" -> "1Kb-酒单SKU台账.xlsx";
            case "member" -> "1Kb-会员储值台账.xlsx";
            case "wine" -> "1Kb-在存酒台账.xlsx";
            default -> "1Kb-导出台账.xlsx";
        };
        writeXlsx(response, name, bytes);
    }

    @GetMapping("/export/monthly-revenue")
    @Operation(summary = "导出①：月度营业实收与收款渠道/退款对账总表（.xlsx）")
    public void exportMonthlyRevenue(@RequestParam(value = "month", required = false) String month,
                                     HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.exportMonthlyRevenue(month);
        String tag = (month == null || month.isBlank()) ? "本月" : month.trim();
        writeXlsx(response, "1Kb-月度营业与收款退款对账-" + tag + ".xlsx", bytes);
    }

    @GetMapping("/export/shift-blind")
    @Operation(summary = "导出②：交班盲盘与现金收支明细表（.xlsx）")
    public void exportShiftBlind(@RequestParam(value = "month", required = false) String month,
                                 @RequestParam(value = "fromDate", required = false) LocalDate fromDate,
                                 @RequestParam(value = "toDate", required = false) LocalDate toDate,
                                 HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.exportShiftBlind(month, fromDate, toDate);
        String tag = (month == null || month.isBlank()) ? "近期" : month.trim();
        writeXlsx(response, "1Kb-交班盲盘与现金收支明细-" + tag + ".xlsx", bytes);
    }

    @GetMapping("/export/inventory")
    @Operation(summary = "导出③：进销存11类单据、库存台账与盘点盈亏差异表（.xlsx）")
    public void exportInventory(@RequestParam(value = "fromDate", required = false) LocalDate fromDate,
                                @RequestParam(value = "toDate", required = false) LocalDate toDate,
                                HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.exportInventory(fromDate, toDate);
        writeXlsx(response, "1Kb-进销存台账单据与盘点差异.xlsx", bytes);
    }

    @GetMapping("/export/commission")
    @Operation(summary = "导出④：员工月度有效业绩与提成核算表（.xlsx）")
    public void exportCommission(@RequestParam(value = "month", required = false) String month,
                                 HttpServletResponse response) throws IOException {
        byte[] bytes = excelService.exportMonthlyCommission(month);
        String tag = (month == null || month.isBlank()) ? "本月" : month.trim();
        writeXlsx(response, "1Kb-员工月度业绩与提成核算-" + tag + ".xlsx", bytes);
    }

    private static void writeXlsx(HttpServletResponse response, String filename, byte[] bytes) throws IOException {
        response.setHeader("Content-Disposition", "attachment;filename=" + HttpUtils.encodeUtf8(filename));
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Cache-Control", "no-store, private");
        response.setHeader("Pragma", "no-cache");
        response.setContentType(XLSX_CONTENT_TYPE);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }
}
