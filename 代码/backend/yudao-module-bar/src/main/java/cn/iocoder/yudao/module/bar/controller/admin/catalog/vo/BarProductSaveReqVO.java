package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import jakarta.validation.constraints.*;
import lombok.Data;

import java.util.List;

@Data
public class BarProductSaveReqVO {
    private Long id;
    @NotNull(message = "分类不能为空")
    private Long categoryId;
    @NotBlank(message = "名称不能为空")
    @Size(max = 64, message = "名称最多 64 个字")
    private String name;
    @Size(max = 64, message = "英文名最多 64 个字符")
    private String enName;
    @Size(max = 512, message = "图片地址太长")
    private String picUrl;
    /** 售价，单位：分 */
    @NotNull(message = "价格不能为空")
    @Min(value = 0, message = "价格不能是负数")
    @Max(value = 10_000_000, message = "价格不能超过 10 万元")
    private Integer price;
    /** 进价，单位：分，可不填 */
    @Min(value = 0, message = "进价不能是负数")
    @Max(value = 10_000_000, message = "进价不能超过 10 万元")
    private Integer costPrice;
    private List<BarProductDO.SpecGroup> specs;
    @Size(max = 64, message = "口味最多 64 个字")
    private String flavor;
    @Min(1) @Max(5)
    private Integer tone;
    @Min(1) @Max(5)
    private Integer strength;
    @Min(1) @Max(5)
    private Integer sweetness;
    @Min(1) @Max(5)
    private Integer freshness;
    private Boolean isNew = false;
    /** 0.6.7 是否可存酒（只是标记）。可不传：新增不传当 false，修改不传就不改 */
    private Boolean canStore;
    /** 0.9.3 是否计提。可不传：新增不传当 true（计提），修改不传就不改 */
    private Boolean commissionable;
    @Min(value = 0, message = "状态不对") @Max(value = 2, message = "状态不对")
    private Integer status = 0;
    private Integer sort = 0;
}
