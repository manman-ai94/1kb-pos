package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 营业中从钱箱里临时花的现金（买冰、买水果）。不记的话，交班时现金对不上。
 * 人人能记；删了不真删，记下谁几点删的，页面上划线显示，不算进应有现金。
 */
@TableName("bar_cash_expense")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCashExpenseDO extends BaseDO {

    /**
     * 类别。跟记账的零散开销同一套：放在核心这里，记账模块引用它（核心不依赖模块）
     */
    public static final int CATEGORY_STOCK = 1, CATEGORY_FRESH = 2, CATEGORY_REPAIR = 3, CATEGORY_OTHER = 4;

    @TableId
    private Long id;
    private Long shiftId;
    /** 花了多少现金，单位：分 */
    private Integer amount;
    /** 类别：1 进货 2 冰块水果 3 维修 4 其他。老数据都是 4 */
    private Integer category;
    /** 补一句说明，可以不填 */
    private String note;
    private Long spentBy;
    private LocalDateTime spentAt;
    /** 记在哪个营业日：就是那一班的营业日 */
    private LocalDate bizDate;
    /** 谁删的。没删的是空 */
    private Long removedBy;
    /** 什么时候删的。没删的是空 */
    private LocalDateTime removedAt;
    /** 操作编号：前端每次点"记上"带一个，同一个编号只记一笔（防连点、防重试） */
    private String requestId;

}
