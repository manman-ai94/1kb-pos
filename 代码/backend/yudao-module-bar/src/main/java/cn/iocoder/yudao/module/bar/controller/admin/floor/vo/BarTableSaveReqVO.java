package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class BarTableSaveReqVO {
    private Long id;
    @NotNull(message = "区域不能为空")
    private Long areaId;
    @NotBlank(message = "桌号不能为空")
    @Size(max = 16, message = "桌号最多 16 个字符")
    private String no;
    @NotNull(message = "座位数不能为空")
    @Min(value = 1, message = "座位数至少是 1") @Max(value = 99, message = "座位数最多 99")
    private Integer seats;
    @Min(value = 0, message = "状态不对") @Max(value = 1, message = "状态不对")
    private Integer status = 0;
    /** 6.2 默认低消，单位：分。0 是没有；不填：新增是 0，修改时不变 */
    @Min(value = 0, message = "低消不能是负数") @Max(value = 10000000, message = "低消最多 100000 元")
    private Integer minSpend;
    /** 排序，小的在前。不填：新增时排在这个区域最后，修改时不变 */
    private Integer sort;
}
