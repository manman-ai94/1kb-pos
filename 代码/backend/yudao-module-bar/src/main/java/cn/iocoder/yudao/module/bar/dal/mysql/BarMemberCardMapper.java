package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BarMemberCardMapper extends BaseMapperX<BarMemberCardDO> {

    /** 1.0.0 Batch 2（3A）：当前租户是否存在尚有正余额的会员卡（到期后保护老会员消费/退卡） */
    @Select("SELECT COUNT(*) FROM bar_member_card WHERE deleted = 0 AND (principal_balance + gift_balance) > 0")
    long countPositiveBalance();

}
