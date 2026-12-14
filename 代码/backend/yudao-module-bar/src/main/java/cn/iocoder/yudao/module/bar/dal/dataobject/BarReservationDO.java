package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 预订锁台的一条（6.2）。规矩见 BarReservationService */
@TableName("bar_reservation")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarReservationDO extends BaseDO {

    public static final int STATUS_LOCKED = 0;
    public static final int STATUS_ARRIVED = 1;
    public static final int STATUS_REFUNDED = 2;
    public static final int STATUS_FORFEITED = 3;

    @TableId
    private Long id;
    private Long tableId;
    private String tableNo;
    /** 还没处理的时候是 桌台编号 × 一亿 + 年月日（BarReservationService.keyOf），到店、取消以后清空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long openKey;
    private String name;
    /** 0.7.3 #9 预订客人 11 位手机号（到店开台后透传至订单） */
    private String phone;
    private Integer guests;
    /** 预计几点到，形如 23:30 */
    private String arriveTime;
    /** 预订的是哪个营业日（过了零点、早上 6 点以前还算前一天） */
    private java.time.LocalDate reserveDate;
    /** 定金，单位：分 */
    private Integer deposit;
    /** 1 微信 2 支付宝 */
    private Integer depositMethod;
    private Long staffId;
    private Integer minSpend;
    private String remark;
    private Integer status;
    private Long orderId;
    private Long paymentId;
    private Long createdBy;
    private Long handledBy;
    private LocalDateTime handledAt;
    private String requestId;

}
