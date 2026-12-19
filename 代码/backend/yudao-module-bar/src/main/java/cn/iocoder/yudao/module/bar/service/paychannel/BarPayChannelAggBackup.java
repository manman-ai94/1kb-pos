package cn.iocoder.yudao.module.bar.service.paychannel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 1.0.0 Batch 1（1A）：备持牌聚合支付服务商通道（与 agg_primary 构成 1 主 1 备，随时按门店热切压底价、防单点故障）。
 * 环境变量：BARPOS_PAY_AGG2_ISV_ID / BARPOS_PAY_AGG2_KEY / BARPOS_PAY_AGG2_GATEWAY / BARPOS_PAY_AGG2_NOTIFY_URL
 */
@Component
public class BarPayChannelAggBackup extends AbstractAggPayChannel {

    public static final String CODE = "agg_backup";

    @Value("${BARPOS_PAY_AGG2_ISV_ID:}")
    private String isvId;
    @Value("${BARPOS_PAY_AGG2_KEY:}")
    private String apiKey;
    @Value("${BARPOS_PAY_AGG2_GATEWAY:}")
    private String gateway;
    @Value("${BARPOS_PAY_AGG2_NOTIFY_URL:}")
    private String notifyUrl;

    @Override
    public String code() {
        return CODE;
    }

    @Override
    protected String envPrefix() {
        return "BARPOS_PAY_AGG2";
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
