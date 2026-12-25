package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.0.5 Batch 4B：店内商品套餐分组（1 固定商品组 / 2 换品组）。
 */
@TableName("bar_combo_group")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarComboGroupDO extends BaseDO {

    /** 固定商品组：组内每项按 qty 固定出品 */
    public static final int TYPE_FIXED = 1;
    /** 换品组：下单时任选，总杯数必须等于 pickQty */
    public static final int TYPE_SWAP = 2;
    /** 1.0.14 单选组（N 选 K 种）：每项有独立出品数量 qty>=1，下单按种类任选 pickQty 种 */
    public static final int TYPE_PICK = 3;

    @TableId
    private Long id;
    /** 所属套餐 bar_product.id (product_type=1) */
    private Long productId;
    /** 分组名称 */
    private String name;
    /** 1 固定商品组 2 换品组 */
    private Integer groupType;
    /** 换品组必选总杯数(>=1)；固定组固定填 0 */
    private Integer pickQty;
    /** 排序，小的在前 */
    private Integer sort;
}
