package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import jakarta.validation.constraints.*;
import lombok.Data;

/** 批量新增桌台：支持前缀(选填)+起止序号(或数量)+排除数字(如 4,7)+后缀(选填)+人数+低消(分) */
@Data
public class BarTableBatchReqVO {
    @NotNull(message = "区域不能为空")
    private Long areaId;
    @Size(max = 8, message = "前缀最多 8 个字符")
    private String prefix;
    @Size(max = 8, message = "后缀最多 8 个字符")
    private String suffix;
    @NotNull(message = "起始号不能为空")
    @Min(value = 0, message = "起始号不能是负数") @Max(value = 9999, message = "起始号太大")
    private Integer start;
    /** 1.1.2 #2a：起始序号前导 0 位数（如输入 01 则传 2，001 传 3；空或 <=1 不补零） */
    @Min(value = 0, message = "补零位数不能是负数") @Max(value = 6, message = "补零位数最多 6 位")
    private Integer padWidth;
    /** 1.0.12 新增#5c：终止号（与 count 二选一；传入 end 时按 start..end 区间生成并跳过 excludeDigits） */
    @Min(value = 0, message = "终止号不能是负数") @Max(value = 9999, message = "终止号太大")
    private Integer end;
    @Min(value = 1, message = "至少建 1 张") @Max(value = 100, message = "一次最多建 100 张")
    private Integer count;
    /** 1.0.12 新增#5c：不包含的数字，逗号隔开，如 "4,7"（序号包含这些数字串时跳过） */
    @Size(max = 64, message = "排除数字过长")
    private String excludeDigits;
    @NotNull(message = "座位数不能为空")
    @Min(value = 1, message = "座位数至少是 1") @Max(value = 99, message = "座位数最多 99")
    private Integer seats;
    /** 1.0.12 新增#5c：最低消费金额（单位：分，0 或空为无低消） */
    @Min(value = 0, message = "低消不能为负数") @Max(value = 100000000, message = "低消金额过大")
    private Integer minSpend;
    /** 1.5.0 #13 桌台满额起算营业计提业绩门槛（单位：分，0 或空为不限） */
    @Min(value = 0, message = "业绩起算金额不能为负数") @Max(value = 100000000, message = "业绩起算金额最多 1000000 元")
    private Integer perfThresholdFen;
    /** 1.5.0 #13 满额起算门槛是否作用于营销业绩（默认 true） */
    private Boolean perfThresholdMkt;
    /** 1.5.0 #13 满额起算门槛是否作用于点单业绩（默认 true） */
    private Boolean perfThresholdWaiter;
}
