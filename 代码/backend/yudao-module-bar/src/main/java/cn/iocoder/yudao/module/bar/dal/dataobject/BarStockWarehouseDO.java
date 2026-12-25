package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_stock_warehouse")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockWarehouseDO extends BaseDO {
    @TableId
    private Long id;
    private String name;
    private Boolean isDefault;
    private Integer sort;
}
