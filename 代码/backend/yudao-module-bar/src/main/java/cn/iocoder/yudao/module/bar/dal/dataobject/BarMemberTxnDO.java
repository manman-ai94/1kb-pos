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
    /** 1.0.6 #9b 手工积分调整 */
    public static final int TYPE_POINTS_ADJUST = 5;
    /** 1.2.0 老店期初储值迁入（独立标记 MIGRATION_INIT，严禁计入当日交班/营业实收/业绩提成/6万通道免单） */
    public static final int TYPE_MIGRATION_INIT = 6;

    @TableId
    private Long id;
    private Long cardId;
    private Integer type;
    /** 本金变了多少，单位：分（充值、退回是正，扣卡、撤回是负） */
    private Integer principalDelta;
    private Integer giftDelta;
    /** 1.0.6 本次积分变动 */
    private Integer pointsDelta;
    /** 1.4.0 #9 交易后卡本金余额快照（分） */
    private Integer afterPrincipal;
    /** 1.4.0 #9 交易后卡赠金余额快照（分） */
    private Integer afterGift;
    /** 1.4.0 #9 交易后卡积分余额快照 */
    private Integer afterPoints;
    /** 充值、撤回：钱是怎么收（退）的 1 微信 2 支付宝 3 现金 */
    private Integer payMethod;
    private Long orderId;
    private Long paymentId;
    private Long refTxnId;
    private Boolean undone;
    /** 1.0.0 Batch 2 加固（Helium P0-1）：0 正常 1 通道原路退款中(已预扣卡余额防双花) 2 已撤销 */
    private Integer undoStatus;
    /** 1.0.0 Batch 2 加固（Helium R2 P0）：首笔冻结锁定的稳定退款幂等号，防止换 rid 重试误解冻双花 */
    private String undoRid;
    private Long shiftId;
    private LocalDate bizDate;
    private Long operatorId;
    /** 0.6.4 充值、撤回：业绩归属员工（充值时不传就是经手人；撤回抄原来那一笔充值的，冲减到原归属员工头上）。别的是空 */
    private Long staffId;
    /** 0.6.4 充值、撤回：在哪一桌充的（桌台内充卡）。无桌散充是空 */
    private String tableNo;
    /** 1.5.0 #6b 充值、撤回：强绑定的在桌订单 ID（防翻台/拼台串单与跨开台时间转单丢失） */
    private Long tableOrderId;
    private LocalDateTime operatedAt;
    private String note;
    private String requestId;
    /** 1.0.0 Batch 2（4C）：通过真实支付通道完成扣费的扫码储值/退款流水号（biz_scene=2）；线下手工记账为空 */
    private String channelTxnNo;
    /** 1.3.0 Slice 3：充值/撤回冻结的支付方式 ID 与名称 */
    private Long payMethodId;
    private String payMethodName;
}
