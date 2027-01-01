package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.0.6 #9 会员等级配置（V0..V9）：支持按累计充值或累计消费自动升级、关联零售价/会员价与会员等级折扣。
 */
@TableName("bar_member_level")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMemberLevelDO extends BaseDO {

    public static final int UPGRADE_MANUAL = 0;
    public static final int UPGRADE_BY_TOPUP = 1;
    public static final int UPGRADE_BY_SPEND = 2;

    public static final int PRICE_RETAIL = 0;
    public static final int PRICE_MEMBER = 1;

    /** 1.5.0 #3 消费扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例 */
    public static final int DEDUCT_PRINCIPAL_FIRST = 1;
    public static final int DEDUCT_GIFT_FIRST = 2;
    public static final int DEDUCT_PROPORTIONAL = 3;

    /** 1.6.0 #14 折扣模式：0=固定会员折扣率（默认100%不打折） 1=方案折扣（关联活动折扣 bar_promo） */
    public static final int DISCOUNT_MODE_RATE = 0;
    public static final int DISCOUNT_MODE_PROMO = 1;

    @TableId
    private Long id;
    private String levelCode;
    private String name;
    private Integer sort;
    private Integer upgradeMode;
    /** 升级门槛（分） */
    private Integer upgradeThreshold;
    /** 0=零售价 1=会员价 */
    private Integer priceType;
    /** 100=无折，90=9折，最低 10 */
    private Integer discountRate;
    /** 1.6.0 #14 折扣模式：0=固定会员折扣率 1=方案折扣 */
    private Integer discountMode;
    /** 1.6.0 #14 discountMode=1 时关联的活动折扣 bar_promo.id */
    private Long discountPromoId;
    /** 1.5.0 #3 消费扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例 */
    private Integer deductMode;
    private Boolean enabled;
}
