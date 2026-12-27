package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;

import java.util.List;

@Data
public class BarProductSaveReqVO {
    private Long id;
    @NotNull(message = "分类不能为空")
    private Long categoryId;
    /** 1.0.5 商品类型：0 单品 1 店内套餐（默认 0） */
    @Min(0) @Max(1)
    private Integer productType;
    @NotBlank(message = "名称不能为空")
    @Size(max = 64, message = "名称最多 64 个字")
    private String name;
    /** 1.0.5 商品单位（默认同默认规格名） */
    @Size(max = 32, message = "单位最多 32 个字")
    private String unitName;
    /** 1.0.10 起点数（NULL 或 <=1 表示不限制；2~99 限制正常点单最低份数） */
    @Min(value = 1, message = "起点数至少为 1")
    @Max(value = 99, message = "起点数最多 99")
    private Integer minQty;
    /** 修改时显式清空起点数（恢复不限制） */
    private Boolean clearMinQty;
    @Size(max = 64, message = "英文名最多 64 个字符")
    private String enName;
    @Size(max = 512, message = "图片地址太长")
    private String picUrl;
    /** 1.0.5 多图 URL 列表（最多 6 张，首图自动同步至 picUrl） */
    @Size(max = 6, message = "最多上传 6 张商品图片")
    private List<@Size(max = 512) String> picUrls;
    /** 1.0.5 新上传的 bar_photo 编号（保存时由后端统一 attach 挂靠防图床滥用） */
    @Size(max = 6, message = "最多绑定 6 张新图片")
    private List<Long> photoIds;
    /** 售价，单位：分（传了 skus 时自动由默认 SKU 售价同步） */
    @NotNull(message = "价格不能为空")
    @Min(value = 0, message = "价格不能是负数")
    @Max(value = 10_000_000, message = "价格不能超过 10 万元")
    private Integer price;
    /** 进价，单位：分，可不填 */
    @Min(value = 0, message = "进价不能是负数")
    @Max(value = 10_000_000, message = "进价不能超过 10 万元")
    private Integer costPrice;
    /** 1.0.5 多规格 SKU 列表（不传则自动维护 1 条默认“份”SKU，完全兼容老端） */
    @Valid
    @Size(max = 20, message = "单个商品最多 20 个规格")
    private List<SkuSaveVO> skus;
    private List<BarProductDO.SpecGroup> specs;
    @Size(max = 64, message = "口味最多 64 个字")
    private String flavor;
    /** 1.0.5 商品简介（体现在点单页） */
    @Size(max = 255, message = "简介最多 255 个字")
    private String intro;
    @Min(1) @Max(5)
    private Integer tone;
    @Min(1) @Max(5)
    private Integer strength;
    @Min(1) @Max(5)
    private Integer sweetness;
    @Min(1) @Max(5)
    private Integer freshness;
    private Boolean isNew = false;
    /** 0.6.7 是否可存酒（向后兼容：与 storagePolicy > 0 双向同步） */
    private Boolean canStore;
    /** 1.0.5 存酒类型：0 不可存（默认） 1 仅整支 2 全部 */
    @Min(0) @Max(2)
    private Integer storagePolicy;
    /** 1.0.5 单品存酒天数覆盖（1~3650，传 null 或 clearStorageDays=true 表示跟随门店默认） */
    @Min(value = 1, message = "存放期至少 1 天")
    @Max(value = 3650, message = "存放期最多 3650 天")
    private Integer storageDays;
    /** 修改时显式清空单品存酒天数（恢复跟随门店默认） */
    private Boolean clearStorageDays;
    /** 0.9.3 是否计提（向后兼容：与 countMktPerf 双向同步） */
    private Boolean commissionable;
    /** 1.0.5 计入点单业绩（新增默认 true） */
    private Boolean countOrderPerf;
    /** 1.0.5 计入营销业绩（新增默认 true） */
    private Boolean countMktPerf;
    /** 1.0.5 计入低消（新增默认 true） */
    private Boolean countMinSpend;
    /** 1.0.5 管理库存可见（预留字段，默认 true） */
    private Boolean trackInventory;
    /** 1.1.0 Batch 3：是否管库存（null=新建按分类自动判定，修改不改动） */
    private Boolean manageStock;
    /** 1.1.0 Batch 3：库存预警阈值（基准单位，可空） */
    @Min(value = 0, message = "预警阈值不能为负")
    @Max(value = 1000000, message = "预警阈值过大")
    private Integer stockWarnQty;
    /** 修改时显式清空预警阈值 */
    private Boolean clearStockWarnQty;
    /** 1.1.0 Batch 3：单瓶回收提成（分） */
    @Min(value = 0, message = "回收提成不能为负")
    @Max(value = 1000000, message = "回收提成过高")
    private Integer recycleCommFen;
    /** 1.1.2 #11：商品默认供应商 ID */
    private Long supplierId;
    /** 修改时显式清空默认供应商 */
    private Boolean clearSupplierId;
    /** 1.0.5 会员卡结账限制：0 所有卡 1 仅本金 2 仅赠金 3 禁止使用 */
    @Min(0) @Max(3)
    private Integer memberPayPolicy;
    /** 1.0.5 允许销售（新增默认 true） */
    private Boolean allowSale;
    /** 1.0.5 允许扫码点单（新增默认 true） */
    private Boolean allowQrOrder;
    /** 1.0.5 出品档口：1 吧台（默认） 2 厨房/小吃 3 前厅/水吧 */
    @Min(1) @Max(3)
    private Integer stationId;
    /** 1.3.0 Slice 2：出品部门 ID（单商品仅归属 1 个出品部门） */
    private Long outputDeptId;
    /** 修改时显式清空出品部门归属 */
    private Boolean clearOutputDeptId;
    @Min(value = 0, message = "状态不对") @Max(value = 2, message = "状态不对")
    private Integer status = 0;
    private Integer sort = 0;
    /** 1.0.5 Batch 3：关联的做法组 ID 列表（null=不修改原关联，空列表=清空关联） */
    private List<Long> recipeGroupIds;
    /** 1.0.5 Batch 4B：店内套餐分组（productType=1 时必填，含固定商品组与换品组） */
    private List<cn.iocoder.yudao.module.bar.service.BarComboService.ComboGroupSaveReq> comboGroups;
    /** 1.0.5 Batch 4A（5A）：商品级服务员提成（null=不修改；0=跟随全店无单设；1=固定分/份；2=按实收比例万分之几；仅店主可改） */
    @Min(0) @Max(2)
    private Integer commissionMode;
    /** 固定提成金额（分/份，commissionMode=1 时生效） */
    @Min(0) @Max(1_000_000)
    private Integer commissionAmount;
    /** 比例提成万分之几（0~5000 步长 50，commissionMode=2 时生效） */
    @Min(0) @Max(5000)
    private Integer commissionRateBp;
    /** 1.1.2 #9/#10：是否促销品 */
    private Boolean isPromoItem;
    /** 1.1.2 #9/#10：可选促销员 userId 列表（null=修改时不改动，空数组=清空） */
    @Size(max = 200, message = "促销员最多选择 200 人")
    private List<Long> promoStaffIds;
    /** 1.1.2 #10c：促销提成模式：0 不计 / 1 固定额 / 2 比例 / 3 固定额+比例 */
    @Min(0) @Max(3)
    private Integer promoCommMode;
    /** 1.1.2 #10c：每份固定促销提成（分） */
    @Min(0) @Max(1_000_000)
    private Integer promoCommAmount;
    /** 1.1.2 #10c：促销提成比例（万分之几，0..5000） */
    @Min(0) @Max(5000)
    private Integer promoCommRateBp;

