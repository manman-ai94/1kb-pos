package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrinterDO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/**
 * 1.3.0 Slice 6A：佳博云（GpCloud / Poscom）云打印机适配器。
 * 环境变量：BARPOS_PRINTER_GPCLOUD_MEMBER_CODE / BARPOS_PRINTER_GPCLOUD_API_KEY
 * 严格遵循 Poscom 官方规范：
 * - adddev: securityCode = MD5(memberCode + reqTime + apiKey + deviceID)，参数 deviceID / devName / devKey；
 * - sendMsg: securityCode = MD5(memberCode + deviceID + msgNo + reqTime + apiKey)，参数 deviceID / mode=2 / times / msgDetail；
 * - 仅 code == 0 判定成功。
 */
@Component
public class GpCloudPrinterDriver implements BarPrinterDriver {

    private static final String ADD_URL = "https://api.poscom.cn/apisc/adddev";
    private static final String PRINT_URL = "https://api.poscom.cn/apisc/sendMsg";

    @Value("${bar.printer.gpcloud.member-code:${BARPOS_PRINTER_GPCLOUD_MEMBER_CODE:}}")
    private String memberCode;

    @Value("${bar.printer.gpcloud.api-key:${BARPOS_PRINTER_GPCLOUD_API_KEY:}}")
    private String apiKey;

    @Override
    public String vendor() {
        return BarPrinterDO.VENDOR_GPCLOUD;
    }

    @Override
    public String displayName() {
        return "佳博云";
    }

    @Override
    public boolean isLiveConfigured() {
        return StrUtil.isNotBlank(memberCode) && StrUtil.isNotBlank(apiKey);
    }

    @Override
    public DriverResult register(BarPrinterDO printer) {
        if (!isLiveConfigured()) {
            if (StrUtil.isBlank(printer.getSn())) {
                return DriverResult.fail(true, "缺少机身编号 SN");
            }
            return DriverResult.mockOk("MOCK-GP-REG-" + shortTag(),
                    "沙盒模式：佳博云打印机已模拟注册成功（配置 BARPOS_PRINTER_GPCLOUD_MEMBER_CODE/API_KEY 后直连真云端）");
        }
        try {
            String reqTime = String.valueOf(Instant.now().toEpochMilli());
            String sn = printer.getSn().trim();
            // Poscom adddev 官方签名：MD5(memberCode + reqTime + apiKey + deviceID)
            String securityCode = DigestUtil.md5Hex(memberCode.trim() + reqTime + apiKey.trim() + sn);
            Map<String, String> form = new LinkedHashMap<>();
            form.put("reqTime", reqTime);
            form.put("securityCode", securityCode);
            form.put("memberCode", memberCode.trim());
            form.put("deviceID", sn);
            form.put("devName", printer.getName());
            if (StrUtil.isNotBlank(printer.getSecretKey())) {
                form.put("devKey", printer.getSecretKey().trim());
            }
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postForm(ADD_URL, form, null);
            return parseGpResp(resp, "注册成功", true);
        } catch (Exception e) {
            return DriverResult.fail(false, "佳博云注册异常：" + e.getMessage());
        }
    }

    @Override
    public DriverResult print(BarPrinterDO printer, PrintTicket ticket) {
        if (!isLiveConfigured()) {
            return XpYunPrinterDriver.mockPrint(printer, ticket, "GPCLOUD");
        }
        try {
            String reqTime = String.valueOf(Instant.now().toEpochMilli());
            String sn = printer.getSn().trim();
            String msgNo = "1KB" + shortTag();
            // Poscom sendMsg 官方签名：MD5(memberCode + deviceID + msgNo + reqTime + apiKey)
            String securityCode = DigestUtil.md5Hex(memberCode.trim() + sn + msgNo + reqTime + apiKey.trim());
            Map<String, String> form = new LinkedHashMap<>();
            form.put("reqTime", reqTime);
            form.put("securityCode", securityCode);
            form.put("memberCode", memberCode.trim());
            form.put("deviceID", sn);
            form.put("mode", "2");
            form.put("msgNo", msgNo);
            form.put("times", String.valueOf(Math.max(1, Math.min(5, ticket.copies()))));
            form.put("msgDetail", StrUtil.nullToEmpty(ticket.renderedText()));
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postForm(PRINT_URL, form, null);
            return parseGpResp(resp, "已发往佳博云打印", false);
        } catch (Exception e) {
            return DriverResult.fail(false, "佳博云出票异常：" + e.getMessage());
        }
    }

    /** 佳博云协议：adddev 注册成功返回 code=1（兼容 0），sendMsg 出票仅 code == 0 代表成功 */
    private DriverResult parseGpResp(BarPrinterHttpClient.HttpResp resp, String okMsg, boolean isRegister) {
        if (resp.status() < 200 || resp.status() >= 300) {
            return DriverResult.fail(false, "佳博云 HTTP " + resp.status());
        }
        JSONObject obj = JSONUtil.parseObj(resp.body());
        int code = obj.getInt("code", -1);
        boolean ok = isRegister ? (code == 1 || code == 0) : (code == 0);
        if (ok) {
            String extId = obj.getStr("msgNo", "");
            return DriverResult.liveOk(StrUtil.blankToDefault(extId, "GP-" + shortTag()), okMsg);
        }
        return DriverResult.fail(false, "佳博云返回错误(" + code + ")：" + obj.getStr("msg", "未知错误"));
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    }
}
