package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSensitiveFileDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface BarSensitiveFileMapper extends BaseMapperX<BarSensitiveFileDO> {

    /** 仅查元数据不拉密文大字段，防无权限探针读取 BLOB */
    default BarSensitiveFileDO selectMetaById(Long id) {
        return selectOne(new LambdaQueryWrapperX<BarSensitiveFileDO>()
                .select(BarSensitiveFileDO::getId, BarSensitiveFileDO::getTenantId, BarSensitiveFileDO::getBizType,
                        BarSensitiveFileDO::getMime, BarSensitiveFileDO::getSizeBytes, BarSensitiveFileDO::getSha256,
                        BarSensitiveFileDO::getUploadedBy, BarSensitiveFileDO::getRetainUntil, BarSensitiveFileDO::getPurged)
                .eq(BarSensitiveFileDO::getId, id)
                .last("LIMIT 1"));
    }

    @Update("UPDATE bar_sensitive_file SET cipher_content = NULL, purged = 1 WHERE purged = 0 AND retain_until <= #{now}")
    int purgeExpired(@Param("now") LocalDateTime now);
}
