package cn.iocoder.yudao.module.bar.service.paychannel;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 1：持牌聚合支付服务商通道抽象基类（1 主 1 备共用）。
 *
 * 设计红线：
 * 1. 服务商模式直清（ISV + sub_mch_id）：资金由持牌机构直接清分到门店银行账户，绝不经平台沉淀（防二清）。
 * 2. 密钥只从环境变量读取（支持按 configKey 隔离多套服务商参数），绝不入库、绝不打日志。
 * 3. HTTP 调用统一使用 JDK HttpClient（5s 连接超时 + 10s 读取超时），超时/未知响应严格按 UNKNOWN 处理防双退与误关单。
 */
@Slf4j
public abstract class AbstractAggPayChannel implements BarPayChannel {

    protected static final long SKEW_SECONDS = 300L;
    protected final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** 环境变量前缀，如 BARPOS_PAY_AGG1 / BARPOS_PAY_AGG2 */
    protected abstract String envPrefix();

    protected abstract String defaultIsvId();

    protected abstract String defaultApiKey();

    protected abstract String defaultGateway();

    protected abstract String defaultNotifyUrl();

    /** 根据 configKey 取服务商参数组（default 读默认配置，其它组读 {envPrefix}_{UPPER_KEY}_* 环境变量） */
    protected ConfigGroup resolveConfig(String configKey) {
        String key = (configKey == null || configKey.isBlank() || "default".equalsIgnoreCase(configKey.trim()))
                ? "default" : configKey.trim().toUpperCase().replaceAll("[^A-Z0-9_]", "_");
        if ("default".equals(key)) {
            return new ConfigGroup("default", safe(defaultIsvId()), safe(defaultApiKey()), safe(defaultGateway()), safe(defaultNotifyUrl()));
        }
        String p = envPrefix() + "_" + key + "_";
        return new ConfigGroup(key.toLowerCase(),
                safe(System.getenv(p + "ISV_ID")),
                safe(System.getenv(p + "KEY")),
                safe(System.getenv(p + "GATEWAY")),
                safe(System.getenv(p + "NOTIFY_URL")));
    }

    protected List<String> missing(String configKey) {
        ConfigGroup cfg = resolveConfig(configKey);
        String p = "default".equals(cfg.key()) ? envPrefix() + "_" : envPrefix() + "_" + cfg.key().toUpperCase() + "_";
        List<String> miss = new ArrayList<>();
        if (cfg.isvId().isBlank()) miss.add(p + "ISV_ID");
        if (cfg.apiKey().isBlank()) miss.add(p + "KEY");
        if (cfg.gateway().isBlank()) miss.add(p + "GATEWAY");
        if (cfg.notifyUrl().isBlank()) miss.add(p + "NOTIFY_URL");
        return miss;
    }

    @Override
    public String notReadyReason() {
        return notReadyReason(RouteContext.of(code()));
    }

    @Override
    public String notReadyReason(RouteContext route) {
        String cfgKey = route == null ? "default" : route.safeConfigKey();
        List<String> miss = missing(cfgKey);
        if (!miss.isEmpty()) {
            return "聚合通道(" + code() + ")还没配置好：缺 " + String.join("、", miss);
        }
        return null;
    }

    @Override
    public String notifyOffReason() {
        return notifyOffReason("default");
    }

    @Override
    public String notifyOffReason(String configKey) {
        List<String> miss = missing(configKey);
        if (!miss.isEmpty()) {
            return "聚合通道(" + code() + ")回调未就绪：缺 " + String.join("、", miss);
        }
        return null;
    }

    @Override
    public void requireReady() {
        requireReady(RouteContext.of(code()));
    }

    @Override
    public void requireReady(RouteContext route) {
        String cfgKey = route == null ? "default" : route.safeConfigKey();
        List<String> miss = missing(cfgKey);
        if (!miss.isEmpty()) {
            throw exception(PAY_CHANNEL_NOT_CONFIGURED, String.join("、", miss));
        }
        if (route == null || route.subMchId() == null || route.subMchId().isBlank()) {
            throw exception(PAY_ROUTE_SUB_MCH_REQUIRED);
        }
    }

