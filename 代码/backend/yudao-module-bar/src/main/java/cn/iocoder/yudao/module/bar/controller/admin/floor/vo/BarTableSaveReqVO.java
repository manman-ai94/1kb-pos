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
    /** 1.5.0 #13 桌台满额起算营业计提业绩门槛（分，0=不限；范围 [0, 100_000_000]；不填：新增是 0，修改时不变） */
    @Min(value = 0, message = "业绩起算金额不能是负数") @Max(value = 100000000, message = "业绩起算金额最多 1000000 元")
    private Integer perfThresholdFen;
    /** 1.5.0 #13 满额起算门槛是否作用于营销业绩（不填：新增默认 true，修改时不变） */
    private Boolean perfThresholdMkt;
    /** 1.5.0 #13 满额起算门槛是否作用于点单业绩（不填：新增默认 true，修改时不变） */
    private Boolean perfThresholdWaiter;
    /** 排序，小的在前。不填：新增时排在这个区域最后，修改时不变 */
    private Integer sort;
}
