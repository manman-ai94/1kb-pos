package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

@Mapper
public interface BarProductMapper extends BaseMapperX<BarProductDO> {

    /**
     * 按编号查酒款属于哪个分类（只回 id、category_id 两栏），酒单上删掉的也查得到：
     * 手写的 SQL 不带底座自动加的"没删的"条件；"只看本店"照样由底座的多租户拦截器加上（bar_product 带店铺编号）。
     * 预设优惠重算用（BarPromoService）：已经点在单上的酒后来从酒单上删了，照样认得它的分类。ids 不能是空
     */
    @Select("<script>SELECT id, category_id FROM bar_product WHERE id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<BarProductDO> selectCategoriesWithDeleted(@Param("ids") Collection<Long> ids);

}
