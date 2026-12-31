package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import lombok.Data;

@Data
public class BarCategoryRespVO {
    private Long id;
    private String name;
    private Integer sort;
    /** 1.1.2 #8：允许收银台销售 / 允许扫码点单销售 / 管理库存可见 */
    private Boolean allowSale;
    private Boolean allowQrOrder;
    private Boolean manageStockVisible;
    /** 1.5.0 #14：分类图标图片 URL */
    private String iconUrl;
    /** 1.5.0 #15：分类商品展示布局（1=小图 2=商品大图 3=两列图 4=无图） */
    private Integer displayMode;
    /** 这个分类下有多少款商品 */
    private Long productCount;
}
