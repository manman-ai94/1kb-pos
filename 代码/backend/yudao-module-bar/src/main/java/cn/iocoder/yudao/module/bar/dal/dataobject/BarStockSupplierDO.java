package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_stock_supplier")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockSupplierDO extends BaseDO {
    @TableId
    private Long id;
    private String name;
    private String contact;
    private String phone;
    private String remark;
    private Integer sort;
}
