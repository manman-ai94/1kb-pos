package cn.iocoder.yudao.module.bar.controller.admin.agent;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.bar.controller.admin.auth.BarAuthController;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentBindDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentPayoutDO;
import cn.iocoder.yudao.module.bar.framework.BarAgentAuthContext;
import cn.iocoder.yudao.module.bar.service.BarAgentService;
import cn.iocoder.yudao.module.bar.service.BarSmsCodeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.0.0 Batch 3（6A）：代理商单级直推裂变与只读实时分润看板接口。
 *
 * 权限物理隔离：
 * - 代理手机端接口（/login、/sms-send、/logout、/dashboard、/shops、/ledger、/payouts）标 @PermitAll + @TenantIgnore，
 *   由 BarAgentAuthInterceptor 严格校验 X-Agent-Token 并绑定 BarAgentAuthContext，绝不触碰 Spring Security Admin LoginUser；
 * - 平台管理接口（/platform/**）不标 @PermitAll，由 @PreAuthorize("@ss.hasRole('super_admin')") 严守。
 */
@Tag(name = "酒吧 - 代理商裂变与分润")
@RestController
@RequestMapping("/bar/agent")
@Validated
public class BarAgentController {

    @Resource
    private BarAgentService agentService;

    // ========== 代理手机端（独立 X-Agent-Token 鉴权，只读聚合脱敏） ==========

    @PostMapping("/sms-send")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理端发送登录短信验证码")
    public CommonResult<BarSmsCodeService.SendResult> smsSend(@Valid @RequestBody SmsReq req, HttpServletRequest request) {
        return success(agentService.sendLoginSms(req.getPhone(), BarAuthController.clientIp(request)));
    }

