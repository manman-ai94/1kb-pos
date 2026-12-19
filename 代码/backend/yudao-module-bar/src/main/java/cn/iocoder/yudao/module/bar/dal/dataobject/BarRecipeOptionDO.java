package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 商品做法选项（1.0.5 Batch 3）：如「少冰」「老冰球」「+一份Shot（加价2000分）」。
 * 1A 老板拍板：加价做法留在做法表与下单快照中，绝不伪造“小料”商品污染商品库。
 */
@TableName("bar_recipe_option")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarRecipeOptionDO extends BaseDO {

    @TableId
    private Long id;
    /** 所属做法组 ID */
    private Long groupId;
    /** 做法名称 */
    private String name;
    /** 加价（分，>=0，0表示免费做法） */
    private Integer extraPrice;
    /** 是否默认选中（单选组至多 1 个默认） */
    private Boolean isDefault;
    /** 排序，小的在前 */
    private Integer sort;

}
