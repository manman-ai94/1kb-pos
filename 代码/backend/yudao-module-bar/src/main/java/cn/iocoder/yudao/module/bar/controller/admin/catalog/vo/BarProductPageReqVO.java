package cn.iocoder.yudao.module.bar.controller.admin.catalog.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class BarProductPageReqVO extends PageParam {
    private Long categoryId;
    private Integer productType;
    private Integer status;
    private String name;
}