    @PostMapping("/login")
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "smsCode", "token"})
    @Operation(summary = "代理商独立登录（签发 X-Agent-Token，绝不写入后台 OAuth2 体系）")
    public CommonResult<BarAgentService.LoginResultVO> login(@Valid @RequestBody LoginReq req, HttpServletRequest request) {
        return success(agentService.login(req.getPhone(), req.getPassword(), req.getSmsCode(), BarAuthController.clientIp(request)));
    }

    @PostMapping("/logout")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理商退出登录（吊销当前 X-Agent-Token）")
    public CommonResult<Boolean> logout() {
        BarAgentAuthContext.requireAgentId();
        agentService.logout(BarAgentAuthContext.getToken());
        return success(true);
    }

    @GetMapping("/dashboard")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理手机端只读实时分润总览（脱敏汇总，无门店明细）")
    public CommonResult<BarAgentService.DashboardVO> dashboard() {
        return success(agentService.dashboard(BarAgentAuthContext.requireAgentId()));
    }

    @GetMapping("/shops")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理名下门店脱敏列表（含活跃 / 近3日无通道流水状态标签）")
    public CommonResult<List<BarAgentService.ShopRowVO>> shops() {
        return success(agentService.shops(BarAgentAuthContext.requireAgentId()));
    }

    @GetMapping("/ledger")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理 T+1 日分润账本（只读分页，含负日冲红明细）")
    public CommonResult<List<BarAgentService.LedgerRowVO>> ledger(
            @RequestParam(value = "month", required = false) String month,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "50") int pageSize) {
        return success(agentService.ledger(BarAgentAuthContext.requireAgentId(), month, pageNo, pageSize));
    }

    @GetMapping("/payouts")
    @PermitAll
    @TenantIgnore
    @Operation(summary = "代理历史打款结算单与负额结转记录（脱敏只读）")
    public CommonResult<List<BarAgentService.PayoutRowVO>> payouts(
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "50") int pageSize) {
        return success(agentService.listAgentPayouts(BarAgentAuthContext.requireAgentId(), pageNo, pageSize));
    }

    // ========== 平台超管接口（仅 super_admin，严禁代理 Token 触碰） ==========

    @PostMapping("/platform/create")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password"})
    @Operation(summary = "平台新增代理商（生成脱歧义 8 位专属邀请码）")
    public CommonResult<BarAgentService.AgentSummaryVO> platformCreate(@Valid @RequestBody BarAgentService.CreateAgentReq req) {
        return success(agentService.createAgent(req));
    }

    @PostMapping("/platform/update")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @ApiAccessLog(responseEnable = false, sanitizeKeys = {"password", "newPassword"})
    @Operation(summary = "平台修改代理分润比例、冻结天数或重置密码（重置密码立即踢下线）")
    public CommonResult<BarAgentService.AgentSummaryVO> platformUpdate(@Valid @RequestBody BarAgentService.UpdateAgentReq req) {
        return success(agentService.updateAgent(req));
    }

    @PostMapping("/platform/status")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台启用/停用代理商（停用即刻吊销全部 X-Agent-Token）")
    public CommonResult<Boolean> platformStatus(@Valid @RequestBody StatusReq req) {
        agentService.setAgentStatus(req.getAgentId(), req.getStatus());
        return success(true);
    }

    @GetMapping("/platform/list")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台查看全部代理商列表")
    public CommonResult<List<BarAgentService.AgentSummaryVO>> platformList() {
        return success(agentService.listAgents());
    }

    @PostMapping("/platform/bind-shop")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台将门店永久绑定至直推代理（一店一代理不可改绑）")
    public CommonResult<BarAgentBindDO> platformBindShop(@Valid @RequestBody BindShopReq req) {
        return success(agentService.bindShop(req.getTenantId(), req.getInviteCode(), req.getRateBpOverride(), req.getRemark()));
    }

    @PostMapping("/platform/settle-day")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台触发指定历史营业日 T+1 代理日账结算（幂等）")
    public CommonResult<BarAgentService.SettleDayResult> platformSettleDay(@Valid @RequestBody SettleDayReq req) {
        return success(agentService.settleDay(req.getBizDate(), Boolean.TRUE.equals(req.getIncludeMock())));
    }

    @PostMapping("/platform/payout-generate")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台为代理生成过冻结期打款单（自动负余额跨期冲红，幂等）")
    public CommonResult<BarAgentPayoutDO> platformPayoutGenerate(@Valid @RequestBody PayoutGenerateReq req) {
        return success(agentService.generatePayout(req.getAgentId(), req.getSettleMonth(), req.getCutoffDate(), req.getRequestId()));
    }

    @PostMapping("/platform/payout-paid")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台标记代理打款单已打款并记录回单号")
    public CommonResult<BarAgentPayoutDO> platformPayoutPaid(@Valid @RequestBody PayoutPaidReq req) {
        return success(agentService.markPayoutPaid(req.getPayoutId(), req.getBankVoucher(), req.getRemark()));
    }

    @GetMapping("/platform/payouts")
    @TenantIgnore
    @PreAuthorize("@ss.hasRole('super_admin')")
    @Operation(summary = "平台查看代理打款结算单列表")
    public CommonResult<List<BarAgentPayoutDO>> platformPayouts(
            @RequestParam(value = "agentId", required = false) Long agentId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "50") int pageSize) {
        return success(agentService.listPlatformPayouts(agentId, pageNo, pageSize));
    }

    // ========== Req VOs ==========

    @Data
    public static class SmsReq {
        @NotBlank(message = "请填手机号")
        private String phone;
    }

    @Data
    public static class LoginReq {
        @NotBlank(message = "请填手机号")
        private String phone;
        private String password;
        private String smsCode;
    }

    @Data
    public static class StatusReq {
        @NotNull(message = "请选择代理商")
        private Long agentId;
        @NotNull(message = "请选择状态")
        private Integer status;
    }

    @Data
    public static class BindShopReq {
        @NotNull(message = "请选择门店")
        private Long tenantId;
        @NotBlank(message = "请填邀请码")
        private String inviteCode;
        private Integer rateBpOverride;
        private String remark;
    }

    @Data
    public static class SettleDayReq {
        @NotNull(message = "请选择营业日")
        private LocalDate bizDate;
        private Boolean includeMock;
    }

    @Data
    public static class PayoutGenerateReq {
        @NotNull(message = "请选择代理商")
        private Long agentId;
        @NotBlank(message = "请填结算月份 YYYY-MM")
        private String settleMonth;
        private LocalDate cutoffDate;
        private String requestId;
    }

    @Data
    public static class PayoutPaidReq {
        @NotNull(message = "请选择打款单")
        private Long payoutId;
        @NotBlank(message = "请填银行打款回单号")
        private String bankVoucher;
        private String remark;
    }
}
