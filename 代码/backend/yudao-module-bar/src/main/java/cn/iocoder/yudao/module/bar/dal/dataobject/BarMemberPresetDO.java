package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 会员充卡的快捷档位（0.6.6）：一行是一档，本金和赠送，单位都是分。规矩见 BarMemberPresetService */
@TableName("bar_member_preset")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMemberPresetDO extends BaseDO {

    @TableId
    private Long id;
    /** 1.0.6 #5d 充值方案名称 */
    private String name;
    /** 1.0.6 #5g 1=按方案赠送 2=按比例赠送 */
    private Integer presetType;
    /** 本金，单位：分 */
    private Integer principal;
    /** 赠送，单位：分 */
    private Integer gift;
    /** 1.0.6 #5g2 按比例起始金额（分，含） */
    private Integer minAmount;
    /** 1.0.6 #5g2 按比例截止金额（分，NULL=不限） */
    private Integer maxAmount;
    /** 1.0.6 #5g2 赠金额万分比（如 2000 = 20%） */
    private Integer giftRateBp;
    /** 1.0.6 #5d/g1 固定赠送积分 */
    private Integer giftPoints;
    /** 1.0.6 #5g2 赠积分万分比（按元计，10000 = 1元1分） */
    private Integer pointsRateBp;
    /** 1.0.6 #5e 适用端开关（默认全开） */
    private Boolean allowCashier;
    private Boolean allowWaiter;
    private Boolean allowMember;
    /** 0.6.7 短标（"最划算"这种），最多 6 个字；没有是空 */
    private String tag;
    /** 0.9.2 #3 充值方案附赠商品券 JSON: [{productId,productName,quantity,validDays}] */
    private String giftCoupons;
    /** 1.0.6 #5h 赠送礼券模板 JSON: [{templateId,templateName,couponType,quantity}] */
    private String giftTemplates;
}
