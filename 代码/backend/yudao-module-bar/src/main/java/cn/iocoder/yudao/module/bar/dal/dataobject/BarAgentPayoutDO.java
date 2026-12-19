package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 1.0.0 Batch 3（6A）：代理商月度打款结算单（含负余额结转下期冲红）。
 */
@TableName("bar_agent_payout")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarAgentPayoutDO extends BaseDO {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_PAID = 1;

    @TableId
    private Long id;
    private String payoutNo;
    private Long agentId;
    private String settleMonth;
    private LocalDate freezeCutoffDate;
    private Long grossCommissionFen;
    private Long carryInFen;
    private Long payableFen;
    private Long carryOutFen;
    private Integer status;
    private LocalDateTime paidAt;
    private String bankVoucher;
    private String remark;
    private String requestId;
}
