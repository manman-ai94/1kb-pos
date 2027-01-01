package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.GUEST_WX_CODE_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.TABLE_NOT_EXISTS;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.WX_PHONE_CODE_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.WX_PHONE_LOGIN_NOT_CONFIGURED;

/**
 * 微信小程序码（太阳码）：给一张桌生成客人用微信扫的那个圆码，扫了直接进小程序的客人点单页（0.6.8，骨架）。
 *
 * 接口 GET /bar/table/qr-image?id=桌台编号，回的东西跟前端约好了、不能改名：
 *   { mode: "wxacode" | "none", base64: 图片的 base64 或 null, reason: 为什么没有 或 null }
 * - 没配小程序的 AppID、AppSecret：mode 是 none，reason 是"还没配置微信小程序码"。接口照样算成功，前端看到 none 就退回本地画的体验码。
 * - 配了：找微信要这张桌的小程序码，回图片的 base64（不带 data:image 那一截前缀）。
 * - 微信那边报错、连不上：mode 是 none，reason 写一句人话。不算接口出错（前端照样退回体验码）。
 * - 桌台不是本店的、不存在：报"桌台不存在"（这个是真的错）。
 *
 * 怎么找微信要（两步，都是微信公开的服务端接口）：
 * 1. 拿"接口调用凭据"（access_token）：POST {接口地址}/cgi-bin/stable_token，带 AppID、AppSecret。
 *    拿到的凭据只放在内存里，用到过期前 5 分钟；不存库、不写日志。微信说凭据失效了就重拿一次再试。
 * 2. 要小程序码：POST {接口地址}/wxa/getwxacodeunlimit，scene 放这张桌的桌码（bar_table.qr_token），page 是 pages/guest/index。
 *    微信规定 scene 最多 32 个可见字符；桌码正好是 32 位的十六进制小写（建桌时 IdUtil.fastSimpleUUID() 生成），放得下、字符也都合规。
 *    所以 scene 里只有桌码本身，没有"t="这样的前缀：客人端打开时要把 scene 整个当桌码用。
 *
 * 配置（都从环境变量读；本机写在 代码/.env.local，体验环境写在服务器的 /opt/1kb-pos/.env，由用户或合作方自己填，代码和文档里不出现真的值）：
 *   BARPOS_WX_APPID        小程序的 AppID
 *   BARPOS_WX_APPSECRET    小程序的 AppSecret。不打日志、不写进 reason、不进版本库
 *   BARPOS_WX_ENV_VERSION  码打开哪个版本：release 正式版（默认）、trial 体验版、develop 开发版
 *   BARPOS_WX_CHECK_PATH   要不要让微信检查 pages/guest/index 这一页在已发布的版本里有没有：true、false。
 *                          不填时正式版查、体验版和开发版不查（小程序还没发布过正式版时，查了一定报"页面不存在"）
 *   BARPOS_WX_API_BASE     微信接口的地址，默认 https://api.weixin.qq.com（以后测试时指到假的服务上）
 *
 * 这里调微信不在任何数据库事务里；只读一张桌，不写库。
 */
@Slf4j
@Service
public class BarWxCodeService {

    public static final String MODE_WX = "wxacode";
    public static final String MODE_NONE = "none";
    /** 客人端那一页（小程序里的路径，前面不带斜杠） */
    static final String GUEST_PAGE = "pages/guest/index";
    /** 1.6.0 #19 员工职位专属注册页（小程序分包路径，前面不带斜杠） */
    static final String STAFF_REGISTER_PAGE = "sub-extra/staff-register/index";
    /** 微信规定：scene 最多 32 个可见字符，只许数字、英文字母和这些符号 */
    static final String SCENE_RULE = "[0-9a-zA-Z!#$&'()*+,/:;=?@\\-._~]{1,32}";
    /** 凭据过期前多久就当它过期了 */
    private static final long TOKEN_EARLY_MS = 5 * 60 * 1000L;

    @Value("${BARPOS_WX_APPID:}")
    private String appId;
    /** 小程序的 AppSecret。不打日志、不写进 reason */
    @Value("${BARPOS_WX_APPSECRET:}")
    private String appSecret;
    @Value("${BARPOS_WX_ENV_VERSION:release}")
    private String envVersion;
    @Value("${BARPOS_WX_CHECK_PATH:}")
    private String checkPath;
    @Value("${BARPOS_WX_API_BASE:https://api.weixin.qq.com}")
    private String apiBase;

    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private org.springframework.core.env.Environment environment;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** 内存里的凭据和它什么时候过期。不存库、不写日志 */
    private volatile String token;
    private volatile long tokenExpiresAt;

