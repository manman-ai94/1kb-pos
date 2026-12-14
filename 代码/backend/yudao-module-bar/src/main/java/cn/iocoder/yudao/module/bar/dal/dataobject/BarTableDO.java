package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 桌台（桌子或吧台座位）
 */
@TableName("bar_table")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarTableDO extends BaseDO {

    /** 启用 */
    public static final int STATUS_ENABLED = 0;
    /** 停用 */
    public static final int STATUS_DISABLED = 1;

    @TableId
    private Long id;
    /** 所在区域 */
    private Long areaId;
    /** 桌号，比如 A3。同一家店里不能重复 */
    private String no;
    /** 座位数 */
    private Integer seats;
    /** 6.2 默认低消，单位：分。0 是没有。开台时默认带上，开台的人可以改 */
    private Integer minSpend;
    /** 状态：0 启用 1 停用 */
    private Integer status;
    /** 桌码里带的随机串，客人扫码时靠它认出是哪张桌 */
    private String qrToken;
    /** 排序，小的在前 */
    private Integer sort;
    /** 0.7.2 是否为占桌复台自动生成的隔离临时桌台（如 A1-复1），清台后自动停用 */
    private Boolean tempReopen;

}
