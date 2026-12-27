package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 原位改收款方式的一次记录（6.2）。只增不改，风控日志从这里读。
 */
@TableName("bar_pay_method_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPayMethodLogDO extends BaseDO {

    @TableId
    private Long id;
    private Long orderId;
    private Long paymentId;
    /** 原来的方式：1 微信 2 支付宝 3 现金 */
    private Integer fromMethod;
    /** 改成的方式 */
    private Integer toMethod;
    /** 这一笔的金额，单位：分 */
    private Integer amount;
    private Long changedBy;
    private LocalDateTime changedAt;
    /** 改的时候是哪一班 */
    private Long shiftId;
    private String requestId;
    /** 1.3.0 Slice 3：原/目标支付方式 ID 与名称留痕 */
    private Long fromPayMethodId;
    private Long toPayMethodId;
    private String fromPayMethodName;
    private String toPayMethodName;

}
