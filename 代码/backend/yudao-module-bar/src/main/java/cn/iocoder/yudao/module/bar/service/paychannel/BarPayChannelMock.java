package cn.iocoder.yudao.module.bar.service.paychannel;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 模拟通道（默认）：不连任何外面的服务。就是现在的"模拟到账"那一套，多了一个能从外面打进来的到账通知入口，
 * 好把"通道通知 → 验签 → 认流水 → 入账"整条路在没有真通道的时候先测通。
 *
 * 只在开着"模拟到账"（bar.fake-pay，只许本机 local、体验环境 tiyan 开，见 BarPayService）的环境里能用：
 * 正式环境没开模拟到账，这个通道下不了单、通知入口也是关的，谁也没法靠它把一笔没付的钱标成已付。
 *
 * 到账通知入口（POST /bar/pay/notify/mock）默认是关的。要同时满足两条才开：
 * 1. 这个环境开着模拟到账；
 * 2. 配了测试密钥 BARPOS_PAY_MOCK_NOTIFY_KEY，而且至少 32 个字符（本机写在 代码/.env.local，自己随机生成一串，不是任何真密钥）。
 * 体验环境不配这个变量，所以入口是关的。
 *
 * 测试用的签名规则（只有这个模拟通道用，跟真通道的验签没有关系）：
 *   请求头 X-Bar-Mock-Timestamp：发通知的时刻，Unix 秒。跟服务器的钟差超过 5 分钟的不认；
 *   请求头 X-Bar-Mock-Sign：HMAC-SHA256(测试密钥, 时间戳 + "." + 通知原文) 的十六进制小写；
 *   通知原文是 JSON：{ "payNo": 支付流水号, "channelTradeNo": 通道流水号, "amount": 金额（分）, "status": "SUCCESS" | "PENDING" | "CLOSED",
 *   "method": 1 或 2（可以不带） }。
 * 回给"通道"的应答：成了是 200 {"code":"SUCCESS"}；没成是 400（入口没开是 404）{"code":"FAIL","message":原因}。
 *
 * 退款、查单、关单：没有对面，退款当场算成（跟原来模拟的一样，钱只是本地记一笔），查单永远回"还没付"，关单永远回"关掉了"。
 * 本机的自动测试可以安排岔路（退款失败、没回话，关单说已经付了……）、数调用次数：见 BarPayChannelMockProbe，只在本机开发（local）起作用。
 */
@Component
public class BarPayChannelMock implements BarPayChannel {

    public static final String CODE = "mock";
    static final String HEADER_TIME = "x-bar-mock-timestamp";
    static final String HEADER_SIGN = "x-bar-mock-sign";
    /** 测试密钥最短几个字符：短了不开入口 */
    static final int KEY_MIN = 32;
    /** 通知上的时刻跟服务器的钟最多差几秒 */
    static final long SKEW_SECONDS = 300;

    @Value("${bar.fake-pay:false}")
    private boolean fakePay;

    /** 0.6.9 本机自动测试用的探头：数调用次数、安排岔路。不是本机开发（local）时是个空壳 */
    @jakarta.annotation.Resource
    private BarPayChannelMockProbe probe;

    /** 测试密钥。不打日志、不写进任何报错的话里 */
    @Value("${BARPOS_PAY_MOCK_NOTIFY_KEY:}")
    private String notifyKey;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean isRealChannel() {
        return false;
    }

    @Override
    public String notReadyReason() {
        return fakePay ? null : "这里没开模拟到账，模拟通道用不了";
    }

    @Override
    public String notifyOffReason() {
        if (!fakePay) {
            return "这里没开模拟到账";
        }
        if (notifyKey == null || notifyKey.trim().length() < KEY_MIN) {
            return "没配测试密钥 BARPOS_PAY_MOCK_NOTIFY_KEY（至少 " + KEY_MIN + " 个字符）";
        }
        return null;
    }

    @Override
    public CreateResult createOrder(CreateReq req) {
        requireReady();
        probe.called("create", req.payNo());
        // 没有真的收款码：给一个一看就知道是假的内容，前端照旧显示"模拟客人已扫码"那一屏
        return new CreateResult("mock", "mock://pay/" + req.payNo(), Map.of());
    }

    @Override
    public Notify parseNotify(String body, Map<String, String> headers) {
        if (notifyOffReason() != null) {
            throw exception(PAY_CHANNEL_NOTIFY_OFF);
        }
        // 先验签，验过了才看内容
        String time = headers.get(HEADER_TIME);
        String sign = headers.get(HEADER_SIGN);
        if (body == null || time == null || sign == null || !time.matches("\\d{1,12}")) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        if (Math.abs(System.currentTimeMillis() / 1000 - Long.parseLong(time)) > SKEW_SECONDS) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        byte[] want = hmac(notifyKey.trim(), time + "." + body).getBytes(StandardCharsets.UTF_8);
        byte[] got = sign.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        // 比的时候不能"第一个字不一样就停"，不然能靠响应快慢一个字一个字猜
        if (!MessageDigest.isEqual(want, got)) {
            throw exception(PAY_CHANNEL_SIGN_INVALID);
        }
        // 用"安静"的解析：解析不了回空，不把原文写进日志
        JsonNode json = JsonUtils.parseTreeQuietly(body);
        if (json == null || !json.isObject()) {
            throw exception(PAY_CHANNEL_NOTIFY_INVALID);
        }
        String payNo = text(json, "payNo");
        String tradeNo = text(json, "channelTradeNo");
        JsonNode amount = json == null ? null : json.get("amount");
        Status status = status(text(json, "status"));
        if (payNo == null || payNo.length() > 40 || tradeNo == null || tradeNo.length() > 64
                || amount == null || !amount.isIntegralNumber() || !amount.canConvertToInt() || amount.intValue() <= 0 || status == null) {
            throw exception(PAY_CHANNEL_NOTIFY_INVALID);
        }
        JsonNode m = json.get("method");
        Integer method = m != null && m.isIntegralNumber() && (m.intValue() == 1 || m.intValue() == 2) ? m.intValue() : null;
        String subMchId = text(json, "subMchId");
        return new Notify(payNo, tradeNo, amount.intValue(), status, method, subMchId);
    }

