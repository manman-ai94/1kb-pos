package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class BarProductRespVO {
    private Long id;
    private Long categoryId;
    /** 1.0.5 商品类型：0 单品 1 店内套餐 */
    private Integer productType;
    private String name;
    /** 1.0.5 商品单位 */
    private String unitName;
    /** 1.0.10 起点数（NULL 或 <=1 表示不限制） */
    private Integer minQty;
    private String enName;
    private String picUrl;
    /** 1.0.5 多图数组 */
    private List<String> picUrls;
    /** 售价，单位：分 */
    private Integer price;
    /** 进价，单位：分 */
    private Integer costPrice;
    /** 1.0.5 多规格 SKU 列表 */
    private List<SkuRespVO> skus;
    /** 1.0.5 Batch 3：商品关联的做法组及组内做法 */
    private List<cn.iocoder.yudao.module.bar.service.BarRecipeService.RecipeGroupVO> recipeGroups;
    /** 1.0.5 Batch 3：商品关联的做法组 ID 列表 */
    private List<Long> recipeGroupIds;
    /** 1.0.5 Batch 4B：店内套餐分组明细、6A 限卡预警与实时可用态（仅 productType=1 填充） */
    private List<cn.iocoder.yudao.module.bar.service.BarComboService.ComboGroupResp> comboGroups;
    private List<String> comboWarnings;
    private Boolean comboAvailable;
    private Boolean comboDefaultSoldOut;
    private String comboUnavailableReason;
    private List<BarProductDO.SpecGroup> specs;
    private String flavor;
    /** 1.0.5 商品简介 */
    private String intro;
    private Integer tone;
    private Integer strength;
    private Integer sweetness;
    private Integer freshness;
    /** 6.2 置顶到客人酒单 */
    private Boolean featured;
    /** 0.6.7 是否可存酒（向后兼容） */
    private Boolean canStore;
    /** 1.0.5 存酒类型：0 不可存 1 仅整支 2 全部 */
    private Integer storagePolicy;
    /** 1.0.5 单品存酒天数覆盖（NULL = 跟随门店默认） */
    private Integer storageDays;
    /** 0.9.3 是否计提（参与营销业绩计提） */
    private Boolean commissionable;
    /** 1.0.5 计入点单业绩 */
    private Boolean countOrderPerf;
    /** 1.0.5 计入营销业绩 */
    private Boolean countMktPerf;
    /** 1.0.5 计入低消 */
    private Boolean countMinSpend;
    /** 1.0.5 管理库存可见（预留） */
    private Boolean trackInventory;
    /** 1.1.0 Batch 3：是否管库存 / 预警阈值 / 单瓶回收提成(分) */
    private Boolean manageStock;
    private Integer stockWarnQty;
    private Integer recycleCommFen;
    /** 1.1.2 #11：默认供应商 ID 与名称 */
    private Long supplierId;
    private String supplierName;
    /** 1.0.5 会员卡结账：0 全卡 1 仅本金 2 仅赠金 3 禁止使用 */
    private Integer memberPayPolicy;
    /** 1.0.5 Batch 4A（5A）：当前生效提成规则里本商品的服务员提成（0=跟随全店 1=固定分/份 2=按比例万分之几） */
    private Integer commissionMode;
    private Integer commissionAmount;
    private Integer commissionRateBp;
    /** 1.0.5 允许销售 */
    private Boolean allowSale;
    /** 1.0.5 允许扫码点单 */
    private Boolean allowQrOrder;
    /** 1.0.5 出品档口：1 吧台 2 厨房/小吃 3 前厅/水吧 */
    private Integer stationId;
    /** 1.3.0 Slice 2：出品部门 ID 与名称 */
    private Long outputDeptId;
    private String outputDeptName;
    /** 1.1.2 #9/#10：促销品与促销员提成配置 */
    private Boolean isPromoItem;
    private List<Long> promoStaffIds;
    private Integer promoCommMode;
    private Integer promoCommAmount;
    private Integer promoCommRateBp;
    private Boolean isNew;
    private Integer status;
    /** 1.0.5 Batch 2：汇总估清模式（0 正常 1 手动估清 2 数量估清） */
    private Integer soldOutMode;
    /** 1.0.5 Batch 2：数量估清剩余份数（单规格直出，多规格展示默认规格余量） */
    private Integer remainQty;
    /** 1.0.5 Batch 2：售罄原因（null / MANUAL / QTY_ZERO / WINDOW） */
    private String soldOutReason;
    /** 1.0.5 Batch 2：时段品人话回显（如 "每天 21:00–02:00 可售"） */
    private String windowText;
    private Integer sort;
    private LocalDateTime createTime;

    @Data
    public static class SkuRespVO {
        private Long id;
        private Long productId;
        private String name;
        private String unitName;
        private Integer price;
        private Integer memberPrice;
        private String barcode;
        private Boolean isWholeBottle;
        private Boolean isDefault;
        /** 1.0.9 #3：点单是否可见可卖（false 时仅存酒/赠送可选） */
        private Boolean sellable;
        /** 1.0.9 #3（1A）：与默认单位换算数量（默认单位恒为 1） */
        private Integer unitRatio;
        private Integer status;
        private Integer sort;
        /** 1.0.5 Batch 2：当日有效估清模式（0 正常 1 手动估清 2 数量估清） */
        private Integer soldOutMode;
        /** 1.0.5 Batch 2：数量估清剩余份数 */
        private Integer remainQty;
        /** 1.0.5 Batch 2：数量估清初始份数 */
        private Integer initQty;
        /** 1.0.5 Batch 2：时段品模式（0 关闭 1 仅所设时段可售） */
        private Integer windowMode;
        /** 1.0.5 Batch 2：可售时段列表 */
        private List<cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO.TimeWindow> windows;
        /** 1.0.5 Batch 2：时段品人话回显 */
        private String windowText;
        /** 1.0.5 Batch 2：当前时刻是否处于估清不可售态 */
        private Boolean effectiveSoldOut;
        /** 1.0.5 Batch 2：售罄原因（null / MANUAL / QTY_ZERO / WINDOW） */
        private String soldOutReason;
    }
}
