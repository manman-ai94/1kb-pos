package cn.iocoder.yudao.module.bar.controller.admin.guest;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.service.BarGuestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 客人端（6.2）：客人扫桌上的码进来，不用登录（@PermitAll）、不带店铺编号（@TenantIgnore），只认桌码 t。
 * 规矩见 BarGuestService。访问日志里不记 t（免得桌码落进日志）。
 */
@Tag(name = "酒吧 - 客人端")
@RestController
@RequestMapping("/bar/guest")
public class BarGuestController {

    @Resource
    private BarGuestService guestService;

    @GetMapping("/menu")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "酒单：店名、桌号、分类、酒（沽清的标出来）、刚才喝过哪一款")
    public CommonResult<BarGuestService.Menu> menu(@RequestParam("t") String t) {
        return success(guestService.menu(t));
    }

    @GetMapping("/bill")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "本桌已点：每一样付没付、送没送，还差多少")
    public CommonResult<BarGuestService.Bill> bill(@RequestParam("t") String t) {
        return success(guestService.bill(t));
    }

    @PostMapping("/order")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "客人自己点单（先付后出，1.0.0 支持真通道异步支付 + 微信小程序 wxCode 换 openid）")
    public CommonResult<BarGuestService.OrderResult> order(@Valid @RequestBody OrderVO reqVO, jakarta.servlet.http.HttpServletRequest request) {
        java.util.List<cn.iocoder.yudao.module.bar.service.BarOrderService.PlaceItem> items =
                cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(reqVO.getItems(), cn.iocoder.yudao.module.bar.service.BarOrderService.PlaceItem.class);
        return success(guestService.order(reqVO.getT(), items,
                cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController.requestId(reqVO.getRequestId()),
                reqVO.getWxCode(), reqVO.getPayMode(), request));
    }

    @Data
    public static class OrderVO {
        @NotBlank(message = "桌码不对，请重新扫桌上的码")
        private String t;
        @jakarta.validation.constraints.NotEmpty(message = "还没选酒")
        @jakarta.validation.constraints.Size(max = 30, message = "一次最多点 30 样")
        @Valid
        private List<cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController.PlaceItemVO> items;
        @jakarta.validation.constraints.Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        /** 1.0.0 Batch 1：微信小程序 wx.login 拿到的临时 code（换 openid 拉起原生微信支付） */
        @jakarta.validation.constraints.Size(max = 128, message = "微信凭证长度超限")
        private String wxCode;
        /** 可选：channel 强制走通道异步链路（测试/联调用） */
        @jakarta.validation.constraints.Size(max = 16, message = "模式长度超限")
        private String payMode;
    }

    @GetMapping("/pay-status")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "1.0.0 Batch 1：客人支付结果轮询（支持 paymentId 或 payNo，带属主校验与冷却限流）")
    public CommonResult<BarGuestService.PayStatusResult> payStatus(
            @RequestParam("t") String t,
            @RequestParam(value = "paymentId", required = false) Long paymentId,
            @RequestParam(value = "payNo", required = false) String payNo,
            @RequestParam(value = "sync", required = false, defaultValue = "false") boolean sync) {
        return success(guestService.payStatus(t, paymentId, payNo, sync));
    }

    @GetMapping("/neighbors")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "请邻桌喝一杯：能送的邻桌（别的在座的桌，只给桌号和人数）")
    public CommonResult<List<BarGuestService.Neighbor>> neighbors(@RequestParam("t") String t) {
        return success(guestService.neighbors(t));
    }

    @PostMapping("/gift")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "请邻桌喝一杯（先付后出，1.0.0 支持真通道异步支付）")
    public CommonResult<BarGuestService.GiftResult> gift(@Valid @RequestBody GiftVO reqVO, jakarta.servlet.http.HttpServletRequest request) {
        return success(guestService.gift(reqVO.getT(), reqVO.getToTableNo(), reqVO.getProductId(), Boolean.TRUE.equals(reqVO.getAnonymous()), reqVO.getMessage(),
                cn.iocoder.yudao.module.bar.controller.admin.order.BarOrderController.requestId(reqVO.getRequestId()),
                reqVO.getWxCode(), reqVO.getPayMode(), request));
    }

    @Data
    public static class GiftVO {
        @NotBlank(message = "桌码不对，请重新扫桌上的码")
        private String t;
        @NotBlank(message = "请选送给哪一桌")
        private String toTableNo;
        @NotNull(message = "请选送哪一杯")
        private Long productId;
        private Boolean anonymous;
        @jakarta.validation.constraints.Size(max = 60, message = "附言最多 60 个字")
        private String message;
        @jakarta.validation.constraints.Size(max = 36, message = "操作编号最多 36 位")
        private String requestId;
        @jakarta.validation.constraints.Size(max = 128, message = "微信凭证长度超限")
        private String wxCode;
        @jakarta.validation.constraints.Size(max = 16, message = "模式长度超限")
        private String payMode;
    }

    @PostMapping("/call")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "呼叫服务：店员的顶部任务里多一条")
    public CommonResult<Boolean> call(@Valid @RequestBody CallVO reqVO) {
        guestService.call(reqVO.getT(), reqVO.getText());
        return success(true);
    }

    @GetMapping("/wines")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "这张桌名下的存酒（开台时店员填的熟客尾号对得上的）")
    public CommonResult<List<BarGuestService.WineCard>> wines(@RequestParam("t") String t) {
        return success(guestService.wines(t));
    }

    @PostMapping("/wine-pickup")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(sanitizeKeys = "t")
    @Operation(summary = "申请取存酒：店员的顶部任务里多一条")
    public CommonResult<Boolean> winePickup(@Valid @RequestBody PickupVO reqVO) {
        guestService.requestPickup(reqVO.getT(), reqVO.getWineId());
        return success(true);
    }

    @Data
    public static class CallVO {
        @NotBlank(message = "桌码不对，请重新扫桌上的码")
        private String t;
        private String text;
    }

    @Data
    public static class PickupVO {
        @NotBlank(message = "桌码不对，请重新扫桌上的码")
        private String t;
        @NotNull(message = "请选哪一瓶")
        private Long wineId;
    }

}
