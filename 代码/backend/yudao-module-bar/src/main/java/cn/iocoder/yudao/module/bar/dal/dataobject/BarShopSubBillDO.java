package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.0.0 Batch 2：门店订阅账单与月度真实通道流水免单快照表。
 */
@TenantIgnore
@TableName("bar_shop_sub_bill")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShopSubBillDO extends BaseDO {

    public static final int KIND_AI_MONTHLY = 1;
    public static final int KIND_BASE_ANNUAL = 2;
    public static final int KIND_ANNUAL_BUYOUT = 3;
    public static final int KIND_WAIVER_FREE = 4;

    public static final int PAY_PENDING = 0;
    public static final int PAY_PAID = 1;
    public static final int PAY_WAIVED = 2;
    public static final int PAY_CANCELED = 3;

    public static final int METHOD_NONE = 0;
    public static final int METHOD_H5_PLATFORM = 1;
    public static final int METHOD_MANUAL_RECORD = 2;
    public static final int METHOD_WAIVER = 3;

    @TableId
    private Long id;
    private Long tenantId;
    private String billNo;
    private String billingMonth;
    private Integer kind;
    /** 1.0.0 Batch 2 加固（Helium P1-5）：持久化购买期数，回调履约严禁信请求透传 */
    private Integer periods;
    private Integer amountFen;
    private Long channelOrderNetFen;
    private Long memberTopupNetFen;
    private Long carryInFen;
    private Long effectiveNetFen;
    private Integer thresholdFen;
    private Integer payStatus;
    private Integer payMethod;
    private String platformPayTxnNo;
    private String waiverOnce;
    private LocalDateTime periodStartAt;
    private LocalDateTime periodEndAt;
    private LocalDateTime paidAt;
    private String remark;
    private String requestId;

}
