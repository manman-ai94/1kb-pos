package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.1.0 Batch 2：员工敏感操作审计日志（开台/退品/换品/赠送/存取酒/退款/员工权限变更）。
 */
@TableName("bar_staff_op_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStaffOpLogDO extends BaseDO {

    public static final String ACT_OPEN = "OPEN";
    public static final String ACT_VOID = "VOID";
    public static final String ACT_SWAP = "SWAP";
    public static final String ACT_GIFT = "GIFT";
    public static final String ACT_WINE = "WINE";
    public static final String ACT_REFUND = "REFUND";
    public static final String ACT_STAFF_PERM = "STAFF_PERM";
    public static final String ACT_STOCK = "STOCK";
    public static final String ACT_CREDIT_REPAY = "CREDIT_REPAY";
    public static final String ACT_MENU = "MENU";

    @TableId
    private Long id;
    private Long operatorId;
    private String operatorName;
    private String actionType;
    private Long targetId;
    private String summary;
    private LocalDateTime operatedAt;
}
