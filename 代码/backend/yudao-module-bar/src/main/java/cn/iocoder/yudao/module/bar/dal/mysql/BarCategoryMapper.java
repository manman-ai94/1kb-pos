package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BarCategoryMapper extends BaseMapperX<BarCategoryDO> {
}
