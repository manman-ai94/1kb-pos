package cn.iocoder.yudao.module.bar.service.paychannel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 1.0.0 Batch 1（1A）：主持牌聚合支付服务商通道（一店一特约子商户 sub_mch_id 直清防二清）。
 * 环境变量：BARPOS_PAY_AGG1_ISV_ID / BARPOS_PAY_AGG1_KEY / BARPOS_PAY_AGG1_GATEWAY / BARPOS_PAY_AGG1_NOTIFY_URL
 */
@Component
public class BarPayChannelAggPrimary extends AbstractAggPayChannel {

    public static final String CODE = "agg_primary";

    @Value("${BARPOS_PAY_AGG1_ISV_ID:}")
    private String isvId;
    @Value("${BARPOS_PAY_AGG1_KEY:}")
    private String apiKey;
    @Value("${BARPOS_PAY_AGG1_GATEWAY:}")
    private String gateway;
    @Value("${BARPOS_PAY_AGG1_NOTIFY_URL:}")
    private String notifyUrl;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    protected String envPrefix() {
        return "BARPOS_PAY_AGG1";
    }

    @Override
    protected String defaultIsvId() {
        return isvId;
    }

    @Override
    protected String defaultApiKey() {
        return apiKey;
    }

    @Override
    protected String defaultGateway() {
        return gateway;
    }

    @Override
    protected String defaultNotifyUrl() {
        return notifyUrl;
    }

}
