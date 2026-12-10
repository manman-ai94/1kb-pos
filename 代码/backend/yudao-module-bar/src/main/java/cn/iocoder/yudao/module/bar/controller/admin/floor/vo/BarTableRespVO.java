package cn.iocoder.yudao.module.bar.controller.admin.floor.vo;

import lombok.Data;

@Data
public class BarTableRespVO {
    private Long id;
    private Long areaId;
    private String no;
    private Integer seats;
    /** 6.2 默认低消，单位：分。0 是没有 */
    private Integer minSpend;
    private Integer status;
    private String qrToken;
    private Integer sort;
}
