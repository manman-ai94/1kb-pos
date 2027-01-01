package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 支付通道流水（0.6.8，建表脚本 084）：本系统跟支付通道之间的一笔往来。规矩见 BarPayChannelService 开头。
 * kind 1 是一笔收款在通道那边下的单（一笔收款最多一条）；kind 2 是一笔原路退款。
 * 只记对账要用的：流水号、金额、状态、通知来了几次、最近一次通知原文的摘要。不记通知原文，不记密钥。
 * 这张表不参加算钱：钱只认 bar_payment、bar_refund。
 */
@TableName("bar_pay_channel_txn")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPayChannelTxnDO extends BaseDO {

    public static final int KIND_PAY = 1;
    public static final int KIND_REFUND = 2;
    /** 1.0.0 Batch 1：孤儿单原路退回（不污染 bar_refund，与 kind=2 隔离但复用防重锁与固定退款号 R...） */
    public static final int KIND_ORPHAN_REFUND = 3;

    /** 业务场景：订单扫码收款 */
    public static final int BIZ_ORDER = 1;
    /** 业务场景：真实通道会员扫码储值 */
    public static final int BIZ_MEMBER_TOPUP = 2;
    /** 业务场景：平台 SaaS 订阅收款（走平台主商户号，严禁计入门店流水与代理分润） */
    public static final int BIZ_SAAS_SUB = 3;
    /** 1.6.0 #18 业务场景：挂账状况线上微信/支付宝回款（独立于 bar_payment，绝不计入当日营业实收与盲盘现金） */
    public static final int BIZ_CREDIT_REPAY = 4;

    /** 孤儿单原路退状态：未退 / 退款中 / 已退 */
    public static final int ORPHAN_REFUND_NONE = 0;
    public static final int ORPHAN_REFUND_ING = 1;
    public static final int ORPHAN_REFUND_DONE = 2;

    /** 收款：等通道到账 */
    public static final int PAY_PENDING = 0;
    /** 收款：通道到账了，本地也入账了 */
    public static final int PAY_PAID = 1;
    /** 收款：通道说这一单关了、失败了（本地那笔等待支付的收款不动，店员取消或重新出码） */
    public static final int PAY_CLOSED = 2;
    /** 收款：通道到账了，本地却入不了账（那笔收款已经取消、单子已经结束……）。钱在通道那边，要人工处理（原路退回或补记） */
    public static final int PAY_ORPHAN = 3;

    /** 退款：登记了，还没问通道（或者问了没回话） */
    public static final int REFUND_PENDING = 10;
    /** 退款：通道说退了，本地还没记上 */
    public static final int REFUND_CHANNEL_DONE = 11;
    /** 退款：本地记上了（bar_refund 里有了），这一笔了结 */
    public static final int REFUND_RECORDED = 12;
    /** 退款：通道明确说没退成 */
    public static final int REFUND_FAILED = 13;

    @TableId
    private Long id;
    /** 1 收款 2 退款 */
    private Integer kind;
    /** 本系统流水号（给通道当商户单号）：收款 P 开头、退款 R 开头，随机串，全平台不重复 */
    private String txnNo;
    /** 退款：原来那笔收款的支付流水号 */
    private String payTxnNo;
    /** 走的哪个通道：mock、real、agg_primary、agg_backup、mock_backup */
    private String channel;
    /** 1.0.0 Batch 1：下单时锁定的服务商配置组快照 */
    private String configKey;
    /** 1.0.0 Batch 1：下单时锁定的特约商户号快照（切通道后历史单仍按此号退款/查单） */
    private String subMchId;
    /** 1.0.0 Batch 1：下单时锁定的通道侧 AppID 快照 */
    private String channelAppId;
    /** 1.0.0 Batch 1：业务场景 1 订单收款 2 会员扫码储值 3 SaaS 订阅 */
    private Integer bizScene;
    private Long orderId;
    private Long paymentId;
    /** 收款：等于 paymentId（唯一索引兜底，一笔收款只有一条）；退款是空 */
    private Long payOnce;
    /** 退款：本地记上的那一笔退款 */
    private Long refundId;
    /** 金额，单位：分 */
    private Integer amount;
    private Integer status;
    /** 通道那边的流水号 */
    private String channelTradeNo;
    /** 收款：下单时通道回的、给前端拉起支付用的参数（JSON） */
    private String payload;
    /** 退款：店员这次退款的操作编号 */
    private String requestId;
    /** 1.0.0 Batch 1 加固：独立支付意图唯一幂等键（仅 payment_id=0 的意图流水赋值，DB 唯一索引防并发双单） */
    private String intentReqOnce;
    /** 退款：正在调通道，到这个时刻之前别人不要再拿这一条去调（0.6.9，建表脚本 085）；调完清空 */
    private LocalDateTime callingUntil;
    /** 1.0.0 Batch 1：超时补偿 Job 下次主动查单时间 */
    private LocalDateTime nextQueryAt;
    /** 1.0.0 Batch 1：超时补偿已主动查单次数 */
    private Integer queryCount;
    /** 1.0.0 Batch 1：客人付款人 openid 的 SHA-256（防换人复用 prepay_id） */
    private String payerOpenidHash;
    /** 1.0.0 Batch 1：拉起支付参数有效期（过期需重下） */
    private LocalDateTime payloadExpireAt;
    /** 1.0.0 Batch 1：客人真支付异步回调元数据（JSON） */
    private String guestMeta;
    /** 1.0.0 Batch 1：孤儿单原路退状态 0 未退 1 退款中 2 已退 */
    private Integer orphanRefundStatus;
    /** 验签通过的到账通知来了几次 */
    private Integer notifyCount;
    private LocalDateTime lastNotifyAt;
    /** 最近一次通知原文的 SHA-256 */
    private String lastNotifyDigest;
    /** 最近一次被拒、出异常的原因 */
    private String note;
    private LocalDateTime doneAt;

}
