package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bar_wine_recycle_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineRecycleLogDO extends BaseDO {
    public static final String ACT_SUBMIT = "SUBMIT";
    public static final String ACT_APPROVE = "APPROVE";
    public static final String ACT_UNAPPROVE = "UNAPPROVE";
    public static final String ACT_CANCEL = "CANCEL";
    public static final String ACT_STOCK_IN = "STOCK_IN";

    @TableId
    private Long id;
    private Long recycleId;
    private String action;
    private Long operatorId;
    private String operatorName;
    private String note;
    private LocalDateTime operatedAt;
}
