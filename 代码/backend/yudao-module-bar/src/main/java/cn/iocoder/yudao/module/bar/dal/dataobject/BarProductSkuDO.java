package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 商品多规格 SKU（1.0.5 Batch 1）：
 * 承载份/支/打/件等不同计价容器规格的独立售价、会员价、是否整支（供仅整支存酒判断）、默认勾选与可选条码。
 * 金额一律按“分”存整数。
 */
@TableName("bar_product_sku")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarProductSkuDO extends BaseDO {

    public static final int STATUS_ON_SALE = 0;
    public static final int STATUS_SOLD_OUT = 1;
    public static final int STATUS_OFF = 2;

    @TableId
    private Long id;
    /** 所属商品 ID */
    private Long productId;
    /** 规格名称（默认“份”，可选/可填：支、打、件等） */
    private String name;
    /** 单位（空则同 name） */
    private String unitName;
    /** 售价（分） */
    private Integer price;
    /** 会员价（分，可空；结账绑卡时在 Batch 4 参与试算） */
    private Integer memberPrice;
    /** 条码（可空，本期绝不自动生成假码） */
    private String barcode;
    /** 是否整支（供存酒类型=仅整支时准确判断，不靠字面匹配） */
    private Boolean isWholeBottle;
    /** 是否默认选中规格（每个商品恰好 1 条为 true，默认关联库存单位与存酒单位） */
    private Boolean isDefault;
    /** 1.0.9 #3：点单是否可见可卖（默认 true；false 时点单隐藏，但存酒与赠送仍可选） */
    private Boolean sellable;
    /** 1.0.9 #3（1A）：与默认规格的换算数量关系（正整数 >= 1，默认规格固定为 1，如 1 打 = 12 支、1 件 = 24 支） */
    private Integer unitRatio;
    /** 状态：0 在售 1 沽清 2 下架 */
    private Integer status;
    /** 排序，小的在前 */
    private Integer sort;

}
