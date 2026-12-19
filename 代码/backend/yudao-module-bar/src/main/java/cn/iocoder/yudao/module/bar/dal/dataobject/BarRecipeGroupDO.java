package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 商品做法组（1.0.5 Batch 3）：如「冰度」「甜度」「加料 / 升级基酒」。
 */
@TableName("bar_recipe_group")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarRecipeGroupDO extends BaseDO {

    @TableId
    private Long id;
    /** 做法组名称 */
    private String name;
    /** 是否必选（默认 false） */
    private Boolean required;
    /** 是否支持多选（默认 false） */
    private Boolean multiSelect;
    /** 排序，小的在前 */
    private Integer sort;

}
