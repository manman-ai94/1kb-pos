package cn.iocoder.yudao.module.bar.service.paychannel;

/**
 * 1.0.0 Batch 4（8A）：支付通道自动进件抽象接口（特约商户入网 + 法人微信扫码意愿确认位 sign_url）。
 * 后续接入拉卡拉/乐刷/微信直连服务商只需实现此接口并按 channelCode 路由，业务层与前端零改动。
 */
public interface BarPayMerchantApplyProvider {

    String channelCode();

    SubmitResult submit(SubmitReq req);

    QueryResult queryStatus(String channelApplyNo, String configKey);

    record SubmitReq(String applyNo, Long tenantId, String configKey, String merchantName,
                     String creditCode, String legalName, String legalIdNo, String bankNo, String bankName) {}

    /** status: 1=已提交待审, 2=待法人微信扫码确认意愿(必带 signUrl), 3=审核通过, 4=驳回 */
    record SubmitResult(String channelApplyNo, int status, String signUrl, String rejectReason) {}

    record QueryResult(int status, String signUrl, String subMchId, String channelAppId, String rejectReason) {}
}
