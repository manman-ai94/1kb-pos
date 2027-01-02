package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 签单挂账的一条（6.2）。签单不算实收，回款那天才按回款的方式补一笔真的收款。规矩见 BarPayService"签单挂账"。
 */
@TableName("bar_credit_tab")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCreditTabDO extends BaseDO {

    public static final int STATUS_UNPAID = 0;
    public static final int STATUS_REPAID = 1;
    /** 作废：这张单原位全退冲回了 */
    public static final int STATUS_VOID = 2;
    /** 1.4.0 #20（Helium P0-2）：主动撤销签单（在桌撤销或离桌复台原子撤销），与 STATUS_VOID 彻底区分 */
    public static final int STATUS_REVOKED = 3;

    /** 1.6.0 #18 回款审核状态：0 待审核 1 已审核 */
    public static final int AUDIT_PENDING = 0;
    public static final int AUDIT_APPROVED = 1;

    /** 1.6.0 #18 线上通道原路退回冻结态：0 无 1 处理中 2 已完成 */
    public static final int REVOKE_NONE = 0;
    public static final int REVOKE_PROCESSING = 1;
    public static final int REVOKE_DONE = 2;

    @TableId
    private Long id;
    private Long orderId;
    /** v1.7.0 #6：按单挂账关联批次ID（整单挂账为 null） */
    private Long batchId;
    /** v1.7.0 #6：按单/按品挂账覆盖的明细ID列表（升序逗号分隔，整单挂账为 null） */
    private String markItems;
    private String tableNo;
    /** 谁签的 */
    private String signer;
    /** 签了多少，单位：分 */
    private Integer amount;
    private String note;
    private Integer status;
    /** 1.6.0 #18 回款审核状态（0 待审核 1 已审核） */
    private Integer auditStatus;
    private Long signedBy;
    /** 1.4.0 #21：挂账归属员工 userId（额度扣减与三出口释放主体） */
    private Long creditStaffId;
    private LocalDateTime signedAt;
    private Long shiftId;
    private LocalDate bizDate;
    private Long repaidPaymentId;
    /** 1.6.0 #18 本次回款金额（分） */
    private Integer repaidAmount;
    private Integer repaidMethod;
    /** 1.3.0 Slice 3：签单回款支付方式 ID 与名称 */
    private Long repaidPayMethodId;
    private String repaidPayMethodName;
    private Long repaidBy;
    private LocalDateTime repaidAt;
    /** 1.6.0 #18 回款操作所属营业日 */
    private LocalDate repaidBizDate;
    /** 1.6.0 #18 线上通道回款流水号（bar_pay_channel_txn.txn_no） */
    private String repaidChannelTxnNo;
    /** 1.6.0 #18 当前生效回款流水 ID（bar_credit_repay_log.id） */
    private Long repaidLogId;
    /** 1.6.0 #18 审核与反审审计字段 */
    private Long auditedBy;
    private LocalDateTime auditedAt;
    private Long unauditedBy;
    private LocalDateTime unauditedAt;
    private String unauditReason;
    /** 1.6.0 #18 撤销回款（原路退回）审计与通道并发冻结锁字段 */
    private Long repayRevokedBy;
    private LocalDateTime repayRevokedAt;
    private String repayRevokeReason;
    private Integer repayRevokeStatus;
    private String repayRevokeRid;
    /** 1.4.0 #20：主动撤销签单审计字段 */
    private Long revokedBy;
    private LocalDateTime revokedAt;
    private String revokeReason;
    private String requestId;

}
