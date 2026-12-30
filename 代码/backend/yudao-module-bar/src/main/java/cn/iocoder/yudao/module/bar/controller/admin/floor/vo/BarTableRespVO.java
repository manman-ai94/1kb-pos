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
    /** 1.5.0 #13 桌台满额起算营业计提业绩门槛（分，0=不限）与双维度开关 */
    private Integer perfThresholdFen;
    private Boolean perfThresholdMkt;
    private Boolean perfThresholdWaiter;
    private Integer status;
    private String qrToken;
    private Integer sort;
}
