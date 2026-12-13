package cn.iocoder.yudao.module.bar.service.paychannel;

import java.util.Map;

/**
 * 支付通道（0.6.8）：本系统跟"真的收钱的那一方"之间的接口。一个通道一个实现类：
 * - {@link BarPayChannelMock}：模拟通道（默认）。不连任何外面的服务，就是现在的"模拟到账"。
 * - {@link BarPayChannelReal}：真通道的骨架，等合作方的接口文档。拿到文档以后只改那一个类。
 *
 * 通道只管五件事：下单、认到账通知（验签）、原路退款、主动查单、关单（0.6.9 加）。别的都不归它管，在 BarPayChannelService 里已经做好：
 * 流水号怎么出、同一笔通知来几次只入一次账、金额对不上拒掉、是哪家店、怎么入账（走 BarPayService 现成的"确认到账"）、
 * 退款的登记和了结。所以实现类里不碰数据库、不算钱、不认店铺。
 *
 * 金额一律是"分"的整数。实现类不许把密钥、通知原文写进日志或报错的话里。
 */
public interface BarPayChannel {

    /** 通道的名字，也是到账通知地址的最后一段（/bar/pay/notify/{code}）：mock、real */
    String code();

    /** 现在能不能用。能用回 null；不能用回一句人话（缺哪几个配置只写变量名，不写值） */
    String notReadyReason();

    /** 现在不能用就抛 ServiceException（报给店员的那句话）；能用什么都不做。BarPayChannelService 在登记流水之前先调它 */
    void requireReady();

    /** 到账通知的入口开没开。没开回一句人话；开着回 null */
    String notifyOffReason();

    /**
     * 下单：告诉通道"有一笔钱要收"，拿回给前端拉起支付要用的东西（收款码的内容，或者小程序支付的几个参数）。
     * 同一个 payNo 再调一次，通道应该认出是同一笔（BarPayChannelService 下单成功后会把结果存下来，平常不会重复调）。
     * 调用时不在数据库事务里
     */
    CreateResult createOrder(CreateReq req);

    /**
     * 认到账通知：先验签，验不过直接抛 ServiceException（PAY_CHANNEL_SIGN_INVALID），验过了才解析内容。
     * body 是通知的原文（一个字都不能动，验签要用），headers 的名字都是小写。
     * 回出来的东西 BarPayChannelService 还会再核一遍金额、流水号，这里只管"这条通知是不是通道发的、写了什么"
     */
    Notify parseNotify(String body, Map<String, String> headers);

    /** 回给通道的应答：ok 是"收到了、不用再发"，不 ok 是"没处理成"（通道一般会过一会儿再发）。格式每个通道不一样，所以由实现类定 */
    NotifyReply reply(boolean ok, String reason);

    /**
     * 原路退款。refundNo 是本系统的退款流水号：同一个 refundNo 再调一次，通道必须认出是同一次、不能退两次
     * （BarPayChannelService 靠这个保证"通道回话丢了再点一次"不会多退）。退不成抛 ServiceException。
     * 调用时不在锁着单的那个事务里
     */
    RefundResult refund(RefundReq req);

    /** 主动查单：通知一直没来时去问通道这一笔到底付了没有 */
    QueryResult query(String payNo);

    /**
     * 关单（0.6.9）：店员要取消一笔等待支付的收款时，先让通道把这一单关掉，客人就不能再拿那个码付钱了。
     * - 关掉了（或者通道那边本来就没有这一单、早就关了）：回 status = CLOSED；
     * - 通道说"这一单已经付了，关不了"：回 status = SUCCESS，带上通道流水号（金额、微信还是支付宝，知道就带）；
     * - 不知道关没关（超时、连不上、回包看不懂）：抛 ServiceException（PAY_CHANNEL_CLOSE_UNKNOWN），千万别回 CLOSED。
     * 同一个 payNo 关几次都要一样的结果。调用时不在数据库事务里
     */
    CloseResult close(String payNo);

    /** 通道那边一笔钱的状态 */
    enum Status {
        /** 付了（退款：退了） */
        SUCCESS,
        /** 还没付（退款：通道受理了、还在退） */
        PENDING,
        /** 关了、失败了 */
        CLOSED
    }

    /**
     * 下单要的东西。
     * payNo 本系统的支付流水号（给通道当商户单号）；amount 金额（分）；orderId 订单号；tableNo 桌号（给客人账单上看的说明）；
     * method 付款方式（1 微信 2 支付宝，见 BarPaymentDO）；guestId 客人标识（小程序支付要的 openid，店员出码时是空）。
     * 到账通知发到哪不在这里传：是通道自己的配置（真通道读 BARPOS_PAY_NOTIFY_URL）
     */
    record CreateReq(String payNo, int amount, Long orderId, String tableNo, Integer method, String guestId) {
    }

    /**
     * 下单的结果。kind：qr 是一个收款码（codeContent 是码的内容，前端画成二维码）；mp 是小程序里直接拉起支付（params 是要原样交给
     * wx.requestPayment 的那几个参数）；mock 是模拟通道（没有真的码）。两样都可以是空
     */
    record CreateResult(String kind, String codeContent, Map<String, String> params) {
    }

    /**
     * 验签通过的一条到账通知。payNo 本系统的支付流水号；channelTradeNo 通道那边的流水号；amount 通道说收了多少（分）；
     * status 状态；method 客人实际用的是微信还是支付宝（1、2，通道没说就是空）
     */
    record Notify(String payNo, String channelTradeNo, int amount, Status status, Integer method) {
    }

    /** 回给通道的应答：HTTP 状态码、类型、内容 */
    record NotifyReply(int httpStatus, String contentType, String body) {
    }

    /**
     * 退款要的东西。refundNo 本系统的退款流水号；payNo 原来那笔的支付流水号；channelTradeNo 原来那笔在通道那边的流水号；
     * refundAmount 这次退多少（分）；totalAmount 原来那笔一共多少（分）；reason 原因
     */
    record RefundReq(String refundNo, String payNo, String channelTradeNo, int refundAmount, int totalAmount, String reason) {
    }

    /** 退款的结果。channelRefundNo 通道那边的退款流水号；status：SUCCESS 退了，PENDING 受理了还在退（当成功记，通道最后没退成要对账） */
    record RefundResult(String channelRefundNo, Status status) {
    }

    /** 关单的结果。status：CLOSED 关了；SUCCESS 已经付了（关不了）。后三样只有已经付了才有，金额、方式通道没说就是空 */
    record CloseResult(Status status, String channelTradeNo, Integer amount, Integer method) {
    }

    /** 查单的结果，跟到账通知是一样的东西 */
    record QueryResult(String payNo, String channelTradeNo, Integer amount, Status status, Integer method) {
    }

}
