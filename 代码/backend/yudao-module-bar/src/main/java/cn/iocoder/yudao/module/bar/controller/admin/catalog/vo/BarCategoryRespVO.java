package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import lombok.Data;

@Data
public class BarCategoryRespVO {
    private Long id;
    private String name;
    private Integer sort;
    /** 这个分类下有多少款商品 */
    private Long productCount;
}
