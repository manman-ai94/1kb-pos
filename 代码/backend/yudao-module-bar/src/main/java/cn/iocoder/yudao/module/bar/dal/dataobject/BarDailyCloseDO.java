package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 1.4.0 Slice 6（#22/#23）：收银日结台账。
 * 每次收银日结通过全部阻断校验后落库一条（request_id 租户内唯一幂等），关联自动盲盘交班班次（可空）与当日三大财务快照。
 */
@TableName("bar_daily_close")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarDailyCloseDO extends BaseDO {

    @TableId
    private Long id;
    /** 营业日（06:00 切日） */
    private LocalDate bizDate;
    /** 自动盲盘交班关联的班次 ID（执行日结时若已无开放班次则为空） */
    private Long shiftId;
    /** 执行日结的操作人 userId */
    private Long operatorId;
    /** 实点现金（分；无开放班次时为空） */
    private Integer cashCounted;
    /** 班次应有现金（分；无开放班次时为空） */
    private Integer cashExpected;
    /** 现金差额 = 实点 − 应有（分；无开放班次时为空） */
    private Integer cashDiff;
    /** 当日营业额折后快照（分） */
    private Long turnoverFen;
    /** 当日营业实收快照（分） */
    private Long actualRevFen;
    /** 当日收款总额快照（分） */
    private Long totalReceivedFen;
    /** 日结完成时间 */
    private LocalDateTime closedAt;
    /** 幂等请求编号（同租户唯一） */
    private String requestId;

}
