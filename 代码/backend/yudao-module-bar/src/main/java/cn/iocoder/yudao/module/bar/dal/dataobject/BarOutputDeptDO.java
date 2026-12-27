package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.3.0 Slice 2：出品部门（单商品仅归属 1 个出品部门，供后续云打印机分单路由消费）。
 */
@TableName("bar_output_dept")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOutputDeptDO extends BaseDO {

    /** 启用 */
    public static final int STATUS_ENABLE = 0;
    /** 停用 */
    public static final int STATUS_DISABLE = 1;

    @TableId
    private Long id;
    /** 出品部门名称（同店未删不重名） */
    private String name;
    /** 排序（小的在前） */
    private Integer sort;
    /** 状态：0 启用 1 停用 */
    private Integer status;
}
