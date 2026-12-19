package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bar_onboarding_draft")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOnboardingDraftDO extends BaseDO {

    public static final int STATUS_DRAFT = 0;
    public static final int STATUS_CREATED = 1;
    public static final int STATUS_IMPORTED = 2;

    @TableId
    private Long id;
    private String draftNo;
    private String phone;
    private String shopName;
    private String inviteCode;
    private Long agentId;
    private Integer aiCallCount;
    private String menuPreviewJson;
    private String tablePreviewJson;
    private Long createdTenantId;
    private Integer status;
    private LocalDateTime expireAt;
    private String requestId;
}
