package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;

@Mapper
public interface BarSkuSoldoutMapper extends BaseMapperX<BarSkuSoldoutDO> {

    /** Carbon P2-2：物理删除（带租户隔离由拦截器自动注入），避免单列主键 sku_id 与逻辑删除行冲突 */
    @Delete("DELETE FROM bar_sku_soldout WHERE product_id = #{productId}")
    int physicalDeleteByProductId(@Param("productId") Long productId);

    @Delete("<script>DELETE FROM bar_sku_soldout WHERE sku_id IN <foreach collection='skuIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    int physicalDeleteBySkuIds(@Param("skuIds") Collection<Long> skuIds);

}
