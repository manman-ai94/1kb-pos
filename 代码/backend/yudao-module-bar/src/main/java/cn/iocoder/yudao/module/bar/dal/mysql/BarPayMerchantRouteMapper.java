package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BarPayMerchantRouteMapper extends BaseMapperX<BarPayMerchantRouteDO> {

    default BarPayMerchantRouteDO selectByTenantAndScene(Long tenantId, Integer scene) {
        return selectOne(new LambdaQueryWrapperX<BarPayMerchantRouteDO>()
                .eq(BarPayMerchantRouteDO::getTenantId, tenantId)
                .eq(BarPayMerchantRouteDO::getRouteScene, scene));
    }

    default List<BarPayMerchantRouteDO> selectListByTenant(Long tenantId) {
        return selectList(new LambdaQueryWrapperX<BarPayMerchantRouteDO>()
                .eq(BarPayMerchantRouteDO::getTenantId, tenantId)
                .orderByAsc(BarPayMerchantRouteDO::getRouteScene));
    }

    @Select("SELECT COUNT(*) FROM bar_pay_merchant_route "
            + "WHERE deleted = 0 AND channel_code = #{channelCode} AND sub_mch_id = #{subMchId} "
            + "AND tenant_id <> #{tenantId} FOR UPDATE")
    long countOtherTenantSubMchForUpdate(@Param("channelCode") String channelCode,
                                         @Param("subMchId") String subMchId,
                                         @Param("tenantId") Long tenantId);

}