    @Override
    public NotifyReply reply(boolean ok, String reason) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("code", ok ? "SUCCESS" : "FAIL");
        if (!ok) {
            body.put("message", reason == null ? "" : reason);
        }
        return new NotifyReply(ok ? 200 : 400, "application/json;charset=UTF-8", JsonUtils.toJsonString(body));
    }

    @Override
    public RefundResult refund(RefundReq req) {
        requireReady();
        probe.called("refund", req.payNo());
        // 本机测试安排的岔路（别的环境 take 永远回空，见 BarPayChannelMockProbe）
        BarPayChannelMockProbe.Plan plan = probe.take("refund", req.payNo());
        if (plan != null) {
            switch (plan.mode()) {
                case "fail" -> throw exception(PAY_CHANNEL_REFUND_FAILED, "模拟通道照测试的安排说没退成");
                case "unknown" -> throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
                case "pending" -> {
                    return new RefundResult("mockrefund-ing-" + req.refundNo(), Status.PENDING);
                }
                default -> pause(plan.delayMs());
            }
        }
        // 没有对面：当场算退成了（钱只是本地记一笔，跟原来模拟的一样）
        return new RefundResult("mockrefund-" + req.refundNo(), Status.SUCCESS);
    }

    @Override
    public RefundResult queryRefund(String refundNo, String payNo, RouteContext route) {
        requireReady();
        probe.called("refund_query", payNo);
        BarPayChannelMockProbe.Plan plan = probe.take("refund_query", payNo);
        if (plan != null) {
            switch (plan.mode()) {
                case "paid", "success" -> {
                    return new RefundResult("mockrefund-" + refundNo, Status.SUCCESS);
                }
                case "closed", "fail" -> {
                    return new RefundResult(null, Status.CLOSED);
                }
                case "unknown" -> throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
                default -> pause(plan.delayMs());
            }
        }
        return new RefundResult(null, Status.PENDING);
    }

    @Override
    public CloseResult close(String payNo) {
        requireReady();
        probe.called("close", payNo);
        BarPayChannelMockProbe.Plan plan = probe.take("close", payNo);
        if (plan != null) {
            switch (plan.mode()) {
                case "paid" -> {
                    return new CloseResult(Status.SUCCESS, "MOCKPAID" + payNo.substring(1), null, 1);
                }
                case "unknown" -> throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
                default -> pause(plan.delayMs());
            }
        }
        // 没有对面：没有人能拿模拟的码付钱，关单永远是"关掉了"
        return new CloseResult(Status.CLOSED, null, null, null);
    }

    private static void pause(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public QueryResult query(String payNo) {
        return query(payNo, RouteContext.of(code()));
    }

    @Override
    public QueryResult query(String payNo, RouteContext route) {
        requireReady();
        probe.called("query", payNo);
        BarPayChannelMockProbe.Plan plan = probe.take("query", payNo);
        if (plan != null) {
            switch (plan.mode()) {
                case "paid" -> {
                    int amt = plan.delayMs() > 0 ? plan.delayMs() : 0;
                    return new QueryResult(payNo, "MOCKQUERY" + payNo.substring(1), amt > 0 ? amt : null, Status.SUCCESS, 1);
                }
                case "closed" -> {
                    return new QueryResult(payNo, null, null, Status.CLOSED, null);
                }
                case "unknown" -> throw exception(PAY_CHANNEL_CLOSE_UNKNOWN);
                default -> pause(plan.delayMs());
            }
        }
        // 没有对面可问：永远是"还没付"。模拟的到账靠"模拟客人已扫码"按钮，或者打到账通知入口
        return new QueryResult(payNo, null, null, Status.PENDING, null);
    }

    @Override
    public void requireReady() {
        if (!fakePay) {
            throw exception(PAY_FAKE_DISABLED);
        }
    }

    private static String text(JsonNode json, String field) {
        JsonNode node = json == null ? null : json.get(field);
        return node == null || !node.isTextual() || node.asText().isBlank() ? null : node.asText().trim();
    }

    private static Status status(String s) {
        if (s == null) {
            return null;
        }
        return switch (s) {
            case "SUCCESS" -> Status.SUCCESS;
            case "PENDING" -> Status.PENDING;
            case "CLOSED" -> Status.CLOSED;
            default -> null;
        };
    }

    /** HMAC-SHA256，回十六进制小写 */
    static String hmac(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("这台机器算不了 HMAC-SHA256", e);
        }
    }

}
