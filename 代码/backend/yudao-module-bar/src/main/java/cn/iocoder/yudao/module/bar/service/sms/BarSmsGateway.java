package cn.iocoder.yudao.module.bar.service.sms;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 1.3.2 真实验证码短信网关（零第三方重型 SDK，纯 JDK HttpClient）：
 * - 支持阿里云短信（aliyun · Dysmsapi SendSms 2017-05-25 · ACS3-HMAC-SHA256）
 * - 支持腾讯云短信（tencent · SMS v3 SendSms 2021-01-11 · TC3-HMAC-SHA256）
 * - 统一单一验证码模板兜底（新公司首日过审 1 条验证码模板即可打通全 7 场景），同时支持按场景独立覆盖模板 ID
 * - 强 SSRF 防护（仅允许官方 https 域名）与零明文 OTP 日志红线（严禁打印或返回明文验证码）
 */
@Slf4j
@Service
public class BarSmsGateway {

    public static final String PROVIDER_MOCK = "mock";
    public static final String PROVIDER_ALIYUN = "aliyun";
    public static final String PROVIDER_TENCENT = "tencent";

    private static final String DEFAULT_ALIYUN_ENDPOINT = "https://dysmsapi.aliyuncs.com";
    private static final String DEFAULT_TENCENT_ENDPOINT = "https://sms.tencentcloudapi.com";
    private static final Pattern ALIYUN_HOST_PATTERN = Pattern.compile("^dysmsapi([.-][a-z0-9-]+)?\\.aliyuncs\\.com$");
    private static final Pattern TENCENT_HOST_PATTERN = Pattern.compile("^sms(\\.[a-z0-9-]+)?\\.tencentcloudapi\\.com$");
    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final DateTimeFormatter ISO_UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Value("${bar.sms.provider:${BARPOS_SMS_PROVIDER:mock}}")
    private String provider;

    // ---------- 阿里云 Dysmsapi 配置 ----------
    @Value("${bar.sms.aliyun.access-key-id:${BARPOS_SMS_ALIYUN_ACCESS_KEY_ID:}}")
    private String aliyunAccessKeyId;
    @Value("${bar.sms.aliyun.access-key-secret:${BARPOS_SMS_ALIYUN_ACCESS_KEY_SECRET:}}")
    private String aliyunAccessKeySecret;
    @Value("${bar.sms.aliyun.sign-name:${BARPOS_SMS_ALIYUN_SIGN_NAME:}}")
    private String aliyunSignName;
    @Value("${bar.sms.aliyun.template-otp:${BARPOS_SMS_ALIYUN_TPL_OTP:}}")
    private String aliyunTemplateOtp;
    @Value("${bar.sms.aliyun.endpoint:${BARPOS_SMS_ALIYUN_ENDPOINT:" + DEFAULT_ALIYUN_ENDPOINT + "}}")
    private String aliyunEndpoint;

    // ---------- 腾讯云 SMS v3 配置 ----------
    @Value("${bar.sms.tencent.secret-id:${BARPOS_SMS_TENCENT_SECRET_ID:}}")
    private String tencentSecretId;
    @Value("${bar.sms.tencent.secret-key:${BARPOS_SMS_TENCENT_SECRET_KEY:}}")
    private String tencentSecretKey;
    @Value("${bar.sms.tencent.sdk-app-id:${BARPOS_SMS_TENCENT_SDK_APP_ID:}}")
    private String tencentSdkAppId;
    @Value("${bar.sms.tencent.sign-name:${BARPOS_SMS_TENCENT_SIGN_NAME:}}")
    private String tencentSignName;
    @Value("${bar.sms.tencent.template-otp:${BARPOS_SMS_TENCENT_TPL_OTP:}}")
    private String tencentTemplateOtp;
    @Value("${bar.sms.tencent.template-param-count:${BARPOS_SMS_TENCENT_TPL_PARAM_COUNT:2}}")
    private int tencentTemplateParamCount;
    @Value("${bar.sms.tencent.region:${BARPOS_SMS_TENCENT_REGION:ap-guangzhou}}")
    private String tencentRegion;
    @Value("${bar.sms.tencent.endpoint:${BARPOS_SMS_TENCENT_ENDPOINT:" + DEFAULT_TENCENT_ENDPOINT + "}}")
    private String tencentEndpoint;

