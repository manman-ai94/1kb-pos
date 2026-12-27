package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BarPayMethodMapper extends BaseMapperX<BarPayMethodDO> {

    /**
     * 含软删除记录的按 ID + tenant_id 精确查询（用于历史已软删自定义方式退款校验与名称回溯，严格保留 tenant_id 隔离）。
     */
    @Select("SELECT id, code, name, builtin, legacy_method, groupon_platform, perf_ratio, member_gift_perf_ratio, "
            + "allow_refund, count_in_rev, pos_order_on, pos_topup_on, scan_order_on, scan_topup_on, enabled, sort, "
            + "creator, create_time, updater, update_time, deleted "
            + "FROM bar_pay_method WHERE id = #{id} AND tenant_id = #{tenantId} LIMIT 1")
    BarPayMethodDO selectByIdIncludeDeleted(@Param("id") Long id, @Param("tenantId") Long tenantId);

}
