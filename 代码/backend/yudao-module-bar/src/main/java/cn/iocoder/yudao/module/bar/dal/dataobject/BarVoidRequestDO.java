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

    @TableId
    private Long id;
    private Long orderId;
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

}
