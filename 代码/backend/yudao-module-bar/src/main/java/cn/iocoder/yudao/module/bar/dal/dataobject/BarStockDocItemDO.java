package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_stock_doc_item")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockDocItemDO extends BaseDO {
    @TableId
    private Long id;
    private Long docId;
    private Long productId;
    private String productName;
    private Long skuId;
    private String unitName;
    private Integer unitRatio;
    private Long qty;
    private Long baseQty;
    private Long bookQty;
    private Long diffQty;
    private Integer unitPriceFen;
    private Long totalPriceFen;
    /** 1.1.0 Helium P2-15：CG 审核前平均成本快照（反审时精确还原 avg_cost_fen） */
    private Integer beforeAvgCostFen;
}
