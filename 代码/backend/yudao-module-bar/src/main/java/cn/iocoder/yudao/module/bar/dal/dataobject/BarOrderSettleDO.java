package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 结清记录：每次结清记一条（正），每次反结账记一条（负：把那次结清原样抄一份，冲掉它）。只增不改。
 * 每一条存下当时这张单的样子；业绩、提成、单数、份数、优惠都按它自己存下的样子算，不看单子现在的样子。
 * 整改 C 起多存套餐部分和团购优惠（老记录是 0）。怎么写、怎么算见 BarSettleService。
 * 整改 D 起优惠拆成五样：打折、减免、预设优惠、抹零、团购优惠，加起来 = 合计 − 应收；四个位置各记是谁给的
 * （rateBy、reduceBy、wipeBy、promoBy，discountBy 不再写）；每样酒多记预设优惠让掉的（promoOff）、规格、单价。
 * 反结账记录要把这些整条照抄（以后再加栏，反结账也要自动带上）。每个人、每一行分到多少只在 BarShareService 里摊。
 */
@TableName(value = "bar_order_settle", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderSettleDO extends BaseDO {

    /** 结清 */
    public static final int TYPE_SETTLE = 1;
    /** 反结账：冲掉 refId 那一次结清 */
    public static final int TYPE_REOPEN = 2;

    @TableId
    private Long id;
    /** 哪张单 */
    private Long orderId;
    /** 类型：1 结清 2 反结账 */
    private Integer type;
    /** 反结账冲掉的是哪一条结清记录。结清的这里是空 */
    private Long refId;
    /** 当时的桌号 */
    private String tableNo;
    /** 当时的人数 */
    private Integer guests;
    /** 谁开的台 */
    private Long openedBy;
    /** 当时的合计，单位：分 */
    private Integer totalAmount;
    /** 当时的手动整单折扣，百分数（用着预设优惠时是 100） */
    private Integer discountRate;
    /** 当时的手动减免，单位：分（用着预设优惠时是 0） */
    private Integer reduceAmount;
    /** 当时抹没抹零 */
    private Boolean wipeZero;
    /** 手动打折让掉多少，单位：分 */
    private Integer rateOff;
    /** 手动减免让掉多少，单位：分（1.4.0 #14b 起与门店代金券 voucherOff 独立存储） */
    private Integer reduceOff;
    /** 1.4.0 #14b：门店会员代金券独立抵扣额（分），与手动减免分离防双算 */
    private Integer voucherOff;
    /** 预设优惠（打折、满减）让掉多少，单位：分（整改 D）。整改 D 之前的记录补数据时从打折、减免里挪过来 */
    private Integer promoOff;
    /** 1.0.5 Batch 4A（3A）：结清时启用会员价绑定的会员卡 ID */
    private Long memberPriceCardId;
    /** 1.0.5 Batch 4A（3A）：结清时整单会员价优惠额（分） */
    private Integer memberPriceOff;
    /** 抹零让掉多少，单位：分。打折、减免、预设优惠、抹零、团购优惠五样加起来 = 合计 − 应收 */
    private Integer wipeOff;
    /** 当时的套餐部分（没退的团购套餐行金额之和），单位：分（整改 C）。老记录是 0 */
    private Integer grouponAmount;
    /** 当时的团购优惠（代金券抵掉的 − 售价），单位：分（整改 C）。应收 = 合计 − 打折 − 减免 − 预设优惠 − 抹零 − 它。老记录是 0 */
    private Integer grouponOff;
    /** 应收，单位：分 */
    private Integer payAmount;
    /**
     * 0.6.4 结清那一刻单上会员卡扣卡收的钱（结清前退回卡里的减掉），单位：分。这一截不算业绩、不算提成（充卡时已经算过了），
     * 怎么从每一行上剔掉见 BarShareService 开头第四部分。老记录由建表脚本 081 补；反结账记录原样照抄
     */
    private Integer memberPaid;
    /** 0.9.3 结清那一刻会员卡扣的本金、赠送（分），两个加起来 = memberPaid。老记录是 0（加起来对不上时引擎当全是本金，见 BarEffectivePerf） */
    private Integer memberPrincipalPaid;
    private Integer memberGiftPaid;
    /** 0.9.3 结清那一刻冻结的门店"支付方式计提"开关（JSON）。空 = 0.9.3 之前的老记录，按 0.6.4 口径（会员卡扣款不计提） */
    private String payCommissionJson;
    /** 0.9.3 结清那一刻按冻结的开关算出的"不计提的支付方式收的钱"（分，M不），夹在 0 和应收之间。空 = 老记录（当 memberPaid） */
    private Integer payNocommAmount;
    /** 1.3.0 Slice 3（Helium P0-2）：结清那一刻按逐笔收款冻结的支付方式快照 JSON，空 = 老记录自动回退旧 Frozen.of 逻辑 */
    private String payMethodSnapshotJson;
    /** 6.2 低消补差：结清时合计不到低消、补上的那一截。已经含在应收里 */
    private Integer minDiff;
    /** 1.5.0 #13 结清时冻结的桌台业绩起算门槛（分，0=不限；反结账原样照抄） */
    private Integer perfThresholdFen;
    /** 1.5.0 #13 结清时冻结的是否作用于营销业绩 */
    private Boolean perfThresholdMkt;
    /** 1.5.0 #13 结清时冻结的是否作用于点单业绩 */
    private Boolean perfThresholdWaiter;
    /** 6.2 签单那一刻记的、钱还没回来：不算单数、业绩、提成。回款时另记一条不带这个标记的（见 BarSettleService） */
    private Boolean creditPending;
    /** 不再写（整改 D 起拆成下面四个人）。整改 D 之前是"谁给的优惠"（最后改的人） */
    private Long discountBy;
    /** 手动打折是谁打的（整改 D）。交班单上打折让的记在他头上 */
    private Long rateBy;
    /** 手动减免是谁减的 */
    private Long reduceBy;
    /** 谁抹的零 */
    private Long wipeBy;
    /** 谁用的预设优惠 */
    private Long promoBy;
    /** 用的哪条预设优惠（打折、满减） */
    private Long promoId;
    /** 那条预设优惠当时的名字 */
    private String promoName;
    /** v1.1.2 #3 结清时叠加的多活动明细 JSON（[{promoId,name,off}]；老记录为 NULL 自动回退单槽位） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<PromoSnap> promosJson;
    /** 当时每样酒的样子。不给初值：这张表只增不改，免得有人拿只填了编号的对象 updateById 把它冲成空的 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Item> items;
    /** 提成按哪个时刻生效的规则算：这张单第一次结清的时刻 */
    private LocalDateTime ruleAt;
    /** 发生时属于哪一班。老数据、没班时是空 */
    private Long shiftId;
    /** 发生时属于哪个营业日 */
    private LocalDate bizDate;
    /** 谁结清的、谁反结账的。老数据是空 */
    private Long operatedBy;
    /** 什么时候 */
    private LocalDateTime operatedAt;
    /** 1.1.0 Batch 3 Helium P0-1：结清/反结账时管库存酒水净基准数量快照 JSON（{"productId": baseQty}） */
    private String stockSnapshotJson;

    /**
     * 结清那一刻的一样酒。金额单位是分。
     * 整改 C 起只存单点（kind 0）和团购套餐那一行（kind 1）；套餐里的杯金额是 0，不进来。
     * 老记录没有 kind、grouponId，读出来是空，按单点算（用 BarOrderItemDO.kindOf）。
     * 整改 D 起多存 promoOff、specText、unitPrice；老记录没有，promoOff 当 0（算出来跟原来一分不差）
     */
    @Data
    public static class Item {
        /** 订单明细的编号 */
        private Long itemId;
        /** 哪款商品。团购套餐那一行是 0 */
        private Long productId;
        private String productName;
        /** 选的规格，给人看的，比如"少冰 · 添加利"（整改 D：结清后退款选杯时认得出是哪一杯）。老记录是空 */
        private String specText;
        /** 下单时的单价（含规格加价）（整改 D）。老记录是空 */
        private Integer unitPrice;
        /** 谁点的。业绩、提成记在这个人名下；客人自助是空（记在 BarShareService.SELF_ORDER 下） */
        private Long orderedBy;
        /** 收钱的份数 = 点的 − 退的 − 送的 */
        private Integer chargeQty;
        /** 金额 = 单价 × 收钱的份数 */
        private Integer amount;
        /**
         * 这一样被预设优惠（打折、满减）让掉多少（整改 D）。业绩、提成按"金额 − 它"（折后底数）摊，
         * 所以预设优惠只落在打了折的那几杯上。套餐那一行是 0；老记录是空，当 0
         */
        private Integer promoOff;
        /** 1.0.5 Batch 4A（3A）：结清时本行会员价优惠额（分）。老记录是空，当 0 */
        private Integer memberOff;
        /** 1.0.5 Batch 4A（4A）：下单时会员卡限卡策略快照（0全卡 1仅本金 2仅赠金 3禁卡） */
        private Integer memberPayPolicy;
        /** 哪一种：0 单点 1 团购套餐（见 BarOrderItemDO）。老记录是空，按单点算 */
        private Integer kind;
        /** 团购套餐那一行：哪个团购项目（提成规则里单设的套餐按它找） */
        private Long grouponId;
        /** 0.9.3 结清那一刻这款商品"是否计提"（营销业绩开关，抄的酒单上的开关）。老记录、套餐那一行是空，当计提 */
        private Boolean commissionable;
        /** 1.3.0 Slice 4（Carbon P1-3）：结清那一刻这款商品"是否计入服务员点单/阶梯业绩"快照。老记录是空，回退兼容旧口径 */
        private Boolean countOrderPerf;
        /** 1.1.2 #10：结清快照 — 促销员与促销提成配置（双轨独立，反结账原样照抄） */
        private Long promoterId;
        private String promoterName;
        private Integer promoCommMode;
        private Integer promoCommAmount;
        private Integer promoCommRateBp;
    }

    /** v1.1.2 #3 结清快照 — 叠加的多活动明细（单条反结账时 BeanUtils 整表照抄） */
    @Data
    public static class PromoSnap {
        private Long promoId;
        private String name;
        private Integer off;
        /** 经手员工 userId（系统自动挂载为 null），供交班单精准归责 */
        private Long by;
    }

}
