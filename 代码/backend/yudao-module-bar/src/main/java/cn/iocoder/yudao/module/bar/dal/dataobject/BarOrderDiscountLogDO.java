package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 单上优惠的一次改动（整改 D）：打折、减免、抹零、用或取消预设优惠、手动和预设互相换掉、退单后减免自动降。
 * 只增不改，结账页能翻。怎么写见 BarDiscountLogService。
 */
@TableName("bar_order_discount_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderDiscountLogDO extends BaseDO {

    /** 手动打折 */
    public static final int ACTION_RATE = 1;
    /** 手动减免 */
    public static final int ACTION_REDUCE = 2;
    /** 抹零（或取消抹零） */
    public static final int ACTION_WIPE = 3;
    /** 用预设优惠（打折、满减；打折满减之间直接换也记这个） */
    public static final int ACTION_PROMO_APPLY = 4;
    /** 取消预设优惠 */
    public static final int ACTION_PROMO_REMOVE = 5;
    /** 手动折扣和预设优惠互相换掉 */
    public static final int ACTION_REPLACE = 6;
    /** 退单后减免超出给的人的权限，自动降到正好够（系统做的，operatedBy 是空） */
    public static final int ACTION_AUTO_LOWER = 7;
    /** 这条优惠已经删了，自动取消（只有补数据之前没存样子的老单会碰上） */
    public static final int ACTION_PROMO_GONE = 8;
    /** 1.0.5 Batch 4A（3A）：结账动态会员价绑定或取消 */
    public static final int ACTION_MEMBER_PRICE = 9;

    @TableId
    private Long id;
    /** 哪张单 */
    private Long orderId;
    /** 改了什么：见上面 ACTION_ 开头的几个 */
    private Integer action;
    /** 改之前，给人看的：无、8 折、减 ¥20、熟客 9 折 */
    private String beforeText;
    /** 改之后，给人看的 */
    private String afterText;
    /** 谁改的；系统自动的是空 */
    private Long operatedBy;
    /** 几点 */
    private LocalDateTime operatedAt;
    /** 当时进行中的那一班（只读一下，不按住、不开班：改优惠不动钱）。没有班是空 */
    private Long shiftId;
    /** 当时的营业日 */
    private LocalDate bizDate;

}
