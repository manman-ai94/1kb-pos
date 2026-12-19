package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.0.0 Batch 3（6A）：代理商与门店单级直推永久归属绑定（uk_tenant_id 锁死一店一代理）。
 */
@TableName("bar_agent_bind")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarAgentBindDO extends BaseDO {

    @TableId
    private Long id;
    private Long tenantId;
    private Long agentId;
    private String inviteCode;
    private Integer rateBpOverride;
    private LocalDateTime boundAt;
    private String remark;
}