    // ---------- 可选分场景模板覆盖（未配时统一复用 template-otp） ----------
    @Value("${bar.sms.tpl.sms-login:${BARPOS_SMS_TPL_SMS_LOGIN:}}")
    private String tplSmsLogin;
    @Value("${bar.sms.tpl.login-unlock:${BARPOS_SMS_TPL_LOGIN_UNLOCK:}}")
    private String tplLoginUnlock;
    @Value("${bar.sms.tpl.staff-register:${BARPOS_SMS_TPL_STAFF_REGISTER:}}")
    private String tplStaffRegister;
    @Value("${bar.sms.tpl.shop-register:${BARPOS_SMS_TPL_SHOP_REGISTER:}}")
    private String tplShopRegister;
    @Value("${bar.sms.tpl.agent-login:${BARPOS_SMS_TPL_AGENT_LOGIN:}}")
    private String tplAgentLogin;
    @Value("${bar.sms.tpl.member-pay:${BARPOS_SMS_TPL_MEMBER_PAY:}}")
    private String tplMemberPay;
    @Value("${bar.sms.tpl.wine-take:${BARPOS_SMS_TPL_WINE_TAKE:}}")
    private String tplWineTake;

    public record SendResult(boolean ok, boolean mock, String channel, String requestId, String errorMsg) {
        public static SendResult ok(String channel, String requestId) {
            return new SendResult(true, false, channel, requestId, "");
        }

        public static SendResult mockOk() {
            return new SendResult(true, true, PROVIDER_MOCK, "", "");
        }

        public static SendResult fail(String channel, String errorMsg) {
            return new SendResult(false, false, channel, "", errorMsg == null ? "短信发送失败" : errorMsg);
        }
    }

    public String activeProvider() {
        String p = StrUtil.blankToDefault(StrUtil.trim(provider), PROVIDER_MOCK).toLowerCase(Locale.ROOT);
        if (PROVIDER_ALIYUN.equals(p) || PROVIDER_TENCENT.equals(p)) {
            return p;
        }
        return PROVIDER_MOCK;
    }

    /** 是否已配置完备的真实短信通道密钥、签名与默认验证码模板（且端点满足官方域名白名单） */
    public boolean isLiveConfigured() {
        String p = activeProvider();
        if (PROVIDER_ALIYUN.equals(p)) {
            return StrUtil.isNotBlank(aliyunAccessKeyId)
                    && StrUtil.isNotBlank(aliyunAccessKeySecret)
                    && StrUtil.isNotBlank(normalizeSignName(aliyunSignName))
                    && StrUtil.isNotBlank(aliyunTemplateOtp)
                    && isAllowedEndpoint(aliyunEndpoint, ALIYUN_HOST_PATTERN);
        }
        if (PROVIDER_TENCENT.equals(p)) {
            return StrUtil.isNotBlank(tencentSecretId)
                    && StrUtil.isNotBlank(tencentSecretKey)
                    && StrUtil.isNotBlank(tencentSdkAppId)
                    && StrUtil.isNotBlank(normalizeSignName(tencentSignName))
                    && StrUtil.isNotBlank(tencentTemplateOtp)
                    && isAllowedEndpoint(tencentEndpoint, TENCENT_HOST_PATTERN);
        }
        return false;
    }

