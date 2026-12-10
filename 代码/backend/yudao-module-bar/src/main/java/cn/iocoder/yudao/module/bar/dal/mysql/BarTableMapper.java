package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Map;

@Mapper
public interface BarTableMapper extends BaseMapperX<BarTableDO> {

    /**
     * 6.2 客人端：拿桌码查是哪家店的哪张桌。桌码是 32 位随机串，全平台不重复。
     * 调用的地方要包在 TenantUtils.executeIgnore 里（这时候还不知道是哪家店）。返回 id、tenant_id 两栏；查不到是空
     */
    @Select("SELECT id, tenant_id FROM bar_table WHERE qr_token = #{token} AND deleted = 0 LIMIT 1")
    Map<String, Object> selectSeatByToken(@Param("token") String token);

}
