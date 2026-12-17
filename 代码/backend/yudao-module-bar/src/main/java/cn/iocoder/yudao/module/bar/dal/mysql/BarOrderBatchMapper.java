package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface BarOrderBatchMapper extends BaseMapperX<BarOrderBatchDO> {

    /**
     * 0.9.6 #4 跨租户扫描已到期的先付后出票未结批次（调用方必须包在 TenantUtils.executeIgnore 内）。
     * 只返回 id、tenant_id 两栏，随后逐租户切上下文锁单执行原子取消。
     */
    @Select("SELECT id, tenant_id FROM bar_order_batch "
            + "WHERE deleted = 0 AND prepay_pending = 1 AND prepay_canceled = 0 "
            + "AND prepay_expire_at IS NOT NULL AND prepay_expire_at <= #{now} "
            + "AND id > #{afterId} "
            + "ORDER BY id ASC LIMIT #{limit}")
    List<Map<String, Object>> selectExpiredPrepayBatches(@Param("now") LocalDateTime now,
                                                         @Param("afterId") long afterId,
                                                         @Param("limit") int limit);

}
