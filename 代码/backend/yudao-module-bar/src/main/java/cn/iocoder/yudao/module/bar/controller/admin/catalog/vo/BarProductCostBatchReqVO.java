package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 1.1.2 #12d / #13c：批量设置商品进价（单位：分，支持逐品分别填写或批量统一设价）。
 */
@Data
public class BarProductCostBatchReqVO {

    @Valid
    @NotEmpty(message = "请至少选择 1 款商品")
    @Size(max = 500, message = "单次最多批量设置 500 款商品")
    private List<CostItemVO> items;

    @Data
    public static class CostItemVO {
        @NotNull(message = "商品编号不能为空")
        private Long productId;

        @NotNull(message = "请填写进价")
        @Min(value = 0, message = "进价不能为负数")
        @Max(value = 100_000_000, message = "进价超出允许上限")
        private Integer costPriceFen;
    }
}
