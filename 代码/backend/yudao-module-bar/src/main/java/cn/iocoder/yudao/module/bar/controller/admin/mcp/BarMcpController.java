package cn.iocoder.yudao.module.bar.controller.admin.mcp;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMcpTokenDO;
import cn.iocoder.yudao.module.bar.service.BarMcpAuthService;
import cn.iocoder.yudao.module.bar.service.BarMcpGatewayService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 1.2.1 1Kb MCP 双向接入网关与专属密钥管理接口：
 * - POST /bar/mcp：原生 MCP Streamable HTTP（JSON-RPC 2.0），@PermitAll 由 BarMcpAuthService 凭 1kb_mcp_ 密钥强鉴权，返回原始 JSON-RPC 封包；
 * - /bar/mcp/tokens/**：管理后台专属密钥签发、吊销与主动推送 Webhook 配置（平台超管管理平台密钥，门店店主管理本店只读密钥）。
 */
@Tag(name = "酒吧 - MCP 双向接入网关")
@RestController
@RequestMapping("/bar/mcp")
@Validated
public class BarMcpController {

    @Resource
    private BarMcpAuthService authService;
    @Resource
    private BarMcpGatewayService gatewayService;

    @PermitAll
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "MCP 网关发现元数据（不含敏感信息）")
    public ResponseEntity<Map<String, Object>> discovery() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", BarMcpGatewayService.SERVER_NAME);
        info.put("version", BarMcpGatewayService.SERVER_VERSION);
        info.put("protocol", "Model Context Protocol (JSON-RPC 2.0 Streamable HTTP)");
        info.put("protocolVersion", BarMcpGatewayService.PROTOCOL_VERSION);
        info.put("authHeader", "Authorization: Bearer 1kb_mcp_... (or X-1Kb-Mcp-Token)");
        return ResponseEntity.ok(info);
    }

    @PermitAll
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "原生 MCP Streamable HTTP（JSON-RPC 2.0）入口，供 Muse / 微信 Agent / stdio 桥直连")
    public ResponseEntity<Map<String, Object>> handleMcp(
            HttpServletRequest request,
            @RequestBody(required = false) Map<String, Object> body) {
        BarMcpTokenDO token;
        try {
            token = authService.authenticateRequest(request);
        } catch (ServiceException se) {
            Object id = body != null ? body.get("id") : null;
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("jsonrpc", "2.0");
            err.put("id", id);
            err.put("error", Map.of("code", -32001, "message", se.getMessage()));
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(err);
        }

        Map<String, Object> reply = gatewayService.handleRpc(token, body);
        if (reply == null) {
            return ResponseEntity.accepted().build();
        }
        return ResponseEntity.ok(reply);
    }

    // ==================== 后台管理：专属密钥与 Webhook 配置 ====================

    @GetMapping("/tokens")
    @Operation(summary = "查看当前租户/平台的 MCP 接入密钥列表（脱敏）")
    public CommonResult<List<BarMcpAuthService.TokenItemVO>> listTokens() {
        return success(authService.listMyTokens());
    }

    @PostMapping("/tokens/create")
    @Operation(summary = "签发新的 MCP 接入密钥（原始密钥仅本次返回一次）")
    public CommonResult<BarMcpAuthService.CreateTokenRespVO> createToken(@Valid @RequestBody CreateTokenReqVO req) {
        return success(authService.createToken(
                req.getName(), req.getRiskCap(), req.getDailyQuota(),
                req.getExpireDays(), req.getWebhookUrl(), req.getWebhookEvents()));
    }

    @PostMapping("/tokens/revoke")
    @Operation(summary = "立即吊销指定 MCP 接入密钥")
    public CommonResult<Boolean> revokeToken(@Valid @RequestBody TokenIdReqVO req) {
        authService.revokeToken(req.getId());
        return success(true);
    }

    @PostMapping("/tokens/webhook")
    @Operation(summary = "配置或清除主动汇报 HTTPS Webhook（强防 SSRF，HMAC-SHA256 签名）")
    public CommonResult<Map<String, Object>> updateWebhook(@Valid @RequestBody UpdateWebhookReqVO req) {
        return success(authService.updateWebhook(
                req.getId(), req.getWebhookUrl(), req.getWebhookEvents(), Boolean.TRUE.equals(req.getRotateSecret())));
    }

    @PostMapping("/tokens/webhook-test")
    @Operation(summary = "发送一条 HMAC 签名测试推送，验证 Muse / 微信 Agent 回调链路")
    public CommonResult<Map<String, Object>> testWebhook(@Valid @RequestBody TokenIdReqVO req) {
        return success(authService.testWebhook(req.getId()));
    }

    @Data
    public static class CreateTokenReqVO {
        @NotBlank(message = "请填写接入名称")
        @Size(max = 64, message = "接入名称最多 64 字")
        private String name;
        private String riskCap;
        private Integer dailyQuota;
        private Integer expireDays;
        @Size(max = 500, message = "Webhook 地址最多 500 字符")
        private String webhookUrl;
        private List<String> webhookEvents;
    }

    @Data
    public static class TokenIdReqVO {
        @NotNull(message = "请指定密钥编号")
        private Long id;
    }

    @Data
    public static class UpdateWebhookReqVO {
        @NotNull(message = "请指定密钥编号")
        private Long id;
        @Size(max = 500, message = "Webhook 地址最多 500 字符")
        private String webhookUrl;
        private List<String> webhookEvents;
        private Boolean rotateSecret;
    }
}
