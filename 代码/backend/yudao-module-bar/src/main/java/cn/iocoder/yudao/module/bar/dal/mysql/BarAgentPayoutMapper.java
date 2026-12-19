package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentPayoutDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface BarAgentPayoutMapper extends BaseMapperX<BarAgentPayoutDO> {

    default BarAgentPayoutDO selectByIdForUpdate(Long id) {
        return selectOne(new LambdaQueryWrapperX<BarAgentPayoutDO>()
                .eq(BarAgentPayoutDO::getId, id)
                .last("FOR UPDATE"));
    }

    default BarAgentPayoutDO selectByRequestId(String requestId) {
        return selectOne(BarAgentPayoutDO::getRequestId, requestId);
    }

    default List<BarAgentPayoutDO> selectByAgent(Long agentId, int offset, int limit) {
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return selectList(new LambdaQueryWrapperX<BarAgentPayoutDO>()
                .eqIfPresent(BarAgentPayoutDO::getAgentId, agentId)
                .orderByDesc(BarAgentPayoutDO::getId)
                .last("LIMIT " + safeOffset + ", " + safeLimit));
    }

    /** Helium P1-4 + P2-10：SQL 直接汇总已打款与待打款总额（无 200 条截断） */
    @Select("SELECT "
            + "COALESCE(SUM(CASE WHEN status = 1 THEN payable_fen ELSE 0 END), 0) AS paid_fen, "
            + "COALESCE(SUM(CASE WHEN status = 0 THEN payable_fen ELSE 0 END), 0) AS pending_fen "
            + "FROM bar_agent_payout WHERE deleted = 0 AND agent_id = #{agentId}")
    Map<String, Object> sumPaidAndPending(@Param("agentId") Long agentId);
}
