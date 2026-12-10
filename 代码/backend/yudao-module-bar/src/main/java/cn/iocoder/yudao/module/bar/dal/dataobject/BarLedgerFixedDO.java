package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 固定开销：房租、工资、水电、其他，每个月填一次，按这个月的天数平摊到每一天。
 */
@TableName("bar_ledger_fixed")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarLedgerFixedDO extends BaseDO {

    @TableId
    private Long id;
    /** 哪个月，形如 2026-11 */
    private String month;
    /** 类别：1 房租 2 工资 3 水电 4 其他固定 */
    private Integer category;
    /** 这个月一共多少，单位：分 */
    private Integer amount;

}
