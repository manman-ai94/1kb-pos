package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class BarProductRespVO {
    private Long id;
    private Long categoryId;
    private String name;
    private String enName;
    private String picUrl;
    /** 售价，单位：分 */
    private Integer price;
    /** 进价，单位：分 */
    private Integer costPrice;
    private List<BarProductDO.SpecGroup> specs;
    private String flavor;
    private Integer tone;
    private Integer strength;
    private Integer sweetness;
    private Integer freshness;
    /** 6.2 置顶到客人酒单 */
    private Boolean featured;
    /** 0.6.7 是否可存酒（只是标记） */
    private Boolean canStore;
    /** 0.9.3 是否计提（参与营销业绩计提） */
    private Boolean commissionable;
    private Boolean isNew;
    private Integer status;
    private Integer sort;
    private LocalDateTime createTime;
}
