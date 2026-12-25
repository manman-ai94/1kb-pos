package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.0.5 Batch 4B：店内商品套餐组件。
 */
@TableName("bar_combo_item")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarComboItemDO extends BaseDO {

    @TableId
    private Long id;
    /** 冗余所属套餐 bar_product.id，便于单品下架/改限卡零 JOIN 反查 */
    private Long comboProductId;
    /** 所属分组 bar_combo_group.id */
    private Long groupId;
    /** 组件单品 bar_product.id（严禁套娃 product_type=1） */
    private Long productId;
    /** 组件 SKU bar_product_sku.id（必须归属 productId） */
    private Long skuId;
    /** 固定组=固定份数(>=1)；换品组=默认选数(>=0，组内合计等于 pickQty)；单选组=该品出品数量(>=1) */
    private Integer qty;
    /** 1.0.14 单选组(group_type=3)是否默认选中；固定组与换品组固定为 false */
    private Boolean isDefault;
    /** 组内排序，小的在前 */
    private Integer sort;
}
