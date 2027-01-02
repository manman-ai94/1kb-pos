package cn.iocoder.yudao.module.bar.controller.admin.ai;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.service.BarAiCopilotService;
import cn.iocoder.yudao.module.bar.service.BarBizDayService;
import cn.iocoder.yudao.module.bar.service.BarModuleService;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.AI_DAILY_LIMIT_EXCEEDED;

/**
 * AI 经营副驾（0.6.7 立；1.0.0 Batch 2 接入 BarModules.AI 订阅门禁 + 单店营业日调用熔断）。
 */
@Tag(name = "酒吧 - AI 经营副驾")
@RestController
@RequestMapping("/bar/ai")
public class BarAiController {

    private static final DefaultRedisScript<Long> INCR_EXPIRE_LUA = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end "
                    + "return n",
            Long.class);
    private static final int LOCAL_FALLBACK_MAX = 2048;

    @Value("${BARPOS_AI_DAILY_CAP:300}")
    private int dailyCap;

    @Resource
    private BarAiCopilotService copilotService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private final Map<String, Integer> localDaily = new ConcurrentHashMap<>();

    @GetMapping("/brief")
    @Operation(summary = "经营简报：隐形漏水体检（leaks）、四大待办（todos）、几句结构化的结论（conclusions）。要开通 AI 管家并具备经营体检权限")
    public CommonResult<Map<String, Object>> brief() {
        permService.requireLeakBrief();
        moduleService.require(BarModules.AI);
        enforceDailyQuota();
        return success(copilotService.brief());
    }

    @PostMapping("/ask")
    @Operation(summary = "口语问数：一句话问一个数。要开通 AI 管家并有看营业数权限")
    public CommonResult<BarAiCopilotService.Answer> ask(@Valid @RequestBody AskVO reqVO) {
        permService.requireSeeSales();
        moduleService.require(BarModules.AI);
        enforceDailyQuota();
        return success(copilotService.ask(reqVO.getQ()));
    }

    private void enforceDailyQuota() {
        if (dailyCap <= 0) return;
        Long tid = TenantContextHolder.getTenantId();
        String key = "bar:ai:daily:" + tid + ":" + bizDayService.today();
        if (stringRedisTemplate != null) {
            try {
                Long n = stringRedisTemplate.execute(INCR_EXPIRE_LUA, List.of(key), String.valueOf(26 * 3600));
                if (n != null && n > dailyCap) {
                    throw exception(AI_DAILY_LIMIT_EXCEEDED);
                }
                return;
            } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                throw se;
            } catch (Exception ignored) {
            }
        }
        if (localDaily.size() > LOCAL_FALLBACK_MAX) {
            localDaily.clear();
        }
        int cur = localDaily.merge(key, 1, Integer::sum);
        if (cur > dailyCap) {
            throw exception(AI_DAILY_LIMIT_EXCEEDED);
        }
    }

    @Data
    public static class AskVO {
        /** 要问的话，最多 100 个字 */
        private String q;
    }

}
