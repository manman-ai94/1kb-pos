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

}
