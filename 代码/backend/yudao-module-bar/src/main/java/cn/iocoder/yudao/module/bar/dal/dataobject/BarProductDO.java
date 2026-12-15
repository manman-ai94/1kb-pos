package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 商品（酒单上的一款酒或小食）。金额一律按"分"存整数。
 */
@TableName(value = "bar_product", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarProductDO extends BaseDO {

    /** 在售 */
    public static final int STATUS_ON_SALE = 0;
    /** 沽清：今天卖完了，客人看得到但点不了 */
    public static final int STATUS_SOLD_OUT = 1;
    /** 下架：客人看不到 */
    public static final int STATUS_OFF = 2;

    @TableId
    private Long id;
    /** 分类编号 */
    private Long categoryId;
    /** 名称 */
    private String name;
    /** 英文名，可不填 */
    private String enName;
    /** 图片地址，可不填 */
    private String picUrl;
    /** 售价，单位：分 */
    private Integer price;
    /** 进价，单位：分，可不填（以后做库存、毛利时用） */
    private Integer costPrice;
    /** 规格：冰量、基酒这类可选项 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<SpecGroup> specs;
    /** 口味的一句话，比如"清爽 · 微苦" */
    private String flavor;
    /** 口味圆点的颜色：1 绿 2 琥珀 3 红 4 蓝 5 紫，可不填 */
    private Integer tone;
    /** 酒感 1 到 5，可不填 */
    private Integer strength;
    /** 甜度 1 到 5，可不填 */
    private Integer sweetness;
    /** 清爽 1 到 5，可不填 */
    private Integer freshness;
    /** 是不是新品 */
    private Boolean isNew;
    /** 6.2 置顶到客人酒单（主理人推荐） */
    private Boolean featured;
    /** 0.6.7 是否可存酒：只是酒单上的一个标记，存酒流程不看它 */
    private Boolean canStore;
    /** 0.9.3 是否计提（参与营销业绩计提），默认是。结清那一刻抄进结清记录（BarSettleService），以后再改不动历史账 */
    private Boolean commissionable;
    /** 状态：0 在售 1 沽清 2 下架 */
    private Integer status;
    /** 排序，小的在前 */
    private Integer sort;

    /** 一组规格，比如"冰量" */
    @Data
    public static class SpecGroup {
        private String name;
        private List<SpecOption> options;
    }

    /** 规格里的一个选项，比如"少冰" */
    @Data
    public static class SpecOption {
        private String name;
        /** 选了它加多少钱，单位：分，不加价填 0 */
        private Integer priceDelta;
    }

}
