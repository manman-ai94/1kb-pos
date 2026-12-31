package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单：一桌从开台到结账是一张单。
 * 结清了不等于桌子空了：要点"清台"才空。结清的单可以反结账（改回进行中，改完再结清），见 BarOrderService。
 *
 * 单上的优惠分三个位置（整改 D），各记是谁给的；手动和预设同一时间只有一个在起作用，抹零跟谁都不冲突：
 * - 手动：discountRate、reduceAmount，谁打的折 rateBy、谁减的 reduceBy，manualFloor（退单后减免自动降看它）。用着预设优惠时是 100、0。
 * - 预设优惠（打折、满减）：promoId、promoName、promoRule（用的那一刻的样子）、promoOff（等于每样酒的 promoOff 之和），谁用的 promoBy。
 *   用着手动折扣时 promoOff 是 0。送酒的预设优惠不占这里（照旧是一条赠送记录）。
 * - 抹零：wipeZero，谁抹的 wipeBy。谁都能点，不看折扣权限。
 * 应收 = 抹零(max(0, round(N × 折扣 ÷ 100) − 减免 − promoOff)) + 套餐部分 − 团购优惠，N = 合计 − 套餐部分（见 BarPayService）。
 * discountBy 不再读写（整改 D 之前"最后改优惠的人"，老数据在补数据时记给了 rateBy、reduceBy、wipeBy、promoBy）。
 *
 * JSON 栏（promoRule）用 LambdaUpdateWrapper.set(...) 写时不走 JacksonTypeHandler：先用 JsonUtils.toJsonString 转成字符串再 set，
 * 清空就 set(null)；insert、updateById 写整个对象时 typeHandler 会生效，不用转。
 */
