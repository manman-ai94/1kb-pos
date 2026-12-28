package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.Map;

@Mapper
public interface BarTableMapper extends BaseMapperX<BarTableDO> {

    /**
     * 6.2 / 1.3.3 客人端：拿桌码查是哪家店的哪张桌。桌码是 32 位随机串，全平台不重复。
     * 强校验所属租户处于未删、启用（status=0）且未过期态（以应用服务器当前时间 #{now} 为准，防 DB/JVM 时区漂移），
     * 杜绝已停用/已过期门店仍被旧桌码浏览或下单。
     * 调用的地方要包在 TenantUtils.executeIgnore 里。返回 id、tenant_id 两栏；查不到或门店停用/过期返回空。
     */
    @Select("SELECT t.id, t.tenant_id FROM bar_table t "
            + "INNER JOIN system_tenant st ON st.id = t.tenant_id AND st.deleted = 0 AND st.status = 0 "
            + "AND (st.expire_time IS NULL OR st.expire_time > #{now}) "
            + "WHERE t.qr_token = #{token} AND t.deleted = 0 LIMIT 1")
    Map<String, Object> selectSeatByToken(@Param("token") String token, @Param("now") LocalDateTime now);

}
