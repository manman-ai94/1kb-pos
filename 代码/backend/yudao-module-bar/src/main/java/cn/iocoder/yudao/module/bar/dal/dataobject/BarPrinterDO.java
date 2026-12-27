package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.3.0 Slice 6A：云打印机配置（租户隔离）。
 * 支持芯烨云（xpyun）/ 汉印（hprt）/ 佳博云（gpcloud），58mm/80mm，4 大单据场景及按出品部门路由。
 */
@TableName("bar_printer")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPrinterDO extends BaseDO {

    public static final String VENDOR_XPYUN = "xpyun";
    public static final String VENDOR_HPRT = "hprt";
    public static final String VENDOR_GPCLOUD = "gpcloud";

    public static final int PAPER_58 = 58;
    public static final int PAPER_80 = 80;

    @TableId
    private Long id;
    /** 打印机名称 */
    private String name;
    /** 是否启用 */
    private Boolean enabled;
    /** 纸张规格：58 或 80（mm，默认 80） */
    private Integer paperWidth;
    /** 云厂商：xpyun / hprt / gpcloud */
    private String vendor;
    /** 打印机机身编号 SN */
    private String sn;
    /** 打印机秘钥 KEY（响应接口须脱敏） */
    private String secretKey;
    /** 单次打印份数（1~5） */
    private Integer copies;
    /** 场景：出品单（按关联出品部门分单） */
    private Boolean sceneOutput;
    /** 场景：传菜单（整批商品汇总上菜） */
    private Boolean sceneRunner;
    /** 场景：收银台单（结账/赠酒/验券/日结） */
    private Boolean sceneCashier;
    /** 场景：存取酒单（存酒/取酒） */
    private Boolean sceneWine;
    /** JSON 数组：关联出品部门 ID 列表（仅 sceneOutput=true 生效；空表示接收全部出品） */
    private String outputDeptIdsJson;
    /** 是否已在云端注册 */
    private Boolean registered;
    /** 最近通信状态：ok / mock / fail / offline */
    private String lastStatus;
    /** 最近通信错误或提示 */
    private String lastError;
}
