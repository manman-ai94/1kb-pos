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
    /** 1.5.0 #14：分类图标图片 URL（支持已挂靠图、站内相对路径或自有 HTTPS；传空串清空） */
    @Size(max = 512, message = "图标地址长度不能超过 512")
    private String iconUrl;
    /** 1.5.0 #14：新上传的分类图标照片编号（来自 POST /bar/product/photo-upload，保存时由后端挂靠） */
    private Long iconPhotoId;
    /** 1.5.0 #14：显式清空分类图标 */
    private Boolean clearIcon;
    /** 1.5.0 #15：分类商品展示布局（1=小图 2=商品大图 3=两列图 4=无图，默认 1） */
    private Integer displayMode;
}