    @Override
    public CreateResult createOrder(CreateReq req) {
        RouteContext route = req.route();
        requireReady(route);
        ConfigGroup cfg = resolveConfig(route.safeConfigKey());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("isvId", cfg.isvId());
        body.put("subMchId", route.subMchId());
        if (route.channelAppId() != null && !route.channelAppId().isBlank()) {
            body.put("subAppId", route.channelAppId());
        }
        body.put("outTradeNo", req.payNo());
        body.put("amountFen", req.amount());
        body.put("payType", req.method() != null && req.method() == 2 ? "ALIPAY" : "WECHAT");
        body.put("tradeMode", req.guestId() != null && !req.guestId().isBlank() ? "MINI_PROGRAM" : "NATIVE_QR");
        if (req.guestId() != null && !req.guestId().isBlank()) {
            body.put("openId", req.guestId());
        }
        body.put("subject", "1Kb · " + (req.tableNo() == null || req.tableNo().isBlank() ? "门店收款" : req.tableNo() + "桌"));
        body.put("notifyUrl", cfg.notifyUrl());
        JsonNode resp = postSigned(cfg, "/v1/pay/order", body, PAY_CHANNEL_NOT_READY);
        String kind = text(resp, "kind");
        if (kind == null) {
            kind = (req.guestId() != null && !req.guestId().isBlank()) ? "mp" : "qr";
        }
        String codeContent = text(resp, "codeContent");
        Map<String, String> params = new LinkedHashMap<>();
        JsonNode p = resp.get("params");
        if (p != null && p.isObject()) {
            p.fields().forEachRemaining(e -> params.put(e.getKey(), e.getValue().asText("")));
        }
        return new CreateResult(kind, codeContent, params);
    }

    @Override
    public Notify parseNotify(String body, Map<String, String> headers) {
        return parseNotify("default", body, headers);
    }

    @Override
    public Notify parseNotify(String configKey, String body, Map<String, String> headers) {
        if (notifyOffReason(configKey) != null) {
            throw exception(PAY_CHANNEL_NOTIFY_OFF);
        }
        ConfigGroup cfg = resolveConfig(configKey);
        String ts = headers.get("x-agg-timestamp");
        String sign = headers.get("x-agg-sign");
        if (body == null || ts == null || sign == null || !ts.matches("\\d{1,12}")) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        if (Math.abs(System.currentTimeMillis() / 1000 - Long.parseLong(ts)) > SKEW_SECONDS) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        byte[] expected = hmacSha256(cfg.apiKey(), ts + "." + body).getBytes(StandardCharsets.UTF_8);
        byte[] actual = sign.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        JsonNode json = JsonUtils.parseTreeQuietly(body);
        if (json == null || !json.isObject()) {
            throw exception(PAY_CHANNEL_NOTIFY_INVALID);
        }
        String isvId = text(json, "isvId");
        if (isvId == null || !isvId.equals(cfg.isvId())) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        String payNo = text(json, "outTradeNo");
        String tradeNo = text(json, "channelTradeNo");
        String subMchId = text(json, "subMchId");
        JsonNode amt = json.get("amountFen");
        Status st = parseStatus(text(json, "status"));
        if (payNo == null || payNo.length() > 40 || tradeNo == null || tradeNo.length() > 64
                || amt == null || !amt.isIntegralNumber() || !amt.canConvertToInt() || amt.intValue() <= 0 || st == null) {
            throw exception(PAY_CHANNEL_NOTIFY_INVALID);
        }
        Integer method = null;
        String pt = text(json, "payType");
        if ("WECHAT".equalsIgnoreCase(pt)) method = 1;
        else if ("ALIPAY".equalsIgnoreCase(pt)) method = 2;
        return new Notify(payNo, tradeNo, amt.intValue(), st, method, subMchId);
    }

