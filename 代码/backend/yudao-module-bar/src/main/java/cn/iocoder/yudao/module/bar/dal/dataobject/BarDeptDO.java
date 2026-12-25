package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.1.0 Batch 2：酒吧多级部门（最多 3 级，含订台开关与部门提成开关）。
 */
@TableName("bar_dept")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarDeptDO extends BaseDO {

    @TableId
    private Long id;
    private String name;
    /** 父部门ID（0=顶级，最大深度 3 级） */
    private Long parentId;
    private Integer sort;
    /** 支持订台（默认 true） */
    private Boolean canBook;
    /** 部门提成开关（默认 true；false 时该部门员工不出现在开台/改桌台/预订营销员候选列表） */
    private Boolean commissionEnabled;
    /** 是否门店默认兜底部门（总经办） */
    private Boolean isDefault;
}
