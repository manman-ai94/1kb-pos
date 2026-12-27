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

    @TableId
    private Long id;
    private Long orderId;
    private String tableNo;
    /** 谁签的 */
    private String signer;
    /** 签了多少，单位：分 */
    private Integer amount;
    private String note;
    private Integer status;
    private Long signedBy;
    private LocalDateTime signedAt;
    private Long shiftId;
    private LocalDate bizDate;
    private Long repaidPaymentId;
    private Integer repaidMethod;
    /** 1.3.0 Slice 3：签单回款支付方式 ID 与名称 */
    private Long repaidPayMethodId;
    private String repaidPayMethodName;
    private Long repaidBy;
    private LocalDateTime repaidAt;
    private String requestId;

}
