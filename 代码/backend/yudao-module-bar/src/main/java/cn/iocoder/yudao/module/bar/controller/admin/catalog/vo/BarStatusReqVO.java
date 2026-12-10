package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 只改状态用：商品的在售、沽清、下架，桌台的启用、停用 */
@Data
public class BarStatusReqVO {
    @NotNull(message = "编号不能为空")
    private Long id;
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态不对") @Max(value = 2, message = "状态不对")
    private Integer status;
}
