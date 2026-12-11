package cn.iocoder.yudao.module.bar.controller.admin.ai;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.service.BarAiCopilotService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.Data;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * AI 经营副驾（0.6.7，这一轮只有后端）。规矩见 BarAiCopilotService。
 * 两个接口都只读、都要"看营业数"（店主，或者岗位开了看营业数的人）；外场服务员调不了。
 * 不调任何外部接口、大模型：数都是库表里现算的。
 */
@Tag(name = "酒吧 - AI 经营副驾")
@RestController
@RequestMapping("/bar/ai")
public class BarAiController {

    @Resource
    private BarAiCopilotService copilotService;
    @Resource
    private BarPermService permService;

    @GetMapping("/brief")
    @Operation(summary = "经营简报：隐形漏水体检（leaks）、四大待办（todos）、几句结构化的结论（conclusions）。算不出来的项是 null 带 reason。要看营业数")
    public CommonResult<Map<String, Object>> brief() {
        permService.requireSeeSales();
        return success(copilotService.brief());
    }

    @PostMapping("/ask")
    @Operation(summary = "口语问数：一句话问一个数（实收、谁卖得最多、签单、会员充值、赠酒、哪款酒卖得最好、应有现金、订台）。"
            + "认不出来回 ok=false、intent=unknown。要看营业数")
    public CommonResult<BarAiCopilotService.Answer> ask(@Valid @RequestBody AskVO reqVO) {
        permService.requireSeeSales();
        return success(copilotService.ask(reqVO.getQ()));
    }

    @Data
    public static class AskVO {
        /** 要问的话，最多 100 个字 */
        private String q;
    }

}
