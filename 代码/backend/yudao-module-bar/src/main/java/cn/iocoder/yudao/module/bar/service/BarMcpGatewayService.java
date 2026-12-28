package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMcpTokenDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import cn.iocoder.yudao.module.bar.framework.BarVisitGuard;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.service.tenant.TenantService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.YearMonth;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MCP_TOKEN_FORBIDDEN;
import static cn.iocoder.yudao.module.system.enums.ErrorCodeConstants.TENANT_NOT_EXISTS;

/**
 * 1.2.1 1Kb 原生 MCP（Model Context Protocol, JSON-RPC 2.0 Streamable HTTP）协议分发引擎。
 *
 * 铁律：
 * 1. 严禁在本类加 @Transactional：BarPayChannelService.refundOrphan 强制 requireNoTx()；
 * 2. 所有单店只读查询按 token 作用域严格隔离：shop 令牌只能查本店，platform 令牌需显式指定目标门店 tenantId 并以只读巡检上下文运行；
 * 3. 所有写工具（medium/high/critical）强制风险档位检查 + 二步 confirmToken 参数哈希防篡改校验 + [MCP:tokenName] 操作审计留痕；
 * 4. 严禁透传任何敏感明文证件号、银行卡号、证照图片或密码。
 */
@Slf4j
@Service
public class BarMcpGatewayService {

    public static final String PROTOCOL_VERSION = "2025-03-26";
    public static final String SERVER_NAME = "1kb-pos-mcp";
    public static final String SERVER_VERSION = "1.2.1";

    private static final int CONFIRM_TTL_DEFAULT = 300;
    private static final int CONFIRM_TTL_REFUND = 120;

    /** 1.3.2 资金写操作硬开关：默认关闭，防止生产 AI 代理越权触发不可逆孤儿单原路退款；需显式开启才放行 */
    @Value("${bar.mcp.allow-financial-write:${BARPOS_MCP_ALLOW_FINANCIAL_WRITE:false}}")
    private boolean allowFinancialWrite;

    @Resource
    private BarMcpAuthService authService;
    @Resource
    private BarMcpConfirmService confirmService;
    @Resource
    private BarPlatformService platformService;
    @Resource
    private BarPayChannelService payChannelService;
    @Resource
    private BarMerchantApplyService merchantApplyService;
    @Resource
    private BarProdSecurityGuard securityGuard;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarLedgerService ledgerService;
    @Resource
    private BarAiCopilotService aiCopilotService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarStockService stockService;
    @Resource
    private BarStaffOpLogService opLogService;
    @Resource
    private TenantService tenantService;
    @Resource
    private ObjectMapper objectMapper;

    private record ToolMeta(String name, String description, String scope, String risk, Map<String, Object> inputSchema) {}