    @Override
    public NotifyReply reply(boolean ok, String reason) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("code", ok ? "SUCCESS" : "FAIL");
        if (!ok) {
            out.put("message", "FAIL");
        }
        return new NotifyReply(ok ? 200 : 500, "application/json;charset=UTF-8", JsonUtils.toJsonString(out));
    }

    /** Opus P1-2：退款明确未扣款终态错误码白名单；仅命中白名单才判 REFUND_FAILED，其余业务错一律按 UNKNOWN 保留原退款号重试防双退 */
    private static final java.util.Set<String> TERMINAL_REFUND_ERROR_CODES = java.util.Set.of(
            "INSUFFICIENT_BALANCE", "BALANCE_NOT_ENOUGH", "NOTENOUGH",
            "ORDER_NOT_EXIST", "TRADE_NOT_EXIST", "ORDERNOTEXIST",
            "REFUND_EXCEED_TOTAL", "ALREADY_FULL_REFUNDED", "REFUND_AMOUNT_INVALID",
            "INVALID_AMOUNT", "INVALID_PARAM", "MERCHANT_REFUND_FORBIDDEN");

    @Override
    public RefundResult refund(RefundReq req) {
        RouteContext route = req.route();
        requireReady(route);
        ConfigGroup cfg = resolveConfig(route.safeConfigKey());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("isvId", cfg.isvId());
        body.put("subMchId", route.subMchId());
        body.put("outRefundNo", req.refundNo());
        body.put("outTradeNo", req.payNo());
        body.put("channelTradeNo", req.channelTradeNo());
        body.put("refundAmountFen", req.refundAmount());
        body.put("totalAmountFen", req.totalAmount());
        body.put("reason", req.reason() == null ? "门店退款" : req.reason());
        JsonNode resp = postSigned(cfg, "/v1/pay/refund", body, PAY_CHANNEL_REFUND_UNKNOWN);
        Status st = parseStatus(text(resp, "status"));
        if (st == null) {
            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
        }
        if (st == Status.CLOSED) {
            throw exception(PAY_CHANNEL_REFUND_FAILED, text(resp, "failReason") == null ? "通道拒绝退款" : text(resp, "failReason"));
        }
        // Opus P1-1：若返回 PENDING/PROCESSING，原样透传 Status.PENDING，由服务层锁号挂起待 queryRefund 对账，绝不当成已退成！
        return new RefundResult(text(resp, "channelRefundNo"), st);
    }

    @Override
    public RefundResult queryRefund(String refundNo, String payNo, RouteContext route) {
        requireReady(route);
        ConfigGroup cfg = resolveConfig(route.safeConfigKey());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("isvId", cfg.isvId());
        body.put("subMchId", route.subMchId());
        body.put("outRefundNo", refundNo);
        body.put("outTradeNo", payNo);
        JsonNode resp = postSigned(cfg, "/v1/pay/refund-query", body, PAY_CHANNEL_REFUND_UNKNOWN);
        Status st = parseStatus(text(resp, "status"));
        if (st == null) {
            return new RefundResult(text(resp, "channelRefundNo"), Status.PENDING);
        }
        return new RefundResult(text(resp, "channelRefundNo"), st);
    }

    @Override
    public QueryResult query(String payNo) {
        return query(payNo, RouteContext.of(code()));
    }

    @Override
    public QueryResult query(String payNo, RouteContext route) {
        requireReady(route);
        ConfigGroup cfg = resolveConfig(route.safeConfigKey());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("isvId", cfg.isvId());
        body.put("subMchId", route.subMchId());
        body.put("outTradeNo", payNo);
        JsonNode resp = postSigned(cfg, "/v1/pay/query", body, PAY_CHANNEL_CLOSE_UNKNOWN);
        Status st = parseStatus(text(resp, "status"));
        if (st == null) st = Status.PENDING;
        JsonNode amt = resp.get("amountFen");
        Integer amount = amt != null && amt.isIntegralNumber() && amt.canConvertToInt() ? amt.intValue() : null;
        Integer method = null;
        String pt = text(resp, "payType");
        if ("WECHAT".equalsIgnoreCase(pt)) method = 1;
        else if ("ALIPAY".equalsIgnoreCase(pt)) method = 2;
        return new QueryResult(payNo, text(resp, "channelTradeNo"), amount, st, method);
    }

    @Override
    public CloseResult close(String payNo) {
        return close(payNo, RouteContext.of(code()));
    }

    @Override
    public CloseResult close(String payNo, RouteContext route) {
        requireReady(route);
        ConfigGroup cfg = resolveConfig(route.safeConfigKey());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("isvId", cfg.isvId());
        body.put("subMchId", route.subMchId());
        body.put("outTradeNo", payNo);
        JsonNode resp = postSigned(cfg, "/v1/pay/close", body, PAY_CHANNEL_CLOSE_UNKNOWN);
        Status st = parseStatus(text(resp, "status"));
        if (st == null) {
            throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
        }
        JsonNode amt = resp.get("amountFen");
        Integer amount = amt != null && amt.isIntegralNumber() && amt.canConvertToInt() ? amt.intValue() : null;
        Integer method = null;
        String pt = text(resp, "payType");
        if ("WECHAT".equalsIgnoreCase(pt)) method = 1;
        else if ("ALIPAY".equalsIgnoreCase(pt)) method = 2;
        return new CloseResult(st, text(resp, "channelTradeNo"), amount, method);
    }

    private JsonNode postSigned(ConfigGroup cfg, String path, Map<String, Object> body,
                                cn.iocoder.yudao.framework.common.exception.ErrorCode unknownErr) {
        String raw = JsonUtils.toJsonString(body);
        String ts = String.valueOf(System.currentTimeMillis() / 1000);
        String sign = hmacSha256(cfg.apiKey(), ts + "." + raw);
        String url = cfg.gateway().replaceAll("/+$", "") + path;
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .header("X-Agg-Timestamp", ts)
                    .header("X-Agg-Sign", sign)
                    .POST(HttpRequest.BodyPublishers.ofString(raw, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("[聚合通道 {}] HTTP {} on {}", code(), resp.statusCode(), path);
                throw exception(unknownErr);
            }
            JsonNode json = JsonUtils.parseTreeQuietly(resp.body());
            if (json == null || !json.isObject()) {
                throw exception(unknownErr);
            }
            if (json.has("bizError") && json.get("bizError").asBoolean(false)) {
                String msg = text(json, "message");
                if (unknownErr == PAY_CHANNEL_REFUND_UNKNOWN) {
                    String errCode = text(json, "errorCode");
                    if (errCode == null) errCode = text(json, "errCode");
                    if (errCode == null) errCode = text(json, "code");
                    boolean definiteReject = json.path("definiteNotRefunded").asBoolean(false)
                            || (errCode != null && TERMINAL_REFUND_ERROR_CODES.contains(errCode.toUpperCase()));
                    if (definiteReject) {
                        throw exception(PAY_CHANNEL_REFUND_FAILED, msg == null ? "通道拒绝退款" : msg);
                    }
                    log.warn("[聚合通道 {}] 退款业务错未命中终态白名单(code={})，按 UNKNOWN 保留原退款号幂等重试", code(), errCode);
                    throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
                }
                throw exception(unknownErr);
            }
            return json;
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw exception(unknownErr);
        } catch (Exception e) {
            log.warn("[聚合通道 {}] 请求 {} 异常：{}", code(), path, e.getClass().getSimpleName());
            throw exception(unknownErr);
        }
    }

    protected static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    protected static String text(JsonNode json, String field) {
        JsonNode n = json == null ? null : json.get(field);
        return n == null || !n.isTextual() || n.asText().isBlank() ? null : n.asText().trim();
    }

    protected static Status parseStatus(String s) {
        if (s == null) return null;
        return switch (s.toUpperCase()) {
            case "SUCCESS", "PAID", "REFUNDED" -> Status.SUCCESS;
            case "PENDING", "PROCESSING" -> Status.PENDING;
            case "CLOSED", "FAILED", "CANCELED" -> Status.CLOSED;
            default -> null;
        };
    }

    protected static String hmacSha256(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("无法计算 HMAC-SHA256", e);
        }
    }

    protected record ConfigGroup(String key, String isvId, String apiKey, String gateway, String notifyUrl) {
    }

}
