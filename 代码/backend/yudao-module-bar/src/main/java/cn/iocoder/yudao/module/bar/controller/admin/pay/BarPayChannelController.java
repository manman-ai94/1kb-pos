package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarPayChannelService;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 支付通道的接口（0.6.8）。规矩见 BarPayChannelService 开头。
 *
 * 跟 BarPayController 同在 /bar/pay 下面，但单独一个类，而且不带 @BarRetryOnDeadlock：
 * 这里的接口要调支付通道（下单、查单），那是回滚不掉的事，不能"判了死锁整个从头再做一遍"。
 *
 * 到账通知（POST /bar/pay/notify/{channel}）不用登录（@PermitAll）、不带店铺编号（@TenantIgnore）：是通道的服务器打过来的。
 * 放行只靠这两个注解，底座按注解登记的是"这个路径 + POST"；体验环境对外只转发 /admin-api/bar/*，所以地址必须在 /bar/ 下面。
 * 谁都能打到这个地址，所以里面第一件事是验签，验不过什么都不做（BarPayChannelService.notify）。
 * 存进库的访问日志不记通知的内容（requestEnable = false），请求头（签名在里面）哪里都不记。
 * 底座还有一份打在控制台的调试日志（ApiAccessLogInterceptor）会照写 JSON 的原文：只有本机 local 会打，
 * 体验环境调成了 WARN、正式环境（prod）底座本来就不打。真通道的通知里要是有不该落日志的东西，记着这一条。
 * 上线时这个入口要在网关上限流（代码/说明.md 的上线清单）。
 */
@Tag(name = "酒吧 - 支付通道")
@RestController
@RequestMapping("/bar/pay")
@Validated
public class BarPayChannelController {

    @Resource
    private BarPayChannelService channelService;

    @PostMapping("/notify/{channel}")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(requestEnable = false)
    @Operation(summary = "支付通道的到账通知。不用登录；先验签，验不过什么都不做。回什么格式由通道定")
    public ResponseEntity<String> notify(@PathVariable("channel") String channel, HttpServletRequest request) throws IOException {
        // 原文一个字都不能动（验签要用）：自己从请求里读，不让框架先解析。太长的不看
        byte[] raw = request.getInputStream().readNBytes(BarPayChannelService.NOTIFY_MAX_BYTES + 1);
        String body = raw.length > BarPayChannelService.NOTIFY_MAX_BYTES ? null : new String(raw, StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name.toLowerCase(), request.getHeader(name));
        }
        BarPayChannel.NotifyReply reply = channelService.notify(channel, body, headers, request);
        return ResponseEntity.status(reply.httpStatus())
                .header(HttpHeaders.CONTENT_TYPE, reply.contentType())
                .body(reply.body());
    }

    @PostMapping("/channel-order")
    @Operation(summary = "给一笔等待支付的扫码收款在支付通道下单：回收款码的内容或小程序支付的参数。同一笔再调一次原样回上次的。先调 /bar/pay/pay 出这笔收款")
    public CommonResult<BarPayChannelService.OrderResult> channelOrder(@Valid @RequestBody ChannelOrderReqVO reqVO) {
        return success(channelService.createOrder(reqVO.getId(), reqVO.getGuestId()));
    }

    @PostMapping("/channel-sync")
    @Operation(summary = "到账通知一直没来：去支付通道查这一笔付了没有，付了就入账。回这笔收款的通道流水")
    public CommonResult<BarPayChannelService.TxnVO> channelSync(@Valid @RequestBody ChannelIdReqVO reqVO) {
        return success(channelService.sync(reqVO.getId()));
    }

    @GetMapping("/channel-txns")
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "对账用：一笔收款（paymentId）或一张单（orderId）的通道流水，收款那一条和它的每一次退款。要后台管理")
    public CommonResult<List<BarPayChannelService.TxnVO>> channelTxns(@RequestParam(value = "paymentId", required = false) Long paymentId,
                                                                    @RequestParam(value = "orderId", required = false) Long orderId) {
        return success(channelService.list(paymentId, orderId));
    }

    @GetMapping("/channel-info")
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "现在用的哪个支付通道、能不能用、到账通知入口开没开（缺哪几个配置只回变量名）。要后台管理")
    public CommonResult<BarPayChannelService.Info> channelInfo() {
        return success(channelService.info());
    }

    @Data
    public static class ChannelOrderReqVO {
        @NotNull(message = "请指明哪一笔收款")
        private Long id;
        /** 客人标识（小程序支付要的 openid）。店员出码给客人扫时不带 */
        @Size(max = 64, message = "客人标识最多 64 位")
        private String guestId;
    }

    @Data
    public static class ChannelIdReqVO {
        @NotNull(message = "请指明哪一笔收款")
        private Long id;
    }

}
