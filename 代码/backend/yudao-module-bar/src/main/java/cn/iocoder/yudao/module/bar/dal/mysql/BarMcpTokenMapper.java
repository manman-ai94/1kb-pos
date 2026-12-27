package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMcpTokenDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BarMcpTokenMapper extends BaseMapperX<BarMcpTokenDO> {

    default BarMcpTokenDO selectByTokenHash(String tokenHash) {
        return selectOne(BarMcpTokenDO::getTokenHash, tokenHash);
    }

    default List<BarMcpTokenDO> selectByTenantId(Long tenantId) {
        return selectList(new LambdaQueryWrapperX<BarMcpTokenDO>()
                .eq(BarMcpTokenDO::getTenantId, tenantId)
                .orderByDesc(BarMcpTokenDO::getId));
    }

    default List<BarMcpTokenDO> selectActiveWithWebhook(Long tenantId, String scope) {
        if (tenantId == null || tenantId <= 0 || scope == null || scope.isBlank()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<BarMcpTokenDO>()
                .eq(BarMcpTokenDO::getStatus, BarMcpTokenDO.STATUS_ACTIVE)
                .eq(BarMcpTokenDO::getTenantId, tenantId)
                .eq(BarMcpTokenDO::getScope, scope)
                .isNotNull(BarMcpTokenDO::getWebhookUrl)
                .ne(BarMcpTokenDO::getWebhookUrl, ""));
    }

}
