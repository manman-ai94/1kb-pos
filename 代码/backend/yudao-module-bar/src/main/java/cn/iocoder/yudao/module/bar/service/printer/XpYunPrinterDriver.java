package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrinterDO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/**
 * 1.3.0 Slice 6A：芯烨云（XpYun）云打印机适配器。
 * 环境变量：BARPOS_PRINTER_XPYUN_USER / BARPOS_PRINTER_XPYUN_KEY（或 bar.printer.xpyun.user/key）
 * 未配置时自动进入沙盒模拟模式，填入后零代码切换真机直连。
 */
@Component
public class XpYunPrinterDriver implements BarPrinterDriver {

    private static final String ADD_URL = "https://open.xpyun.net/api/openapi/xprinter/addPrinters";
    private static final String PRINT_URL = "https://open.xpyun.net/api/openapi/xprinter/print";

    @Value("${bar.printer.xpyun.user:${BARPOS_PRINTER_XPYUN_USER:}}")
    private String apiUser;

    @Value("${bar.printer.xpyun.key:${BARPOS_PRINTER_XPYUN_KEY:}}")
    private String apiKey;

    @Override
    public String vendor() {
        return BarPrinterDO.VENDOR_XPYUN;
    }

    @Override
    public String displayName() {
        return "芯烨云";
    }

    @Override
    public boolean isLiveConfigured() {
        return StrUtil.isNotBlank(apiUser) && StrUtil.isNotBlank(apiKey);
    }

    @Override
    public DriverResult register(BarPrinterDO printer) {
        if (!isLiveConfigured()) {
            if (StrUtil.isBlank(printer.getSn())) {
                return DriverResult.fail(true, "缺少机身编号 SN");
            }
            return DriverResult.mockOk("MOCK-XPYUN-REG-" + shortTag(),
                    "沙盒模式：芯烨云打印机已模拟注册成功（配置 BARPOS_PRINTER_XPYUN_USER/KEY 后直连真云端）");
        }
        try {
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String sign = DigestUtil.sha1Hex(apiUser.trim() + apiKey.trim() + ts);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sn", printer.getSn());
            item.put("name", printer.getName());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user", apiUser.trim());
            body.put("timestamp", ts);
            body.put("sign", sign);
            body.put("items", List.of(item));
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postJson(ADD_URL, JSONUtil.toJsonStr(body), null);
            return parseXpYunRegisterResp(resp, printer.getSn());
        } catch (Exception e) {
            return DriverResult.fail(false, "芯烨云注册异常：" + e.getMessage());
        }
    }

    @Override
    public DriverResult print(BarPrinterDO printer, PrintTicket ticket) {
        if (!isLiveConfigured()) {
            return mockPrint(printer, ticket, "XPYUN");
        }
        try {
            String ts = String.valueOf(Instant.now().getEpochSecond());
            String sign = DigestUtil.sha1Hex(apiUser.trim() + apiKey.trim() + ts);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user", apiUser.trim());
            body.put("timestamp", ts);
            body.put("sign", sign);
            body.put("sn", printer.getSn());
            body.put("content", toXpYunMarkup(ticket));
            body.put("copies", Math.max(1, Math.min(5, ticket.copies())));
            BarPrinterHttpClient.HttpResp resp = BarPrinterHttpClient.postJson(PRINT_URL, JSONUtil.toJsonStr(body), null);
            return parseXpYunPrintResp(resp);
        } catch (Exception e) {
            return DriverResult.fail(false, "芯烨云出票异常：" + e.getMessage());
        }
    }

    /** 芯烨云批量注册接口即便单机失败外层也回 code=0，必须核对 data.success / data.fail / data.failMsg */
    private DriverResult parseXpYunRegisterResp(BarPrinterHttpClient.HttpResp resp, String sn) {
        if (resp.status() < 200 || resp.status() >= 300) {
            return DriverResult.fail(false, "芯烨云 HTTP " + resp.status());
        }
        JSONObject obj = JSONUtil.parseObj(resp.body());
        int code = obj.getInt("code", -1);
        if (code != 0) {
            return DriverResult.fail(false, "芯烨云返回错误(" + code + ")：" + obj.getStr("msg", "未知错误"));
        }
        JSONObject data = obj.getJSONObject("data");
        if (data != null) {
            JSONArray failArr = data.getJSONArray("fail");
            JSONArray failMsgArr = data.getJSONArray("failMsg");
            if (failArr != null && !failArr.isEmpty()) {
                String reason = (failMsgArr != null && !failMsgArr.isEmpty())
                        ? String.valueOf(failMsgArr.get(0))
                        : ("SN 注册失败：" + sn);
                return DriverResult.fail(false, "芯烨云注册失败：" + reason);
            }
            JSONArray succArr = data.getJSONArray("success");
            if (succArr != null && !succArr.isEmpty()) {
                boolean matched = false;
                for (Object s : succArr) {
                    if (sn.equalsIgnoreCase(String.valueOf(s))) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return DriverResult.fail(false, "芯烨云未确认注册 SN：" + sn);
                }
            }
        }
        return DriverResult.liveOk("XPYUN-REG-" + shortTag(), "芯烨云注册成功");
    }

    private DriverResult parseXpYunPrintResp(BarPrinterHttpClient.HttpResp resp) {
        if (resp.status() < 200 || resp.status() >= 300) {
            return DriverResult.fail(false, "芯烨云 HTTP " + resp.status());
        }
        JSONObject obj = JSONUtil.parseObj(resp.body());
        int code = obj.getInt("code", -1);
        if (code == 0) {
            String extId = obj.getStr("data", "");
            return DriverResult.liveOk(StrUtil.blankToDefault(extId, "XPYUN-" + shortTag()), "已发往芯烨云打印");
        }
        return DriverResult.fail(false, "芯烨云返回错误(" + code + ")：" + obj.getStr("msg", "未知错误"));
    }

    /** BarTicketFormatter.render 已包含居中店名与【标题】，此处仅转义尖括号与换行，避免真机重复打印双标题 */
    private static String toXpYunMarkup(PrintTicket ticket) {
        String safe = StrUtil.nullToEmpty(ticket.renderedText())
                .replace("<", "＜")
                .replace(">", "＞");
        return safe.replace("\n", "<BR>") + "<BR>";
    }

    static DriverResult mockPrint(BarPrinterDO printer, PrintTicket ticket, String tag) {
        String sn = StrUtil.nullToEmpty(printer.getSn()).trim();
        if (sn.startsWith("MOCKFAIL_ONCE_")) {
            if (ticket.attemptNo() <= 1) {
                return DriverResult.fail(true, "沙盒模拟首次网络抖动失败（可重试恢复）");
            }
        } else if (sn.startsWith("MOCKFAIL_")) {
            return DriverResult.fail(true, "沙盒模拟打印机离线或欠纸");
        }
        return DriverResult.mockOk("MOCK-" + tag + "-" + shortTag(),
                "沙盒出票成功（" + ticket.paperWidth() + "mm × " + ticket.copies() + "份）");
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    }
}
