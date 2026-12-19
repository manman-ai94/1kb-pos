package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAgentLedgerDailyDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface BarAgentLedgerDailyMapper extends BaseMapperX<BarAgentLedgerDailyDO> {

    default BarAgentLedgerDailyDO selectUnique(Long agentId, Long tenantId, LocalDate bizDate) {
        return selectOne(new LambdaQueryWrapperX<BarAgentLedgerDailyDO>()
                .eq(BarAgentLedgerDailyDO::getAgentId, agentId)
                .eq(BarAgentLedgerDailyDO::getTenantId, tenantId)
                .eq(BarAgentLedgerDailyDO::getBizDate, bizDate)
                .last("LIMIT 1"));
    }

    default BarAgentLedgerDailyDO selectUniqueForUpdate(Long agentId, Long tenantId, LocalDate bizDate) {
        return selectOne(new LambdaQueryWrapperX<BarAgentLedgerDailyDO>()
                .eq(BarAgentLedgerDailyDO::getAgentId, agentId)
                .eq(BarAgentLedgerDailyDO::getTenantId, tenantId)
                .eq(BarAgentLedgerDailyDO::getBizDate, bizDate)
                .last("LIMIT 1 FOR UPDATE"));
    }

    default List<BarAgentLedgerDailyDO> selectUnpaidUpToForUpdate(Long agentId, LocalDate cutoffDate) {
        return selectList(new LambdaQueryWrapperX<BarAgentLedgerDailyDO>()
                .eq(BarAgentLedgerDailyDO::getAgentId, agentId)
                .in(BarAgentLedgerDailyDO::getStatus, List.of(BarAgentLedgerDailyDO.STATUS_FROZEN, BarAgentLedgerDailyDO.STATUS_SETTLEABLE))
                .le(BarAgentLedgerDailyDO::getBizDate, cutoffDate)
                .orderByAsc(BarAgentLedgerDailyDO::getBizDate)
                .orderByAsc(BarAgentLedgerDailyDO::getId)
                .last("FOR UPDATE"));
    }

    default List<BarAgentLedgerDailyDO> selectByAgentRange(Long agentId, LocalDate from, LocalDate to, int offset, int limit) {
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return selectList(new LambdaQueryWrapperX<BarAgentLedgerDailyDO>()
                .eq(BarAgentLedgerDailyDO::getAgentId, agentId)
                .geIfPresent(BarAgentLedgerDailyDO::getBizDate, from)
                .leIfPresent(BarAgentLedgerDailyDO::getBizDate, to)
                .orderByDesc(BarAgentLedgerDailyDO::getBizDate)
                .orderByDesc(BarAgentLedgerDailyDO::getId)
                .last("LIMIT " + safeOffset + ", " + safeLimit));
    }

    /** Helium P1-4 + P2-4：单条 SQL 聚合代理看板全部指标（无行数截断，不拉全历史进 JVM） */
    @Select("SELECT "
            + "COALESCE(SUM(CASE WHEN biz_date >= #{monthStart} AND biz_date <= #{today} THEN channel_net_fen ELSE 0 END), 0) AS month_net_fen, "
            + "COALESCE(SUM(CASE WHEN biz_date >= #{monthStart} AND biz_date <= #{today} THEN commission_fen ELSE 0 END), 0) AS month_comm_fen, "
            + "COALESCE(SUM(CASE WHEN status <> 2 THEN commission_fen ELSE 0 END), 0) AS unsettled_comm_fen, "
            + "COALESCE(SUM(CASE WHEN status <> 2 AND biz_date <= #{freezeCutoff} THEN commission_fen ELSE 0 END), 0) AS settleable_comm_fen "
            + "FROM bar_agent_ledger_daily WHERE deleted = 0 AND agent_id = #{agentId}")
    Map<String, Object> summarizeDashboard(@Param("agentId") Long agentId,
                                           @Param("monthStart") LocalDate monthStart,
                                           @Param("today") LocalDate today,
                                           @Param("freezeCutoff") LocalDate freezeCutoff);

    /** Helium P1-4：按门店 SQL GROUP BY 聚合当月已出日账（杜绝 500 行截断） */
    @Select("SELECT tenant_id, "
            + "COALESCE(SUM(channel_net_fen), 0) AS month_net_fen, "
            + "COALESCE(SUM(commission_fen), 0) AS month_comm_fen "
            + "FROM bar_agent_ledger_daily "
            + "WHERE deleted = 0 AND agent_id = #{agentId} AND biz_date >= #{monthStart} AND biz_date <= #{today} "
            + "GROUP BY tenant_id")
    List<Map<String, Object>> sumMonthByShop(@Param("agentId") Long agentId,
                                             @Param("monthStart") LocalDate monthStart,
                                             @Param("today") LocalDate today);
}
