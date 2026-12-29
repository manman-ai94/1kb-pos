package cn.iocoder.yudao.module.bar.controller.admin.pay;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO;
import cn.iocoder.yudao.module.bar.enums.BarRoles;
import cn.iocoder.yudao.module.bar.service.BarPayChannelRouteService;
import cn.iocoder.yudao.module.bar.service.BarPayChannelService;
import cn.iocoder.yudao.module.bar.service.BarPayChannelSyncJob;
import cn.iocoder.yudao.module.bar.service.BarPermService;
import cn.iocoder.yudao.module.bar.service.BarProdSecurityGuard;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
import java.time.LocalDateTime;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PLATFORM_VIEW_ONLY;

/**
 * 支付通道的接口（0.6.8 立；1.0.0 Batch 1 扩展：多配置组回调、一店一特约号动态路由、孤儿单双端告警与一键退、跳码监控、生产安全自检）。
 */
@Tag(name = "酒吧 - 支付通道")
@RestController
@RequestMapping("/bar/pay")
@Validated
public class BarPayChannelController {

    @Resource
    private BarPayChannelService channelService;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private BarPayChannelSyncJob syncJob;
    @Resource
    private BarPermService permService;
    @Resource
    private BarProdSecurityGuard prodSecurityGuard;

    @PostMapping("/notify/{channel}")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(requestEnable = false)
    @Operation(summary = "支付通道到账通知（默认配置组）。不用登录，先验签再核金额与特约商户号")
    public ResponseEntity<String> notify(@PathVariable("channel") String channel, HttpServletRequest request) throws IOException {
        return handleNotify(channel, "default", request);
    }

    @PostMapping("/notify/{channel}/{configKey}")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(requestEnable = false)
    @Operation(summary = "1.0.0 Batch 1：支付通道到账通知（多服务商配置组）。不用登录，先验签再核金额与特约商户号")
    public ResponseEntity<String> notifyWithConfig(@PathVariable("channel") String channel,
                                                   @PathVariable("configKey") String configKey,
                                                   HttpServletRequest request) throws IOException {
        return handleNotify(channel, configKey, request);
    }

