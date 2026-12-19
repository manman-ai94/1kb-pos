package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BarWineMapper extends BaseMapperX<BarWineDO> {

    /** 1.0.0 Batch 2（3A）+ 1.0.3 Carbon P1-#2：当前租户是否存在在存或待入库审核存酒（试用/订阅到期后照常允许查/取/作废/驳回待审，防止订单被永久死锁） */
    @Select("SELECT COUNT(*) FROM bar_wine WHERE deleted = 0 AND status IN (0, 3)")
    long countStored();

}
