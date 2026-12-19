package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMerchantApplyDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BarMerchantApplyMapper extends BaseMapperX<BarMerchantApplyDO> {

    default BarMerchantApplyDO selectLatestByTenant(Long tenantId) {
        return selectOne(new LambdaQueryWrapperX<BarMerchantApplyDO>()
                .eq(BarMerchantApplyDO::getTenantId, tenantId)
                .orderByDesc(BarMerchantApplyDO::getId)
                .last("LIMIT 1"));
    }

    default BarMerchantApplyDO selectByIdForUpdate(Long id) {
        return selectOne(new LambdaQueryWrapperX<BarMerchantApplyDO>()
                .eq(BarMerchantApplyDO::getId, id)
                .last("FOR UPDATE"));
    }
}
