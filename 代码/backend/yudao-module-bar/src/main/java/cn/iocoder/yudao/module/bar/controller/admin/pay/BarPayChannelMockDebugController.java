package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarPayChannelService;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannelMockProbe;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 模拟通道的探头接口（0.6.9）：只给本机的自动测试用（tests/v69-pay-safety.test.mjs）。
 *
 * **这个类带着 @Profile("local")：只有本机开发那套配置才会有这两个接口，体验环境（tiyan）、正式环境里它根本不存在**，
 * 请求过去是 404（没登录是 401）。不许把这个注解去掉、换成别的配置名，测试文件里有一条专门守着。
 * 另外两道：要登录、要后台管理；只能看、只能安排自己店里的支付流水号。探头本身不是 local 时也是空壳（BarPayChannelMockProbe）。
 */
@Tag(name = "酒吧 - 支付通道（本机测试用）")
@Profile("local")
@RestController
@RequestMapping("/bar/pay/channel-mock-debug")
@Validated
public class BarPayChannelMockDebugController {

    @Resource
    private BarPayChannelMockProbe probe;
    @Resource
    private BarPayChannelService channelService;

    @GetMapping
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "本机测试用：模拟通道对这一笔（支付流水号）的退款、关单各被调了几次，有几次是在数据库事务里调的")
    public CommonResult<BarPayChannelMockProbe.Stats> stats(@RequestParam("payNo") String payNo) {
        channelService.requireOwnPayNo(payNo);
        return success(probe.stats(payNo));
    }

    @PostMapping
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "本机测试用：安排模拟通道对这一笔接下来的几次退款（fail、unknown、delay）或关单（paid、unknown、delay）怎么回")
    public CommonResult<Boolean> plan(@Valid @RequestBody PlanReqVO reqVO) {
        channelService.requireOwnPayNo(reqVO.getPayNo());
        probe.plan(reqVO.getOp(), reqVO.getPayNo(), reqVO.getMode(), reqVO.getTimes() == null ? 1 : reqVO.getTimes(),
                reqVO.getDelayMs() == null ? 0 : reqVO.getDelayMs());
        return success(true);
    }

    @Data
    public static class PlanReqVO {
        @NotBlank(message = "哪一笔")
        private String payNo;
        @Pattern(regexp = "refund|close|query|refund_query", message = "op 只能是 refund、close、query、refund_query")
        @NotBlank(message = "哪一种调用")
        private String op;
        @Pattern(regexp = "fail|unknown|delay|paid|closed|pending|success", message = "mode 只能是 fail、unknown、delay、paid、closed、pending、success")
        @NotBlank(message = "怎么回")
        private String mode;
        private Integer times;
        private Integer delayMs;
    }

}
