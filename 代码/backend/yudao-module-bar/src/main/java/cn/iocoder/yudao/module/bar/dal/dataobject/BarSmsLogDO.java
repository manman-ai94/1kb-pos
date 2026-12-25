package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.1.0 Batch 1：门店短信发送记录（脱敏存储 phone_mask + phone_tail，支持按类型/后4位/状态分页检索）。
 */
@TableName("bar_sms_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarSmsLogDO extends BaseDO {

    public static final int STATUS_FAIL = 0;
    public static final int STATUS_MOCK = 1;
    public static final int STATUS_SENT = 2;

    @TableId
    private Long id;
    private String bizType;
    private String bizLabel;
    private String phoneMask;
    private String phoneTail;
    private String content;
    private Integer status;
    private String channel;
    private String errorMsg;
    private Long refId;
    private Long operatorId;
    private String dedupKey;
    private LocalDateTime sentAt;
}
