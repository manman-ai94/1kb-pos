package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bar_wine_recycle")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineRecycleDO extends BaseDO {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_APPROVED = 1;
    public static final int STATUS_CANCELED = 2;

    @TableId
    private Long id;
    private Long tableId;
    private String tableNo;
    private Long orderId;
    private Long staffId;
    private String staffName;
    private Integer status;
    private Integer totalCommFen;
    private String remark;
    private String requestId;
    private Long auditedBy;
    private LocalDateTime auditedAt;
}
