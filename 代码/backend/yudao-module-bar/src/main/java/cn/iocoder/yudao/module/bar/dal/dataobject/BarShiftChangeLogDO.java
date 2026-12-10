package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 备用金、实点现金的一次改动。只增不改，交班单上写明谁几点从多少改成多少。
 */
@TableName("bar_shift_change_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShiftChangeLogDO extends BaseDO {

    /** 改的是备用金 */
    public static final int FIELD_FLOAT = 1;
    /** 改的是实点现金 */
    public static final int FIELD_CASH_COUNTED = 2;

    /** 开班时：填的跟固定备用金不一样 */
    public static final int STAGE_OPEN = 1;
    /** 营业中店主改 */
    public static final int STAGE_RUNNING = 2;
    /** 交班后店主改 */
    public static final int STAGE_CLOSED = 3;

    @TableId
    private Long id;
    /** 哪一班 */
    private Long shiftId;
    /** 改的是什么：1 备用金 2 实点现金 */
    private Integer field;
    /** 什么时候改的：1 开班时 2 营业中店主改 3 交班后店主改 */
    private Integer stage;
    /** 从多少，单位：分。开班那一行的"从"是固定备用金 */
    private Integer fromAmount;
    /** 改成多少，单位：分 */
    private Integer toAmount;
    /** 谁改的 */
    private Long changedBy;
    /** 几点改的 */
    private LocalDateTime changedAt;

}
