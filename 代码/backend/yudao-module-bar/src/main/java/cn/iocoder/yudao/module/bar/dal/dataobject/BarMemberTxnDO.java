package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 会员卡流水（0.6.0），只增不改（充值那一条撤回时打个"已撤回"的标）。规矩见 BarMemberService */
@TableName("bar_member_txn")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMemberTxnDO extends BaseDO {

    public static final int TYPE_TOPUP = 1;
    public static final int TYPE_SPEND = 2;
    public static final int TYPE_BACK = 3;
    public static final int TYPE_UNDO = 4;

    @TableId
    private Long id;
    private Long cardId;
    private Integer type;
    /** 本金变了多少，单位：分（充值、退回是正，扣卡、撤回是负） */
    private Integer principalDelta;
    private Integer giftDelta;
    /** 充值、撤回：钱是怎么收（退）的 1 微信 2 支付宝 3 现金 */
    private Integer payMethod;
    private Long orderId;
    private Long paymentId;
    private Long refTxnId;
    private Boolean undone;
    private Long shiftId;
    private LocalDate bizDate;
    private Long operatorId;
    private LocalDateTime operatedAt;
    private String note;
    private String requestId;
}
