package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPrinterDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BarPrinterMapper extends BaseMapperX<BarPrinterDO> {

    /** 1.3.2 生产自检：跨租户查正常启用且未软冻结租户下、已启用打印机涉及的厂商去重清单（调用方须包在 TenantUtils.executeIgnore 内） */
    @Select("SELECT DISTINCT p.vendor FROM bar_printer p "
            + "INNER JOIN system_tenant t ON t.id = p.tenant_id AND t.deleted = 0 AND t.status = 0 "
            + "LEFT JOIN bar_shop_setting s ON s.tenant_id = p.tenant_id AND s.deleted = 0 "
            + "WHERE p.deleted = 0 AND p.enabled = 1 AND (s.frozen IS NULL OR s.frozen = b'0')")
    List<String> selectDistinctEnabledVendorsCrossTenant();
}
