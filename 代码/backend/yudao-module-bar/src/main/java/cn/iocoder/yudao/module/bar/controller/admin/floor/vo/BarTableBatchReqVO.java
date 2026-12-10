package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

/** 批量新增桌台：比如前缀 A、从 1 开始、建 6 张，得到 A1 到 A6 */
@Data
public class BarTableBatchReqVO {
    @NotNull(message = "区域不能为空")
    private Long areaId;
    @NotNull(message = "前缀不能为空")
    @Size(max = 8, message = "前缀最多 8 个字符")
    private String prefix;
    @NotNull(message = "起始号不能为空")
    @Min(value = 0, message = "起始号不能是负数") @Max(value = 9999, message = "起始号太大")
    private Integer start;
    @NotNull(message = "数量不能为空")
    @Min(value = 1, message = "至少建 1 张") @Max(value = 100, message = "一次最多建 100 张")
    private Integer count;
    @NotNull(message = "座位数不能为空")
    @Min(value = 1, message = "座位数至少是 1") @Max(value = 99, message = "座位数最多 99")
    private Integer seats;
}
