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
    /** 这个分类下有多少款商品 */
    private Long productCount;
}