    /** 向真实外部网关发送 6 位验证码（绝不向日志打印明文 code） */
    public SendResult sendOtp(String scene, String phone, String code) {
        if (!isLiveConfigured()) {
            return SendResult.fail(activeProvider(), "未配置真实短信网关密钥或端点不合规");
        }
        if (phone == null || !phone.matches("1\\d{10}") || code == null || !code.matches("\\d{6}")) {
            return SendResult.fail(activeProvider(), "手机号或验证码格式非法");
        }
        String p = activeProvider();
        if (PROVIDER_ALIYUN.equals(p)) {
            return sendViaAliyun(scene, phone, code);
        }
        if (PROVIDER_TENCENT.equals(p)) {
            return sendViaTencent(scene, phone, code);
        }
        return SendResult.fail(p, "不支持的短信服务商：" + p);
    }

    private SendResult sendViaAliyun(String scene, String phone, String code) {
        try {
            String tpl = resolveTemplate(scene, aliyunTemplateOtp);
            URI baseUri = URI.create(aliyunEndpoint.trim());
            String host = baseUri.getHost().toLowerCase(Locale.ROOT);
            String nowIso = ISO_UTC.format(Instant.now());
            String nonce = UUID.randomUUID().toString();

            TreeMap<String, String> query = new TreeMap<>();
            query.put("PhoneNumbers", phone);
            query.put("SignName", normalizeSignName(aliyunSignName));
            query.put("TemplateCode", tpl);
            query.put("TemplateParam", "{\"code\":\"" + code + "\"}");
            String canonicalQuery = buildCanonicalQuery(query);

            String canonicalHeaders = "host:" + host + "\n"
                    + "x-acs-action:SendSms\n"
                    + "x-acs-content-sha256:" + EMPTY_SHA256 + "\n"
                    + "x-acs-date:" + nowIso + "\n"
                    + "x-acs-signature-nonce:" + nonce + "\n"
                    + "x-acs-version:2017-05-25\n";
            String signedHeaders = "host;x-acs-action;x-acs-content-sha256;x-acs-date;x-acs-signature-nonce;x-acs-version";
            String canonicalRequest = "POST\n/\n" + canonicalQuery + "\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + EMPTY_SHA256;
            String stringToSign = "ACS3-HMAC-SHA256\n" + sha256Hex(canonicalRequest);
            String signature = hex(hmacSha256(aliyunAccessKeySecret.trim().getBytes(StandardCharsets.UTF_8), stringToSign));
            String auth = "ACS3-HMAC-SHA256 Credential=" + aliyunAccessKeyId.trim()
                    + ",SignedHeaders=" + signedHeaders + ",Signature=" + signature;

            String url = "https://" + host + "/?" + canonicalQuery;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("x-acs-action", "SendSms")
                    .header("x-acs-version", "2017-05-25")
                    .header("x-acs-date", nowIso)
                    .header("x-acs-signature-nonce", nonce)
                    .header("x-acs-content-sha256", EMPTY_SHA256)
                    .header("Authorization", auth)
                    .POST(HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return parseAliyunResponse(resp.statusCode(), resp.body(), phone, code);
        } catch (Exception e) {
            log.warn("[BarSmsGateway] 阿里云短信调用异常 phone={} err={}", maskPhone(phone), sanitizeErr(e.getMessage(), code));
            return SendResult.fail(PROVIDER_ALIYUN, "阿里云短信网络异常");
        }
    }

    private SendResult sendViaTencent(String scene, String phone, String code) {
        try {
            String tpl = resolveTemplate(scene, tencentTemplateOtp);
            URI baseUri = URI.create(tencentEndpoint.trim());
            String host = baseUri.getHost().toLowerCase(Locale.ROOT);
            Instant now = Instant.now();
            String timestamp = String.valueOf(now.getEpochSecond());
            String date = DATE_UTC.format(now);
            String region = StrUtil.blankToDefault(StrUtil.trim(tencentRegion), "ap-guangzhou");

            Map<String, Object> payloadMap = new LinkedHashMap<>();
            payloadMap.put("PhoneNumberSet", List.of("+86" + phone));
            payloadMap.put("SmsSdkAppId", tencentSdkAppId.trim());
            payloadMap.put("SignName", normalizeSignName(tencentSignName));
            payloadMap.put("TemplateId", tpl);
            payloadMap.put("TemplateParamSet", tencentTemplateParamCount <= 1 ? List.of(code) : List.of(code, "5"));
            String payload = JsonUtils.toJsonString(payloadMap);

            String canonicalHeaders = "content-type:application/json; charset=utf-8\n"
                    + "host:" + host + "\n"
                    + "x-tc-action:sendsms\n";
            String signedHeaders = "content-type;host;x-tc-action";
            String canonicalRequest = "POST\n/\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + sha256Hex(payload);
            String credentialScope = date + "/sms/tc3_request";
            String stringToSign = "TC3-HMAC-SHA256\n" + timestamp + "\n" + credentialScope + "\n" + sha256Hex(canonicalRequest);

            byte[] secretDate = hmacSha256(("TC3" + tencentSecretKey.trim()).getBytes(StandardCharsets.UTF_8), date);
            byte[] secretService = hmacSha256(secretDate, "sms");
            byte[] secretSigning = hmacSha256(secretService, "tc3_request");
            String signature = hex(hmacSha256(secretSigning, stringToSign));
            String auth = "TC3-HMAC-SHA256 Credential=" + tencentSecretId.trim() + "/" + credentialScope
                    + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;

            HttpRequest req = HttpRequest.newBuilder(URI.create("https://" + host + "/"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-TC-Action", "SendSms")
                    .header("X-TC-Version", "2021-01-11")
                    .header("X-TC-Timestamp", timestamp)
                    .header("X-TC-Region", region)
                    .header("Authorization", auth)
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return parseTencentResponse(resp.statusCode(), resp.body(), phone, code);
        } catch (Exception e) {
            log.warn("[BarSmsGateway] 腾讯云短信调用异常 phone={} err={}", maskPhone(phone), sanitizeErr(e.getMessage(), code));
            return SendResult.fail(PROVIDER_TENCENT, "腾讯云短信网络异常");
        }
    }

    static SendResult parseAliyunResponse(int statusCode, String body, String phone, String otpCode) {
        JsonNode json = JsonUtils.parseTreeQuietly(body);
        if (statusCode >= 200 && statusCode < 300 && json != null && "OK".equalsIgnoreCase(text(json, "Code"))) {
            String reqId = StrUtil.blankToDefault(text(json, "BizId"), text(json, "RequestId"));
            return SendResult.ok(PROVIDER_ALIYUN, StrUtil.nullToEmpty(reqId));
        }
        String code = json == null ? ("HTTP_" + statusCode) : StrUtil.blankToDefault(text(json, "Code"), "HTTP_" + statusCode);
        String msg = json == null ? ("HTTP " + statusCode) : StrUtil.blankToDefault(text(json, "Message"), code);
        log.warn("[BarSmsGateway] 阿里云短信拒发 phone={} code={} msg={}", maskPhone(phone), code, sanitizeErr(msg, otpCode));
        return SendResult.fail(PROVIDER_ALIYUN, sanitizeErr(code + ": " + msg, otpCode));
    }

    static SendResult parseTencentResponse(int statusCode, String body, String phone, String otpCode) {
        JsonNode json = JsonUtils.parseTreeQuietly(body);
        JsonNode resp = json == null ? null : json.get("Response");
        if (statusCode >= 200 && statusCode < 300 && resp != null && resp.isObject()) {
            JsonNode err = resp.get("Error");
            if (err != null && err.isObject()) {
                String c = StrUtil.blankToDefault(text(err, "Code"), "ERR");
                String m = StrUtil.blankToDefault(text(err, "Message"), c);
                log.warn("[BarSmsGateway] 腾讯云短信网关错误 phone={} code={} msg={}", maskPhone(phone), c, sanitizeErr(m, otpCode));
                return SendResult.fail(PROVIDER_TENCENT, sanitizeErr(c + ": " + m, otpCode));
            }
            JsonNode arr = resp.get("SendStatusSet");
            if (arr != null && arr.isArray() && !arr.isEmpty()) {
                JsonNode first = arr.get(0);
                String c = text(first, "Code");
                if ("Ok".equalsIgnoreCase(c)) {
                    return SendResult.ok(PROVIDER_TENCENT, StrUtil.nullToEmpty(text(first, "SerialNo")));
                }
                String m = StrUtil.blankToDefault(text(first, "Message"), StrUtil.nullToEmpty(c));
                log.warn("[BarSmsGateway] 腾讯云短信单号拒发 phone={} code={} msg={}", maskPhone(phone), c, sanitizeErr(m, otpCode));
                return SendResult.fail(PROVIDER_TENCENT, sanitizeErr(c + ": " + m, otpCode));
            }
        }
        log.warn("[BarSmsGateway] 腾讯云短信响应异常 phone={} http={}", maskPhone(phone), statusCode);
        return SendResult.fail(PROVIDER_TENCENT, "腾讯云短信 HTTP " + statusCode);
    }

    private String resolveTemplate(String scene, String defaultTpl) {
        String override = switch (StrUtil.nullToEmpty(scene).trim().toLowerCase(Locale.ROOT)) {
            case "sms_login" -> tplSmsLogin;
            case "login_unlock" -> tplLoginUnlock;
            case "staff_register" -> tplStaffRegister;
            case "shop_register" -> tplShopRegister;
            case "agent_login" -> tplAgentLogin;
            case "member_pay" -> tplMemberPay;
            case "wine_take" -> tplWineTake;
            default -> "";
        };
        return StrUtil.isNotBlank(override) ? override.trim() : defaultTpl.trim();
    }

    static boolean isAllowedEndpoint(String rawUrl, Pattern hostPattern) {
        if (StrUtil.isBlank(rawUrl)) {
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return false;
            }
            if (uri.getPort() != -1 && uri.getPort() != 443) {
                return false;
            }
            String path = uri.getRawPath();
            if (StrUtil.isNotBlank(path) && !"/".equals(path)) {
                return false;
            }
            String host = uri.getHost();
            if (StrUtil.isBlank(host)) {
                return false;
            }
            return hostPattern.matcher(host.toLowerCase(Locale.ROOT)).matches();
        } catch (Exception e) {
            return false;
        }
    }

    /** 阿里云与腾讯云 SignName 均不允许自带【】，自动容错剥离首尾括号 */
    static String normalizeSignName(String raw) {
        String s = StrUtil.trimToEmpty(raw);
        if (s.startsWith("【") && s.endsWith("】") && s.length() >= 2) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    static String buildCanonicalQuery(TreeMap<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!sb.isEmpty()) sb.append('&');
            sb.append(rfc3986(e.getKey())).append('=').append(rfc3986(e.getValue()));
        }
        return sb.toString();
    }

    static String rfc3986(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    static String sha256Hex(String text) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return hex(md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
    }

    static byte[] hmacSha256(byte[] key, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal((data == null ? "" : data).getBytes(StandardCharsets.UTF_8));
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static String maskPhone(String ph) {
        if (ph == null || ph.length() < 7) return "****";
        return ph.substring(0, 3) + "****" + ph.substring(ph.length() - 4);
    }

    private static String sanitizeErr(String msg, String otpCode) {
        if (msg == null) return "";
        String safe = msg;
        // 纵深防泄密：先确定性抹除本次 OTP（防止紧邻其他数字形成 >=9 位串漏脱敏），再剥离所有连续 4~8 位数字
        if (StrUtil.isNotBlank(otpCode)) {
            safe = safe.replace(otpCode, "******");
        }
        safe = safe.replaceAll("(?<!\\d)\\d{4,8}(?!\\d)", "******");
        return safe.length() > 180 ? safe.substring(0, 177) + "..." : safe;
    }

}
