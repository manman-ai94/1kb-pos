package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 酒单分类（招牌、经典、威士忌……）。每家店各有各的。
 */
@TableName("bar_category")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCategoryDO extends BaseDO {

    /** 1.5.0 #15 分类商品展示布局：1=小图 2=商品大图 3=两列图 4=无图 */
    public static final int DISPLAY_SMALL = 1;
    public static final int DISPLAY_LARGE = 2;
    public static final int DISPLAY_TWO_COL = 3;
    public static final int DISPLAY_NO_IMG = 4;

    @TableId
    private Long id;
    /** 分类名 */
    private String name;
    /** 排序，小的在前 */
    private Integer sort;
    /** 1.1.2 #8：允许收银台销售（默认 true） */
    private Boolean allowSale;
    /** 1.1.2 #8：允许扫码点单销售（默认 true） */
    private Boolean allowQrOrder;
    /** 1.1.2 #8：管理库存可见（默认 true） */
    private Boolean manageStockVisible;
    /** 1.5.0 #14：分类图标图片 URL（严禁标 FieldStrategy.ALWAYS，避免 reorder 局部 updateById 误清空） */
    private String iconUrl;
    /** 1.5.0 #15：分类商品展示布局（1=小图 2=商品大图 3=两列图 4=无图） */
    private Integer displayMode;

}
