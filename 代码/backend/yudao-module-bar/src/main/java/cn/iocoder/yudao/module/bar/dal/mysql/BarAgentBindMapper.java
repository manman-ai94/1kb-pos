package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentBindDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BarAgentBindMapper extends BaseMapperX<BarAgentBindDO> {

    default BarAgentBindDO selectByTenantId(Long tenantId) {
        return selectOne(BarAgentBindDO::getTenantId, tenantId);
    }

    default List<BarAgentBindDO> selectByAgentId(Long agentId) {
        return selectList(new LambdaQueryWrapperX<BarAgentBindDO>()
                .eq(BarAgentBindDO::getAgentId, agentId)
                .orderByDesc(BarAgentBindDO::getBoundAt)
                .orderByDesc(BarAgentBindDO::getId));
    }

    default List<BarAgentBindDO> selectAllOrdered() {
        return selectList(new LambdaQueryWrapperX<BarAgentBindDO>()
                .orderByAsc(BarAgentBindDO::getId));
    }
}
