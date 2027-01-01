package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 1.6.0 #18 挂账状况全生命周期审计流水（回款登记 / 审核通过 / 反审 / 撤销原路退回）。
 * 独立于 bar_payment / bar_refund，确保挂账回款绝不混入当日营业实收与交班盲盘现金。
 */
@TableName("bar_credit_repay_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCreditRepayLogDO extends BaseDO {

    /** 1 回款登记（进入待审核） */
    public static final int ACTION_REPAY = 1;
    /** 2 审核通过 */
    public static final int ACTION_AUDIT = 2;
    /** 3 反审（回退待审核） */
    public static final int ACTION_UNAUDIT = 3;
    /** 4 撤销回款（原路退回至未回款） */
    public static final int ACTION_REVOKE_REPAY = 4;

    @TableId
    private Long id;
    private Long tabId;
    private Long orderId;
    private Integer action;
    /** 涉及金额，单位：分 */
    private Integer amount;
    private Integer method;
    private Long payMethodId;
    private String payMethodName;
    /** 关联线上支付通道收款流水号（bar_pay_channel_txn.txn_no） */
    private String channelTxnNo;
    /** 关联线上支付通道退款流水号 */
    private String refundChannelTxnNo;
    private LocalDate bizDate;
    private Long operatorId;
    private LocalDateTime operatedAt;
    private String reason;
    private String requestId;

}
