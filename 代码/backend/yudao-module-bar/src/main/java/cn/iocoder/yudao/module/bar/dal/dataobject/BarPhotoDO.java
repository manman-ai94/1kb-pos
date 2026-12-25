package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 照片：存在本机数据库里，带店铺编号。核心的一张表，不属于哪个模块；现在只有存酒用。
 * 怎么存、怎么看、为什么不走底座的上传，见 BarPhotoService。
 */
@TableName("bar_photo")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true, exclude = {"content", "token"})
public class BarPhotoDO extends BaseDO {

    /** 用在哪：存酒 */
    public static final String BIZ_WINE = "wine";
    /** 用在哪：商品封面/配图（1.0.5 Batch 1） */
    public static final String BIZ_PRODUCT = "product";
    /** 用在哪：门店门头/LOGO/宣传图/证照（1.1.0 Batch 1） */
    public static final String BIZ_SHOP = "shop";

    @TableId
    private Long id;
    /** 用在哪：wine 存酒。以后小票留底等再加 */
    private String biz;
    /** 挂在哪条记录上（存酒是 bar_wine_log 的编号）。传了没用上的是空；挂上以后不再变 */
    private Long refId;
    /** 类型：image/jpeg、image/png、image/webp（按文件内容认出来的，不信前端说的） */
    private String mime;
    /** 字节数 */
    private Integer size;
    /** 照片本身。只有看图时才读它，别的地方查这张表只取用得着的几栏 */
    private byte[] content;
    /** 随机串（32 位十六进制），看图的地址里要带 */
    private String token;
    /** 谁传的 */
    private Long uploadedBy;

}
