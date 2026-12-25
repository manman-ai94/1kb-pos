package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStockBalanceDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BarStockBalanceMapper extends BaseMapperX<BarStockBalanceDO> {
}
