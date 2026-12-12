package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayChannelTxnDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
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

    /** 记一次验签通过的通知：次数加一（数据库里加，几条通知同时到也不会少数），记下几点、原文的摘要 */
    @Update("UPDATE bar_pay_channel_txn SET notify_count = notify_count + 1, last_notify_at = #{at}, last_notify_digest = #{digest} WHERE id = #{id}")
    int touchNotify(@Param("id") Long id, @Param("at") LocalDateTime at, @Param("digest") String digest);

    /** 锁住一条（退款登记时把同一笔收款的几次退款排好队）。要在事务里调 */
    @Select("SELECT id FROM bar_pay_channel_txn WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Long lockById(@Param("id") Long id);

}
