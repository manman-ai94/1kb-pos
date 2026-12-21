package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 会员卡（0.6.0）：一家店里一个手机号一张卡，本金和赠送分开记。规矩见 BarMemberService */
@TableName("bar_member_card")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMemberCardDO extends BaseDO {

    public static final int STATUS_ON = 0;
    public static final int STATUS_OFF = 1;

    @TableId
    private Long id;
    private String phone;
    private String phoneTail;
    /** 1.0.10 可选自定义卡号（租户内唯一，空串落 NULL） */
    private String cardNo;
    private String name;
    /** 本金余额，单位：分 */
    private Integer principalBalance;
    /** 赠送余额，单位：分 */
    private Integer giftBalance;
    private Integer totalTopup;
    private Integer totalSpend;
    /** 1.0.6 #5/#9 积分余额 */
    private Integer points;
    /** 1.0.6 #9 会员等级 V0..V9 */
    private String levelCode;
    /** 1.0.6 #9 价格类型：0=零售价 1=会员价 */
    private Integer priceType;
    /** 1.0.6 #9 会员等级折扣（100=无折，85=8.5折） */
    private Integer discountRate;
    private Integer status;
}
