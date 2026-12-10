package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 区域（大厅、吧台、露台……）
 */
@TableName("bar_area")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarAreaDO extends BaseDO {

    @TableId
    private Long id;
    /** 区域名 */
    private String name;
    /** 排序，小的在前 */
    private Integer sort;

}
