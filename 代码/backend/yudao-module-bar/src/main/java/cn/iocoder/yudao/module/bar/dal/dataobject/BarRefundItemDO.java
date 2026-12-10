package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 结清之后按杯退的一笔退款，勾了哪几杯（整改 D）：每样酒一条，只增不改。
 * 一笔退款的几条加起来正好等于退款金额；业绩、提成只从这几样酒的点单人头上扣（见 BarShareService）。出品数不变：退款只退钱。
 * 只能勾单点的酒（团购套餐那一行和套餐里的杯不能勾：套餐要退，先反结账、退券、退单）。
 */
@TableName("bar_refund_item")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarRefundItemDO extends BaseDO {

    @TableId
    private Long id;
    /** 哪一笔退款 */
    private Long refundId;
    /** 哪张单 */
    private Long orderId;
    /** 从哪一次结清里退（跟退款上的 settleId 一样） */
    private Long settleId;
    /** 哪样酒（订单明细的编号） */
    private Long itemId;
    /** 当时是哪款酒 */
    private Long productId;
    /** 当时的酒名 */
    private String productName;
    /** 谁点的（扣谁的业绩）。客人自助是空 */
    private Long orderedBy;
    /** 勾了几杯 */
    private Integer quantity;
    /** 这笔退款里摊到这样酒上的钱，单位：分 */
    private Integer amount;

}
