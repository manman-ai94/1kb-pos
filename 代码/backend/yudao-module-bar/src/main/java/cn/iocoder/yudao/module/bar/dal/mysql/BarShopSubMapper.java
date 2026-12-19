package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BarShopSubMapper extends BaseMapperX<BarShopSubDO> {

    default BarShopSubDO selectByTenantId(Long tenantId) {
        return selectOne(new LambdaQueryWrapperX<BarShopSubDO>()
                .eq(BarShopSubDO::getTenantId, tenantId)
                .last("LIMIT 1"));
    }

    @Select("SELECT * FROM bar_shop_sub WHERE tenant_id = #{tenantId} AND deleted = 0 LIMIT 1 FOR UPDATE")
    BarShopSubDO selectByTenantIdForUpdate(@Param("tenantId") Long tenantId);

    default List<BarShopSubDO> selectActiveWaivePlans(long afterId, int limit) {
        return selectList(new LambdaQueryWrapperX<BarShopSubDO>()
                .eq(BarShopSubDO::getStatus, BarShopSubDO.STATUS_ACTIVE)
                .eq(BarShopSubDO::getPlanType, BarShopSubDO.PLAN_TRIAL_MONTHLY_WAIVE)
                .gt(BarShopSubDO::getId, afterId)
                .orderByAsc(BarShopSubDO::getId)
                .last("LIMIT " + limit));
    }

}
