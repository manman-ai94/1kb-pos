package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 1.1.2 #10a-c：批量设置促销品、批量选择促销员、批量设置促销提成额/提成比例。
 */
@Data
public class BarProductPromoBatchReqVO {

    @NotEmpty(message = "请至少选择 1 款商品")
    @Size(max = 500, message = "单次批量设置最多 500 款商品")
    private List<Long> productIds;

    /** null = 不改；true = 设为促销品；false = 取消促销品 */
    private Boolean isPromoItem;

    /** null = 不改；非空或空数组 = 覆盖绑定促销员 userId 列表 */
    @Size(max = 200, message = "促销员最多选择 200 人")
    private List<Long> promoStaffIds;

    /** null = 不改；0 不计 / 1 固定额 / 2 比例 / 3 固定额+比例 */
    @Min(0) @Max(3)
    private Integer promoCommMode;

    /** 每份固定促销提成（分） */
    @Min(0) @Max(1_000_000)
    private Integer promoCommAmount;

    /** 促销提成比例（万分之几，0..5000） */
    @Min(0) @Max(5000)
    private Integer promoCommRateBp;

}
