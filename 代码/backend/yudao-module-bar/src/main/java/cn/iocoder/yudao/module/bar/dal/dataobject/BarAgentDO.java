package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.0.0 Batch 3（6A）：代理商独立账号表。
 * 严禁复用 system_users(tenant_id=1)，物理隔离于门店/平台后台权限体系。
 */
@TableName("bar_agent")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarAgentDO extends BaseDO {

    public static final int STATUS_ACTIVE = 1;
    public static final int STATUS_DISABLED = 2;

    public static final int MIN_RATE_BP = 1;
    public static final int MAX_RATE_BP = 500;
    public static final int DEFAULT_FREEZE_DAYS = 15;

    @TableId
    private Long id;
    private String name;
    private String phone;
    private String passwordHash;
    private String inviteCode;
    private Integer rateBp;
    private Integer settleFreezeDays;
    /** 负分润待冲红结转余额（分，<= 0） */
    private Long carryBalanceFen;
    private Integer status;
    /** 会话版本号（改密/停用递增，确保旧 Token 零窗口失效） */
    private Integer tokenVersion;
    private String remark;
}
