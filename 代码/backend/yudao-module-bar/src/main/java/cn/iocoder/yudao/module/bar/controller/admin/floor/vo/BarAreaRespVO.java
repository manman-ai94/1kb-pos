package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import lombok.Data;

@Data
public class BarAreaRespVO {
    private Long id;
    private String name;
    private Integer sort;
    /** 这个区域有多少张桌台 */
    private Long tableCount;
}