    @PostConstruct
    public void init() {
        // 只说配没配，不打任何值
        log.info("微信小程序码：{}", configured() ? "已配置（" + env() + " 版）" : "没配置（桌贴码用前端本地画的体验码）");
    }

    public boolean isConfigured() {
        return configured();
    }

    private boolean configured() {
        return appId != null && !appId.isBlank() && appSecret != null && !appSecret.isBlank();
    }

    /**
     * 1.3.0 Slice 6B：微信小程序一键手机号登录/注册换取纯 11 位大陆手机号（POST /wxa/business/getuserphonenumber）。
     * - L3 安全硬锁：mock_phone: 仅允许 local 本机测试生效，公网体验服（tiyan）与生产环境一律禁止！
     */
    public String getPhoneNumber(String phoneCode) {
        String clean = phoneCode == null ? "" : phoneCode.trim();
        boolean localOnly = environment != null && environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local"));
        if (localOnly && !configured() && clean.startsWith("mock_phone:")) {
            String mockPh = clean.substring("mock_phone:".length()).trim();
            if (mockPh.matches("1\\d{10}")) {
                return mockPh;
            }
            throw exception(WX_PHONE_CODE_INVALID);
        }
        if (!configured()) {
            throw exception(WX_PHONE_LOGIN_NOT_CONFIGURED);
        }
        if (clean.isEmpty() || clean.length() > 256) {
            throw exception(WX_PHONE_CODE_INVALID);
        }
        String base = base();
        try {
            String phone = fetchPhoneNumber(base, clean, accessToken(base, false), false);
            if (phone != null) {
                return phone;
            }
            phone = fetchPhoneNumber(base, clean, accessToken(base, true), true);
            if (phone != null) {
                return phone;
            }
            throw exception(WX_PHONE_CODE_INVALID);
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (WxFail wf) {
            throw exception(WX_PHONE_CODE_INVALID);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw exception(WX_PHONE_CODE_INVALID);
        } catch (Exception e) {
            log.warn("微信 getuserphonenumber 请求异常：{}", e.getClass().getSimpleName());
            throw exception(WX_PHONE_CODE_INVALID);
        }
    }

    /** 返回合法 11 位手机号；返回 null 仅表示 access_token 过期需强制刷新重试 */
    private String fetchPhoneNumber(String base, String phoneCode, String accessToken, boolean retried) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", phoneCode);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base + "/wxa/business/getuserphonenumber?access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8)))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonNode json = resp.body() == null ? null : JsonUtils.parseTreeQuietly(resp.body());
        int err = json == null || json.get("errcode") == null ? -1 : json.get("errcode").asInt(-1);
        if (!retried && (err == 40001 || err == 42001 || err == 40014)) {
            return null;
        }
        if (err != 0) {
            log.warn("微信 getuserphonenumber 失败：HTTP {}，errcode={}", resp.statusCode(), err);
            throw exception(WX_PHONE_CODE_INVALID);
        }
        JsonNode info = json.get("phone_info");
        String pure = info != null && info.get("purePhoneNumber") != null ? info.get("purePhoneNumber").asText("") : "";
        if (pure.isBlank() && info != null && info.get("phoneNumber") != null) {
            pure = info.get("phoneNumber").asText("");
        }
        pure = pure.trim();
        if (pure.startsWith("+86")) {
            pure = pure.substring(3).trim();
        }
        if (!pure.matches("1\\d{10}")) {
            throw exception(WX_PHONE_CODE_INVALID);
        }
        return pure;
    }

    /** 1.0.0 Batch 1：客人小程序扫码真支付换取 openid（调微信 sns/jscode2session；绝不记录 session_key 与 AppSecret） */
    public String jscode2OpenId(String jsCode) {
        if (jsCode == null || jsCode.isBlank()) {
            return null;
        }
        String clean = jsCode.trim();
        // 本机模拟测试凭证：L3 安全硬锁，仅 local 本机且未配置真实 AppSecret 时透传 mock_openid:，体验服与生产环境一律禁止
        boolean localOnly = environment != null && environment.acceptsProfiles(org.springframework.core.env.Profiles.of("local"));
        if (localOnly && !configured() && clean.startsWith("mock_openid:") && clean.length() > 12) {
            return clean.substring("mock_openid:".length());
        }
        if (!configured()) {
            throw exception(GUEST_WX_CODE_INVALID);
        }
        String base = base();
        String url = base + "/sns/jscode2session?appid=" + URLEncoder.encode(appId.trim(), StandardCharsets.UTF_8)
                + "&secret=" + URLEncoder.encode(appSecret.trim(), StandardCharsets.UTF_8)
                + "&js_code=" + URLEncoder.encode(clean, StandardCharsets.UTF_8)
                + "&grant_type=authorization_code";
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = resp.body() == null ? null : JsonUtils.parseTreeQuietly(resp.body());
            JsonNode openid = json == null ? null : json.get("openid");
            if (openid == null || !openid.isTextual() || openid.asText().isBlank()) {
                int err = json == null || json.get("errcode") == null ? -1 : json.get("errcode").asInt(-1);
                log.warn("微信 jscode2session 失败：HTTP {}，errcode={}", resp.statusCode(), err);
                throw exception(GUEST_WX_CODE_INVALID);
            }
            return openid.asText().trim();
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            throw se;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw exception(GUEST_WX_CODE_INVALID);
        } catch (Exception e) {
            log.warn("微信 jscode2session 请求异常：{}", e.getClass().getSimpleName());
            throw exception(GUEST_WX_CODE_INVALID);
        }
    }

    /** release、trial、develop 之外的一律当 release */
    private String env() {
        String v = envVersion == null ? "" : envVersion.trim().toLowerCase();
        return v.equals("trial") || v.equals("develop") ? v : "release";
    }

    private boolean checkPath() {
        String v = checkPath == null ? "" : checkPath.trim().toLowerCase();
        if (v.equals("true") || v.equals("false")) {
            return Boolean.parseBoolean(v);
        }
        return env().equals("release");
    }

    private String base() {
        String b = apiBase == null ? "" : apiBase.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }

    /** 一张桌的小程序码。桌台只在本店里找（别家店的编号查不到，报"桌台不存在"） */
    public QrImage tableQr(Long tableId) {
        BarTableDO table = tableId == null ? null : tableMapper.selectById(tableId);
        if (table == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        return sceneQr(GUEST_PAGE, table.getQrToken(), "这张桌的桌码放不进小程序码");
    }

    /** 1.6.0 #19 员工职位专属注册小程序码（scene 格式：r.<shopCode>.<posId>.<sig12>，<=32 字符） */
    public QrImage staffRegisterQr(String scene) {
        return sceneQr(STAFF_REGISTER_PAGE, scene, "职位注册码参数超出小程序码长度限制");
    }

    private QrImage sceneQr(String page, String scene, String badSceneMsg) {
        if (!configured()) {
            return none("还没配置微信小程序码");
        }
        String base = base();
        if (!base.startsWith("https://") && !base.startsWith("http://")) {
            return none("微信接口的地址配得不对");
        }
        if (scene == null || !scene.matches(SCENE_RULE)) {
            return none(badSceneMsg);
        }
        try {
            Result r = fetch(base, page, scene, accessToken(base, false));
            if (r.tokenExpired) {
                // 凭据被微信作废了（比如别处重新拿过）：重拿一次再试
                r = fetch(base, page, scene, accessToken(base, true));
            }
            if (r.image != null) {
                QrImage out = new QrImage();
                out.setMode(MODE_WX);
                out.setBase64(Base64.getEncoder().encodeToString(r.image));
                return out;
            }
            return none(r.reason);
        } catch (WxFail e) {
            return none(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return none("连不上微信，稍后再试");
        } catch (Exception e) {
            // 只记是哪一类错：地址里带着凭据，不能把异常原样打出来
            log.warn("要小程序码时连不上微信：{}", e.getClass().getSimpleName());
            return none("连不上微信，稍后再试");
        }
    }

    /** 找微信要一次小程序码。回图片，或者一句为什么没要到；tokenExpired 是微信说凭据失效了 */
    private Result fetch(String base, String page, String scene, String accessToken) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scene", scene);
        body.put("page", page);
        body.put("check_path", checkPath());
        body.put("env_version", env());
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base + "/wxa/getwxacodeunlimit?access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8)))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        byte[] bytes = response.body();
        String type = response.headers().firstValue("Content-Type").orElse("").toLowerCase();
        // 成功回的是图片；出错回的是 JSON（{"errcode":…,"errmsg":…}）
        if (response.statusCode() == 200 && bytes != null && bytes.length > 0 && (type.startsWith("image/") || looksLikeImage(bytes))) {
            return new Result(bytes, null, false);
        }
        JsonNode json = bytes == null ? null : JsonUtils.parseTreeQuietly(new String(bytes, StandardCharsets.UTF_8));
        int code = json == null || json.get("errcode") == null ? -1 : json.get("errcode").asInt(-1);
        if (code == 40001 || code == 42001 || code == 40014) {
            return new Result(null, "小程序的 AppID 或 AppSecret 不对，请检查配置", true);
        }
        log.warn("微信没给小程序码：HTTP {}，错误码 {}", response.statusCode(), code);
        return new Result(null, reasonOf(code, page), false);
    }

    /** 拿接口调用凭据。内存里有没过期的就用它；force 是不管有没有都重拿。拿不到抛 WxFail（话是给人看的，不带任何密钥） */
    private synchronized String accessToken(String base, boolean force) throws Exception {
        if (!force && token != null && System.currentTimeMillis() < tokenExpiresAt) {
            return token;
        }
        token = null;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("grant_type", "client_credential");
        body.put("appid", appId.trim());
        body.put("secret", appSecret.trim());
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(base + "/cgi-bin/stable_token"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJsonString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        // 用"安静"的解析：回包里有凭据，解析不了也不能让它落进日志
        JsonNode json = response.body() == null ? null
                : JsonUtils.parseTreeQuietly(new String(response.body(), StandardCharsets.UTF_8));
        JsonNode t = json == null ? null : json.get("access_token");
        if (t == null || !t.isTextual() || t.asText().isBlank()) {
            int code = json == null || json.get("errcode") == null ? -1 : json.get("errcode").asInt(-1);
            log.warn("微信没给接口调用凭据：HTTP {}，错误码 {}", response.statusCode(), code);
            throw new WxFail(reasonOf(code, null));
        }
        long seconds = json.get("expires_in") == null ? 7200 : json.get("expires_in").asLong(7200);
        tokenExpiresAt = System.currentTimeMillis() + Math.max(60_000L, seconds * 1000L - TOKEN_EARLY_MS);
        token = t.asText();
        return token;
    }

    /** 微信的错误码换成一句人话。只认常见的几个，别的只说错误码（微信的原话不照搬：里面可能带着请求的细节） */
    private static String reasonOf(int code, String page) {
        return switch (code) {
            case 40013, 40125, 40001, 41002, 41004 -> "小程序的 AppID 或 AppSecret 不对，请检查配置";
            case 40164 -> "服务器的 IP 不在小程序后台的白名单里";
            case 41030 -> STAFF_REGISTER_PAGE.equals(page)
                    ? "小程序里还没有员工注册页，先发布一版再试"
                    : "小程序里还没有客人点单页，先发布一版再试";
            case 45009 -> "今天生成小程序码的次数用完了，明天再试";
            case 40129, 40169 -> "二维码参数超出小程序码限制";
            case -1 -> "微信没给出小程序码，稍后再试";
            default -> "微信没给出小程序码（错误码 " + code + "）";
        };
    }

    /** 开头是不是 PNG、JPG 的样子（微信有时不带图片的类型） */
    private static boolean looksLikeImage(byte[] b) {
        return b.length > 4 && ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                || (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8);
    }

    private static QrImage none(String reason) {
        QrImage out = new QrImage();
        out.setMode(MODE_NONE);
        out.setReason(reason);
        return out;
    }

    private record Result(byte[] image, String reason, boolean tokenExpired) {
    }

    /** 微信那边没办成：话是给人看的 */
    private static class WxFail extends Exception {
        WxFail(String message) {
            super(message);
        }
    }

    /** 跟前端约好的样子，不能改名。三栏永远都回（没有的写 null，不省掉） */
    @Data
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public static class QrImage {
        /** wxacode：微信小程序码；none：没有（前端退回本地画的体验码） */
        private String mode;
        /** 图片的 base64（不带 data:image 前缀）；没有是 null */
        private String base64;
        /** 为什么没有；有图时是 null */
        private String reason;
    }

}
