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
    /** 1.0.5 会员卡结账：0 全卡 1 仅本金 2 仅赠金 3 禁止使用 */
    private Integer memberPayPolicy;
    /** 1.0.5 允许销售 */
    private Boolean allowSale;
    /** 1.0.5 允许扫码点单 */
    private Boolean allowQrOrder;
    /** 1.0.5 出品档口：1 吧台 2 厨房/小吃 3 前厅/水吧 */
    private Integer stationId;
    private Boolean isNew;
    private Integer status;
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
        private Integer status;
        private Integer sort;
    }
}
