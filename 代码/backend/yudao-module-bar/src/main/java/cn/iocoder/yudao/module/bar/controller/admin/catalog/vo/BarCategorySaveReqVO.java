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
    private Integer sort;
    /** 1.1.2 #8：允许收银台销售（默认 true） */
    private Boolean allowSale;
    /** 1.1.2 #8：允许扫码点单销售（默认 true） */
    private Boolean allowQrOrder;
    /** 1.1.2 #8：管理库存可见（默认 true） */
    private Boolean manageStockVisible;
}
