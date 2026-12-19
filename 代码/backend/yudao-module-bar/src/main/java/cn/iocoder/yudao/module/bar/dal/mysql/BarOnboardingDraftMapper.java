package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOnboardingDraftDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BarOnboardingDraftMapper extends BaseMapperX<BarOnboardingDraftDO> {

    default BarOnboardingDraftDO selectByRequestId(String requestId) {
        return selectOne(BarOnboardingDraftDO::getRequestId, requestId);
    }

    default BarOnboardingDraftDO selectLatestByTenantId(Long tenantId) {
        return selectOne(new LambdaQueryWrapperX<BarOnboardingDraftDO>()
                .eq(BarOnboardingDraftDO::getCreatedTenantId, tenantId)
                .orderByDesc(BarOnboardingDraftDO::getId)
                .last("LIMIT 1"));
    }
}
