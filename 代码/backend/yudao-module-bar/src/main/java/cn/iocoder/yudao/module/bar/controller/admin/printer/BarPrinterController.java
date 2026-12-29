package cn.iocoder.yudao.module.bar.controller.admin.printer;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock;
import cn.iocoder.yudao.module.bar.service.BarPrinterRetryJob;
import cn.iocoder.yudao.module.bar.service.BarPrinterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.3.0 Slice 6A：云打印机中心接口（配置管理、云端注册、测试出票、任务查询与失败重试）。
 */
@Tag(name = "酒吧 - 云打印机中心")
@RestController
@RequestMapping("/bar/printer")
@Validated
@BarRetryOnDeadlock
public class BarPrinterController {

    @Resource
    private BarPrinterService printerService;
    @Resource
    private BarPrinterRetryJob printerRetryJob;

    @GetMapping("/vendors")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "获取支持的云打印机厂商列表及密钥就绪状态")
    public CommonResult<List<BarPrinterService.VendorVO>> vendors() {
        return success(printerService.listVendors());
    }

    @GetMapping("/list")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "获取本店全部云打印机配置")
    public CommonResult<List<BarPrinterService.PrinterVO>> list() {
        return success(printerService.listPrinters());
    }

    @PostMapping("/create")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "新增云打印机")
    public CommonResult<Long> create(@Valid @RequestBody SaveReqVO req) {
        return success(printerService.create(toCmd(req)));
    }

    @PostMapping("/update")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "修改云打印机配置")
    public CommonResult<Boolean> update(@Valid @RequestBody SaveReqVO req) {
        if (req.getId() == null) {
            throw invalidParamException("缺少打印机 ID");
        }
        printerService.update(toCmd(req));
        return success(true);
    }

    @PostMapping("/toggle")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "启用或停用云打印机")
    public CommonResult<Boolean> toggle(@Valid @RequestBody ToggleReqVO req) {
        printerService.toggle(req.getId(), Boolean.TRUE.equals(req.getEnabled()));
        return success(true);
    }

    @PostMapping("/delete")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "删除云打印机")
    public CommonResult<Boolean> delete(@Valid @RequestBody IdReqVO req) {
        printerService.delete(req.getId());
        return success(true);
    }

    @PostMapping("/register")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "向厂商云平台注册云打印机（未配真 Key 时自动沙盒模拟）")
    public CommonResult<BarPrinterService.ActionResultVO> register(@Valid @RequestBody IdReqVO req) {
        return success(printerService.register(req.getId()));
    }

    @PostMapping("/test-print")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "发送测试出票并返回小票文本预览")
    public CommonResult<BarPrinterService.ActionResultVO> testPrint(@Valid @RequestBody IdReqVO req) {
        return success(printerService.testPrint(req.getId()));
    }

    @GetMapping("/jobs")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "分页查询云打印任务记录与小票预览")
    public CommonResult<PageResult<BarPrinterService.PrintJobVO>> jobs(
            @RequestParam(value = "printerId", required = false) Long printerId,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return success(printerService.pageJobs(printerId, status, pageNo, pageSize));
    }

    @PostMapping("/job/retry")
    @PreAuthorize("@barPermService.canAdminOrWb('printer')")
    @Operation(summary = "重试失败的云打印任务")
    public CommonResult<BarPrinterService.ActionResultVO> retryJob(@Valid @RequestBody IdReqVO req) {
        return success(printerService.retryJob(req.getId()));
    }

    @PostMapping("/platform/retry-sweep")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.3.2 平台手动触发一轮云打印失败/滞留任务自动补打扫描")
    public CommonResult<Integer> platformRetrySweep(
            @RequestParam(value = "includeMock", required = false, defaultValue = "false") boolean includeMock) {
        return success(printerRetryJob.runSweepOnce(java.time.LocalDateTime.now(), includeMock));
    }

    private static BarPrinterService.SaveCmd toCmd(SaveReqVO req) {
        BarPrinterService.SaveCmd cmd = new BarPrinterService.SaveCmd();
        cmd.setId(req.getId());
        cmd.setName(req.getName());
        cmd.setEnabled(req.getEnabled());
        cmd.setPaperWidth(req.getPaperWidth());
        cmd.setVendor(req.getVendor());
        cmd.setSn(req.getSn());
        cmd.setSecretKey(req.getSecretKey());
        cmd.setCopies(req.getCopies());
        cmd.setSceneOutput(req.getSceneOutput());
        cmd.setSceneRunner(req.getSceneRunner());
        cmd.setSceneCashier(req.getSceneCashier());
        cmd.setSceneWine(req.getSceneWine());
        cmd.setOutputDeptIds(req.getOutputDeptIds());
        return cmd;
    }

    @Data
    public static class SaveReqVO {
        private Long id;
        @NotBlank(message = "请填写打印机名称")
        @Size(max = 40, message = "打印机名称最多 40 个字")
        private String name;
        private Boolean enabled;
        private Integer paperWidth;
        @NotBlank(message = "请选择云厂商")
        @Size(max = 24, message = "云厂商参数不对")
        private String vendor;
        @NotBlank(message = "请填写打印机编号 SN")
        @Size(max = 64, message = "打印机编号最多 64 位")
        private String sn;
        @Size(max = 128, message = "打印机秘钥最多 128 位")
        private String secretKey;
        @Min(value = 1, message = "打印份数最少 1 份")
        @Max(value = 5, message = "打印份数最多 5 份")
        private Integer copies;
        private Boolean sceneOutput;
        private Boolean sceneRunner;
        private Boolean sceneCashier;
        private Boolean sceneWine;
        @Size(max = 200, message = "关联出品部门过多")
        private List<Long> outputDeptIds;
    }

    @Data
    public static class ToggleReqVO {
        @NotNull(message = "请选择打印机")
        private Long id;
        @NotNull(message = "请指定启停状态")
        private Boolean enabled;
    }

    @Data
    public static class IdReqVO {
        @NotNull(message = "缺少 ID")
        private Long id;
    }
}
