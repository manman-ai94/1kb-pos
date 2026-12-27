package cn.iocoder.yudao.module.bar.service.printer;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrinterDO;

import java.util.List;
import java.util.Map;

/**
 * 1.3.0 Slice 6A：云打印机厂商驱动策略接口。
 * 约束：
 * 1. 所有真实云端点必须硬编码公网 HTTPS 官方地址，绝不接受用户可控 URL（零 SSRF）；
 * 2. 未配置对应厂商环境变量密钥时自动降级为沙盒模拟模式（mock=true），返回排版后的小票文本预览，不阻断体验服验收；
 * 3. 一旦配置厂商环境变量密钥即零代码切换真机直连。
 */
public interface BarPrinterDriver {

    /** 厂商标识：xpyun / hprt / gpcloud */
    String vendor();

    /** 厂商中文名称 */
    String displayName();

    /** 是否已配置真实厂商开发者凭据（true=直连真云端，false=沙盒模拟） */
    boolean isLiveConfigured();

    /** 注册云打印机到厂商云平台 */
    DriverResult register(BarPrinterDO printer);

    /** 发送小票到云打印机 */
    DriverResult print(BarPrinterDO printer, PrintTicket ticket);

    record PrintTicket(
            String bizType,
            String title,
            String shopName,
            String tableNo,
            String operatorName,
            String timeText,
            int paperWidth,
            int copies,
            List<TicketLine> lines,
            List<String> footerLines,
            String renderedText,
            Map<String, Object> extra,
            int attemptNo
    ) {
    }

    record TicketLine(String name, String spec, String qtyText, String amountText) {
    }

    record DriverResult(boolean ok, boolean mock, String externalJobId, String message) {
        public static DriverResult mockOk(String externalJobId, String message) {
            return new DriverResult(true, true, externalJobId, message);
        }

        public static DriverResult liveOk(String externalJobId, String message) {
            return new DriverResult(true, false, externalJobId, message);
        }

        public static DriverResult fail(boolean mock, String message) {
            String clean = StrUtil.blankToDefault(StrUtil.trim(message), "云打印机通信失败");
            if (clean.length() > 240) {
                clean = clean.substring(0, 240);
            }
            return new DriverResult(false, mock, "", clean);
        }
    }
}