@TableName(value = "bar_order", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderDO extends BaseDO {

    /** 进行中：已开台，还没结账。reopenCount 大于 0 的是"反结账中" */
    public static final int STATUS_OPEN = 0;
    /** 已结账 */
    public static final int STATUS_PAID = 1;
    /** 已撤台：开了台又取消，没有消费 */
    public static final int STATUS_CANCELED = 2;
    /** 已并台：并到了另一张单上 */
    public static final int STATUS_MERGED = 3;
    /** 1.0.14 仅点单（吧台直点）虚拟桌台编号：不占物理桌（open_key=NULL），可多人并发直点 */
    public static final long QUICK_TABLE_ID = 0L;

    public boolean isQuickOrder() {
        return Long.valueOf(QUICK_TABLE_ID).equals(this.tableId);
    }

    @TableId
    private Long id;
    /** 哪张桌 */
    private Long tableId;
    /** 开台时的桌号 */
    private String tableNo;
    /** 人数 */
    private Integer guests;
    /** 这张单的总金额，单位：分。等于所有明细金额之和（含团购套餐那几行） */
    private Integer totalAmount;
    /**
     * 套餐部分（整改 C）：单上没退的团购套餐行金额之和，单位：分。不参加打折、减免、抹零、预设优惠；totalAmount 里照样含它。
     * 单点部分 = totalAmount − 它。改了它（点套餐、退套餐、并台）要先把内存里的 order 也设好，再通知"合计变了"
     */
    private Integer grouponAmount;
    /** 套餐券收了多少（还有效的），单位：分。套餐待收 = grouponAmount − 它（见 BarPayService） */
    private Integer grouponPaid;
    /** 手动整单折扣，百分数：100 是不打折，90 是 9 折，88 是 8.8 折。只打单点部分。用着预设优惠时是 100 */
    private Integer discountRate;
    /** 手动减免，再减多少钱，单位：分。只减单点部分。用着预设优惠时是 0 */
    private Integer reduceAmount;
    /**
     * 团购优惠（整改 C）：还有效的代金券"抵掉的 − 售价"之和，单位：分。应收里最后减掉它，不看折扣权限。
     * 没结清时跟着单子重算（见 BarVoucherFit），结清以后跟应收一起定死
     */
    private Integer grouponOff;
    /** 抹零：抹掉单点部分的角和分 */
    private Boolean wipeZero;
    /** 不再读写（整改 D 起拆成 rateBy、reduceBy、wipeBy、promoBy）。整改 D 之前是"谁给的优惠"（最后改的人） */
    private Long discountBy;
    /** 手动打折是谁打的 */
    private Long rateBy;
    /** 手动减免是谁减的 */
    private Long reduceBy;
    /** 谁抹的零 */
    private Long wipeBy;
    /**
     * 最后一次把手动折扣改深（或深度不变）的人当时的"最多优惠到几折"，百分数。退单后减免自动降看它：
     * 打完折再减免不能低于"N × 它 ÷ 100"（往上取整到分）。10（不限）和空（老数据）不降。改浅的那一次不换
     */
    private Integer manualFloor;
    /** 用了哪条预设优惠（打折、满减）。手动打折的是空 */
    private Long promoId;
    /** 用的时候那条优惠的名字 */
    private String promoName;
    /** 预设优惠（打折、满减）让掉多少，单位：分。等于这张单每样酒的 promoOff 之和；用着手动折扣时是 0 */
    private Integer promoOff;
    /** 1.0.14 人工撤销过活动折扣（1=不再自动重挂，除非人工手动重选） */
    private Boolean autoPromoRevoked;
    /** v1.1.2 #3 已人工撤销的自动活动 ID 黑名单（JSON，防钩子重挂单条被撤活动） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> revokedPromoIds;
    /** 1.0.5 Batch 4A（3A）：结账启用动态会员价绑定的会员卡 ID（null = 未启用会员价） */
    private Long memberPriceCardId;
    /** 1.0.5 Batch 4A（3A）：整单会员价优惠总额（分；每行仅替换 SKU 底价，不打折做法加价，与预设优惠同行取更低不叠加） */
    private Integer memberPriceOff;
    /** 1.0.6 Batch 3（#6）：会员代金券抵扣总额（分，纯优惠，严禁计入实收） */
    private Integer voucherDiscountAmount;
    /** 谁用的预设优惠 */
    private Long promoBy;
    /**
     * 用预设优惠的那一刻这条优惠的样子（含能用的岗位）。之后老板改了、停了、删了，这张单照旧按它算；
     * 谁能取消它也按它查（BarPermService.canUsePromoPositions），核心不用去读预设优惠的表。老数据（补数据之前）可能是空
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private PromoRule promoRule;
    /** v1.1.2 #3 多活动叠加列表 JSON（主槽 promoId/promoName/promoRule/promoBy/promoOff 同步保留兼容旧接口与看板） */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<AppliedPromo> appliedPromos;
    /** 收到过的钱，单位：分。等于所有"已收"的收款之和，退款不从这里减 */
    private Integer paidAmount;
    /** 退回去的钱，单位：分。等于这张单所有退款之和。真正落袋的 = 收到过的 − 退回去的 */
    private Integer refundAmount;
    /** 6.2 签单还没回款的，单位：分。结清时算已经"收了"；回款以后转成真的收款（见 BarPayService"签单挂账"） */
    private Integer creditAmount;
    /** 6.2 邻桌送的酒一共多少钱（原价，分）。已经含在合计里；算低消时拿掉 */
    private Integer crossAmount;
    /** 6.2 预订定金带进来多少（已经记成这张单的一笔收款），单位：分 */
    private Integer depositAmount;
    /** 6.2：0 普通的单 1 预订到店开的单 2 爽约没收定金记成的单（只有钱、没有酒） */
    private Integer reserveKind;
    /** 结清时的应收，单位：分。结清之后才有；反结账时清空，重新结清再记 */
    private Integer payAmount;
    /** 状态：0 进行中 1 已结账 2 已撤台 3 已并台 */
    private Integer status;
    /**
     * 占着这张桌时等于 tableId：进行中，或者结清了还没清台；清台、撤台、并台后清空。
     * 数据库里有唯一索引，保证一张桌同时只挂一张单
     */
    private Long openKey;
    /** 谁开的台 */
    private Long openedBy;
    /** 6.2 负责员工：这张桌的业绩归谁。空着就是谁点的归谁 */
    private Long staffId;
    /** 6.2 熟客手机尾号（4 位）、称呼、开台备注；0.7.3 #9 预订/开台登记完整手机号 */
    private String customerTail;
    private String customerName;
    private String reservePhone;
    private String remark;
    /** 6.2 待买单 */
    private Boolean precheck;
    /** 6.2 低消，单位：分。0 是没有。结账时合计不到的补差（见 BarPayService.minDiff） */
    private Integer minSpend;
    /** 1.5.0 #13 冻结的桌台业绩起算门槛（分，0=不限；主单开台复制，搭台子单置 0，续点扣减，转并台取 max） */
    private Integer perfThresholdFen;
    /** 1.5.0 #13 冻结的满额起算门槛是否作用于营销业绩 */
    private Boolean perfThresholdMkt;
    /** 1.5.0 #13 冻结的满额起算门槛是否作用于点单业绩 */
    private Boolean perfThresholdWaiter;
    /** 6.2 免低消、谁免的 */
    private Boolean minWaived;
    private Long minWaivedBy;
    /** 开台时间 */
    private LocalDateTime openedAt;
    /** 结账或撤台的时间 */
    private LocalDateTime closedAt;
    /** 结清时属于哪一班；撤台时有班也记（交班单上的"整单作废"用） */
    private Long closedShiftId;
    /** 清台的时间。结清了还没清台的是空 */
    private LocalDateTime clearedAt;
    /** 谁清的台 */
    private Long clearedBy;
    /** 反结账过几次。状态是进行中、这里大于 0，就是"反结账中" */
    private Integer reopenCount;
    /** 最近一次反结账的时间 */
    private LocalDateTime reopenedAt;
    /** 最近一次是谁反结账的 */
    private Long reopenedBy;
    /** 1.5.3 #7 复台/反结账时刻该单已有最大批次 ID（精确区分同秒复台后新增批次） */
    private Long reopenMaxBatchId;
    /** 并台时并到了哪张单 */
    private Long mergedInto;
    /**
     * 已结清没清台的桌上客人再点、在这张桌接了一张新单（BarOrderService.takeOver）：接的是哪张。
     * 吧台待办只算还占着桌的单，这张单上没出品的轮次顺着它找到还占着桌的那一张就照算（见 BarOrderService.pendingOwners）。
     * 别的单是空；加这一栏之前接过新单的老单也是空
     */
    private Long nextOrderId;
    /** 6.2 联台：联着哪张单。两张单都占着桌、互相指着才算数（见 BarOrderService"联台"） */
    private Long linkedOrderId;
    /** 6.2 搭台：这张桌上的第几张子单。主单是 0（见 BarOrderService"搭台"） */
    private Integer subNo;
    /** 6.2 搭台：同一拨的几张单记同一个编号（主单的编号）。没搭过台是空。低消按这一拨合计算（BarMinSpendService） */
    private Long sitId;
    /** 6.2 客人扫码自己开的桌（还没人认领时桌台上显示待认领） */
    private Boolean selfOpened;
    /** 1.1.0 Batch 1 系统自动抹零减免（分），收银员手动改抹零时清零并标 manualWipeTouched=true */
    private Integer autoWipeOff;
    /** 1.1.0 Batch 1 收银员是否手动改过抹零（true=不再自动覆写抹零） */
    private Boolean manualWipeTouched;
    /** 1.0.5 Carbon P0-1：仅内存模拟单（sim）使用——本轮仿真已从 totalAmount 扣掉的「不计低消」明细额，防 BarMinSpendService 查库二次扣减 */
    @TableField(exist = false)
    private Integer simRemovedNonMinSpend;

    /**
     * 用预设优惠那一刻这条优惠的样子（存在单上，JSON）。字段名跟 bar_promo 的栏一一对应，补老数据的 SQL 也按这几个键写。
     * 只有打折、满减会存（送酒不占单上的位置）
     */
    @Data
    public static class PromoRule {
        /** 方式：1 打折 2 满减（见 BarPromoDO） */
        private Integer type;
        /** 打几折，百分数：80 是 8 折。只有打折用 */
        private Integer rate;
        /** 能用这条优惠的酒：分类、某一款酒，带名字。空着就是整单 */
        private List<BarPromoDO.ScopeItem> scope;
        /** 满多少，单位：分。只有满减用 */
        private Integer threshold;
        /** 减多少，单位：分。只有满减用 */
        private Integer reduce;
        /** 星期几能用，比如 "1,2,3,4,7"（1 是周一）。空着就是每天；看每一轮的营业日 */
        private String days;
        /** 几点开始，比如 19:00。空着就是不限时段；看每一轮的下单时间 */
        private String startTime;
        /** 几点结束。比开始早就是跨过半夜 */
        private String endTime;
        /** 1.0.6 #10 活动有效日期区间、参与渠道与与会员优惠同享开关快照 */
        private java.time.LocalDate validStartDate;
        private java.time.LocalDate validEndDate;
        private Boolean allowScan;
        private Boolean allowCashier;
        private Boolean autoApplyScan;
        private Boolean autoApplyCashier;
        private Boolean stackWithMember;
        /** v1.1.2 #3 是否允许与其他活动叠加（用的那一刻快照） */
        private Boolean stackWithPromo;
        /** 1.0.13 #1：是否为系统「自动参与折扣」挂载（true 时活动停用/变更将自动撤回未收款在桌单；false 为人工点选不受停用影响） */
        private Boolean auto;
        /** 哪些岗位能用（用的那一刻的名单）。空着或空列表是只有店主能用 */
        private List<Long> positionIds;
    }

    /** v1.1.2 #3 单上叠加的一条预设优惠（打折/满减），存在 bar_order.applied_promos JSON 中 */
    @Data
    public static class AppliedPromo {
        private Long promoId;
        private String name;
        private PromoRule rule;
        /** 本条活动在本单当前分摊到的让利（分）；sum == order.promoOff == Σ item.promoOff */
        private Integer off;
        /** 谁点的（系统自动挂载为 null） */
        private Long by;
        /** 是否系统「自动参与」挂载 */
        private Boolean auto;
        /** 添加顺序（单调递增，用于同类别内稳定排序） */
        private Integer seq;
        /** v1.1.2 #3 命中的单点明细 ID（用于会员价按行精确判定同享/互斥；老行 null 按整单兜底） */
        private List<Long> itemIds;
    }

}
