package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.2.1 MCP / 个人 Agent 双向接入专属令牌表（仅保存 SHA-256 哈希，不保存明文密钥）。
 */
@TableName("bar_mcp_token")
@KeySequence("bar_mcp_token_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMcpTokenDO extends BaseDO {

    public static final int STATUS_ACTIVE = 1;
    public static final int STATUS_REVOKED = 2;

    public static final String SCOPE_PLATFORM = "platform";
    public static final String SCOPE_SHOP = "shop";

    public static final String RISK_READ = "read";
    public static final String RISK_MEDIUM = "medium";
    public static final String RISK_HIGH = "high";
    public static final String RISK_CRITICAL = "critical";

    @TableId
    private Long id;

    private Long tenantId;

    private Long userId;

    private String name;

    private String tokenPrefix;

    private String tokenHash;

    private String scope;

    private String riskCap;

    private Integer dailyQuota;

    private String webhookUrl;

    private String webhookSecret;

    private String webhookEvents;

    private Integer status;

    private LocalDateTime lastUsedAt;

    private LocalDateTime expiresAt;

}
