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
import java.util.ArrayList;
import java.util.List;

/**
 * 班次。一家店同一时间只有一个进行中的班。交班的那一刻把这一班的账算好存下来，之后不再变
 * （交班后店主改实点现金、备用金、现金支出时，只重算存下来的现金那一块，见 BarShiftService）。
 */
@TableName(value = "bar_shift", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShiftDO extends BaseDO {

    public static final int STATUS_OPEN = 0;
    public static final int STATUS_CLOSED = 1;

    @TableId
    private Long id;
    /** 状态：0 进行中 1 已交班 */
    private Integer status;
    /** 进行中时是 1，交班后清空。数据库里有唯一索引，保证一家店同时只有一个进行中的班 */
    private Integer openKey;
    /** 备用金，单位：分 */
    private Integer floatAmount;
    /** 是不是系统自动开的班 */
    private Boolean autoOpened;
    /** 自动开班时在做什么：开台、点单、收款、到账、退款、退单、赠送、结清、反结账。手动开的是空 */
    private String autoAction;
    private Long openedBy;
    private LocalDateTime openedAt;
    /** 营业日：开班那一刻往前推 6 小时的日期，之后不变（见 BarBizDayService）。补老数据之前的老班是空 */
    private LocalDate bizDate;
    private Long closedBy;
    private LocalDateTime closedAt;
    /** 交班时实际点出来的现金，单位：分 */
    private Integer cashCounted;
    /** 这一班的实收，单位：分。交班后才有 */
    private Integer receivedAmount;
    /** 现金差额 = 实点 − 应有，单位：分。交班后才有 */
    private Integer cashDiff;
    /** 6.2：是不是盲盘交的 */
    private Boolean blind;
    /** 6.2：盲盘交了、等老板验收（验收仅作事后签字留痕，不阻断下一班开班） */
    private Boolean acceptPending;
    private Long acceptedBy;
    private LocalDateTime acceptedAt;
    /** 交班单 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Report report;

    /**
     * 一班的账，交班时整块存成 JSON。金额单位都是分。
     *
     * 整改 A 新加的几样（打折、减免、抹零分开，整单作废，反结账，未结、退单赠送、退款、改动的明细，模块加的块），
     * A 之前存下的老交班单里没有：列表读出来是空列表；打折、减免、抹零三样读出来是 0，
     * 这时三样加起来不等于 discountAmount（新交班单里一定相等），界面据此认出老交班单，不显示这三样。
     *
     * 整改 C 新加的团购那一块（grouponRows 起那几样，OperatorLine 的两个张数），C 之前存下的老交班单里没有：
     * 列表读出来是空列表、数读出来是 0，页面上不显示，不补算。
     *
     * 整改 D 新加的几样（预设优惠 promo 起那几样、出品后退 voidMade 那两样，OperatorLine 的 promoOff、promoAmount、voidMadeAmount，
     * AdjustLine 的 afterMade、madeSetByName、promoName），D 之前存下的老交班单里没有：读出来是 0、空列表、空，不补算。
     * 认老交班单（打折、减免、抹零没分开记）的办法改成：rateAmount + reduceAmount + wipeAmount + promoOffAmount 不等于 discountAmount 的就是老的
     * （D 之前的新交班单里 promoOffAmount 读出来是 0，那时预设优惠混在打折、减免里，等式照样成立）。
     */
    @Data
    public static class Report {
        /** 实收 = 收到的 − 退掉的 */
        private int received;
        private int wechat;
        private int alipay;
        private int cash;
        /** 团购券：本班收的减本班退的（净数）。等于 grouponRows 的金额加起来 */
        private int groupon;
        /** 1.3.0 Slice 3：计入实收的自定义方式净额（received = wechat + alipay + cash + groupon + otherRev） */
        private int otherRev;
        /** 1.3.0 Slice 3：不计入实收的非会员方式净额（单列非实收/优惠，不进 received 也不进 cashExpected） */
        private int nonRevAmount;
        /** 1.3.0 Slice 3：本班各支付方式明细（区分美团券/抖音券/自定义实收/非实收） */
        private List<MethodLine> methodDetails = new ArrayList<>();
        /** 结清了几张单：结清记录 − 反结账记录 */
        private int orderCount;
        private int refundCount;
        private int refundAmount;
        /**
         * 整单优惠合计：有优惠的单有几张，一共让了多少。整改 D 起是打折 + 减免 + 抹零 + 预设优惠的打折满减（promoOffAmount）四样
         * （跟最早"整单优惠"同一个意思；整改 A 那时是三样，因为预设优惠混在打折、减免里）。团购优惠、按优惠送的酒不在里面
         */
        private int discountCount;
        private int discountAmount;
        /** 手动打折：几单、让了多少 */
        private int rateCount;
        private int rateAmount;
        /** 手动减免：几单、让了多少（1.4.0 #14b 起与门店代金券 voucherAmount 独立存储） */
        private int reduceCount;
        private int reduceAmount;
        /** 1.4.0 #14b：门店会员代金券抵扣：几单、让了多少（结清正、反结账负；计入 discountAmount） */
        private int voucherCount;
        private int voucherAmount;
        /** 抹零：几单、让了多少 */
        private int wipeCount;
        private int wipeAmount;
        /**
         * 预设优惠里打折、满减让的（整改 D）：几单、让了多少（结清记录的 promo_off，结清正、反结账负）。不含按优惠送的酒。
         * discountAmount = rateAmount + reduceAmount + wipeAmount + promoOffAmount
         */
        private int promoOffCount;
        private int promoOffAmount;
        /** 1.0.5 Batch 4A（3A）：结账动态会员价优惠，几单、让了多少（结清记录的 member_price_off，结清正、反结账负） */
        private int memberPriceCount;
        private int memberPriceAmount;
        /**
         * 预设优惠一共用了几次、让了多少（整改 D，"优惠"那一格）：打折满减按结清记录数（让了 0 元的不算一次），
         * 加上按优惠送的酒（按原价；送了又退的冲掉钱、不减次数）。每一条的明细在 promos
         */
        private int promoCount;
        private int promoAmount;
        /** 每一条预设优惠这一班用了几次、让了多少，让得多的在前（整改 D） */
        private List<PromoLine> promos = new ArrayList<>();
        /** 手动赠送（整改 D 起扣掉送了又退的那几份；送在上一班、退在这一班的，这一班可能是负数）。按优惠送的不在这里，在"优惠"里 */
        private int giftCount;
        private int giftAmount;
        /** 退单（全部，含出品后退）。送了又退的那几份算在这里 */
        private int voidCount;
        private int voidAmount;
        /** 其中出品后退（整改 D）：退单那一刻这一轮已出品，几份、多少钱 */
        private int voidMadeCount;
        private int voidMadeAmount;
        /** 整单作废几单：点过酒、全退掉又撤了台的单，只数单数（钱已经算在退单里了） */
        private int cancelCount;
        /** 这一班里反结账了几次 */
        private int reopenCount;
        /**
         * 还没结的有几单、一共还差多少（只加还差大于 0 的）。这些单带到下一班。
         * 数的是单不是桌：反结账中、已经清了台的旧单跟桌上的新单可以是同一个桌号
         */
        private int unpaidCount;
        private int unpaidAmount;
        /** 现金这一本账：应有 = 备用金 + 现金收入 − 现金退款 − 现金支出（只算没删的） */
        private int floatAmount;
        private int cashIn;
        /** 0.6.0 这一班收的现金充值（会员卡，撤回的减掉）。算进应有现金；老的交班单里没有这一项就是 0 */
        private int cashTopup;
        /** 0.6.0 这一班会员卡扣卡收的（已经算在收款合计里） */
        private int member;
        private int cashRefund;
        private int cashExpense;
        private int cashExpected;
        /** 每个人的业绩 */
        private List<StaffLine> staff = new ArrayList<>();
        /** 优惠、赠送、退单、退款，各是谁做的、多少钱 */
        private List<OperatorLine> operators = new ArrayList<>();
        /** 这一班里的每一次反结账 */
        private List<ReopenLine> reopens = new ArrayList<>();
        /** 没结的单，逐张列（反结账中的就算还差 0 也列上） */
        private List<UnpaidLine> unpaid = new ArrayList<>();
        /** 退单、赠送，逐条 */
        private List<AdjustLine> adjusts = new ArrayList<>();
        /** 退款，逐条 */
        private List<RefundLine> refunds = new ArrayList<>();
        /** 备用金、实点现金的改动记录 */
        private List<ChangeLine> changes = new ArrayList<>();
        /** 增值模块加的块（现在只有存酒），通用格式，核心不认识里面是什么 */
        private List<Part> parts = new ArrayList<>();

        // ---------- 团购券（整改 C，免费核心，直接算在这里，不走 BarShiftReportHook） ----------

        /**
         * 按（平台，是不是手填）分行：本班收的团购券减本班退的（净数，一张一笔，张数就是笔数）。
         * 结清后在本班退的、以前收的券，在本班记负数。拿去跟美团经营宝、抖音来客当天的验券记录比
         */
        private List<GrouponRow> grouponRows = new ArrayList<>();
        /** 本班退了几张团购券（毛数，给"其中退券"用） */
        private int grouponRefundCount;
        /** 本班退的团购券一共多少（毛数） */
        private int grouponRefundAmount;
        /** 团购优惠：本班结清的单里有团购优惠的几单（结清记录记正的、反结账记负的，跟打折、减免、抹零同一个算法） */
        private int grouponOffCount;
        /** 团购优惠一共多少（代金券抵掉的 − 售价），结清记录记正的、反结账记负的 */
        private int grouponOffAmount;
        /** 本班收的团购券，逐条：同一次记的几张合成一行（按 groupon_batch_id），按记的先后 */
        private List<GrouponLine> groupons = new ArrayList<>();
    }

    /** 1.3.0 Slice 3：交班单按支付方式聚合明细行 */
    @Data
    public static class MethodLine {
        private Long payMethodId;
        private String name;
        private int legacyMethod;
        private Integer grouponPlatform;
        private boolean countInRev;
        private int amount;
    }

    @Data
    public static class StaffLine {
        private Long userId;
        private String name;
        private int amount;
        private int orderCount;
    }

    @Data
    public static class OperatorLine {
        private Long userId;
        private String name;
        /** 整单优惠合计：整改 D 起是打折 + 减免 + 抹零 + 预设优惠的打折满减（promoOff）四样 */
        private int discountAmount;
        /** 手动打折让了多少（按结清记录的 rate_by 记） */
        private int rateOff;
        /** 手动减免让了多少（按 reduce_by 记） */
        private int reduceOff;
        /** 抹零让了多少（按 wipe_by 记） */
        private int wipeOff;
        /** 预设优惠里打折、满减让的（按 promo_by 记，整改 D）。discountAmount = rateOff + reduceOff + wipeOff + 它 */
        private int promoOff;
        /** 预设优惠一共让了多少（整改 D）："优惠 ¥X" = promoOff + 他按优惠送出去的酒（按原价，送了又退的冲掉） */
        private int promoAmount;
        /** 手动赠送（扣掉送了又退的，冲抵记回原来送的人） */
        private int giftAmount;
        /** 退单（记在动手退的人头上） */
        private int voidAmount;
        /** 其中出品后退（整改 D，记在动手退的人头上） */
        private int voidMadeAmount;
        private int refundAmount;
        /** 本班这个人收了几张团购券（毛数，整改 C）。看谁收得特别多 */
        private int couponCount;
        /** 其中手填几张（毛数，整改 C） */
        private int couponManualCount;
    }

    /** 团购券的一行：一个平台的套餐券和代金券合在一起，手填的单列。金额、张数是净数（本班收的减本班退的），可以是负的 */
    @Data
    public static class GrouponRow {
        /** 1 美团 2 抖音；以前记的团购券没有平台，是空（界面写"平台未记"） */
        private Integer platform;
        /** 是不是手填的 */
        private boolean manual;
        /** 几张 */
        private int count;
        /** 多少钱 */
        private int amount;
    }

    /** 本班收的一次团购券：同一次记的几张合成一行 */
    @Data
    public static class GrouponLine {
        /** 同一次记的第一张的收款编号（groupon_batch_id） */
        private Long batchId;
        private Long orderId;
        private String tableNo;
        /** 1 美团 2 抖音；以前记的是空 */
        private Integer platform;
        /** 记法：1 套餐 2 代金券 3 手填 */
        private Integer type;
        /** 团购项目的名字。手填的是空 */
        private String name;
        /** 几张 */
        private int count;
        /** 一共多少钱（收入：套餐是团购价、代金券是售价、手填是填的数） */
        private int amount;
        /** 代金券一共抵掉多少。别的记法是 0 */
        private int offset;
        /** 填了码的那几张的券码尾号，按记的先后（BarGrouponMath.codeTail 的样子：长的写成"…567812"） */
        private List<String> codeTails = new ArrayList<>();
        /** 谁收的 */
        private String receivedByName;
        /** 几点收的 */
        private LocalDateTime receivedAt;
        /** 后来退了几张（到算这张交班单的那一刻为止） */
        private int refundedCount;
    }

    /** 一次反结账 */
    @Data
    public static class ReopenLine {
        private Long orderId;
        private String tableNo;
        private String operatorName;
        private LocalDateTime operatedAt;
        /** 改前应收 */
        private int beforeAmount;
        /** 改后应收：重新结清了就是新的应收，还没结就是空 */
        private Integer afterAmount;
    }

    /** 一张没结的单 */
    @Data
    public static class UnpaidLine {
        private Long orderId;
        private String tableNo;
        private LocalDateTime openedAt;
        /** 还差多少。反结账中多收时是负数 */
        private int remaining;
        /** 是不是反结账中 */
        private boolean reopened;
    }

    /**
     * 一条退单或赠送记录。
     * 一次退单退到了送出去的那几份时，会拆成几条记录（退收钱的一条，每碰到一条赠送拆一条，见 BarAdjustService），
     * 第二条起 splitOf 是第一条的编号：界面按它合回一行（"古典 × 2"，其中送的那几份写"含赠 1"），一次退单只算一次。
     * 整改 B 之前存下的交班单里没有 fromGift、splitOf，读出来是假和空，照一条一行列
     */
    @Data
    public static class AdjustLine {
        private Long id;
        private Long orderId;
        private String tableNo;
        /** 1 退单 2 赠送 */
        private Integer type;
        private String productName;
        private int quantity;
        private int amount;
        private String reason;
        /** 是不是按预设优惠送的 */
        private boolean promo;
        /** 按预设优惠送的（和退掉这种送的）：当时那条优惠的名字（整改 D）。原因后面写它 */
        private String promoName;
        /** 退单：退掉的是送出去的那几份 */
        private boolean fromGift;
        /** 一次退单拆成了几条：第二条起是第一条的编号；第一条和没拆的是空 */
        private Long splitOf;
        /** 退单：算出品后退（整改 D，标"出品后退"） */
        private boolean afterMade;
        /** 退单：把已出品的一轮改成"未出品"的人（整改 D，标"记为未出品 · 他"）；照数据走的是空 */
        private String madeSetByName;
        private String operatorName;
        /** v1.7.0 #1.4（Helium P2-5）：结账页选人代赠实际点击操作员 */
        private Long proxyBy;
        private String proxyByName;
        private LocalDateTime operatedAt;
    }

    /** 一条预设优惠在一班（或一段时间）里用了几次、让了多少（整改 D） */
    @Data
    public static class PromoLine {
        private Long promoId;
        /** 名字：结清记录、赠送记录上存的那一个（优惠后来改名、删了也照旧） */
        private String name;
        /** 用了几次：打折满减按结清记录（结清 +1、反结账 −1，让了 0 元的不算），送酒按赠送记录（送了又退不减） */
        private int count;
        /** 让了多少，单位：分：打折满减是 promo_off（反结账冲掉），送酒是那杯的原价（送了又退的冲掉） */
        private int amount;
    }

    /** 一笔退款 */
    @Data
    public static class RefundLine {
        private Long id;
        private Long orderId;
        private String tableNo;
        /** 1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义 */
        private Integer method;
        /** 1.3.0 Slice 3：真实支付方式名称 */
        private String payMethodName;
        private int amount;
        private String reason;
        /** 结清之后才退的 */
        private boolean afterSettle;
        private String refundedByName;
        private LocalDateTime refundedAt;
    }

    /** 一次备用金或实点现金的改动（见 BarShiftChangeLogDO） */
    @Data
    public static class ChangeLine {
        /** 1 备用金 2 实点现金 */
        private Integer field;
        /** 1 开班时 2 营业中店主改 3 交班后店主改 */
        private Integer stage;
        private int fromAmount;
        private int toAmount;
        private String changedByName;
        private LocalDateTime changedAt;
    }

    /**
     * 模块往交班单里加的一块（见 BarShiftReportHook）。
     * 比如存酒：title "存取酒"，cells [{label "存", value "3 瓶"}, {label "取", value "2 次"}]，rows 是逐条记录。
     */
    @Data
    public static class Part {
        /** 哪个模块，见 BarModules */
        private String module;
        private String title;
        private List<Cell> cells = new ArrayList<>();
        private List<Row> rows = new ArrayList<>();
    }

    @Data
    public static class Cell {
        private String label;
        private String value;
    }

    @Data
    public static class Row {
        private LocalDateTime at;
        private String text;
        private String who;
    }

}
