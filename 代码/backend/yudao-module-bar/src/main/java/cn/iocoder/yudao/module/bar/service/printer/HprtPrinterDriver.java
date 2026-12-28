package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrinterDO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Instant;
import java.util.*;

/**
 * 1.3.0 Slice 6A：汉印（HPRT Cloud）云打印机适配器。
 * 环境变量：
 * - BARPOS_PRINTER_HPRT_APP_ID / BARPOS_PRINTER_HPRT_APP_SECRET（对应汉印云平台 userid/appId 与密钥）
 * - BARPOS_PRINTER_HPRT_GATEWAY（可选，默认 https://open.hprtcloud.com/api/values，严格限制 hprtcloud.com / hprt.com 官方域名防 SSRF）
 * 未配置密钥时自动降级沙盒模拟模式，填入后零代码切换真机直连。
 */
@Component
public class HprtPrinterDriver implements BarPrinterDriver {

    private static final String DEFAULT_GATEWAY = "https://open.hprtcloud.com/api/values";

    @Value("${bar.printer.hprt.app-id:${BARPOS_PRINTER_HPRT_APP_ID:}}")
    private String appId;

    @Value("${bar.printer.hprt.app-secret:${BARPOS_PRINTER_HPRT_APP_SECRET:}}")
    private String appSecret;

    @Value("${bar.printer.hprt.gateway:${BARPOS_PRINTER_HPRT_GATEWAY:}}")
    private String gatewayUrl;

    @Override
    public String vendor() {
        return BarPrinterDO.VENDOR_HPRT;
    }

    @Override
    public String displayName() {
        return "汉印";
    }

    @Override
    public boolean isLiveConfigured() {
        if (StrUtil.isBlank(appId) || StrUtil.isBlank(appSecret)) {
            return false;
        }
        try {
            resolveOfficialGateway();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public DriverResult register(BarPrinterDO printer) {
        if (!isLiveConfigured()) {
            if (StrUtil.isBlank(printer.getSn())) {
                return DriverResult.fail(true, "缺少机身编号 SN");
            }
            return DriverResult.mockOk("MOCK-HPRT-REG-" + shortTag(),
                    "沙盒模式：汉印云打印机已模拟注册成功（配置 BARPOS_PRINTER_HPRT_APP_ID/APP_SECRET 后直连真云端）");
        }
        try {
            String url = resolveOfficialGateway();
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String sn = printer.getSn().trim();
            String sign = DigestUtil.md5Hex(appId.trim() + sn + ts + appSecret.trim()).toUpperCase(Locale.ROOT);
            Map<String, String> form = new LinkedHashMap<>();
            form.put("fun", "addprinter");
            form.put("userid", appId.trim());
            form.put("printerno", sn);
            form.put("printerkey", StrUtil.trimToEmpty(printer.getSecretKey()));
            form.put("printername", printer.getName());
            form.put("timestamp", ts);
            form.put("sign", sign);
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postForm(url, form, null);
            return parseHprtResp(resp, "汉印云注册成功");
        } catch (Exception e) {
            return DriverResult.fail(false, "汉印注册异常：" + e.getMessage());
        }
    }

    @Override
    public DriverResult print(BarPrinterDO printer, PrintTicket ticket) {
        if (!isLiveConfigured()) {
            return XpYunPrinterDriver.mockPrint(printer, ticket, "HPRT");
        }
        try {
            String url = resolveOfficialGateway();
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String sn = printer.getSn().trim();
            String sign = DigestUtil.md5Hex(appId.trim() + sn + ts + appSecret.trim()).toUpperCase(Locale.ROOT);
            int copies = Math.max(1, Math.min(5, ticket.copies()));
            Map<String, String> form = new LinkedHashMap<>();
            form.put("fun", "print");
            form.put("userid", appId.trim());
            form.put("printerno", sn);
            form.put("timestamp", ts);
            form.put("sign", sign);
            form.put("times", String.valueOf(copies));
            form.put("printcontent", StrUtil.nullToEmpty(ticket.renderedText()));
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postForm(url, form, null);
            return parseHprtResp(resp, "已发往汉印云打印");
        } catch (Exception e) {
            return DriverResult.fail(false, "汉印出票异常：" + e.getMessage());
        }
    }

    private String resolveOfficialGateway() {
        String raw = StrUtil.trimToNull(gatewayUrl);
        if (raw == null) {
            return DEFAULT_GATEWAY;
        }
        URI uri = URI.create(raw);
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("汉印云网关不允许携带用户信息或片段");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            throw new IllegalArgumentException("汉印云网关仅允许标准 443 端口");
        }
        String host = StrUtil.nullToEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
        boolean allowed = "https".equalsIgnoreCase(uri.getScheme())
                && (host.equals("hprtcloud.com") || host.endsWith(".hprtcloud.com")
                || host.equals("hprt.com") || host.endsWith(".hprt.com"));
        if (!allowed) {
            throw new IllegalArgumentException("汉印云网关仅允许官方 hprtcloud.com / hprt.com HTTPS 域名");
        }
        return uri.toASCIIString();
    }

    private DriverResult parseHprtResp(BarPrinterHttpClient.HttpResp resp, String okMsg) {
        if (resp.status() < 200 || resp.status() >= 300) {
            return DriverResult.fail(false, "汉印云 HTTP " + resp.status());
        }
        JSONObject obj = JSONUtil.parseObj(resp.body());
        int code = obj.getInt("code", obj.getInt("result", -1));
        if (code == 0 || code == 200) {
            String extId = obj.getStr("data", obj.getStr("orderid", ""));
            return DriverResult.liveOk(StrUtil.blankToDefault(extId, "HPRT-" + shortTag()), okMsg);
        }
        return DriverResult.fail(false, "汉印云返回错误(" + code + ")：" + obj.getStr("message", obj.getStr("msg", "未知错误")));
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    }
}
