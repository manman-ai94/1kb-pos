package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_wine_recycle_item")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineRecycleItemDO extends BaseDO {
    @TableId
    private Long id;
    private Long recycleId;
    private Long productId;
    private String productName;
    private Integer qty;
    private Integer commUnitFen;
    private Integer commTotalFen;
    /** 已生成 HS 回收入库单 ID（加锁防手动与日结双重入库） */
    private Long inDocId;
}
