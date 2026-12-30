package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface BarDailyCloseMapper extends BaseMapperX<BarDailyCloseDO> {

    /**
     * 1.5.0 Slice 4（#12 P0-11）：1 条 SQL 批量预查 [fromDate, toDate] 区间内所有有真实财务流水
     * （已到账收款 / 退款 / 会员充撤 TYPE_TOPUP=1 & TYPE_UNDO=4）的营业日，供一键补日结 O(1) 跳过全部空营业日快照计算。
     * 严守多租户隔离：三张子表均显式带 tenant_id = #{tenantId} AND deleted = 0。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT biz_date FROM ("
            + " SELECT biz_date FROM bar_payment"
            + " WHERE tenant_id = #{tenantId} AND deleted = 0 AND status = 1"
            + " AND biz_date >= #{fromDate} AND biz_date <= #{toDate} GROUP BY biz_date"
            + " UNION"
            + " SELECT biz_date FROM bar_refund"
            + " WHERE tenant_id = #{tenantId} AND deleted = 0"
            + " AND biz_date >= #{fromDate} AND biz_date <= #{toDate} GROUP BY biz_date"
            + " UNION"
            + " SELECT biz_date FROM bar_member_txn"
            + " WHERE tenant_id = #{tenantId} AND deleted = 0"
            + " AND type IN (" + BarMemberTxnDO.TYPE_TOPUP + ", " + BarMemberTxnDO.TYPE_UNDO + ")"
            + " AND biz_date >= #{fromDate} AND biz_date <= #{toDate} GROUP BY biz_date"
            + ") t GROUP BY biz_date")
    List<LocalDate> selectActiveBizDates(@Param("tenantId") Long tenantId,
                                         @Param("fromDate") LocalDate fromDate,
                                         @Param("toDate") LocalDate toDate);

}
