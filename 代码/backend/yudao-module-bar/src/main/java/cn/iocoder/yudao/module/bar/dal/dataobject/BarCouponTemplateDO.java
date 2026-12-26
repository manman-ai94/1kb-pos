package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 1.0.6 #6 礼品券模板（商品券 couponType=1 / 代金券 couponType=2）。
 * 财务红线：代金券为免费赠送/营销抵扣，核销时固定按纯优惠扣减订单应收，绝不计入实收现金流。
 */
@TableName("bar_coupon_template")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCouponTemplateDO extends BaseDO {

    public static final int TYPE_PRODUCT = 1;
    public static final int TYPE_VOUCHER = 2;

    /** 有效期模式：1 固定日期 2 领后相对生效+相对天数 3 领后相对生效+固定截止 */
    public static final int VALID_FIXED = 1;
    public static final int VALID_REL_DAYS = 2;
    public static final int VALID_REL_UNTIL = 3;

    /** 延迟单位：1 日 2 小时 */
    public static final int DELAY_DAYS = 1;
    public static final int DELAY_HOURS = 2;

    /** 门槛模式：0 不限 1 应付满X元用1张 2 应付每满X元用1张 */
    public static final int THRESHOLD_NONE = 0;
    public static final int THRESHOLD_FULL = 1;
    public static final int THRESHOLD_EVERY_FULL = 2;

    @TableId
    private Long id;
    private String name;
    private Integer couponType;
    private Integer totalStock;
    private Integer issuedCount;
    /** 代金券面值（分，纯优惠 0 实收） */
    private Integer faceValue;
    /** 商品券关联商品或套餐 ID */
    private Long productId;
    private String productName;
    /** 1.0.10 商品券多品打包清单 JSON [{productId,productName,quantity}] */
    private String itemsJson;
    /** 1.1.3 #12 商品券单品自选组 JSON [{name,pickQty,items:[{productId,productName,quantity}]}] */
    private String groupsJson;
    /** 0 不限 1 仅可用范围 2 不可用范围 */
    private Integer itemLimitMode;
    private String itemLimitJson;
    private Integer validMode;
    private LocalDate validStart;
    private LocalDate validEnd;
    private Integer delayValue;
    private Integer delayUnit;
    private Integer validDays;
    private Integer thresholdMode;
    private Integer thresholdAmount;
    private Integer maxPerTable;
    /** 0 全部区域 1 部分区域 */
    private Integer areaMode;
    private String areaIdsJson;
    private Boolean allowScan;
    private Boolean allowWaiter;
    private Boolean allowCashier;
    private String usageNote;
    private Boolean enabled;
}
