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
    private Boolean enabled;
}
