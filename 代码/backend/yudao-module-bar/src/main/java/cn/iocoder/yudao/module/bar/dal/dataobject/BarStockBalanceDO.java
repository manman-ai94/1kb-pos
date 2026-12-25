package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_stock_balance")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockBalanceDO extends BaseDO {
    @TableId
    private Long id;
    private Long warehouseId;
    private Long productId;
    /** 有符号库存余额（基准单位，允许负数） */
    private Long qty;
    /** 移动加权平均成本（分/基准单位） */
    private Integer avgCostFen;
}
