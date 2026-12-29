package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.3.0 Slice 6B：员工自主注册入职申请与审批记录。
 */
@TableName("bar_staff_apply")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStaffApplyDO extends BaseDO {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_APPROVED = 1;
    public static final int STATUS_REJECTED = 2;

    @TableId
    private Long id;
    /** 申请时的门店企业号快照 */
    private String shopCode;
    /** 申请人姓名 */
    private String nickname;
    /** 申请人 11 位手机号 */
    private String mobile;
    /** 微信授权绑定的 openid（选填，仅短信验证通过时可绑定） */
    private String wxOpenid;
    /** 1.4.0 #15 是否已通过短信验证（true=已验可绑微信，false=免短信不可绑微信） */
    private Boolean smsVerified;
    /** 申请部门 ID */
    private Long deptId;
    /** 申请职位 ID */
    private Long positionId;
    /** 0 待审批 / 1 已通过 / 2 已拒绝 */
    private Integer status;
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private String rejectReason;
    /** 审批通过后生成的 system_users.id */
    private Long createdUserId;
}
