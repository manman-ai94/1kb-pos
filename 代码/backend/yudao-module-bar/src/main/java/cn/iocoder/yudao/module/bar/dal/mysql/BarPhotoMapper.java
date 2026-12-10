package cn.iocoder.yudao.module.bar.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 照片表。照片本身（content）一张最多 4 MB：只有看图、随机串也对上了才读它，别的地方查这张表只取用得着的几栏（见 BarPhotoService）。
 */
@Mapper
public interface BarPhotoMapper extends BaseMapperX<BarPhotoDO> {

    /**
     * 真删掉本店早于 before 传的、一直没挂到记录上的照片，回删了几张。
     * 用写好的 SQL 真删：底座的删除只打"已删除"的标记，照片本身还占着地方。店铺编号由框架自动加（只删本店的）
     */
    @Delete("DELETE FROM bar_photo WHERE ref_id IS NULL AND create_time < #{before}")
    int deleteUnattachedBefore(@Param("before") LocalDateTime before);

}
