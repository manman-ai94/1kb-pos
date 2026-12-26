package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStockLedgerDO;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

@Mapper
public interface BarStockLedgerMapper extends BaseMapperX<BarStockLedgerDO> {

    /**
     * 1.1.2 #12c + Helium P1-3/P2-3：按单据类型与单据时间（COALESCE(d.doc_time, d.create_time, l.operated_at)）
     * 直接数据库分页并倒序排列，避免全仓捞取 doc_id 拼超大 IN(...)。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("<script>"
            + "SELECT l.* FROM bar_stock_ledger l "
            + "LEFT JOIN bar_stock_doc d ON d.id = l.doc_id AND d.tenant_id = l.tenant_id AND d.deleted = 0 "
            + "WHERE l.deleted = 0 AND l.tenant_id = #{tenantId} "
            + "AND l.warehouse_id = #{warehouseId} AND l.product_id = #{productId} "
            + "<if test='docType != null'> AND l.doc_type = #{docType} </if> "
            + "<if test='startAt != null'> AND COALESCE(d.doc_time, d.create_time, l.operated_at) &gt;= #{startAt} </if> "
            + "<if test='endExclusive != null'> AND COALESCE(d.doc_time, d.create_time, l.operated_at) &lt; #{endExclusive} </if> "
            + "ORDER BY COALESCE(d.doc_time, d.create_time, l.operated_at) DESC, l.id DESC"
            + "</script>")
    Page<BarStockLedgerDO> selectPageByDocFilter(Page<BarStockLedgerDO> page,
                                                 @Param("tenantId") Long tenantId,
                                                 @Param("warehouseId") Long warehouseId,
                                                 @Param("productId") Long productId,
                                                 @Param("docType") String docType,
                                                 @Param("startAt") LocalDateTime startAt,
                                                 @Param("endExclusive") LocalDateTime endExclusive);
}
