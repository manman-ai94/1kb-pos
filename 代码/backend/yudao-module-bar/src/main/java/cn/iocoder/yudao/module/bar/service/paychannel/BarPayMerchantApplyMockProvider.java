package cn.iocoder.yudao.module.bar.service.paychannel;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 1.0.0 Batch 4（8A）：默认聚合通道进件适配器（保留真实法人微信扫码意愿确认位 sign_url，支持本地/体验完整状态机闭环）。
 */
@Component
public class BarPayMerchantApplyMockProvider implements BarPayMerchantApplyProvider {

    private static final SecureRandom RNG = new SecureRandom();
    private final Map<String, QueryResult> stateMap = new ConcurrentHashMap<>();

    @Override
    public String channelCode() {
        return "agg_primary";
    }

    @Override
    public SubmitResult submit(SubmitReq req) {
        byte[] b = new byte[8];
        RNG.nextBytes(b);
        String chNo = "CHM_" + HexFormat.of().withUpperCase().formatHex(b);
        // 8A 必留位：返回法人微信扫码意愿确认链接（真实对接时为微信支付服务商返回之 sign_url）
        String signUrl = "https://pay.weixin.qq.com/applyment/legal-sign?apply_no=" + chNo;
        stateMap.put(chNo, new QueryResult(2, signUrl, null, null, null));
        return new SubmitResult(chNo, 2, signUrl, null);
    }

    @Override
    public QueryResult queryStatus(String channelApplyNo, String configKey) {
        return stateMap.getOrDefault(channelApplyNo, new QueryResult(2,
                "https://pay.weixin.qq.com/applyment/legal-sign?apply_no=" + channelApplyNo, null, null, null));
    }

    /** 供测试或平台模拟法人扫码完成意愿确认后通道审核通过 */
    public void simulateApprove(String channelApplyNo, String subMchId, String channelAppId) {
        if (channelApplyNo != null) {
            stateMap.put(channelApplyNo, new QueryResult(3, null, subMchId, channelAppId, null));
        }
    }
}
