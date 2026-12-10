package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 存酒到期唤醒记录（0.6.0）：哪一天联系过哪位客人。规矩见 BarWineWakeService */
@TableName("bar_wine_remind_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineRemindLogDO extends BaseDO {

    public static final int CHANNEL_CALL = 1;
    public static final int CHANNEL_SMS = 2;
    public static final int CHANNEL_COPY = 3;

    @TableId
    private Long id;
    private String phone;
    private Integer channel;
    private Integer wineCount;
    private Long remindedBy;
    private LocalDateTime remindedAt;
}
