package cn.iocoder.yudao.module.bar.controller.admin.digest;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarDigestService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 每日经营小结的接口（增值模块）。进门先看这家店开没开通；要店主或者岗位有"看营业数"。
 * 其中花了多少、哪一类开销比平时高那两句（和支出、结余两个数）只给能"看账和提成"的人（见 BarDigestService）。
 * 日期都是营业日：往前最多 60 天、不给明天的，都从今天的营业日算（见 BarDigestService）。
 */
@Tag(name = "酒吧 - 每日经营小结")
@RestController
@RequestMapping("/bar/digest")
public class BarDigestController {

    @Resource
    private BarDigestService digestService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;

    @GetMapping("/get")
    @Operation(summary = "某一个营业日的小结。不填日期：关店了（今天的营业日交过班、现在没有进行中的班）是今天的，不然是昨天的")
    public CommonResult<BarDigestService.Digest> get(
            @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        moduleService.require(BarModules.DIGEST);
        permService.requireSeeSales();
        boolean withBooks = permService.current().isCanSeeBooks();
        return success(digestService.digest(date != null ? date : digestService.latestDate(), withBooks));
    }

}
