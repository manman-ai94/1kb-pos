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
    /** 本金，单位：分 */
    private Integer principal;
    /** 赠送，单位：分 */
    private Integer gift;
    /** 0.6.7 短标（"最划算"这种），最多 6 个字；没有是空 */
    private String tag;
    /** 0.9.2 #3 充值方案附赠商品券 JSON: [{productId,productName,quantity,validDays}] */
    private String giftCoupons;
}
