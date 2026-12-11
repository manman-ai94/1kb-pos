package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/** 开台例送规则（0.6.7）：一家店一条。规矩见 BarOpenGiftService */
@TableName(value = "bar_open_gift_rule", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOpenGiftRuleDO extends BaseDO {

    @TableId
    private Long id;
    /** 开没开 */
    private Boolean enabled;
    /** 送哪款酒。关着的时候可以是空（改的时候空也要写进去，所以是"总是写"） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long productId;
    /** 送几份 */
    private Integer quantity;
    /** 只在这些区域的桌送；空数组是全店 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> areaIds;

}
