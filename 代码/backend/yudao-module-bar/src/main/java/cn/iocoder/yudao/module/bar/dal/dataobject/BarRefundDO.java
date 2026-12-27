package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 退款：把一笔已经收到的钱退回去（可以只退一部分），原路退回。只增不改。
 * 结清之后的退款要先选"按杯退"还是"按比例"（整改 D，shareMode）：按杯的勾了哪几杯记在 BarRefundItemDO，
 * 业绩、提成只从点这几杯的人头上扣；按比例的只摊单点的酒。怎么扣见 BarShareService。
 */
@TableName("bar_refund")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarRefundDO extends BaseDO {

    /** 结清之后的退款按杯退：勾了哪几杯（BarRefundItemDO），只扣点这几杯的人 */
    public static final int SHARE_BY_ITEM = 1;
    /** 结清之后的退款按比例：只摊单点的酒，按每个人、每样酒还没被扣掉的摊 */
    public static final int SHARE_PRORATE = 2;

    @TableId
    private Long id;
    private Long orderId;
    /** 退的是哪一笔收款 */
    private Long paymentId;
    /** 原路退回：1 微信 2 支付宝 3 现金 4 团购券 */
    private Integer method;
    /** 退多少，单位：分 */
    private Integer amount;
    /** 原因 */
    private String reason;
    /** 是不是结清之后才退的。结清之后退的要从营业额和业绩里扣；没结清时退的只是收款改错 */
    private Boolean afterSettle;
    /** 结清之后才退的：从哪一次结清里扣（结清记录 BarOrderSettleDO 的编号）。结清前退的是空 */
    private Long settleId;
    /**
     * 结清之后的退款怎么从业绩里扣：1 按杯（{@link #SHARE_BY_ITEM}） 2 按比例（{@link #SHARE_PRORATE}）。
     * 结清前的退款和整改 D 之前的老数据是空（老数据当按比例）
     */
    private Integer shareMode;
    /** 谁退的 */
    private Long refundedBy;
    private LocalDateTime refundedAt;
    /** 退款时属于哪一班 */
    private Long shiftId;
    /** 退款时属于哪个营业日 */
    private LocalDate bizDate;
    /** 操作编号：前端每次操作带一个，同一个编号只退一次（防连点、防重试） */
    private String requestId;
    /** 1.3.0 Slice 3：原收款冻结的支付方式 ID（历史老单为 null） */
    private Long payMethodId;
    /** 1.3.0 Slice 3：原收款冻结的支付方式名称（历史老单为 null） */
    private String payMethodName;
    /** 1.3.0 Slice 3：原收款冻结的是否计入营业实收（历史老单默认 true） */
    private Boolean countInRev;
    /** 1.3.0 Slice 3：原收款冻结的业绩占比 0~100（历史老单默认 100） */
    private Integer perfRatio;

    /** 是否从落袋营业实收中扣减（与 BarPaymentDO.countsInRevenue 对称） */
    public boolean countsInRevenue() {
        return !Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(method) && !Boolean.FALSE.equals(countInRev);
    }

}
