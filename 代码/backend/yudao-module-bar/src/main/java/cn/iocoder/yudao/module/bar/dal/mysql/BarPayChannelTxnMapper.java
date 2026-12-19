package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayChannelTxnDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface BarPayChannelTxnMapper extends BaseMapperX<BarPayChannelTxnDO> {

    /**
     * 到账通知进来时还不知道是哪家店：拿本系统流水号查出是哪家店的哪一条（流水号是随机串，全平台不重复）。
     * 调用的地方要包在 TenantUtils.executeIgnore 里。只回 id、tenant_id 两栏；查不到是空。
     * 店铺编号只从这里取，通知体里写的店铺编号一律不看
     */
    @Select("SELECT id, tenant_id FROM bar_pay_channel_txn WHERE txn_no = #{txnNo} AND deleted = 0 LIMIT 1")
    Map<String, Object> selectSeatByTxnNo(@Param("txnNo") String txnNo);

    /** 1.0.0 Batch 1（Helium P1-#9）：按主键跨租户定位流水所属门店（无 LIMIT 500 截断风险） */
    @Select("SELECT id, tenant_id, status FROM bar_pay_channel_txn WHERE id = #{id} AND deleted = 0 LIMIT 1")
    Map<String, Object> selectSeatById(@Param("id") Long id);

    /** 记一次验签通过的通知：次数加一（数据库里加，几条通知同时到也不会少数），记下几点、原文的摘要 */
    @Update("UPDATE bar_pay_channel_txn SET notify_count = notify_count + 1, last_notify_at = #{at}, last_notify_digest = #{digest} WHERE id = #{id}")
    int touchNotify(@Param("id") Long id, @Param("at") LocalDateTime at, @Param("digest") String digest);

    /** 锁住一条（退款登记、孤儿单退款时排队）。要在事务里调 */
    @Select("SELECT id FROM bar_pay_channel_txn WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Long lockById(@Param("id") Long id);

    /** 1.0.0 Batch 1：跨租户按游标扫描到期需要主动查单/关单补偿的 PAY_PENDING 流水（调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("SELECT id, tenant_id FROM bar_pay_channel_txn "
            + "WHERE deleted = 0 AND kind = 1 AND status = 0 "
            + "AND next_query_at IS NOT NULL AND next_query_at <= #{now} "
            + "AND id > #{afterId} "
            + "ORDER BY id ASC LIMIT #{limit}")
    List<Map<String, Object>> selectPendingForSync(@Param("now") LocalDateTime now,
                                                   @Param("afterId") long afterId,
                                                   @Param("limit") int limit);

    /** 1.0.0 Opus P1-1：跨租户按游标扫描处于处理中(REFUND_PENDING=10)且到期需主动查退款单对账的流水（调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("SELECT id, tenant_id FROM bar_pay_channel_txn "
            + "WHERE deleted = 0 AND kind IN (2, 3) AND status = 10 "
            + "AND next_query_at IS NOT NULL AND next_query_at <= #{now} "
            + "AND (calling_until IS NULL OR calling_until <= #{now}) "
            + "AND id > #{afterId} "
            + "ORDER BY id ASC LIMIT #{limit}")
    List<Map<String, Object>> selectPendingRefundsForSync(@Param("now") LocalDateTime now,
                                                          @Param("afterId") long afterId,
                                                          @Param("limit") int limit);

    /** 1.0.0 Batch 1：跨租户查孤儿单列表（平台运维看全部或指定店；调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("<script>"
            + "SELECT id, tenant_id, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, "
            + "amount, status, channel_trade_no, note, orphan_refund_status, create_time, last_notify_at "
            + "FROM bar_pay_channel_txn "
            + "WHERE deleted = 0 AND kind = 1 AND status = 3 "
            + "<if test='tenantId != null'> AND tenant_id = #{tenantId} </if> "
            + "<if test='onlyPending'> AND orphan_refund_status &lt;&gt; 2 </if> "
            + "ORDER BY id DESC LIMIT #{limit}"
            + "</script>")
    List<Map<String, Object>> selectOrphansCrossTenant(@Param("tenantId") Long tenantId,
                                                       @Param("onlyPending") boolean onlyPending,
                                                       @Param("limit") int limit);

    /** 1.0.0 Batch 1（1A 防跳码）：按租户 + 营业日汇总系统已结总额（剔除已反结账与未回款签单，调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("<script>"
            + "SELECT s.tenant_id, s.biz_date, SUM(GREATEST(0, s.pay_amount)) AS settled_fen "
            + "FROM bar_order_settle s "
            + "WHERE s.deleted = 0 AND s.type = 1 AND (s.credit_pending IS NULL OR s.credit_pending = 0) "
            + "AND s.biz_date &gt;= #{from} AND s.biz_date &lt;= #{to} "
            + "AND NOT EXISTS (SELECT 1 FROM bar_order_settle r WHERE r.deleted = 0 AND r.type = 2 AND r.ref_id = s.id) "
            + "<if test='tenantId != null'> AND s.tenant_id = #{tenantId} </if> "
            + "GROUP BY s.tenant_id, s.biz_date"
            + "</script>")
    List<Map<String, Object>> selectDailySettledByShop(@Param("from") LocalDate from,
                                                       @Param("to") LocalDate to,
                                                       @Param("tenantId") Long tenantId);

    /** 1.0.0 Batch 1（1A 防跳码）：按租户 + 营业日汇总通过支付通道入账的实收净额（收款减退款，调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("<script>"
            + "SELECT t.tenant_id, DATE(DATE_SUB(COALESCE(t.done_at, t.create_time), INTERVAL 6 HOUR)) AS biz_date, "
            + "SUM(CASE WHEN t.kind = 1 AND t.status = 1 THEN t.amount "
            + "         WHEN t.kind = 2 AND t.status IN (11, 12) THEN -t.amount ELSE 0 END) AS channel_net_fen "
            + "FROM bar_pay_channel_txn t "
            + "WHERE t.deleted = 0 AND t.biz_scene IN (1, 2) "
            + "<if test='!includeMock'> AND t.channel &lt;&gt; 'mock' AND t.channel &lt;&gt; 'mock_backup' </if> "
            + "AND COALESCE(t.done_at, t.create_time) &gt;= #{fromAt} AND COALESCE(t.done_at, t.create_time) &lt; #{toAt} "
            + "<if test='tenantId != null'> AND t.tenant_id = #{tenantId} </if> "
            + "GROUP BY t.tenant_id, DATE(DATE_SUB(COALESCE(t.done_at, t.create_time), INTERVAL 6 HOUR))"
            + "</script>")
    List<Map<String, Object>> selectDailyChannelNetByShop(@Param("fromAt") LocalDateTime fromAt,
                                                          @Param("toAt") LocalDateTime toAt,
                                                          @Param("tenantId") Long tenantId,
                                                          @Param("includeMock") boolean includeMock);

    /** 1.0.0 Batch 2 & 3 共用：按租户统计指定时间窗内真实通道净实收（订单+扫码储值，扣退款，剔除 SaaS 订阅与 mock，调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("<script>"
            + "SELECT t.tenant_id, t.channel, "
            + "SUM(CASE WHEN t.kind = 1 AND t.status = 1 THEN t.amount ELSE 0 END) AS gross_fen, "
            + "SUM(CASE WHEN t.kind = 2 AND t.status IN (11, 12) THEN t.amount ELSE 0 END) AS refund_fen, "
            + "SUM(CASE WHEN t.biz_scene = 2 AND t.kind = 1 AND t.status = 1 THEN t.amount "
            + "         WHEN t.biz_scene = 2 AND t.kind = 2 AND t.status IN (11, 12) THEN -t.amount ELSE 0 END) AS member_topup_net_fen "
            + "FROM bar_pay_channel_txn t "
            + "WHERE t.deleted = 0 AND t.biz_scene IN (1, 2) "
            + "<if test='!includeMock'> AND t.channel &lt;&gt; 'mock' AND t.channel &lt;&gt; 'mock_backup' </if> "
            + "AND COALESCE(t.done_at, t.create_time) &gt;= #{fromAt} AND COALESCE(t.done_at, t.create_time) &lt; #{toAt} "
            + "<if test='tenantId != null'> AND t.tenant_id = #{tenantId} </if> "
            + "GROUP BY t.tenant_id, t.channel"
            + "</script>")
    List<Map<String, Object>> selectChannelNetSummary(@Param("fromAt") LocalDateTime fromAt,
                                                      @Param("toAt") LocalDateTime toAt,
                                                      @Param("tenantId") Long tenantId,
                                                      @Param("includeMock") boolean includeMock);

    /** 1.0.0 Batch 3 加固（Helium P1-1）：按指定门店集合汇总时间窗内真实通道收款总额与原路退款总额，强制过滤 >= bar_agent_bind.bound_at 防吃绑前历史流水 */
    @Select("<script>"
            + "SELECT t.tenant_id, "
            + "SUM(CASE WHEN t.kind = 1 AND t.status = 1 THEN t.amount ELSE 0 END) AS gross_fen, "
            + "SUM(CASE WHEN t.kind = 2 AND t.status IN (11, 12) THEN t.amount ELSE 0 END) AS refund_fen "
            + "FROM bar_pay_channel_txn t "
            + "INNER JOIN bar_agent_bind b ON b.tenant_id = t.tenant_id AND b.deleted = 0 "
            + "WHERE t.deleted = 0 AND t.biz_scene IN (1, 2) "
            + "<if test='!includeMock'> AND t.channel &lt;&gt; 'mock' AND t.channel &lt;&gt; 'mock_backup' </if> "
            + "AND COALESCE(t.done_at, t.create_time) &gt;= GREATEST(#{fromAt}, b.bound_at) "
            + "AND COALESCE(t.done_at, t.create_time) &lt; #{toAt} "
            + "AND t.tenant_id IN <foreach collection='tenantIds' item='tid' open='(' separator=',' close=')'>#{tid}</foreach> "
            + "GROUP BY t.tenant_id"
            + "</script>")
    List<Map<String, Object>> selectChannelGrossRefundByTenants(@Param("fromAt") LocalDateTime fromAt,
                                                                @Param("toAt") LocalDateTime toAt,
                                                                @Param("tenantIds") List<Long> tenantIds,
                                                                @Param("includeMock") boolean includeMock);

    /** 1.0.0 Batch 3 加固（Helium P1-1）：查指定门店集合近 N 日且绑定后是否存在真实通道收款流水 */
    @Select("<script>"
            + "SELECT t.tenant_id, MAX(COALESCE(t.done_at, t.create_time)) AS last_paid_at "
            + "FROM bar_pay_channel_txn t "
            + "INNER JOIN bar_agent_bind b ON b.tenant_id = t.tenant_id AND b.deleted = 0 "
            + "WHERE t.deleted = 0 AND t.biz_scene IN (1, 2) AND t.kind = 1 AND t.status = 1 "
            + "<if test='!includeMock'> AND t.channel &lt;&gt; 'mock' AND t.channel &lt;&gt; 'mock_backup' </if> "
            + "AND COALESCE(t.done_at, t.create_time) &gt;= GREATEST(#{sinceAt}, b.bound_at) "
            + "AND t.tenant_id IN <foreach collection='tenantIds' item='tid' open='(' separator=',' close=')'>#{tid}</foreach> "
            + "GROUP BY t.tenant_id"
            + "</script>")
    List<Map<String, Object>> selectLastChannelPaidByTenants(@Param("sinceAt") LocalDateTime sinceAt,
                                                             @Param("tenantIds") List<Long> tenantIds,
                                                             @Param("includeMock") boolean includeMock);

}