    /**
     * 处理单条 MCP JSON-RPC 2.0 请求。
     * 对于 JSON-RPC Notification（id 为空且为 notifications/*），返回 null 表示无需响应体（HTTP 202）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> handleRpc(BarMcpTokenDO token, Map<String, Object> rpc) {
        if (rpc == null) {
            return rpcError(null, -32600, "Invalid JSON-RPC request");
        }
        Object id = rpc.get("id");
        String method = StrUtil.trimToNull(asString(rpc.get("method")));
        if (method == null) {
            return rpcError(id, -32600, "Missing JSON-RPC method");
        }
        if (method.startsWith("notifications/")) {
            return null;
        }
        Map<String, Object> params = rpc.get("params") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();

        try {
            return switch (method) {
                case "initialize" -> rpcResult(id, buildInitializeResult(params));
                case "ping" -> rpcResult(id, Map.of());
                case "tools/list" -> rpcResult(id, Map.of("tools", visibleTools(token)));
                case "resources/list" -> rpcResult(id, Map.of("resources", List.of()));
                case "prompts/list" -> rpcResult(id, Map.of("prompts", List.of()));
                case "tools/call" -> rpcResult(id, handleToolCall(token, params));
                default -> rpcError(id, -32601, "Method not found: " + method);
            };
        } catch (ServiceException se) {
            return rpcResult(id, toolErrorResult("[" + se.getCode() + "] " + se.getMessage()));
        } catch (IllegalArgumentException iae) {
            return rpcResult(id, toolErrorResult(iae.getMessage()));
        } catch (Exception e) {
            log.warn("[bar-mcp] method={} tokenId={} failed: {}", method, token.getId(), e.getMessage());
            return rpcError(id, -32603, "Internal server error: " + StrUtil.blankToDefault(e.getMessage(), "unknown"));
        }
    }

    private Map<String, Object> buildInitializeResult(Map<String, Object> params) {
        String requested = asString(params.get("protocolVersion"));
        String version = StrUtil.isNotBlank(requested) ? requested : PROTOCOL_VERSION;
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("protocolVersion", version);
        res.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        res.put("serverInfo", Map.of("name", SERVER_NAME, "version", SERVER_VERSION));
        res.put("instructions", "1Kb 酒吧收银系统官方 MCP 服务。所有金额字段均以整数「分」存储（100 分 = 1 元），回复老板时请折算为元。"
                + "所有高危/写操作工具均内置两步确认：首次调用不传 confirmToken 获取影响预览与 confirmToken，务必发给老板确认后再带原参数与 confirmToken 调用执行。");
        return res;
    }

    private List<Map<String, Object>> visibleTools(BarMcpTokenDO token) {
        boolean isPlatform = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        List<Map<String, Object>> out = new ArrayList<>();
        for (ToolMeta meta : allToolMetas()) {
            if (!isPlatform && BarMcpTokenDO.SCOPE_PLATFORM.equals(meta.scope())) {
                continue;
            }
            if (!authService.isRiskAllowed(token.getRiskCap(), meta.risk())) {
                continue;
            }
            if ("1kb_platform_refund_orphan".equals(meta.name()) && !allowFinancialWrite) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", meta.name());
            item.put("description", meta.description());
            item.put("inputSchema", meta.inputSchema());
            out.add(item);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> handleToolCall(BarMcpTokenDO token, Map<String, Object> params) {
        String name = StrUtil.trimToNull(asString(params.get("name")));
        Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        if (name == null) {
            return toolErrorResult("缺少工具名称 name");
        }
        ToolMeta meta = allToolMetas().stream()
                .filter(t -> t.name().equals(name))
                .findFirst()
                .orElse(null);
        if (meta == null) {
            return toolErrorResult("未找到 MCP 工具：" + name);
        }
        boolean isPlatform = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        if (BarMcpTokenDO.SCOPE_PLATFORM.equals(meta.scope()) && !isPlatform) {
            throw exception(MCP_TOKEN_FORBIDDEN, "门店级密钥不可调用平台总控工具 " + name);
        }
        if (!authService.isRiskAllowed(token.getRiskCap(), meta.risk())) {
            throw exception(MCP_TOKEN_FORBIDDEN,
                    "密钥最高风险档位为 " + token.getRiskCap() + "，不可调用 " + meta.risk() + " 级工具 " + name);
        }

        Object data = switch (name) {
            // ---------- 平台只读（4） ----------
            case "1kb_platform_list_shops" -> execPlatformListShops(token, args);
            case "1kb_platform_get_channel_risks" -> execPlatformChannelRisks(token, args);
            case "1kb_platform_list_kyc" -> execPlatformListKyc(token, args);
            case "1kb_platform_security_check" -> execPlatformSecurityCheck(token);

            // ---------- 单店只读（4，支持门店密钥查本店，或平台密钥带 tenantId 只读巡检） ----------
            case "1kb_shop_get_daily_brief" -> execShopDailyBrief(token, args);
            case "1kb_shop_ask_ledger" -> execShopAskLedger(token, args);
            case "1kb_shop_get_finance_summary" -> execShopFinanceSummary(token, args);
            case "1kb_shop_get_inventory_alerts" -> execShopInventoryAlerts(token, args);

            // ---------- 平台受控写操作（4，强制两步 confirmToken 防篡改与审计留痕） ----------
            case "1kb_platform_set_shop_freeze" -> execPlatformSetShopFreeze(token, args);
            case "1kb_platform_set_shop_module" -> execPlatformSetShopModule(token, args);
            case "1kb_platform_set_shop_fee_rate" -> execPlatformSetShopFeeRate(token, args);
            case "1kb_platform_refund_orphan" -> execPlatformRefundOrphan(token, args);
            default -> throw new IllegalArgumentException("未知工具：" + name);
        };

        return toolOkResult(data);
    }

    // ==================== 平台只读工具（4） ====================

    private Object execPlatformListShops(BarMcpTokenDO token, Map<String, Object> args) {
        int pageNo = asInt(args.get("pageNo"), 1);
        int pageSize = Math.min(50, Math.max(1, asInt(args.get("pageSize"), 20)));
        String keyword = asString(args.get("keyword"));
        Boolean frozen = args.containsKey("frozen") && args.get("frozen") != null ? asBool(args.get("frozen")) : null;
        boolean includeMock = asBool(args.get("includeMock"));
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            PageResult<BarPlatformService.ShopOverviewVO> page =
                    platformService.pageShops(pageNo, pageSize, keyword, frozen, includeMock);
            return Map.of("total", page.getTotal(), "list", page.getList());
        });
    }

    private Object execPlatformChannelRisks(BarMcpTokenDO token, Map<String, Object> args) {
        int days = Math.max(1, Math.min(30, asInt(args.get("days"), 7)));
        int warnPct = Math.max(5, Math.min(95, asInt(args.get("warnPct"), 30)));
        int minLowDays = Math.max(1, Math.min(14, asInt(args.get("minLowDays"), 3)));
        boolean includeMock = asBool(args.get("includeMock"));
        Long filterTenantId = asLong(args.get("tenantId"));
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            List<BarPayChannelService.ShopChannelRatioVO> ratios =
                    payChannelService.channelRatioMonitor(days, warnPct, minLowDays, filterTenantId, includeMock);
            List<BarPayChannelService.ShopChannelRatioVO> warnShops = ratios.stream()
                    .filter(BarPayChannelService.ShopChannelRatioVO::isWarn)
                    .toList();
            List<BarPayChannelService.OrphanVO> pendingOrphans =
                    payChannelService.listOrphans(filterTenantId, true, true);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("days", days);
            out.put("warnShopCount", warnShops.size());
            out.put("warnShops", warnShops);
            out.put("pendingOrphanCount", pendingOrphans.size());
            out.put("pendingOrphans", pendingOrphans);
            return out;
        });
    }

    private Object execPlatformListKyc(BarMcpTokenDO token, Map<String, Object> args) {
        int pageNo = asInt(args.get("pageNo"), 1);
        int pageSize = Math.min(50, Math.max(1, asInt(args.get("pageSize"), 20)));
        Integer status = args.get("status") != null ? asInt(args.get("status"), 0) : null;
        String keyword = asString(args.get("keyword"));
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () ->
                merchantApplyService.platformList(pageNo, pageSize, status, keyword));
    }

    private Object execPlatformSecurityCheck(BarMcpTokenDO token) {
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () ->
                securityGuard.selfCheck());
    }

    // ==================== 单店只读工具（4） ====================

    private long resolveShopTenantForRead(BarMcpTokenDO token, Map<String, Object> args) {
        if (BarMcpTokenDO.SCOPE_SHOP.equals(token.getScope())) {
            Long reqTid = asLong(args.get("tenantId"));
            if (reqTid != null && !Objects.equals(reqTid, token.getTenantId())) {
                throw exception(MCP_TOKEN_FORBIDDEN, "门店级密钥不可跨店查询其他租户数据");
            }
            return token.getTenantId();
        }
        Long target = asLong(args.get("tenantId"));
        if (target == null || target <= BarVisitGuard.PLATFORM_TENANT_ID) {
            throw new IllegalArgumentException("平台密钥查询单店账本时必须指定有效的门店编号 tenantId（可先调 1kb_platform_list_shops 获取）");
        }
        TenantDO t = tenantService.getTenant(target);
        if (t == null) {
            throw exception(TENANT_NOT_EXISTS);
        }
        return target;
    }

    private Object execShopDailyBrief(BarMcpTokenDO token, Map<String, Object> args) {
        long targetTid = resolveShopTenantForRead(token, args);
        boolean isPlatformInspect = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        return authService.executeAsToken(token, targetTid, isPlatformInspect, () -> {
            if (!isPlatformInspect) {
                moduleService.require(BarModules.AI);
            }
            return aiCopilotService.brief();
        });
    }

    private Object execShopAskLedger(BarMcpTokenDO token, Map<String, Object> args) {
        String q = StrUtil.trimToNull(asString(args.get("question")));
        if (q == null || q.length() > BarAiCopilotService.QUESTION_MAX) {
            throw new IllegalArgumentException("请提供 1~100 字的查询问题 question");
        }
        long targetTid = resolveShopTenantForRead(token, args);
        boolean isPlatformInspect = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        return authService.executeAsToken(token, targetTid, isPlatformInspect, () -> {
            if (!isPlatformInspect) {
                moduleService.require(BarModules.AI);
            }
            return aiCopilotService.ask(q);
        });
    }

    private Object execShopFinanceSummary(BarMcpTokenDO token, Map<String, Object> args) {
        String range = StrUtil.blankToDefault(asString(args.get("range")), "today");
        if (!Set.of("today", "week", "month").contains(range)) {
            range = "today";
        }
        String monthStr = StrUtil.trimToNull(asString(args.get("month")));
        long targetTid = resolveShopTenantForRead(token, args);
        boolean isPlatformInspect = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        final String finalRange = range;
        return authService.executeAsToken(token, targetTid, isPlatformInspect, () -> {
            BarStatsService.Pulse pulse = statsService.pulse(finalRange);
            BarShiftDO openShift = shiftService.getOpen();
            long pendingBlindShifts = shiftService.pendingAcceptCount();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("tenantId", targetTid);
            out.put("range", finalRange);
            out.put("pulse", pulse);
            out.put("hasOpenShift", openShift != null);
            out.put("pendingBlindShiftCount", pendingBlindShifts);
            if (moduleService.isOn(BarModules.LEDGER)) {
                YearMonth ym = monthStr != null ? ledgerService.parseMonth(monthStr) : ledgerService.currentMonth();
                out.put("ledgerSummary", ledgerService.summary(ym));
            }
            return out;
        });
    }

    private Object execShopInventoryAlerts(BarMcpTokenDO token, Map<String, Object> args) {
        boolean onlyNegative = asBool(args.get("onlyNegative"));
        long targetTid = resolveShopTenantForRead(token, args);
        boolean isPlatformInspect = BarMcpTokenDO.SCOPE_PLATFORM.equals(token.getScope());
        return authService.executeAsToken(token, targetTid, isPlatformInspect, () ->
                stockService.overview(null, null, null, onlyNegative, !onlyNegative));
    }

    // ==================== 平台受控写工具（4，二步确认防篡改 + 审计留痕） ====================

    private Object execPlatformSetShopFreeze(BarMcpTokenDO token, Map<String, Object> args) {
        Long targetTid = asLong(args.get("tenantId"));
        Boolean frozen = args.get("frozen") != null ? asBool(args.get("frozen")) : null;
        String reason = StrUtil.trimToNull(asString(args.get("reason")));
        if (targetTid == null || targetTid <= BarVisitGuard.PLATFORM_TENANT_ID || frozen == null) {
            throw new IllegalArgumentException("请提供有效的门店编号 tenantId 与目标冻结状态 frozen（true/false）");
        }
        String confirmToken = asString(args.get("confirmToken"));
        if (StrUtil.isBlank(confirmToken)) {
            TenantDO shop = tenantService.getTenant(targetTid);
            if (shop == null) {
                throw exception(TENANT_NOT_EXISTS);
            }
            BarMcpConfirmService.ConfirmTicket ticket = confirmService.issue(
                    token.getId(), token.getUserId(), token.getTenantId(),
                    "1kb_platform_set_shop_freeze", args, CONFIRM_TTL_DEFAULT);
            return buildConfirmRequired(ticket,
                    (frozen ? "软冻结门店「" : "解除冻结门店「") + shop.getName() + "」(#" + targetTid + ")"
                            + (frozen ? "，冻结后将立即拦截该店开台、结账等业务写操作，仅保留只读查账与导出；原因："
                            + StrUtil.blankToDefault(reason, "平台风控软冻结") : "，解冻后将立即恢复该店日常经营写入。"));
        }
        confirmService.consume(confirmToken, token.getId(), token.getUserId(), token.getTenantId(),
                "1kb_platform_set_shop_freeze", args);
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            BarPlatformService.ShopFreezeRespVO res = platformService.setShopFreeze(targetTid, frozen, reason);
            opLogService.record("MCP_SHOP_FREEZE", targetTid,
                    "[MCP:" + token.getName() + "] " + (frozen ? "软冻结门店 #" : "解除冻结门店 #") + targetTid
                            + (reason != null ? "（" + reason + "）" : ""));
            return res;
        });
    }

    private Object execPlatformSetShopModule(BarMcpTokenDO token, Map<String, Object> args) {
        Long targetTid = asLong(args.get("tenantId"));
        String module = StrUtil.trimToNull(asString(args.get("module")));
        Boolean enabled = args.get("enabled") != null ? asBool(args.get("enabled")) : null;
        if (targetTid == null || targetTid <= BarVisitGuard.PLATFORM_TENANT_ID || module == null || enabled == null) {
            throw new IllegalArgumentException("请提供有效的 tenantId、module 与 enabled");
        }
        String confirmToken = asString(args.get("confirmToken"));
        if (StrUtil.isBlank(confirmToken)) {
            TenantDO shop = tenantService.getTenant(targetTid);
            if (shop == null) {
                throw exception(TENANT_NOT_EXISTS);
            }
            BarMcpConfirmService.ConfirmTicket ticket = confirmService.issue(
                    token.getId(), token.getUserId(), token.getTenantId(),
                    "1kb_platform_set_shop_module", args, CONFIRM_TTL_DEFAULT);
            return buildConfirmRequired(ticket,
                    "将门店「" + shop.getName() + "」(#" + targetTid + ") 的模块「" + module + "」设为："
                            + (enabled ? "开启" : "关闭"));
        }
        confirmService.consume(confirmToken, token.getId(), token.getUserId(), token.getTenantId(),
                "1kb_platform_set_shop_module", args);
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            moduleService.set(targetTid, module, enabled);
            opLogService.record("MCP_MODULE_SET", targetTid,
                    "[MCP:" + token.getName() + "] 调整门店 #" + targetTid + " 模块 " + module + "=" + enabled);
            return Map.of("tenantId", targetTid, "module", module, "enabled", enabled,
                    "enabledModules", moduleService.getEnabledList(targetTid));
        });
    }

    private Object execPlatformSetShopFeeRate(BarMcpTokenDO token, Map<String, Object> args) {
        Long targetTid = asLong(args.get("tenantId"));
        Integer feeRateBp = args.get("feeRateBp") != null ? asInt(args.get("feeRateBp"), -1) : null;
        if (targetTid == null || targetTid <= BarVisitGuard.PLATFORM_TENANT_ID
                || feeRateBp == null || feeRateBp < 0 || feeRateBp > 1000) {
            throw new IllegalArgumentException("请提供有效的 tenantId 与 feeRateBp（0~1000 万分比，如 38=0.38%）");
        }
        String confirmToken = asString(args.get("confirmToken"));
        if (StrUtil.isBlank(confirmToken)) {
            TenantDO shop = tenantService.getTenant(targetTid);
            if (shop == null) {
                throw exception(TENANT_NOT_EXISTS);
            }
            BarMcpConfirmService.ConfirmTicket ticket = confirmService.issue(
                    token.getId(), token.getUserId(), token.getTenantId(),
                    "1kb_platform_set_shop_fee_rate", args, CONFIRM_TTL_DEFAULT);
            return buildConfirmRequired(ticket,
                    String.format("将门店「%s」(#%d) 记账支付手续费率调整为 %d bp（%.2f%%）",
                            shop.getName(), targetTid, feeRateBp, feeRateBp / 100.0));
        }
        confirmService.consume(confirmToken, token.getId(), token.getUserId(), token.getTenantId(),
                "1kb_platform_set_shop_fee_rate", args);
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            ledgerService.setFeeRate(targetTid, feeRateBp);
            opLogService.record("MCP_FEE_SET", targetTid,
                    "[MCP:" + token.getName() + "] 调整门店 #" + targetTid + " 手续费率至 " + feeRateBp + "bp");
            return Map.of("tenantId", targetTid, "feeRateBp", feeRateBp);
        });
    }

    private Object execPlatformRefundOrphan(BarMcpTokenDO token, Map<String, Object> args) {
        if (!allowFinancialWrite) {
            throw exception(MCP_TOKEN_FORBIDDEN,
                    "当前环境已关闭 MCP 资金写操作（1kb_platform_refund_orphan），请通过平台管理后台人工核验后操作");
        }
        Long payTxnId = asLong(args.get("payTxnId"));
        String reason = StrUtil.blankToDefault(StrUtil.trimToNull(asString(args.get("reason"))), "MCP 确认孤儿单原路退回");
        if (payTxnId == null || payTxnId <= 0) {
            throw new IllegalArgumentException("请提供有效的孤儿单流水主键 payTxnId");
        }
        String confirmToken = asString(args.get("confirmToken"));
        if (StrUtil.isBlank(confirmToken)) {
            // P2-1：预演前实查待退孤儿单，确保向老板明示门店名、流水号与真实退款金额（元）
            BarPayChannelService.OrphanVO targetOrphan = authService.executeAsToken(
                    token, BarVisitGuard.PLATFORM_TENANT_ID, false,
                    () -> payChannelService.listOrphans(null, true, true).stream()
                            .filter(o -> Objects.equals(o.getId(), payTxnId))
                            .findFirst()
                            .orElse(null));
            if (targetOrphan == null) {
                throw new IllegalArgumentException("未找到编号为 #" + payTxnId + " 的待退回孤儿单（可能不存在或已原路退回）");
            }
            BarMcpConfirmService.ConfirmTicket ticket = confirmService.issue(
                    token.getId(), token.getUserId(), token.getTenantId(),
                    "1kb_platform_refund_orphan", args, CONFIRM_TTL_REFUND);
            String shopLabel = StrUtil.blankToDefault(targetOrphan.getShopName(), "门店 #" + targetOrphan.getTenantId());
            String yuan = String.format(Locale.ROOT, "%.2f", (targetOrphan.getAmount() == null ? 0 : targetOrphan.getAmount()) / 100.0);
            return buildConfirmRequired(ticket,
                    String.format("资金高危操作：将「%s」的通道孤儿单 %s（#%d）全额原路退回 ¥%s 给客人（不可撤销），原因：%s",
                            shopLabel, StrUtil.blankToDefault(targetOrphan.getTxnNo(), "-"), payTxnId, yuan, reason));
        }
        confirmService.consume(confirmToken, token.getId(), token.getUserId(), token.getTenantId(),
                "1kb_platform_refund_orphan", args);
        // 由已原子消费的 confirmToken 派生确定性 requestId，确保底层绝不双退；且绝不包裹在 @Transactional 内
        String derivedRid = "mcp_orf_" + BarMcpConfirmService.sha256Hex(confirmToken).substring(0, 24);
        return authService.executeAsToken(token, BarVisitGuard.PLATFORM_TENANT_ID, false, () -> {
            try {
                BarPayChannelService.OrphanRefundResult res =
                        payChannelService.refundOrphan(payTxnId, reason, derivedRid, true);
                opLogService.record("MCP_ORPHAN_REFUND", payTxnId,
                        "[MCP:" + token.getName() + "] 原路退回孤儿单 #" + payTxnId + " -> " + res.getRefundTxnNo());
                return res;
            } catch (ServiceException se) {
                // P2-1：上游通道已受理处于异步处理中（PAY_CHANNEL_REFUND_UNKNOWN）同样必须写入操作审计留痕
                if (Objects.equals(se.getCode(),
                        cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PAY_CHANNEL_REFUND_UNKNOWN.getCode())) {
                    opLogService.record("MCP_ORPHAN_REFUND", payTxnId,
                            "[MCP:" + token.getName() + "] 提交孤儿单 #" + payTxnId + " 原路退回（通道异步处理中）");
                }
                throw se;
            }
        });
    }

    // ==================== MCP 响应封装与 Tool Schema ====================

    private Map<String, Object> buildConfirmRequired(BarMcpConfirmService.ConfirmTicket ticket, String preview) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("status", "CONFIRMATION_REQUIRED");
        res.put("confirmToken", ticket.confirmToken());
        res.put("expiresInSeconds", ticket.expiresInSeconds());
        res.put("preview", preview);
        res.put("instruction", "【安全闸门】本次为预演，尚未修改任何数据。请把 preview 内容清晰汇报给老板，获得老板明确同意后，携带完全相同的参数加上 confirmToken 再次调用即可执行。");
        return res;
    }

    private Map<String, Object> toolOkResult(Object data) {
        String json;
        try {
            json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(data);
        } catch (Exception e) {
            json = String.valueOf(data);
        }
        return Map.of(
                "content", List.of(Map.of("type", "text", "text", json)),
                "isError", false
        );
    }

    private Map<String, Object> toolErrorResult(String msg) {
        return Map.of(
                "content", List.of(Map.of("type", "text", "text", msg)),
                "isError", true
        );
    }

    private static Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", Map.of("code", code, "message", message));
        return m;
    }

    private static List<ToolMeta> allToolMetas() {
        return List.of(
                new ToolMeta(
                        "1kb_platform_list_shops",
                        "查全平台门店总览：返回各门店店名、租户ID、店主、开通模块数、订阅到期、近7日通道净实收（分）、防跳码占比、待退孤儿单数与软冻结状态。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "keyword", prop("string", "按店名、店主账号或租户ID搜索"),
                                "frozen", prop("boolean", "按冻结状态筛选：true=仅看已冻结，false=仅看正常"),
                                "pageNo", prop("integer", "页码，默认 1"),
                                "pageSize", prop("integer", "每页条数，默认 20，最大 50")
                        ), List.of())),
                new ToolMeta(
                        "1kb_platform_get_channel_risks",
                        "查全平台风控预警：汇总通道占比连续偏低（疑似私码跳码）门店与待原路退回的支付孤儿单。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "days", prop("integer", "统计近几天，默认 7"),
                                "warnPct", prop("integer", "通道占比预警阈值(%)，默认 30"),
                                "minLowDays", prop("integer", "连续偏低最少天数，默认 3"),
                                "tenantId", prop("integer", "可选，仅查指定门店租户ID")
                        ), List.of())),
                new ToolMeta(
                        "1kb_platform_list_kyc",
                        "查特约商户 KYC 进件审批进度（仅返回脱敏摘要，不含明文证件与图片）。status: 0草稿 1通道审中 2待法人扫码签约 3已激活 4已驳回。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "status", prop("integer", "进件状态筛选（0~4）"),
                                "keyword", prop("string", "按单号、商户名或店名搜索"),
                                "pageNo", prop("integer", "页码，默认 1"),
                                "pageSize", prop("integer", "每页条数，默认 20")
                        ), List.of())),
                new ToolMeta(
                        "1kb_platform_security_check",
                        "运行 1Kb 生产上线安全体检，返回模拟支付开关、默认演示账号与弱口令检查清单。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(), List.of())),
                new ToolMeta(
                        "1kb_shop_get_daily_brief",
                        "查单店今日经营简报与漏水体检：退单、手动赠酒、免低消、在座未结、待验收盲盘、签单待回、存酒唤醒与营业结论。平台密钥需传 tenantId。",
                        BarMcpTokenDO.SCOPE_SHOP, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "tenantId", prop("integer", "门店编号（门店密钥可省略；平台密钥必填）")
                        ), List.of())),
                new ToolMeta(
                        "1kb_shop_ask_ledger",
                        "用自然语言一句问本店实时账本（如：今晚实收多少、今天谁业绩第一、今晚退单多少、还有几桌没结账）。",
                        BarMcpTokenDO.SCOPE_SHOP, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "question", prop("string", "要查的问题（最多 100 字）"),
                                "tenantId", prop("integer", "门店编号（门店密钥可省略；平台密钥必填）")
                        ), List.of("question"))),
                new ToolMeta(
                        "1kb_shop_get_finance_summary",
                        "查门店营业实收、收款渠道拆解、交班待验数与月度记账结余（所有金额为整数分）。",
                        BarMcpTokenDO.SCOPE_SHOP, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "range", prop("string", "统计范围：today / week / month，默认 today"),
                                "month", prop("string", "可选记账月份 YYYY-MM"),
                                "tenantId", prop("integer", "门店编号（门店密钥可省略；平台密钥必填）")
                        ), List.of())),
                new ToolMeta(
                        "1kb_shop_get_inventory_alerts",
                        "查门店负库存与低库存预警酒水清单，便于提醒老板及时补货。",
                        BarMcpTokenDO.SCOPE_SHOP, BarMcpTokenDO.RISK_READ,
                        schema(Map.of(
                                "onlyNegative", prop("boolean", "true=仅看负库存，false=看负库存及低于阈值预警，默认 false"),
                                "tenantId", prop("integer", "门店编号（门店密钥可省略；平台密钥必填）")
                        ), List.of())),
                new ToolMeta(
                        "1kb_platform_set_shop_freeze",
                        "【高危·需二步确认】软冻结或解冻指定门店业务写入（冻结态保留查账与导出）。首次调用不传 confirmToken 获取预览，老板确认后带原参数和 confirmToken 再次调用执行。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_HIGH,
                        schema(Map.of(
                                "tenantId", prop("integer", "目标门店编号（不可为 1）"),
                                "frozen", prop("boolean", "true=软冻结，false=解除冻结"),
                                "reason", prop("string", "冻结原因（展示给店主）"),
                                "confirmToken", prop("string", "第一步预演返回的确认码，老板同意后传入执行")
                        ), List.of("tenantId", "frozen"))),
                new ToolMeta(
                        "1kb_platform_set_shop_module",
                        "【需二步确认】开关门店增值模块（wine/perf/output/ledger/digest/promo/member/ai）。首次不传 confirmToken 预演，老板确认后带 confirmToken 执行。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_MEDIUM,
                        schema(Map.of(
                                "tenantId", prop("integer", "目标门店编号"),
                                "module", prop("string", "模块键名：wine/perf/output/ledger/digest/promo/member/ai"),
                                "enabled", prop("boolean", "true=开启，false=关闭"),
                                "confirmToken", prop("string", "预演确认码")
                        ), List.of("tenantId", "module", "enabled"))),
                new ToolMeta(
                        "1kb_platform_set_shop_fee_rate",
                        "【需二步确认】调整门店经营记账扫码手续费率（万分比 bp，如 38=0.38%）。首次不传 confirmToken 预演，确认后带 confirmToken 执行。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_MEDIUM,
                        schema(Map.of(
                                "tenantId", prop("integer", "目标门店编号"),
                                "feeRateBp", prop("integer", "万分比 0~1000（38 表示 0.38%）"),
                                "confirmToken", prop("string", "预演确认码")
                        ), List.of("tenantId", "feeRateBp"))),
                new ToolMeta(
                        "1kb_platform_refund_orphan",
                        "【资金高危·需二步确认】将通道孤儿单原路全额退回给客人（不可撤销）。首次不传 confirmToken 预演，老板明确同意后 2 分钟内带 confirmToken 执行。",
                        BarMcpTokenDO.SCOPE_PLATFORM, BarMcpTokenDO.RISK_CRITICAL,
                        schema(Map.of(
                                "payTxnId", prop("integer", "孤儿单流水主键 id（由 1kb_platform_get_channel_risks 获取）"),
                                "reason", prop("string", "退款原因说明"),
                                "confirmToken", prop("string", "2 分钟内有效的预演确认码")
                        ), List.of("payTxnId")))
        );
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        if (!required.isEmpty()) {
            s.put("required", required);
        }
        return s;
    }

    private static Map<String, Object> prop(String type, String desc) {
        return Map.of("type", type, "description", desc);
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long asLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static int asInt(Object v, int def) {
        if (v == null) return def;
        if (v instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static boolean asBool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(v).trim()) || "1".equals(String.valueOf(v).trim());
    }
}
