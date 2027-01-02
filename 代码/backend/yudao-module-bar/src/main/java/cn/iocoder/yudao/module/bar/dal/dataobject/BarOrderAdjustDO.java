package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 退单和赠送的记录：谁、什么时候、把哪样酒退了或送了几份、为什么。只增不改，老板和交班单都从这里看。
 *
 * 整改 D 起多记三样：这条退单算不算出品后退（afterMade）、谁把已出品的一轮改成了"未出品"（madeSetBy；12-09 以前只有反结账中能改）、
 * 按预设优惠送的（和退掉这种送的）当时那条优惠的名字（promoName）。
 * 送了又退只算一次：数"赠送多少"的地方一律用"赠送记录 − 退掉的送出去的那几份（fromGift 的退单，靠 refId 找回原来那条赠送）"。
 */
@TableName("bar_order_adjust")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderAdjustDO extends BaseDO {

    /** 退单：这份酒不要了，不收钱，也不算出品 */
    public static final int TYPE_VOID = 1;
    /** 赠送：这份酒照出，不收钱 */
    public static final int TYPE_GIFT = 2;
    /** 退单选的是"先退收钱的"（不选也是它） */
    public static final int VOID_PART_CHARGED = 1;
    /** 退单选的是"只退送出去的" */
    public static final int VOID_PART_GIFT = 2;

    @TableId
    private Long id;
    private Long orderId;
    private Long batchId;
    private Long itemId;
    /** 类型：1 退单 2 赠送 */
    private Integer type;
    /** 当时的酒名 */
    private String productName;
    /** 几份 */
    private Integer quantity;
    /** 按原价算值多少钱，单位：分 */
    private Integer amount;
    /** 原因 */
    private String reason;
    /** 谁操作的（结账页代选员工赠送时记赠额归属员工 userId） */
    private Long operatedBy;
    /** v1.7.0 #1：代操作人 userId（结账页选人赠送时记录实际点击操作的收银员/员工） */
    private Long proxyBy;
    private LocalDateTime operatedAt;
    /** 退单、赠送时属于哪一班 */
    private Long shiftId;
    /** 退单、赠送时属于哪个营业日 */
    private LocalDate bizDate;
    /** 按哪条预设优惠送的。手动赠送的是空。退掉这种送的那条退单不写它（用量从赠送记录数，免得混） */
    private Long promoId;
    /** 按预设优惠送的（和退掉这种送的）：当时那条优惠的名字。交班单、明细里显示，核心不用去查预设优惠的表 */
    private String promoName;
    /** 退单退掉的是送出去的那几份（老的退单都是 false，当"退的是收钱的"） */
    private Boolean fromGift;
    /** 退掉的是送出去的：退的是哪一条赠送记录 */
    private Long refId;
    /**
     * 一次退单拆成了几条（退到收钱的和送出去的，或者送出去的分属几条赠送）：第二条起记第一条的编号；第一条和没拆的是空。
     * 操作编号只写在第一条上，核对"这个编号做过没有"时把串在它后面的几条一起取出来比
     */
    private Long splitOf;
    /**
     * 这条退单算出品后退：退单那一刻这一轮已经出品了，而且不是反结账时的补单那一轮（整改 D）。赠送的不用这一栏。
     * 老的退单都是 false（当出品前退）
     */
    private Boolean afterMade;
    /** 反结账中，这一轮已出品、却被店员改成"未出品"的人（这次退单就不算出品后退）；照数据走的是空 */
    private Long madeSetBy;
    /**
     * 这一次退单选的是哪种：1 先退收钱的（VOID_PART_CHARGED）、2 只退送出去的（VOID_PART_GIFT）。一次退单拆成几条的，每条都记同一个。
     * 核对"这个操作编号做过没有"时严格比它（见 BarAdjustService.done）。赠送、整改 D 核对之前的老退单是空
     */
    private Integer voidPart;
    /** 操作编号：前端每次操作带一个，同一个编号只做一次（防连点、防重试）。一次退单拆成几条时只写在第一条 */
    private String requestId;

}
