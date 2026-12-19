package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.util.List;

/**
 * 1.0.5 Batch 1：商品精简批量调整请求（仅覆盖传入的非空字段，绝不误清未修改项）。
 */
@Data
public class BarProductBatchReqVO {

    @NotEmpty(message = "请先选择要调整的商品")
    @Size(max = 200, message = "单次最多批量调整 200 款商品")
    private List<@NotNull Long> productIds;

    /** 改分类 */
    private Long categoryId;
    /** 改在售/下架：仅允许 0 在售 或 2 下架 */
    @Min(0) @Max(2)
    private Integer status;
    /** 改出品档口：1 吧台 2 厨房/小吃 3 前厅/水吧 */
    @Min(1) @Max(3)
    private Integer stationId;
    /** 改存酒类型：0 不可存 1 仅整支 2 全部（同步 canStore） */
    @Min(0) @Max(2)
    private Integer storagePolicy;
    /** 改单品存酒天数（1~3650） */
    @Min(1) @Max(3650)
    private Integer storageDays;
    /** true 时清空单品存酒天数覆盖（恢复跟随门店默认） */
    private Boolean clearStorageDays;
    /** 允许销售 */
    private Boolean allowSale;
    /** 允许扫码点单 */
    private Boolean allowQrOrder;
    /** 计入点单业绩 */
    private Boolean countOrderPerf;
    /** 计入营销业绩（同步 commissionable） */
    private Boolean countMktPerf;
    /** 计入低消 */
    private Boolean countMinSpend;
    /** 会员卡结账限制：0 所有卡 1 仅本金 2 仅赠金 3 禁止使用 */
    @Min(0) @Max(3)
    private Integer memberPayPolicy;
    /** 1.0.5 Batch 4A（5A）：批量设置服务员提成（0 跟随全店 / 1 固定分 / 2 按比例万分之几；仅店主可改） */
    @Min(0) @Max(2)
    private Integer commissionMode;
    @Min(0) @Max(1_000_000)
    private Integer commissionAmount;
    @Min(0) @Max(5000)
    private Integer commissionRateBp;

}
