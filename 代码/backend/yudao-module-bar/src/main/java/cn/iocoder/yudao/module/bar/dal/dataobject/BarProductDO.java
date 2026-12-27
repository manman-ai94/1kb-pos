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

    /** 商品类型：0 单品 1 店内套餐 */
    public static final int TYPE_SINGLE = 0;
    public static final int TYPE_COMBO = 1;

    /** 出品档口：1 吧台（默认） 2 厨房/小吃 3 前厅/水吧 */
    public static final int STATION_BAR = 1;
    public static final int STATION_KITCHEN = 2;
    public static final int STATION_FRONT = 3;

    /** 存酒类型：0 不可存（默认） 1 仅整支 2 全部 */
    public static final int STORAGE_NONE = 0;
    public static final int STORAGE_WHOLE_ONLY = 1;
    public static final int STORAGE_ALL = 2;

    /** 会员卡结账限制：0 所有卡（默认） 1 仅本金 2 仅赠金 3 禁止使用 */
    public static final int MEMBER_PAY_ALL = 0;
    public static final int MEMBER_PAY_PRINCIPAL_ONLY = 1;
    public static final int MEMBER_PAY_GIFT_ONLY = 2;
    public static final int MEMBER_PAY_FORBIDDEN = 3;

    @TableId
    private Long id;
    /** 分类编号 */
    private Long categoryId;
    /** 1.0.5 商品类型：0 单品 1 店内套餐 */
    private Integer productType;
    /** 名称 */
    private String name;
    /** 1.0.5 商品单位（默认同默认规格名） */
    private String unitName;
    /** 1.0.10 起点数（NULL 或 <=1 表示不限制起点数；仅正常点单校验，赠酒/券/套餐子项跳过） */
    private Integer minQty;
    /** 英文名，可不填 */
    private String enName;
    /** 图片地址，可不填（首图） */
    private String picUrl;
    /** 1.0.5 多图数组 JSON（首图同步写 picUrl 兼容老端） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> picUrls;
    /** 售价，单位：分（默认 SKU 售价镜像，兼容老端） */
    private Integer price;
    /** 进价，单位：分，可不填（以后做库存、毛利时用） */
    private Integer costPrice;
    /** 规格：冰量、基酒这类可选项（向后兼容旧数据） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<SpecGroup> specs;
    /** 口味的一句话，比如"清爽 · 微苦" */
    private String flavor;
    /** 1.0.5 商品简介（体现在点单页） */
    private String intro;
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
    /** 0.6.7 是否可存酒（向后兼容：与 storagePolicy > 0 双向同步） */
    private Boolean canStore;
    /** 1.0.5 存酒类型：0 不可存（默认） 1 仅整支 2 全部 */
    private Integer storagePolicy;
    /** 1.0.5 单品存酒天数覆盖（NULL = 跟随门店默认天数） */
    private Integer storageDays;
    /** 0.9.3 是否计提（参与营销业绩计提，与 countMktPerf 双向同步） */
    private Boolean commissionable;
    /** 1.0.5 计入点单业绩（默认 true） */
    private Boolean countOrderPerf;
    /** 1.0.5 计入营销业绩（默认 true） */
    private Boolean countMktPerf;
    /** 1.0.5 计入低消（默认 true） */
    private Boolean countMinSpend;
    /** 1.0.5 管理库存可见（预留字段，默认 true，P0 UI 隐藏） */
    private Boolean trackInventory;
    /** 1.1.0 Batch 3：是否管库存（1=是 0=否；0时库存/出入库/盘点不可见） */
    private Boolean manageStock;
    /** 1.1.0 Batch 3：库存预警阈值（基准单位，空=不预警） */
    private Integer stockWarnQty;
    /** 1.1.0 Batch 3：单瓶回收酒水默认提成（分） */
    private Integer recycleCommFen;
    /** 1.1.2 #11：商品默认供应商 ID（可空，仅 manageStock=true 时有意义） */
    private Long supplierId;
    /** 1.0.5 会员卡结账限制：0 所有卡 1 仅本金 2 仅赠金 3 禁止使用 */
    private Integer memberPayPolicy;
    /** 状态：0 在售 1 沽清 2 下架 */
    private Integer status;
    /** 1.0.5 允许销售（默认 true） */
    private Boolean allowSale;
    /** 1.0.5 允许扫码点单（默认 true） */
    private Boolean allowQrOrder;
    /** 排序，小的在前 */
    private Integer sort;
    /** 1.0.5 出品部门/档口：1 吧台（默认） 2 厨房/小吃 3 前厅/水吧 */
    private Integer stationId;
    /** 1.3.0 Slice 2：出品部门 ID（单商品仅归属 1 个出品部门，可空） */
    private Long outputDeptId;
    /** 1.1.2 #9/#10：是否促销品（1=是 0=否） */
    private Boolean isPromoItem;
    /** 1.1.2 #9/#10：该促销品可选促销员 userId 数组 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> promoStaffIds;
    /** 1.1.2 #10c：促销提成模式：0 不计 / 1 固定额 / 2 比例 / 3 固定额+比例 */
    private Integer promoCommMode;
    /** 1.1.2 #10c：每份固定促销提成（分） */
    private Integer promoCommAmount;
    /** 1.1.2 #10c：促销提成比例（万分之几，0..5000） */
    private Integer promoCommRateBp;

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
