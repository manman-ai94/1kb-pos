package cn.iocoder.yudao.module.bar.service.paychannel;

import java.util.Map;

/**
 * 支付通道（0.6.8 立，1.0.0 Batch 1 升级为“一店一特约商户号 sub_mch_id 直清 + 按店动态路由多通道”）。
 *
 * 实现类：
 * - {@link BarPayChannelMock}：模拟通道（mock，本机/体验服测试用）
 * - {@link BarPayChannelReal}：直连真通道骨架（real）
 * - {@link BarPayChannelAggPrimary}：主持牌聚合服务商通道（agg_primary，一店一 sub_mch_id 直清）
 * - {@link BarPayChannelAggBackup}：备持牌聚合服务商通道（agg_backup，随时按店切换压底价防单点）
 *
 * 铁律：
 * 1. 金额一律整数分；实现类绝不碰数据库、不把密钥/签名串/通知原文写进日志或报错文案。
 * 2. 真实通道强制携带门店特约商户号 {@link RouteContext#subMchId()}（资金直清门店银行卡，严防二清）。
 * 3. 历史订单的退款、查单、关单永远按流水上快照的 {@link RouteContext} 执行，切换新通道绝不影响老单退款。
 */
public interface BarPayChannel {

    /** 通道编码：mock / real / agg_primary / agg_backup / mock_backup */
    String code();

    /** 是否属于真实外部资金通道（true 时必须绑定一店一 sub_mch_id 且计入真实通道净流水） */
    default boolean isRealChannel() {
        return true;
    }

    /** 默认配置组是否就绪。就绪回 null，否则回人话（只点变量名，绝不露值） */
    String notReadyReason();

    /** 按路由上下文检查是否就绪（校验配置组密钥 + 真实通道是否携带 sub_mch_id） */
    default String notReadyReason(RouteContext route) {
        return notReadyReason();
    }

    /** 默认配置组就绪校验 */
    void requireReady();

    /** 按路由上下文就绪校验 */
    default void requireReady(RouteContext route) {
        requireReady();
    }

    /** 到账通知入口是否开启。开着回 null */
    String notifyOffReason();

    /** 指定服务商配置组的到账通知入口是否开启 */
    default String notifyOffReason(String configKey) {
        return notifyOffReason();
    }

    /** 下单（不在数据库事务内调用） */
    CreateResult createOrder(CreateReq req);

    /** 验签并解析到账通知（默认配置组） */
    Notify parseNotify(String body, Map<String, String> headers);

    /** 验签并解析指定服务商配置组的到账通知 */
    default Notify parseNotify(String configKey, String body, Map<String, String> headers) {
        return parseNotify(body, headers);
    }

    /** 回给通道的应答 */
    NotifyReply reply(boolean ok, String reason);

    /** 原路退款（不在锁单事务内调用；req 中必须携带原交易快照的 route） */
    RefundResult refund(RefundReq req);

    /** 主动查退款结果（Opus P1-1：退款返回 PROCESSING/PENDING 时供补偿任务用同一退款号对账，只有明确 SUCCESS 才落账） */
    default RefundResult queryRefund(String refundNo, String payNo, RouteContext route) {
        return new RefundResult(null, Status.PENDING);
    }

    /** 主动查单（旧签名保留兼容） */
    QueryResult query(String payNo);

    /** 主动查单（带原交易路由快照） */
    default QueryResult query(String payNo, RouteContext route) {
        return query(payNo);
    }

    /** 关单（旧签名保留兼容） */
    CloseResult close(String payNo);

    /** 关单（带原交易路由快照） */
    default CloseResult close(String payNo, RouteContext route) {
        return close(payNo);
    }

    enum Status {
        SUCCESS,
        PENDING,
        CLOSED
    }

    /**
     * 1.0.0 Batch 1：一笔交易绑定的通道与门店特约商户快照。
     * configKey 指向服务商密钥组（如 default / platform）；subMchId 为门店特约商户号（平台自收 SaaS 订阅时为平台主商户标识）。
     */
    record RouteContext(String channelCode, String configKey, String subMchId, String channelAppId) {
        public static RouteContext of(String channelCode) {
            return new RouteContext(channelCode, "default", null, null);
        }

        public String safeConfigKey() {
            return configKey == null || configKey.isBlank() ? "default" : configKey.trim();
        }
    }

    /** 下单请求（带 route 快照，保留 6 参构造兼容） */
    record CreateReq(String payNo, int amount, Long orderId, String tableNo, Integer method, String guestId,
                     RouteContext route) {
        public CreateReq(String payNo, int amount, Long orderId, String tableNo, Integer method, String guestId) {
            this(payNo, amount, orderId, tableNo, method, guestId, RouteContext.of("default"));
        }
    }

    record CreateResult(String kind, String codeContent, Map<String, String> params) {
    }

    /** 验签通过的到账通知（带 subMchId 供服务层二次强比对防串户，保留 5 参构造兼容） */
    record Notify(String payNo, String channelTradeNo, int amount, Status status, Integer method, String subMchId) {
        public Notify(String payNo, String channelTradeNo, int amount, Status status, Integer method) {
            this(payNo, channelTradeNo, amount, status, method, null);
        }
    }

    record NotifyReply(int httpStatus, String contentType, String body) {
    }

    /** 原路退款请求（带原交易 route 快照，保留 6 参构造兼容） */
    record RefundReq(String refundNo, String payNo, String channelTradeNo, int refundAmount, int totalAmount, String reason,
                     RouteContext route) {
        public RefundReq(String refundNo, String payNo, String channelTradeNo, int refundAmount, int totalAmount, String reason) {
            this(refundNo, payNo, channelTradeNo, refundAmount, totalAmount, reason, RouteContext.of("default"));
        }
    }

    record RefundResult(String channelRefundNo, Status status) {
    }

    record CloseResult(Status status, String channelTradeNo, Integer amount, Integer method) {
    }

    record QueryResult(String payNo, String channelTradeNo, Integer amount, Status status, Integer method) {
    }

}
