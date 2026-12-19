package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 0.7.2 退品审批记录（#4/#5）：
 * 无退品权限人员提交后生成 status=0（审），挂审期间严格拦截结账；
 * 有退品权限人员审核通过后执行真实退品并置 status=1（退），驳回置 status=2。
 */
@TableName("bar_void_request")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarVoidRequestDO extends BaseDO {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_APPROVED = 1;
    public static final int STATUS_REJECTED = 2;

    /** 0.9.0 #4 / 1.0.2 #5 统一管理审批类型：1 退品 2 换品 3 超额赠送 4 存酒入库审核（单表挂 bar_wine） */
    public static final int TYPE_VOID = 1;
    public static final int TYPE_SWAP = 2;
    public static final int TYPE_OVER_GIFT = 3;
    public static final int TYPE_WINE_IN = 4;

    @TableId
    private Long id;
    private Long orderId;
    /** 1 退品 2 换品 3 超额赠送（空视为 1 退品） */
    private Integer reqType;
    private Long itemId;
    private Integer quantity;
    /** 0.7.4 退品部位：charged 先退正价 / gift 只退赠送 */
    private String part;
    private String reason;
    private Integer status;
    private Long applicantId;
    private LocalDateTime appliedAt;
    private Long reviewerId;
    private LocalDateTime reviewedAt;
    private String reviewNote;
    /** 0.9.2 审计加固：幂等防重编号与直退退款总额快照(分) */
    private String requestId;
    private Integer refundedAmount;
    /** 0.9.0 #9 换品目标商品与补差 */
    private Long swapProductId;
    private String swapProductName;
    private Integer swapUnitPrice;
    private Integer swapQuantity;
    private Integer swapDiffAmount;
    private Long swapNewItemId;
    /** 0.9.0 #4 超额赠送明细 JSON 与原价总额(分) */
    private String extraJson;
    private Integer overGiftAmount;

    public static int typeOf(Integer reqType) {
        return reqType == null ? TYPE_VOID : reqType;
    }

}
