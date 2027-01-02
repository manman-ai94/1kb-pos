package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 订单明细：一轮里的一样酒。名字、价格是下单那一刻抄下来的，以后改酒单不影响旧单。
 *
 * 整改 C 起分三种（kind）；1.0.5 Batch 4B 新增店内商品套餐（kind=KIND_NORMAL 且 isCombo=true）：
 * - 管钱的（{@link #countsForMoney}）：kind 0（含店内套餐父行）和 kind 1（团购套餐）；kind 2 子杯永远 0 元。
 * - 管活的（{@link #countsForOps}）：普通单点（kind 0 且非店内套餐）和 kind 2 子杯；团购/店内套餐父行不算出品杯数、不直接存酒。
 * - 套餐父行（{@link #isBundleParent}）：kind 1 或 isCombo=true；退单时整份联动旗下 parent_id 子杯；kind 2 子杯严禁单独退/赠/换/按品勾选。
 * 团购套餐那一行的 productId 是 0；店内套餐父行保留真实 bar_product.id (product_type=1)。
 */
@TableName(value = "bar_order_item", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderItemDO extends BaseDO {

    /** 单点：酒单上的一款酒 */
    public static final int KIND_NORMAL = 0;
    /** 团购套餐：这一行带钱（团购价 × 份数），不算出品份数 */
    public static final int KIND_SET = 1;
    /** 套餐里的一杯：出品用，金额 0 */
    public static final int KIND_IN_SET = 2;

    /** 1.0.5 Batch 4A（4A）：会员卡限卡策略快照 */
    public static final int MEMBER_PAY_ALL = 0;
    public static final int MEMBER_PAY_PRINCIPAL = 1;
    public static final int MEMBER_PAY_GIFT = 2;
    public static final int MEMBER_PAY_FORBIDDEN = 3;

    @TableId
    private Long id;
    private Long orderId;
    private Long batchId;
    /** 哪一种：0 单点（含店内商品套餐父行） 1 团购套餐 2 套餐里的一杯。数据库里默认 0；刚 new 出来没设的是空，按单点算（见 kindOf） */
    private Integer kind;
    /** 1.0.5 Batch 4B：是否店内商品套餐父行（仅 kind=0 可为 true；承接全部金额/会员价/4桶限卡/5A提成，出品与存酒由 kind=2 子杯承担） */
    private Boolean isCombo;
    /** 套餐里的一杯：属于哪一行套餐（订单明细的编号） */
    private Long parentId;
    /** 团购套餐那一行：哪个团购项目 */
    private Long grouponId;
    /** 团购套餐那一行：下单时项目属于哪个平台，1 美团 2 抖音（抄下来，项目以后改了删了也认得出） */
    private Integer grouponPlatform;
    /** 哪款商品。团购套餐那一行是 0 */
    private Long productId;
    /** 1.0.5 Batch 1：下单所选 SKU ID（可空兼容老单） */
    private Long skuId;
    /** 1.0.5 Batch 1：下单所选 SKU 名称快照 */
    private String skuName;
    /** 1.1.0 Batch 3 Helium P1-12：下单所选 SKU 与基准单位换算倍率快照（默认 1） */
    private Integer unitRatio;
    /** 下单时的名称 */
    private String productName;
    /** 下单时的图片 */
    private String picUrl;
    /** 选的规格，给人看的，比如"少冰 · 添加利" */
    private String specText;
    /** 选的规格 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<ChosenSpec> specs;
    /** 下单时的单价（含规格加价与做法加价），单位：分 */
    private Integer unitPrice;
    /** 1.0.5 Batch 3：下单时 SKU 基础单价（分，不含做法加价；供会员价替换底价保留加价用） */
    private Integer origUnitPrice;
    /** 1.0.5 Batch 4A（3A）：下单时 SKU 会员价快照（分，空=无会员价） */
    private Integer memberUnitPrice;
    /** 1.0.5 Batch 3：每份做法加价合计（分）；总额 = (origUnitPrice + specsDelta + recipeExtraUnit) * quantity */
    private Integer recipeExtraUnit;
    /** 1.0.5 Batch 3：下单做法不可变快照 JSON 数组 */
    private String recipeSnapshot;
    /** 1.0.5 Batch 4B：下单时店内套餐分组与实选组件不可变快照 JSON */
    private String comboSnapshot;
    /** 点了几份。退单、赠送都不改这个数 */
    private Integer quantity;
    /** 退掉了几份 */
    private Integer voidQuantity;
    /**
     * 退掉的里面，有几份是出品之后才退的（出品后退，整改 D）。出品份数 = 点的 − 退的 + 它。
     * 团购套餐那一行是 0，记在下面几杯上（退几份套餐 × 每份几杯）
     */
    private Integer voidMadeQuantity;
    /** 0.9.0 #2 退掉的里面原本是赠品的份数（让赠品退品留在「赠送」页签灰杠展示） */
    private Integer voidGiftQuantity;
    /** 送了几份（不收钱） */
    private Integer giftQuantity;
    /** 套餐里的一杯：每份套餐里有几杯。退几份套餐，这几杯就跟着退"几份 × 它"杯 */
    private Integer setQty;
    /** 金额 = 单价 × 要收钱的份数（点的 − 退的 − 送的），单位：分 */
    private Integer amount;
    /**
     * 这一样被预设优惠（打折、满减）让掉多少，单位：分（整改 D）。单上的 promoOff 等于各样之和。
     * 不在时段、不在范围的，团购套餐那一行和套餐里的杯都是 0；用着手动折扣的单全是 0
     */
    private Integer promoOff;
    /** 1.0.5 Batch 4A（3A）：启用会员价后本行会员价优惠额（分；与 promoOff 同行取更低不叠加，且不打折做法加价） */
    private Integer memberPriceOff;
    /**
     * 谁点的，业绩记在这个人名下。客人自己扫码点的是空（第 2 批才有），算"客人自助"，
     * 业绩、提成里记在 BarShareService.SELF_ORDER（0）名下。读它的代码一律先判空
     */
    private Long orderedBy;
    /** 6.2 挂起：先下单、晚点再叫吧台做 */
    private Boolean held;
    /** 0.9.0 #9 换品高价挂起待补差（付清差价后自动解除挂起出吧台票） */
    private Boolean swapDiffPending;
    /** 0.9.0 #9 本行换品待补差额（单位：分） */
    private Integer swapDiffAmount;
    /** 0.9.0 #9 关联换品审批单编号 */
    private Long swapRequestId;
    /** 6.2 催单的时间 */
    private java.time.LocalDateTime rushedAt;
    /** 6.2 按品分账付过了（只是给人看的标记，钱照旧按整张单算） */
    private Boolean paidMark;
    /** 6.2 跨桌赠酒：来自谁（"A1 桌"或者"神秘邻桌"）、附言。不是赠酒是空 */
    private String crossFrom;
    private String crossNote;
    /**
     * 0.6.7 开台例送的那一行（店里的规则送的，不是哪个员工送的）：单价 0、整行都算送的（giftQuantity = quantity），金额 0，
     * 不写赠送记录（不占谁的赠送额度、不进赠送的统计）。照常出品。规矩见 BarOpenGiftService
     */
    private Boolean openGift;
    /** 1.0.5 Batch 1：下单时出品档口快照（1 吧台 2 厨房 3 前厅） */
    private Integer stationId;
    /** 1.0.5 Batch 1：下单时是否计入低消快照（默认 true） */
    private Boolean countMinSpend;
    /** 1.0.5 Batch 1：下单时是否计入点单业绩快照（默认 true） */
    private Boolean countOrderPerf;
    /** 1.0.5 Batch 1：下单时是否计入营销业绩快照（默认 true） */
    private Boolean countMktPerf;
    /** 1.0.5 Batch 4A（4A）：下单时会员卡限卡策略快照（0全卡 1仅本金 2仅赠金 3禁会员卡） */
    private Integer memberPayPolicy;
    /** 1.0.5 Batch 2：下单扣减数量估清时的营业日 */
    private java.time.LocalDate soldoutBizDay;
    /** 1.0.5 Batch 2：下单扣减数量估清时的 epoch 版本号 */
    private Integer soldoutEpoch;
    /** 1.0.5 Batch 2：下单从数量估清扣减的份数 */
    private Integer soldoutDeductedQty;
    /** 1.0.5 Batch 2：已回补至数量估清的份数（防多次部分退单超额回补） */
    private Integer soldoutRestoredQty;
    /** 1.1.2 #10：促销员 userId 快照（可空；与点单服务员 orderedBy 双轨独立） */
    private Long promoterId;
    /** 1.1.2 #10：促销员姓名快照 */
    private String promoterName;
    /** 1.1.2 #10：下单时促销提成模式快照（0 不计 / 1 固定额 / 2 比例 / 3 固定额+比例） */
    private Integer promoCommMode;
    /** 1.1.2 #10：下单时每份固定促销提成快照（分） */
    private Integer promoCommAmount;
    /** 1.1.2 #10：下单时促销提成比例快照（万分之几） */
    private Integer promoCommRateBp;
    /** v1.7.0 #1：继续点单追加同批次幂等编号 */
    private String appendRequestId;

    /** 明细是哪一种：空（刚 new 出来没设的、老记录）按单点算 */
    public static int kindOf(Integer kind) {
        return kind == null ? KIND_NORMAL : kind;
    }

    /** 是否店内商品套餐父行（仅 kind=0 且 isCombo=true） */
    public static boolean isCombo(BarOrderItemDO it) {
        return it != null && kindOf(it.getKind()) == KIND_NORMAL && Boolean.TRUE.equals(it.getIsCombo());
    }

    /** 管钱的（应收/业绩/提成/会员价/4桶限卡/低消）：普通单点 + 店内套餐父行 + 团购套餐父行 */
    public static boolean countsForMoney(BarOrderItemDO it) {
        if (it == null) return false;
        int k = kindOf(it.getKind());
        return k == KIND_NORMAL || k == KIND_SET;
    }

    /** 管活的（出品/档口票/杯数统计/选酒存酒）：普通单点（非店内套餐父行）+ 套餐子杯 */
    public static boolean countsForOps(BarOrderItemDO it) {
        if (it == null) return false;
        int k = kindOf(it.getKind());
        return (k == KIND_NORMAL && !Boolean.TRUE.equals(it.getIsCombo())) || k == KIND_IN_SET;
    }

    /** 是否套餐父行（团购套餐 kind=1 或 店内商品套餐 isCombo=true） */
    public static boolean isBundleParent(BarOrderItemDO it) {
        if (it == null) return false;
        int k = kindOf(it.getKind());
        return k == KIND_SET || (k == KIND_NORMAL && Boolean.TRUE.equals(it.getIsCombo()));
    }

    /** 是否套餐子杯（kind=2，金额恒 0，只能随父行联动） */
    public static boolean isBundleChild(BarOrderItemDO it) {
        return it != null && kindOf(it.getKind()) == KIND_IN_SET;
    }

    /** 选中的一个规格：哪一组、选了哪个、加了多少钱 */
    @Data
    public static class ChosenSpec {
        private String group;
        private String option;
        /** 加价，单位：分 */
        private Integer priceDelta;
    }

}
