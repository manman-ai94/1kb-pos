package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BarAgentMapper extends BaseMapperX<BarAgentDO> {

    default BarAgentDO selectByIdForUpdate(Long id) {
        return selectOne(new LambdaQueryWrapperX<BarAgentDO>()
                .eq(BarAgentDO::getId, id)
                .last("FOR UPDATE"));
    }

    default BarAgentDO selectByPhone(String phone) {
        return selectOne(BarAgentDO::getPhone, phone);
    }

    default BarAgentDO selectByInviteCode(String inviteCode) {
        return selectOne(BarAgentDO::getInviteCode, inviteCode);
    }
}
