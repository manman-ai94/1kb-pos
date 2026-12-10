package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BarAreaSaveReqVO {
    private Long id;
    @NotBlank(message = "区域名不能为空")
    @Size(max = 32, message = "区域名最多 32 个字")
    private String name;
    private Integer sort = 0;
}
