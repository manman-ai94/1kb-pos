package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrintJobDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface BarPrintJobMapper extends BaseMapperX<BarPrintJobDO> {

    /**
     * 1.3.2 定时自动补偿（L3 加固）：
     * - 跨租户扫描近 15 分钟内、所属租户正常未软冻结且打印机已启用的待补打任务；
     * - SQL 层直接下推允许厂商清单（vendors）、按 COALESCE(update_time, create_time) 判定的 15s/45s/120s 指数退避到期窗、
     *   以及滞留待打截止时间（staleCutoff），彻底消除队头阻塞与 create_time 并发双打风险；
     * - 调用方须包在 TenantUtils.executeIgnore 内，随后按 tenant_id 切入租户上下文再做 CAS 抢占。
     */
    @Select("<script>"
            + "SELECT j.id, j.tenant_id, j.printer_id, j.status, j.retry_count, j.create_time, j.update_time "
            + "FROM bar_print_job j "
            + "INNER JOIN bar_printer p ON p.id = j.printer_id AND p.tenant_id = j.tenant_id AND p.deleted = 0 AND p.enabled = 1 "
            + "INNER JOIN system_tenant t ON t.id = j.tenant_id AND t.deleted = 0 AND t.status = 0 "
            + "LEFT JOIN bar_shop_setting s ON s.tenant_id = j.tenant_id AND s.deleted = 0 "
            + "WHERE j.deleted = 0 "
            + "AND (s.frozen IS NULL OR s.frozen = b'0') "
            + "AND p.vendor IN <foreach collection='vendors' item='v' open='(' separator=',' close=')'>#{v}</foreach> "
            + "AND j.create_time &gt;= #{since} "
            + "AND j.retry_count &lt; #{maxAutoRetry} "
            + "AND ("
            + "  (j.status = 2 AND ("
            + "    (j.retry_count = 0 AND COALESCE(j.update_time, j.create_time) &lt;= #{cutoff0}) "
            + "    OR (j.retry_count = 1 AND COALESCE(j.update_time, j.create_time) &lt;= #{cutoff1}) "
            + "    OR (j.retry_count &gt;= 2 AND COALESCE(j.update_time, j.create_time) &lt;= #{cutoff2})"
            + "  )) "
            + "  OR (j.status = 0 AND COALESCE(j.update_time, j.create_time) &lt; #{staleCutoff})"
            + ") "
            + "ORDER BY j.id ASC LIMIT #{limit}"
            + "</script>")
    List<Map<String, Object>> selectRetryableJobsCrossTenant(@Param("vendors") List<String> vendors,
                                                             @Param("since") LocalDateTime since,
                                                             @Param("cutoff0") LocalDateTime cutoff0,
                                                             @Param("cutoff1") LocalDateTime cutoff1,
                                                             @Param("cutoff2") LocalDateTime cutoff2,
                                                             @Param("staleCutoff") LocalDateTime staleCutoff,
                                                             @Param("maxAutoRetry") int maxAutoRetry,
                                                             @Param("limit") int limit);
}