    private ResponseEntity<String> handleNotify(String channel, String configKey, HttpServletRequest request) throws IOException {
        byte[] raw = request.getInputStream().readNBytes(BarPayChannelService.NOTIFY_MAX_BYTES + 1);
        String body = raw.length > BarPayChannelService.NOTIFY_MAX_BYTES ? null : new String(raw, StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name.toLowerCase(), request.getHeader(name));
        }
        BarPayChannel.NotifyReply reply = channelService.notify(channel, configKey, body, headers, request);
        return ResponseEntity.status(reply.httpStatus())
                .header(HttpHeaders.CONTENT_TYPE, reply.contentType())
                .body(reply.body());
    }

    @PostMapping("/channel-order")
    @Operation(summary = "给一笔等待支付的扫码收款在支付通道下单：回收款码内容或小程序支付参数")
    public CommonResult<BarPayChannelService.OrderResult> channelOrder(@Valid @RequestBody ChannelOrderReqVO reqVO) {
        return success(channelService.createOrder(reqVO.getId(), reqVO.getGuestId()));
    }

    @PostMapping("/channel-sync")
    @Operation(summary = "到账通知一直没来：去支付通道查这一笔付了没有，付了就入账")
    public CommonResult<BarPayChannelService.TxnVO> channelSync(@Valid @RequestBody ChannelIdReqVO reqVO) {
        return success(channelService.sync(reqVO.getId()));
    }

    @GetMapping("/channel-txns")
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "对账用：一笔收款或一张单的通道流水。要后台管理")
    public CommonResult<List<BarPayChannelService.TxnVO>> channelTxns(@RequestParam(value = "paymentId", required = false) Long paymentId,
                                                                    @RequestParam(value = "orderId", required = false) Long orderId) {
        return success(channelService.list(paymentId, orderId));
    }

    @GetMapping("/channel-info")
    @PreAuthorize(BarRoles.ADMIN)
    @Operation(summary = "当前门店支付通道状态、路由特约商户号、通知入口状态。要后台管理")
    public CommonResult<BarPayChannelService.Info> channelInfo() {
        return success(channelService.info());
    }

    // ========== 1.0.0 Batch 1（2A）：本店老板/店长孤儿单提醒与一键原路退回 ==========

    @GetMapping("/orphans")
    @Operation(summary = "1.0.0 Batch 1（2A）：本店孤儿单列表（老板或有退款/后台管理权限可见）")
    public CommonResult<List<BarPayChannelService.OrphanVO>> shopOrphans(
            @RequestParam(value = "onlyPending", required = false, defaultValue = "true") boolean onlyPending) {
        BarPermService.Perms p = permService.current();
        if (!p.isOwner() && !p.isCanRefund() && !p.isCanAdmin()) {
            permService.requireRefund();
        }
        return success(channelService.listOrphans(null, onlyPending, false));
    }

    @PostMapping("/orphan-refund")
    @Operation(summary = "1.0.0 Batch 1（2A）：门店老板/有退款权店长对本店孤儿单一键原路退回（前端须先二次确认）")
    public CommonResult<BarPayChannelService.OrphanRefundResult> shopRefundOrphan(@Valid @RequestBody OrphanRefundReqVO reqVO) {
        permService.requireRefund();
        return success(channelService.refundOrphan(reqVO.getPayTxnId(), reqVO.getReason(), reqVO.getRequestId(), false));
    }

    @PostMapping("/topup-channel-close")
    @Operation(summary = "1.4.0 Slice 6：门店侧主动查单并关闭未完成扫码储值/跨桌赠酒通道单（解除日结阻断）")
    public CommonResult<BarPayChannelService.TxnVO> shopClosePendingTopup(@Valid @RequestBody TopupCloseReqVO reqVO) {
        BarPermService.Perms p = permService.current();
        if (p == null) {
            permService.requireCash("关闭待付扫码单");
        }
        if (p.isReadOnly()) {
            throw exception(PLATFORM_VIEW_ONLY);
        }
        if (!p.isOwner() && !p.isCanCash()) {
            permService.requireCash("关闭待付扫码单");
        }
        return success(channelService.syncOrClosePendingTopup(reqVO.getTxnId()));
    }

    @Data
    public static class TopupCloseReqVO {
        @NotNull(message = "请指定通道流水编号")
        private Long txnId;
    }

    // ========== 1.0.0 Batch 1（1A + 2A）：平台侧多通道路由、跨店孤儿退、防跳码预警、安全自检 ==========

    @PostMapping("/platform/route-save")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1（1A）：平台绑定/热切换门店一店一特约号与多通道路由")
    public CommonResult<BarPayMerchantRouteDO> platformSaveRoute(@Valid @RequestBody SaveRouteReqVO reqVO) {
        BarPayChannelRouteService.SaveReq req = new BarPayChannelRouteService.SaveReq();
        req.setTenantId(reqVO.getTenantId());
        req.setRouteScene(reqVO.getRouteScene());
        req.setChannelCode(reqVO.getChannelCode());
        req.setConfigKey(reqVO.getConfigKey());
        req.setSubMchId(reqVO.getSubMchId());
        req.setChannelAppId(reqVO.getChannelAppId());
        req.setStatus(reqVO.getStatus());
        req.setRemark(reqVO.getRemark());
        return success(routeService.saveRoute(req));
    }

    @GetMapping("/platform/routes")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1（1A）：平台查看指定门店的支付通道路由列表")
    public CommonResult<List<BarPayMerchantRouteDO>> platformRoutes(@RequestParam("tenantId") Long tenantId) {
        return success(routeService.listByTenant(tenantId));
    }

    @GetMapping("/platform/orphans")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1（2A）：平台查看全平台或指定门店的孤儿单告警列表")
    public CommonResult<List<BarPayChannelService.OrphanVO>> platformOrphans(
            @RequestParam(value = "tenantId", required = false) Long tenantId,
            @RequestParam(value = "onlyPending", required = false, defaultValue = "true") boolean onlyPending) {
        return success(channelService.listOrphans(tenantId, onlyPending, true));
    }

    @PostMapping("/platform/orphan-refund")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1（2A）：平台运维手机端一键安全原路退回孤儿单（固定退款号防双退）")
    public CommonResult<BarPayChannelService.OrphanRefundResult> platformRefundOrphan(@Valid @RequestBody OrphanRefundReqVO reqVO) {
        return success(channelService.refundOrphan(reqVO.getPayTxnId(), reqVO.getReason(), reqVO.getRequestId(), true));
    }

    @GetMapping("/platform/channel-ratio")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1（1A 细化 #1）：平台侧门店“通道实收 ÷ 系统已结总额”比例统计与连续偏低标黄预警（防跳码）")
    public CommonResult<List<BarPayChannelService.ShopChannelRatioVO>> platformChannelRatio(
            @RequestParam(value = "days", required = false, defaultValue = "7") int days,
            @RequestParam(value = "warnPct", required = false, defaultValue = "30") int warnPct,
            @RequestParam(value = "minLowDays", required = false, defaultValue = "3") int minLowDays,
            @RequestParam(value = "tenantId", required = false) Long tenantId,
            @RequestParam(value = "includeMock", required = false, defaultValue = "false") boolean includeMock) {
        return success(channelService.channelRatioMonitor(days, warnPct, minLowDays, tenantId, includeMock));
    }

    @PostMapping("/platform/sync-sweep")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1：平台手动触发一轮支付通道超时查单/关单补偿扫描（默认只扫已到期的，forceAll=true 才全量强扫）")
    public CommonResult<Integer> platformSyncSweep(
            @RequestParam(value = "forceAll", required = false, defaultValue = "false") boolean forceAll) {
        LocalDateTime cutoff = forceAll ? LocalDateTime.now().plusYears(1) : LocalDateTime.now();
        return success(syncJob.runSweepOnce(cutoff));
    }

    @GetMapping("/platform/security-check")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1：生产上线安全自检报告（只读）")
    public CommonResult<BarProdSecurityGuard.Report> platformSecurityCheck() {
        return success(prodSecurityGuard.selfCheck());
    }

    @PostMapping("/platform/disable-default-accounts")
    @PreAuthorize("@ss.hasAnyRoles('super_admin')")
    @Operation(summary = "1.0.0 Batch 1：一键停用芋道底座全部默认演示账号并踢光旧登录凭证")
    public CommonResult<BarProdSecurityGuard.DisableResult> platformDisableDefaultAccounts() {
        return success(prodSecurityGuard.disableDefaultBaseAccounts());
    }

    @Data
    public static class ChannelOrderReqVO {
        @NotNull(message = "请指明哪一笔收款")
        private Long id;
        @Size(max = 64, message = "客人标识最多 64 位")
        private String guestId;
    }

    @Data
    public static class ChannelIdReqVO {
        @NotNull(message = "请指明哪一笔收款")
        private Long id;
    }

    @Data
    public static class OrphanRefundReqVO {
        @NotNull(message = "请指明哪一笔孤儿单流水")
        private Long payTxnId;
        @Size(max = 50, message = "退款原因最多 50 个字")
        private String reason;
        @Size(max = 64, message = "操作编号最多 64 位")
        private String requestId;
    }

    @Data
    public static class SaveRouteReqVO {
        @NotNull(message = "请指明门店编号")
        private Long tenantId;
        private Integer routeScene;
        @NotBlank(message = "请选支付通道")
        @Size(max = 24)
        private String channelCode;
        @Size(max = 40)
        private String configKey;
        @Size(max = 64)
        private String subMchId;
        @Size(max = 64)
        private String channelAppId;
        private Integer status;
        @Size(max = 200)
        private String remark;
    }

}