    @Data
    public static class SkuSaveVO {
        /** 已有 SKU 编号（新增规格时为空） */
        private Long id;
        @NotBlank(message = "规格名称不能为空")
        @Size(max = 32, message = "规格名称最多 32 个字")
        private String name;
        @Size(max = 32, message = "单位最多 32 个字")
        private String unitName;
        @NotNull(message = "规格售价不能为空")
        @Min(value = 0, message = "售价不能是负数")
        @Max(value = 10_000_000, message = "售价不能超过 10 万元")
        private Integer price;
        @Min(value = 0, message = "会员价不能是负数")
        @Max(value = 10_000_000, message = "会员价不能超过 10 万元")
        private Integer memberPrice;
        @Size(max = 64, message = "条码最多 64 位")
        private String barcode;
        private Boolean isWholeBottle;
        private Boolean isDefault;
        /** 1.0.9 #3：点单是否可见可卖（默认 true；仅默认单位可取消勾选以作纯库存/存酒/赠送单位） */
        private Boolean sellable;
        /** 1.0.9 #3（1A）：相对默认单位的换算数量（正整数 1~9999，默认单位恒为 1） */
        @Min(value = 1, message = "换算数量须为 1~9999 的正整数")
        @Max(value = 9999, message = "换算数量须为 1~9999 的正整数")
        private Integer unitRatio;
        @Min(0) @Max(2)
        private Integer status;
        private Integer sort;
    }
}
