package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 1.0.0 Batch 3（6A）：代理商 T+1 可冲红日分润账本（仅基于真实通道收款净额，退款日允许负值自动冲红）。
 */
@TableName("bar_agent_ledger_daily")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarAgentLedgerDailyDO extends BaseDO {

    public static final int STATUS_FROZEN = 0;
    public static final int STATUS_SETTLEABLE = 1;
    public static final int STATUS_ROLLED_PAYOUT = 2;

    @TableId
    private Long id;
    private Long agentId;
    private Long tenantId;
    private LocalDate bizDate;
    private Long channelGrossFen;
    private Long channelRefundFen;
    private Long channelNetFen;
    private Integer rateBp;
    private Long commissionFen;
    private Integer status;
    private Long payoutId;
    private LocalDateTime settledAt;
}
