package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 零散开销：进货、冰块水果、维修这些，随手记一笔。记在付钱的那一个营业日。
 * 删了不真删：记下谁几点删的（removedBy、removedAt），列表里划线留痕，算钱的地方只算没删的。
 */
@TableName("bar_ledger_expense")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarLedgerExpenseDO extends BaseDO {

    @TableId
    private Long id;
    /** 类别：1 进货 2 冰块水果 3 维修 4 其他（常量见 BarCashExpenseDO） */
    private Integer category;
    /** 花了多少，单位：分 */
    private Integer amount;
    private String note;
    /** 哪天花的（补记以前的，记成那天中午） */
    private LocalDateTime spentAt;
    /** 记在哪个营业日：今天记的就是今天的营业日，补记的就是补的那一天 */
    private LocalDate bizDate;
    /** 谁记的 */
    private Long spentBy;
    /**
     * 哪个营业日动手记的（"今天记的"按它）。补记昨天的，bizDate 是昨天、这里是今天。
     * 库里这一栏可空：BarLedgerService.addExpense 每次都写上；整改 E 之前的老数据补成创建那天（sql/bar/053_backfill_e.sql）
     */
    private LocalDate recordDate;
    /** 谁删的。没删的是空 */
    private Long removedBy;
    /** 什么时候删的。没删的是空 */
    private LocalDateTime removedAt;
    /** 操作编号：前端每次点"记下"带一个，同一个编号只记一笔（防连点、防重试） */
    private String requestId;

}
