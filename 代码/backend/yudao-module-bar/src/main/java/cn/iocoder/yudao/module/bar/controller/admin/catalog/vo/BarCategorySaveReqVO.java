package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BarCategorySaveReqVO {
    private Long id;
    @NotBlank(message = "分类名不能为空")
    @Size(max = 32, message = "分类名最多 32 个字")
    private String name;
    private Integer sort = 0;
}
