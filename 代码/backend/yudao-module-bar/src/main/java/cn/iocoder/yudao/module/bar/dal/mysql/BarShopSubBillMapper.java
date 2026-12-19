package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubBillDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BarShopSubBillMapper extends BaseMapperX<BarShopSubBillDO> {

    default BarShopSubBillDO selectByBillNo(String billNo) {
        return selectOne(new LambdaQueryWrapperX<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getBillNo, billNo)
                .last("LIMIT 1"));
    }

    default BarShopSubBillDO selectByPayTxnNo(String payTxnNo) {
        return selectOne(new LambdaQueryWrapperX<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getPlatformPayTxnNo, payTxnNo)
                .last("LIMIT 1"));
    }

    @Select("SELECT * FROM bar_shop_sub_bill WHERE id = #{id} AND deleted = 0 LIMIT 1 FOR UPDATE")
    BarShopSubBillDO selectByIdForUpdate(@Param("id") Long id);

    default BarShopSubBillDO selectByTenantAndWaiverOnce(Long tenantId, String waiverOnce) {
        return selectOne(new LambdaQueryWrapperX<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getTenantId, tenantId)
                .eq(BarShopSubBillDO::getWaiverOnce, waiverOnce)
                .last("LIMIT 1"));
    }

    default BarShopSubBillDO selectByTenantAndReq(Long tenantId, String requestId) {
        return selectOne(new LambdaQueryWrapperX<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getTenantId, tenantId)
                .eq(BarShopSubBillDO::getRequestId, requestId)
                .last("LIMIT 1"));
    }

    default List<BarShopSubBillDO> selectRecentByTenant(Long tenantId, int limit) {
        return selectList(new LambdaQueryWrapperX<BarShopSubBillDO>()
                .eq(BarShopSubBillDO::getTenantId, tenantId)
                .orderByDesc(BarShopSubBillDO::getId)
                .last("LIMIT " + limit));
    }

}
