package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundItemDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderSettleMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.REFUND_ITEMS_INVALID;

/**
 * 业绩和提成的摊法，只有这一份（整改 D）。
 *
 * 工作台的业绩（BarStatsService：工作台、员工页、交班单、小结）和提成表的业绩（BarPerfService）必须是同一个数，
 * 所以"一次结清里每样酒、每个人分到多少"和"每笔结清后的退款从每样酒上扣多少"只在这里算，两边都调它、自己不摊。
 * 只看结清记录存下的样子（见 BarSettleService），算多少次结果都一样；不查数据库的几个方法都是静态的。
 *
 * 一、一次结清怎么摊（{@link #split}）。S 是一条结清记录（反结账记录是它的原样抄件，摊出来一模一样）：
 *   套餐那几行（kind 1）     分到 = 它自己的金额（团购价 × 收钱的份数），整份给点它的人（整改 C）
 *   单点的应收               = S 的应收 − 套餐那几行的金额（也就是单点应收减团购优惠）
 *   每样单点的折后底数       = 金额 − 它被预设优惠让掉的（结清时抄下来的 promoOff）
 *   每个人的权重             = 他点的单点的折后底数之和（点单人是空的，记在 0 号"客人自助"名下）
 *   每个人的单点那份         = 把单点的应收按权重摊开（{@link #allocate}，分毫不差）
 *   每样单点分到             = 把这个人的单点那份，再按他每样酒的折后底数摊开
 *   每个人分到               = 他的套餐那几行 + 他的单点那份
 *   手动打折、减免、抹零、团购优惠都是单点整体的，按折后底数的比例落到每个人、每样酒上；
 *   预设优惠按酒算，只落在打了折的那几杯上（按分类打 8 折，没打折的那杯小食不替别人分担折扣）。
 *   老的结清记录：items 没有 kind 当单点、没有 promoOff 当 0，算出来跟整改 C 的摊法一分不差。
 *   防御（照整改 C）：应收比套餐部分还少（照理不会有），整张单按金额比例摊；单点分不出去，先按单点的金额、再按全部的金额摊。
 *   单数照原来：这条记录里有收钱的酒（{@link Split#weights()} 大于 0）的人 +1，反结账 −1。
 *
 * 二、每笔结清后的退款怎么扣（{@link #replay}）：按退款先后一笔一笔算，每一行记着还剩多少没被扣（= 分到的 − 已经扣的）。
 *   - 按杯退的（勾了哪几杯，BarRefundItemDO）：每样酒扣多少存下来了，直接用。
 *   - 退的是套餐券（整改 C）：只扣它付的那一行套餐（收款上的 groupon_item_id），也就是全扣点这份套餐的人。
 *   - 按比例的（现金、扫码、代金券、手填）：只从单点里摊：先按每个人单点还剩的摊到人，再按这个人每样单点还剩的摊到酒上；
 *     单点还剩的不够扣（单上只有套餐、或者单点已经扣完了），差的再从套餐那几行照同样的办法扣。
 *     按"还剩的"摊而不是按当初的金额摊：先按杯退了某人的酒、再按比例退时，不会把这个人扣过头。纯按比例连着退的，
 *     跟原来按金额摊的结果一样，个别情况差 1 分（舍入）。
 *   - 防御：退的比剩下的还多（照理不会有），多出来的按每一行分到的摊，钱不丢。
 *
 * 三、按杯退时勾的杯值多少（{@link #lineValues}）。每一行记一本"杯账"：按杯退过几杯（勾的杯数加起来）、按杯退过多少钱。
 *   头 k 杯值 = 分到的 × k ÷ 收钱的份数（四舍五入；k 到了收钱的份数就是分到的全部，{@link #cupsWorth}）。
 *   钱已经按杯退满的杯 f = 勾过的杯数、和按杯退过的钱够几杯（头 k 杯值不超过它的最大 k），两个取小的（{@link Replay#fullCups}）。
 *   能勾几杯 = 收钱的份数 − f；再勾 q 杯值 = 头 f+q 杯值 − 按杯退过的钱，不超过这一行还剩的（还剩的也扣掉了按比例退的）。
 *   所以一杯的钱分在几笔收款里（客人各付各的），第一笔只退得了一部分时，这一杯还能在下一笔里接着勾，值是它还没退的那部分；
 *   少退了一点做补偿的那杯，之后要退全款也还能勾。一杯一杯退完，加起来正好是分到的（不差几分）。只能勾单点的酒（套餐那一行和杯不行）。
 *   存酒用的"从单上拿掉了几杯"（收尾后补，{@link Replay#takenCups}）就是这本账上钱已经按杯退满的杯 f（跟"还能勾几杯"用的是同一个数，
 *   {@link #fullCups}）。2026-12-02 用户照推荐定的：按杯只退了一部分（补偿）的那杯不算拿掉，补偿照常能退、补偿过的照样能从单上存；
 *   同一杯分几笔退（客人各付各的），几笔加起来退满了才算一杯；按比例退的不算。
 *   退掉的套餐券一张是一份套餐（{@link Replay#couponSetsOf}），那一份下面的杯也算拿掉了（BarPayService.refundTakenCups 摊到杯上）。
 *
 * 四、会员卡扣卡的那一截不算业绩、不算提成（0.6.4，2026-12-11 老板定的新口径：充卡时本金已经算给了业绩归属员工，
 *   扣卡消费再算就算了两遍）。结清记录上记着这次结清时单上会员卡扣了多少（memberPaid，见 BarSettleService）：
 *   - 每一行"算数的那一份"（{@link Split#perf}）= 它分到的，剔掉扣卡的那一截：会员卡只收单点部分，所以先从单点那几行上剔——
 *     把"单点分到的合计 − 扣卡的"按每行分到的摊回去（{@link #allocate}，分毫不差）；套餐那几行不动。
 *     整张单都是扣卡付的，每一行算数的就是 0；一部分扣卡、一部分别的方式收的，就是按"非扣卡收到的 ÷ 总共收到的"的比例算。
 *     防御：扣卡的比单点分到的还多（照理不会有），连套餐那几行一起按比例剔。没扣过卡的单，算数的那一份就是分到的，跟原来一分不差。
 *   - 单数：一个人在这条记录里的酒全是扣卡付的（分到了钱、算数的是 0），这一张不算他的单数（{@link Split#counts}）。
 *   - 结清之后的退款，扣过卡的单另记一本"业绩账"（Gemini 0.6.4 验收的 P0）：每一行还剩多少业绩可扣，初值是它算数的那一份。
 *     退回卡里的那一笔（方式 5）不动业绩账（本来就没算过）。别的方式退的 X 元，从业绩账上一共扣 X：
 *     · 按杯退勾的那几行、退套餐券付的那一行：先在这一行上扣，最多扣到它剩的业绩；
 *     · 扣不下的（这一行的钱有一截是卡付的，真金白银退得比它的业绩多），和按比例退的，按各行剩的业绩摊开：
 *       先摊单点那几行（先按每个人剩的摊到人、再按这个人每一行剩的摊到行，{@link #allocate}），单点剩的不够再摊套餐那几行；
 *     · 业绩账都扣光了还有多的（照理不会有：非卡的退款加起来不会超过非卡收到的），不再扣。
 *     所以每一行累计扣的业绩永远不超过它算数的那一份；非卡收到的钱全退完时，这张单每个人的业绩、提成正好归零
 *     （提成按行"累计扣的业绩 ÷ 它算数的那一份"扣回，BarPerfService）。
 *     真金白银那本账（每一行还剩多少没退、杯账）照旧按第二、三部分记，退回卡里的也占着；报表只看业绩账
 *     （{@link Replay#perfTake}、{@link Replay#perfCumulativeAfter}）。没扣过卡的单，业绩账跟真金白银那本一模一样。
 *   业绩、提成都用"算数的那一份"；按杯退勾的杯值多少、还能退多少照旧用"分到的"（那是真要退出去的钱）。
 *   充值本金算给谁不在这里：BarStatsService.performance 问 BarMemberHook。
 *
 * 五、0.9.3 商品 + 支付方式双维度计提（BarEffectivePerf，交接单 0.9.3 第 ④ 节）：上面第四部分推广成
 *   "不计提的商品那几行是 0；扣减 D = max(0, M不 − P不) 从计提商品那几行上按分到的剔掉；有效业绩 = min(P计, M计)"。
 *   会员卡不再一律不算：按结清那一刻冻结的门店开关（默认会员本金、会员赠送不计提，别的计提），默认开关 + 全部商品计提时
 *   跟第四部分一模一样。结清后的退款：普通单照旧（业绩账 = 真金白银那本）；别的按退款后重算的有效业绩少了多少扣多少
 *   （默认开关下退回卡里的不扣、退别的方式扣退的钱，跟第四部分一样）。Split 多带 frozen（冻结的开关和 M不）、deduct（D）、
 *   commAmount / noncommAmount（P计 / P不）、plain（普通单）。
 *
 * 报表怎么用（整改 A 的冲红照旧）：结清记录 S 按 split 加；结清后的退款 R 按 replay 里它那一笔扣，扣在退款那天那班；
 * 反结账记录 V 冲掉 S 给的全部（结清后退过款的单不能反结账，所以 V 那一刻 S 一分都没被退款扣过）。
 * 提成在同一个摊法上算（BarPerfService）：按比例的提成按人算一次再摊回每一行，退款按每一行"累计被扣掉的 ÷ 它分到的"扣回。
 */
@Service
public class BarShareService {

    /** 客人自己扫码点的酒不算任何人的，记在这个编号下（界面上叫"客人自助"），跟结清记录那边是同一个 */
    public static final long SELF_ORDER = BarSettleService.SELF_ORDER;

    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarRefundItemMapper refundItemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private org.springframework.context.ApplicationContext applicationContext;

    // ========== 摊钱的基本功 ==========

    /**
     * 把一笔钱按各人（或各行）的份额摊开，分毫不差：先各自按比例取整（舍掉零头），剩下的几分钱一分一分补给零头最大的。
     * 零头一样的，编号小的先补（保证每次算出来都一样）。份额全是 0、或者钱是 0 的时候谁也不分；份额是 0 的不在结果里。
     * total 不能是负数。摊钱只有这一份（整改 D 起 BarStatsService 不再自己摊）
     */
    public static Map<Long, Integer> allocate(int total, Map<Long, Integer> weights) {
        Map<Long, Integer> shares = new HashMap<>();
        long sum = weights.values().stream().mapToLong(Integer::longValue).sum();
        if (total == 0 || sum <= 0) {
            return shares;
        }
        List<long[]> rest = new ArrayList<>();
        int given = 0;
        for (Map.Entry<Long, Integer> e : weights.entrySet()) {
            if (e.getValue() <= 0) {
                continue;
            }
            long exact = (long) total * e.getValue();
            int share = (int) (exact / sum);
            shares.put(e.getKey(), share);
            given += share;
            rest.add(new long[]{e.getKey(), exact % sum});
        }
        // 零头大的先补；零头一样的，编号小的先补
        rest.sort((a, b) -> a[1] != b[1] ? Long.compare(b[1], a[1]) : Long.compare(a[0], b[0]));
        for (int i = 0; given < total && i < rest.size(); i++, given++) {
            shares.merge(rest.get(i)[0], 1, Integer::sum);
        }
        return shares;
    }

    // ========== 一次结清怎么摊 ==========

    /**
     * 一条结清记录（或者冲掉它的反结账记录）摊到每一行、每个人（见类开头第一部分）。只看这条记录存下的样子，不查数据库
     */
    public static Split split(BarOrderSettleDO s) {
        List<BarOrderSettleDO.Item> items = s.getItems() == null ? List.of() : s.getItems();
        int pay = nz(s.getPayAmount());
        // 管钱的只有单点和套餐那一行；套餐里的杯金额是 0、不该在结清记录里，万一有也不算
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            BarOrderSettleDO.Item item = items.get(i);
            int kind = BarOrderItemDO.kindOf(item.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            rows.add(new Row(key(item, i), item, kind));
        }
        long setSum = 0;
        for (Row r : rows) {
            if (r.isSet()) {
                setSum += r.amount;
            }
        }
        int setPart = Math.toIntExact(setSum);

        Map<Long, Integer> byUser = new HashMap<>();
        Map<Long, Integer> lineShare = new HashMap<>();
        if (setPart > 0 && pay < setPart) {
            // 防御（照整改 C）：应收比套餐部分还少（结清前一定收齐了套餐券，照理不会有），整张单按金额比例摊
            byUser.putAll(allocate(pay, userWeights(rows, r -> true, Row::amountWeight)));
            spreadToRows(byUser, rows, r -> true, Row::amountWeight, lineShare);
        } else {
            int normalPay = pay - setPart;
            if (setPart > 0) {
                // 套餐那一行整份给点它的人（退光了的套餐那一行金额是 0，照样记上这个人，跟整改 C 一样）
                for (Row r : rows) {
                    if (r.isSet()) {
                        lineShare.put(r.key, r.amount);
                        byUser.merge(r.user, r.amount, Integer::sum);
                    }
                }
            }
            // 单点按折后底数摊；防御：底数全是 0 却还有钱要分（照理不会有），先按单点的金额、再按全部的金额摊
            Predicate<Row> pick = Row::isNormal;
            ToIntFunction<Row> weight = Row::base;
            if (normalPay > 0 && sum(userWeights(rows, pick, weight)) <= 0) {
                weight = Row::amountWeight;
                if (sum(userWeights(rows, pick, weight)) <= 0) {
                    pick = r -> true;
                }
            }
            Map<Long, Integer> normal = allocate(normalPay, userWeights(rows, pick, weight));
            normal.forEach((user, share) -> byUser.merge(user, share, Integer::sum));
            spreadToRows(normal, rows, pick, weight, lineShare);
        }

        List<ItemShare> shares = new ArrayList<>();
        Map<Long, ItemShare> byKey = new LinkedHashMap<>();
        for (Row r : rows) {
            // 0.9.3：这一行计不计提看结清那一刻抄下的商品开关；老记录、套餐那一行是空，当计提
            ItemShare x = new ItemShare(r.key, r.item.getItemId(), r.kind, r.item.getProductId(), r.item.getProductName(),
                    r.item.getSpecText(), r.item.getGrouponId(), r.user, nz(r.item.getChargeQty()), r.amount, r.promoOff,
                    r.memberOff, lineShare.getOrDefault(r.key, 0), !Boolean.FALSE.equals(r.item.getCommissionable()));
            shares.add(x);
            byKey.put(r.key, x);
        }
        // 0.9.3 有效业绩引擎（见类开头第五部分、BarEffectivePerf）：不计提的商品那几行是 0，扣减 D = max(0, M不 − P不)
        // 从计提商品那几行上按分到的剔掉。默认开关 + 全部商品计提时 D 就是会员卡扣的，跟 0.6.4 第四部分一模一样
        BarEffectivePerf.Frozen frozen = BarEffectivePerf.Frozen.of(s, pay);
        int memberPaid = frozen.memberPaid();
        BarEffectivePerf.Result result = BarEffectivePerf.perfShares(shares, frozen);
        Map<Long, Integer> basePerf = result.perf();
        // 1.5.0 #13（K7 / P0-12）：商品折后净消费 G_net = max(0, payAmount - minDiff)（排除低消补差），营销门槛开启且 T > 0 时套用唯一闭式纯函数
        int minDiff = Math.max(0, nz(s.getMinDiff()));
        long gNet = Math.max(0L, (long) pay - minDiff);
        int mktThreshold = Boolean.FALSE.equals(s.getPerfThresholdMkt()) ? 0 : Math.max(0, nz(s.getPerfThresholdFen()));
        Map<Long, Integer> perf = mktThreshold > 0
                ? BarEffectivePerf.applyThreshold(basePerf, gNet, mktThreshold)
                : basePerf;
        Map<Long, Integer> perfByUser = new HashMap<>();
        byUser.keySet().forEach(user -> perfByUser.put(user, 0));
        int commAmount = 0, noncommAmount = 0;
        for (ItemShare x : shares) {
            perfByUser.merge(x.userId(), perf.getOrDefault(x.key(), 0), Integer::sum);
            if (x.commissionable()) {
                commAmount += x.share();
            } else {
                noncommAmount += x.share();
            }
        }
        boolean plain = frozen.nocomm() <= 0 && noncommAmount <= 0 && mktThreshold <= 0;
        Map<Long, Integer> unmodBasePerf = Collections.unmodifiableMap(basePerf);
        Map<Long, Integer> unmodPerf = perf == basePerf ? unmodBasePerf : Collections.unmodifiableMap(perf);
        return new Split(Collections.unmodifiableList(shares), Collections.unmodifiableMap(byKey),
                Collections.unmodifiableMap(byUser), Collections.unmodifiableMap(BarSettleService.weights(s)), setPart,
                memberPaid, unmodPerf, Collections.unmodifiableMap(perfByUser),
                frozen, result.deduct(), commAmount, noncommAmount, plain,
                unmodBasePerf, mktThreshold, gNet);
    }

    /** 选中的那几行，每个人的权重加起来 */
    private static Map<Long, Integer> userWeights(List<Row> rows, Predicate<Row> pick, ToIntFunction<Row> weight) {
        Map<Long, Integer> weights = new HashMap<>();
        for (Row r : rows) {
            if (pick.test(r)) {
                weights.merge(r.user, weight.applyAsInt(r), Integer::sum);
            }
        }
        return weights;
    }

    /** 每个人分到的 perUser，再按他选中那几行的权重摊到每一行上（加到 lineShare 里） */
    private static void spreadToRows(Map<Long, Integer> perUser, List<Row> rows, Predicate<Row> pick,
                                     ToIntFunction<Row> weight, Map<Long, Integer> lineShare) {
        perUser.forEach((user, share) -> {
            Map<Long, Integer> weights = new HashMap<>();
            for (Row r : rows) {
                if (r.user == user && pick.test(r)) {
                    weights.put(r.key, weight.applyAsInt(r));
                }
            }
            allocate(share, weights).forEach((key, v) -> lineShare.merge(key, v, Integer::sum));
        });
    }

    // ========== 结清之后的退款怎么扣 ==========

    /**
     * 一条结清记录 s 之后的退款，一笔一笔从每一行上扣（见类开头第二部分）。不查数据库。
     * refunds：挂在 s 上的结清后的退款（顺序不要紧，按编号排）。只想算到某一笔为止，就只传到那一笔。
     * lines：按杯退的勾了哪几杯，键是退款的编号（没有就是空或者空 map）。
     * payments：这几笔退款各退的是哪一笔收款，键是收款的编号（认套餐券用；传空就都当按比例）。
     * 要从数据库取齐这几样，用 {@link #replay(BarOrderSettleDO, List, Map)} 或 {@link #replayOf(BarOrderSettleDO)}
     */
    public static Replay replay(BarOrderSettleDO s, List<BarRefundDO> refunds, Map<Long, List<BarRefundItemDO>> lines,
                                Map<Long, BarPaymentDO> payments) {
        return replay(s, refunds, lines, payments, Map.of());
    }

    public static Replay replay(BarOrderSettleDO s, List<BarRefundDO> refunds, Map<Long, List<BarRefundItemDO>> lines,
                                Map<Long, BarPaymentDO> payments, Map<Long, List<BarMemberHook.MemberBack>> memberBacksByPayment) {
        Split split = split(s);
        Map<Long, Integer> deducted = new HashMap<>();
        // 杯账：每一行按杯退过几杯、多少钱（见类开头第三部分）
        Map<Long, Integer> cupQty = new HashMap<>();
        Map<Long, Integer> cupMoney = new HashMap<>();
        // 每一行套餐退掉了几张套餐券（一张一份；存酒用，见类开头第三部分最后一段）
        Map<Long, Integer> couponSets = new HashMap<>();
        Map<Long, Long> owners = new HashMap<>();
        split.items().forEach(x -> owners.put(x.key(), x.userId()));
        Map<Long, Map<Long, Integer>> taken = new LinkedHashMap<>();
        Map<Long, Map<Long, Integer>> cumulative = new LinkedHashMap<>();
        // 0.6.4 业绩账（见类开头第四部分）：perfTaken 是每笔退款从每一行的业绩里扣了多少，perfDeducted 是累计
        // 0.9.3 → 1.5.0 #13：普通单（无不计提商品、无不计提支付且无营销门槛）业绩账就是真金白银那本；
        // 有桌台门槛时（hasThreshold=true），先维护门槛前 K1 业绩账 basePerfDeducted，再用唯一闭式纯函数 applyThreshold(remBase, gNetAfter, T)
        // 计算行级目标业绩差值，彻底消除按杯/退套餐券（direct）提前打零未退商品有效业绩及固定提成的问题，与 BarWaiterPerfService 0 分恒等。
        boolean plain = split.plain();
        boolean hasThreshold = split.mktThreshold() > 0;
        boolean basePlain = split.frozen().nocomm() <= 0 && split.noncommAmount() <= 0;
        BarEffectivePerf.Ledger ledger = (!plain && !hasThreshold) ? new BarEffectivePerf.Ledger(split, 0) : null;
        BarEffectivePerf.Ledger baseLedger = (hasThreshold && !basePlain) ? new BarEffectivePerf.Ledger(split, 0) : null;
        Map<Long, Map<Long, Integer>> perfTaken = new LinkedHashMap<>();
        Map<Long, Integer> perfDeducted = new HashMap<>();
        Map<Long, Map<Long, Integer>> perfCumulative = new LinkedHashMap<>();
        Map<Long, Map<Long, Integer>> basePerfTaken = hasThreshold ? new LinkedHashMap<>() : perfTaken;
        Map<Long, Integer> basePerfDeducted = hasThreshold ? new HashMap<>() : null;
        Map<Long, Map<Long, Integer>> basePerfCumulative = hasThreshold ? new LinkedHashMap<>() : perfCumulative;
        long refundedTotal = 0L;
        List<BarRefundDO> sorted = new ArrayList<>(refunds == null ? List.of() : refunds);
        sorted.sort(Comparator.comparing(BarRefundDO::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        // Carbon P1-6 & 1.5.0 Carbon P0-2：为每笔结清后会员卡退款精准匹配对应 BarMemberTxnDO(TYPE_BACK) 真实退回的 {本金, 赠金}；
        // 优先按 refTxnId == bar_refund.id 精确 1:1 绑定（彻底免疫反结账重结后尾下标错位倒算），仅对 refTxnId == null 历史老行回退尾偏移匹配
        Map<Long, int[]> exactBackByRefundId = new HashMap<>();
        if (!plain && memberBacksByPayment != null && !memberBacksByPayment.isEmpty()) {
            Map<Long, List<BarRefundDO>> memRefsByPay = new HashMap<>();
            for (BarRefundDO r : sorted) {
                if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(r.getMethod()) && r.getPaymentId() != null && r.getId() != null) {
                    memRefsByPay.computeIfAbsent(r.getPaymentId(), k -> new ArrayList<>()).add(r);
                }
            }
            for (Map.Entry<Long, List<BarRefundDO>> e : memRefsByPay.entrySet()) {
                List<BarMemberHook.MemberBack> backs = memberBacksByPayment.get(e.getKey());
                List<BarRefundDO> rList = e.getValue();
                if (backs == null || backs.isEmpty()) {
                    continue;
                }
                Map<Long, BarMemberHook.MemberBack> byRefId = new HashMap<>();
                List<BarMemberHook.MemberBack> legacyBacks = new ArrayList<>();
                for (BarMemberHook.MemberBack b : backs) {
                    if (b == null) continue;
                    if (b.refTxnId() != null) {
                        byRefId.putIfAbsent(b.refTxnId(), b);
                    } else {
                        legacyBacks.add(b);
                    }
                }
                List<BarRefundDO> unmatched = new ArrayList<>();
                for (BarRefundDO r : rList) {
                    BarMemberHook.MemberBack exact = byRefId.get(r.getId());
                    if (exact != null && exact.principal() + exact.gift() == nz(r.getAmount())) {
                        exactBackByRefundId.put(r.getId(), new int[]{exact.principal(), exact.gift()});
                    } else {
                        unmatched.add(r);
                    }
                }
                if (!unmatched.isEmpty() && legacyBacks.size() >= unmatched.size()) {
                    int offset = legacyBacks.size() - unmatched.size();
                    boolean allMatch = true;
                    for (int i = 0; i < unmatched.size(); i++) {
                        BarMemberHook.MemberBack bg = legacyBacks.get(offset + i);
                        if (bg == null || bg.principal() + bg.gift() != nz(unmatched.get(i).getAmount())) {
                            allMatch = false;
                            break;
                        }
                    }
                    if (allMatch) {
                        for (int i = 0; i < unmatched.size(); i++) {
                            BarMemberHook.MemberBack bg = legacyBacks.get(offset + i);
                            exactBackByRefundId.put(unmatched.get(i).getId(), new int[]{bg.principal(), bg.gift()});
                        }
                    }
                }
            }
        }
        for (BarRefundDO r : sorted) {
            Map<Long, Integer> take = new LinkedHashMap<>();
            // 指明了扣在哪一行的（按杯退勾的、退套餐券付的那一行）：业绩账上先在这一行扣
            Map<Long, Integer> direct = new LinkedHashMap<>();
            int rest = nz(r.getAmount());
            List<BarRefundItemDO> picked = lines == null || r.getId() == null ? null : lines.get(r.getId());
            if (picked != null && !picked.isEmpty()) {
                // 按杯退：每样酒扣多少存下来了，直接用
                for (BarRefundItemDO li : picked) {
                    take.merge(li.getItemId(), nz(li.getAmount()), Integer::sum);
                    direct.merge(li.getItemId(), nz(li.getAmount()), Integer::sum);
                    cupQty.merge(li.getItemId(), nz(li.getQuantity()), Integer::sum);
                    cupMoney.merge(li.getItemId(), nz(li.getAmount()), Integer::sum);
                    owners.putIfAbsent(li.getItemId(), li.getOrderedBy() == null ? SELF_ORDER : li.getOrderedBy());
                    rest -= nz(li.getAmount());
                }
            } else {
                // 退的是套餐券：只扣它付的那一行套餐
                Long setKey = setCouponKey(payments == null ? null : payments.get(r.getPaymentId()), split);
                if (setKey != null) {
                    couponSets.merge(setKey, 1, Integer::sum);
                    int v = Math.min(rest, Math.max(0, left(split, deducted, take, setKey)));
                    if (v > 0) {
                        take.merge(setKey, v, Integer::sum);
                        direct.merge(setKey, v, Integer::sum);
                        rest -= v;
                    }
                }
            }
            // 按比例（含上面没扣完的）：先单点，单点不够再套餐那几行
            rest = prorate(rest, split, deducted, take, ItemShare::isNormal);
            rest = prorate(rest, split, deducted, take, ItemShare::isSet);
            if (rest > 0) {
                // 防御：退的比剩下的还多（照理不会有）：多出来的按每一行分到的摊（都是 0 就按金额），钱不丢
                Map<Long, Integer> weights = new HashMap<>();
                split.items().forEach(x -> weights.put(x.key(), x.share()));
                if (sum(weights) <= 0) {
                    split.items().forEach(x -> weights.put(x.key(), Math.max(x.amount(), 0)));
                }
                allocate(rest, weights).forEach((key, v) -> take.merge(key, v, Integer::sum));
            }
            Map<Long, Integer> deductedBefore = plain ? Map.of() : Map.copyOf(deducted);
            take.forEach((key, v) -> deducted.merge(key, v, Integer::sum));
            taken.put(r.getId(), Collections.unmodifiableMap(take));
            cumulative.put(r.getId(), Map.copyOf(deducted));
            Map<Long, Integer> perfTake;
            if (plain) {
                // 普通单：业绩账就是真金白银那本账，一分不差（0.6.4 没扣过卡的单也是这样）
                perfTake = take;
            } else if (!hasThreshold) {
                // 0.9.3 → 1.3.0 Slice 3：无桌台门槛时按逐笔快照/冻结开关重算有效业绩，历史单 0 漂移
                int delta = ledger.delta(deductedBefore, deducted, r.getPaymentId(), r.getMethod(), nz(r.getAmount()),
                        r.getPerfRatio(), r.getId() == null ? null : exactBackByRefundId.get(r.getId()));
                perfTake = perfTake(delta, direct, split.perf(), split, perfDeducted);
            } else {
                // 1.5.0 #13（Carbon P1-2 / Helium P1-2）：有桌台门槛时先推进门槛前 basePerf 账本，再以闭式 applyThreshold(remBase, gNetAfter, T)
                // 求各行单调回落扣减额，确保按杯部分退/退套餐券时剩余未退商品仍按闭式比例保留有效业绩与固定提成（与 BarWaiterPerfService 0 分恒等）
                Map<Long, Integer> bTake;
                if (basePlain) {
                    bTake = take;
                } else {
                    int bDelta = baseLedger.delta(deductedBefore, deducted, r.getPaymentId(), r.getMethod(), nz(r.getAmount()),
                            r.getPerfRatio(), r.getId() == null ? null : exactBackByRefundId.get(r.getId()));
                    bTake = perfTake(bDelta, direct, split.basePerf(), split, basePerfDeducted);
                }
                bTake.forEach((key, v) -> basePerfDeducted.merge(key, v, Integer::sum));
                basePerfTaken.put(r.getId(), Collections.unmodifiableMap(new LinkedHashMap<>(bTake)));
                basePerfCumulative.put(r.getId(), Map.copyOf(basePerfDeducted));

                refundedTotal += Math.max(0, nz(r.getAmount()));
                Map<Long, Integer> remBase = new LinkedHashMap<>();
                for (ItemShare x : split.items()) {
                    int rem = Math.max(0, split.basePerfOf(x.key()) - basePerfDeducted.getOrDefault(x.key(), 0));
                    if (rem > 0) {
                        remBase.put(x.key(), rem);
                    }
                }
                long gNetAfter = Math.max(0L, split.gNet() - refundedTotal);
                Map<Long, Integer> targetAfter = BarEffectivePerf.applyThreshold(remBase, gNetAfter, split.mktThreshold());
                perfTake = thresholdPerfDrop(split, perfDeducted, targetAfter);
            }
            perfTake.forEach((key, v) -> perfDeducted.merge(key, v, Integer::sum));
            perfTaken.put(r.getId(), Collections.unmodifiableMap(new LinkedHashMap<>(perfTake)));
            perfCumulative.put(r.getId(), Map.copyOf(perfDeducted));
        }
        Map<Long, Map<Long, Integer>> unmodPerfTaken = Collections.unmodifiableMap(perfTaken);
        Map<Long, Map<Long, Integer>> unmodPerfCum = Collections.unmodifiableMap(perfCumulative);
        Map<Long, Map<Long, Integer>> unmodBaseTaken = hasThreshold ? Collections.unmodifiableMap(basePerfTaken) : unmodPerfTaken;
        Map<Long, Map<Long, Integer>> unmodBaseCum = hasThreshold ? Collections.unmodifiableMap(basePerfCumulative) : unmodPerfCum;
        int nocommLeft = hasThreshold
                ? (baseLedger == null ? 0 : baseLedger.nocommLeft())
                : (ledger == null ? 0 : ledger.nocommLeft());
        return new Replay(split, Collections.unmodifiableMap(taken), Collections.unmodifiableMap(cumulative),
                Collections.unmodifiableMap(deducted), Collections.unmodifiableMap(cupQty), Collections.unmodifiableMap(cupMoney),
                Collections.unmodifiableMap(owners), Collections.unmodifiableMap(couponSets),
                unmodPerfTaken, unmodPerfCum,
                nocommLeft,
                unmodBaseTaken, unmodBaseCum);
    }

    /**
     * 1.5.0 #13（Carbon P1-2 / Helium P1-2）：有桌台满额起算门槛时，按退款后的闭式目标分布 targetAfter 计算本笔退款从每行扣减的业绩额。
     * 保证每行 0 <= drop <= curLeft，且总额 Σ drop == curTotalLeft - targetTotalAfter（0 分尾差，全退/跌破门槛一次性清零）。
     */
    private static Map<Long, Integer> thresholdPerfDrop(Split split, Map<Long, Integer> perfDeducted,
                                                        Map<Long, Integer> targetAfter) {
        Map<Long, Integer> curLeftMap = new LinkedHashMap<>();
        int curTotalLeft = 0;
        int targetTotalAfter = 0;
        for (ItemShare x : split.items()) {
            int curLeft = Math.max(0, split.perfOf(x.key()) - perfDeducted.getOrDefault(x.key(), 0));
            curLeftMap.put(x.key(), curLeft);
            curTotalLeft += curLeft;
            targetTotalAfter += Math.max(0, targetAfter.getOrDefault(x.key(), 0));
        }
        int delta = Math.max(0, curTotalLeft - targetTotalAfter);
        Map<Long, Integer> out = new LinkedHashMap<>();
        if (delta <= 0) {
            return out;
        }
        if (targetTotalAfter <= 0) {
            for (Map.Entry<Long, Integer> e : curLeftMap.entrySet()) {
                if (e.getValue() > 0) {
                    out.put(e.getKey(), e.getValue());
                }
            }
            return out;
        }
        int sumDrop = 0;
        for (Map.Entry<Long, Integer> e : curLeftMap.entrySet()) {
            long k = e.getKey();
            int curLeft = e.getValue();
            int tAfter = Math.max(0, targetAfter.getOrDefault(k, 0));
            int drop = Math.max(0, curLeft - tAfter);
            if (drop > 0) {
                out.put(k, drop);
                sumDrop += drop;
            }
        }
        if (sumDrop > delta) {
            int excess = sumDrop - delta;
            List<Long> keys = new ArrayList<>(out.keySet());
            keys.sort((a, b) -> {
                int cmp = Integer.compare(targetAfter.getOrDefault(b, 0), targetAfter.getOrDefault(a, 0));
                return cmp != 0 ? cmp : Long.compare(a, b);
            });
            while (excess > 0) {
                boolean moved = false;
                for (Long k : keys) {
                    int d = out.getOrDefault(k, 0);
                    if (d > 0) {
                        if (d == 1) {
                            out.remove(k);
                        } else {
                            out.put(k, d - 1);
                        }
                        excess--;
                        moved = true;
                        if (excess == 0) {
                            break;
                        }
                    }
                }
                if (!moved) {
                    break;
                }
            }
        } else if (sumDrop < delta) {
            int deficit = delta - sumDrop;
            List<Long> keys = new ArrayList<>(curLeftMap.keySet());
            keys.sort((a, b) -> {
                int la = curLeftMap.getOrDefault(a, 0) - out.getOrDefault(a, 0);
                int lb = curLeftMap.getOrDefault(b, 0) - out.getOrDefault(b, 0);
                int cmp = Integer.compare(lb, la);
                return cmp != 0 ? cmp : Long.compare(a, b);
            });
            while (deficit > 0) {
                boolean moved = false;
                for (Long k : keys) {
                    int avail = curLeftMap.getOrDefault(k, 0) - out.getOrDefault(k, 0);
                    if (avail > 0) {
                        out.merge(k, 1, Integer::sum);
                        deficit--;
                        moved = true;
                        if (deficit == 0) {
                            break;
                        }
                    }
                }
                if (!moved) {
                    break;
                }
            }
        }
        return out;
    }

    /**
     * 扣过卡的单上，一笔非卡的退款从业绩账上怎么扣（见类开头第四部分）。amount 是这笔退了多少，
     * direct 是指明了扣在哪一行的（按杯退勾的、退套餐券付的那一行），perfDeducted 是之前几笔在业绩账上累计扣的。
     * 回这一笔从每一行的业绩里扣多少：每一行不超过它还剩的业绩（算数的那一份 − 之前扣的），加起来不超过 amount
     */
    private static Map<Long, Integer> perfTake(int amount, Map<Long, Integer> direct, Map<Long, Integer> capByKey,
                                               Split split, Map<Long, Integer> perfDeducted) {
        Map<Long, Integer> out = new LinkedHashMap<>();
        int rest = Math.max(amount, 0);
        // 一、指明了行的：先在这一行上扣，最多扣到它剩的业绩
        for (Map.Entry<Long, Integer> e : direct.entrySet()) {
            int left = capByKey.getOrDefault(e.getKey(), 0) - perfDeducted.getOrDefault(e.getKey(), 0) - out.getOrDefault(e.getKey(), 0);
            int v = Math.min(Math.min(e.getValue(), rest), Math.max(0, left));
            if (v > 0) {
                out.merge(e.getKey(), v, Integer::sum);
                rest -= v;
            }
        }
        // 二、扣不下的和按比例退的：按各行剩的业绩摊，先单点、再套餐那几行
        rest = perfProrate(rest, capByKey, split, perfDeducted, out, ItemShare::isNormal);
        perfProrate(rest, capByKey, split, perfDeducted, out, ItemShare::isSet);
        return out;
    }

    /** 业绩账上按比例扣（跟 {@link #prorate} 一个摊法，只是"还剩的"是还剩的业绩）：先摊到人、再摊到这个人的每一行。回没扣完的 */
    private static int perfProrate(int amount, Map<Long, Integer> capByKey, Split split, Map<Long, Integer> perfDeducted,
                                   Map<Long, Integer> out, Predicate<ItemShare> pick) {
        if (amount <= 0) {
            return amount;
        }
        Map<Long, Integer> userLeft = new HashMap<>();
        Map<Long, Map<Long, Integer>> rowLeft = new HashMap<>();
        for (ItemShare x : split.items()) {
            if (!pick.test(x)) {
                continue;
            }
            int left = capByKey.getOrDefault(x.key(), 0) - perfDeducted.getOrDefault(x.key(), 0) - out.getOrDefault(x.key(), 0);
            if (left <= 0) {
                continue;
            }
            userLeft.merge(x.userId(), left, Integer::sum);
            rowLeft.computeIfAbsent(x.userId(), k -> new HashMap<>()).put(x.key(), left);
        }
        int portion = (int) Math.min(amount, sum(userLeft));
        if (portion <= 0) {
            return amount;
        }
        allocate(portion, userLeft).forEach((user, share) ->
                allocate(share, rowLeft.get(user)).forEach((key, v) -> out.merge(key, v, Integer::sum)));
        return amount - portion;
    }

    /** 同 {@link #replay(BarOrderSettleDO, List, Map, Map)}，退的是哪一笔收款从数据库取 */
    public Replay replay(BarOrderSettleDO s, List<BarRefundDO> refunds, Map<Long, List<BarRefundItemDO>> lines) {
        return replay(s, refunds, lines, paymentsOf(refunds), memberRefundBacksOf(refunds));
    }

    /**
     * 这一条结清记录之后到现在的全部退款，一路扣下来（结账页列"按杯退"、退款接口查"这几杯最多退多少"用）。
     * 挂在它上面的结清后的退款；没记挂在哪一条的老退款（补数据之前的），挂到那张单最后一条结清记录上（跟 BarStatsService.refundTargets 一样）。
     * 在事务里用时，放在查操作编号之后（锁单之后的第一次普通读要留给查操作编号，见 BarPayService 开头）
     */
    public Replay replayOf(BarOrderSettleDO s) {
        List<BarRefundDO> all = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getOrderId, s.getOrderId()).eq(BarRefundDO::getAfterSettle, true)
                .orderByAsc(BarRefundDO::getId));
        boolean hasOrphan = all.stream().anyMatch(r -> r.getSettleId() == null);
        boolean last = hasOrphan && isLastSettle(s);
        List<BarRefundDO> refunds = all.stream()
                .filter(r -> Objects.equals(r.getSettleId(), s.getId()) || (r.getSettleId() == null && last)).toList();
        return replay(s, refunds, linesOf(refunds), paymentsOf(refunds), memberRefundBacksOf(refunds));
    }

    /** Carbon P1-6 & 1.5.0 Carbon P0-2：批量拉取这批退款关联的会员卡 TYPE_BACK 实退 {refTxnId, 本金, 赠金} 明细 */
    public Map<Long, List<BarMemberHook.MemberBack>> memberRefundBacksOf(Collection<BarRefundDO> refunds) {
        if (refunds == null || refunds.isEmpty()) {
            return Map.of();
        }
        Set<Long> payIds = new HashSet<>();
        for (BarRefundDO r : refunds) {
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(r.getMethod()) && r.getPaymentId() != null) {
                payIds.add(r.getPaymentId());
            }
        }
        if (payIds.isEmpty()) {
            return Map.of();
        }
        BarMemberHook hook = applicationContext.getBeansOfType(BarMemberHook.class).values().stream().findFirst().orElse(null);
        return hook == null ? Map.of() : hook.memberRefundBacksOfPayments(payIds);
    }

    /** 这几笔退款按杯退时勾了哪几杯，键是退款的编号，按写的先后 */
    public Map<Long, List<BarRefundItemDO>> linesOf(Collection<BarRefundDO> refunds) {
        Map<Long, List<BarRefundItemDO>> result = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        if (refunds != null) {
            refunds.forEach(r -> {
                if (r.getId() != null) {
                    ids.add(r.getId());
                }
            });
        }
        if (ids.isEmpty()) {
            return result;
        }
        refundItemMapper.selectList(new LambdaQueryWrapperX<BarRefundItemDO>().in(BarRefundItemDO::getRefundId, ids)
                        .orderByAsc(BarRefundItemDO::getId))
                .forEach(li -> result.computeIfAbsent(li.getRefundId(), k -> new ArrayList<>()).add(li));
        return result;
    }

    /** 这几笔退款各退的是哪一笔收款（退套餐券只扣它付的那一行套餐），键是收款的编号 */
    public Map<Long, BarPaymentDO> paymentsOf(Collection<BarRefundDO> refunds) {
        Map<Long, BarPaymentDO> result = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        if (refunds != null) {
            refunds.forEach(r -> {
                if (r.getPaymentId() != null) {
                    ids.add(r.getPaymentId());
                }
            });
        }
        if (!ids.isEmpty()) {
            paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>().in(BarPaymentDO::getId, ids))
                    .forEach(p -> result.put(p.getId(), p));
        }
        return result;
    }

    /** s 是不是它那张单最后一条结清记录（type 1，按编号） */
    private boolean isLastSettle(BarOrderSettleDO s) {
        BarOrderSettleDO last = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, s.getOrderId()).eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .orderByDesc(BarOrderSettleDO::getId).last("LIMIT 1"));
        return last != null && Objects.equals(last.getId(), s.getId());
    }

    /**
     * 按比例扣：amount 从选中的那几行里，先按每个人还剩的摊到人，再按这个人每一行还剩的摊到行上（加进 take）。
     * 还剩的（= 分到的 − 之前几笔扣的 − 这一笔已经扣的）不够扣，就扣光，回没扣完的
     */
    private static int prorate(int amount, Split split, Map<Long, Integer> deducted, Map<Long, Integer> take,
                               Predicate<ItemShare> pick) {
        if (amount <= 0) {
            return amount;
        }
        Map<Long, Integer> userLeft = new HashMap<>();
        Map<Long, Map<Long, Integer>> rowLeft = new HashMap<>();
        for (ItemShare x : split.items()) {
            if (!pick.test(x)) {
                continue;
            }
            int left = left(split, deducted, take, x.key());
            if (left <= 0) {
                continue;
            }
            userLeft.merge(x.userId(), left, Integer::sum);
            rowLeft.computeIfAbsent(x.userId(), k -> new HashMap<>()).put(x.key(), left);
        }
        long avail = sum(userLeft);
        int portion = (int) Math.min(amount, avail);
        if (portion <= 0) {
            return amount;
        }
        allocate(portion, userLeft).forEach((user, share) ->
                allocate(share, rowLeft.get(user)).forEach((key, v) -> take.merge(key, v, Integer::sum)));
        return amount - portion;
    }

    /** 一行还剩多少没被扣：分到的 − 之前几笔扣的 − 这一笔已经扣的 */
    private static int left(Split split, Map<Long, Integer> deducted, Map<Long, Integer> take, Long key) {
        ItemShare x = split.byKey().get(key);
        int share = x == null ? 0 : x.share();
        return share - deducted.getOrDefault(key, 0) - take.getOrDefault(key, 0);
    }

    /** 这笔收款是一张套餐券、而且它付的那一行在这次结清里：回那一行的键；不是就是空 */
    private static Long setCouponKey(BarPaymentDO payment, Split split) {
        if (payment == null || !Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(payment.getMethod())
                || !Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType()) || payment.getGrouponItemId() == null) {
            return null;
        }
        ItemShare x = split.byKey().get(payment.getGrouponItemId());
        return x != null && x.isSet() ? x.key() : null;
    }

    // ========== 按杯退：勾的杯值多少 ==========

    /**
     * 按杯退时勾的这几杯各值多少（见类开头第三部分），键是明细编号，顺序跟 lines 一样。r 是这条结清记录到现在的 replay
     * （{@link #replayOf}），s 是这条结清记录（r 是空时现摊一遍，当作还没退过）。
     * 再勾 q 杯值 = 头 f+q 杯值 − 按杯退过的钱（f 是钱已经按杯退满的杯），不超过这一行还剩的。
     * 勾得不对的报 REFUND_ITEMS_INVALID：一杯都没勾、明细不在这次结清里、不是单点的酒（套餐那一行和杯不能勾）、
     * 杯数小于 1 或者比还能勾的多、同一样酒勾了两次。退款金额不能超过这几样加起来（REFUND_ITEMS_TOO_MUCH，调用的人查）；
     * 定了退多少以后按这几样的值摊开：{@code allocate(退款金额, 这里回的)}，每样酒写一条 BarRefundItemDO
     */
    public static Map<Long, Integer> lineValues(BarOrderSettleDO s, Replay r, List<Line> lines) {
        Replay replay = r != null ? r : replay(s, List.of(), Map.of(), Map.of());
        if (lines == null || lines.isEmpty()) {
            throw exception(REFUND_ITEMS_INVALID);
        }
        Map<Long, Integer> values = new LinkedHashMap<>();
        for (Line line : lines) {
            if (line == null || line.itemId() == null || line.quantity() == null || line.quantity() < 1
                    || values.containsKey(line.itemId())) {
                throw exception(REFUND_ITEMS_INVALID);
            }
            ItemShare x = replay.split().byKey().get(line.itemId());
            if (x == null || !x.isNormal() || x.chargeQty() <= 0) {
                throw exception(REFUND_ITEMS_INVALID);
            }
            if (line.quantity() > replay.refundableQty(x.key())) {
                throw exception(REFUND_ITEMS_INVALID);
            }
            int full = replay.fullCups(x.key());
            int left = Math.max(0, replay.left(x.key()));
            long worth = (long) cupsWorth(x.share(), x.chargeQty(), full + line.quantity()) - replay.cupMoneyOf(x.key());
            // 1.0.8 必改 18：极低折后单杯按四舍五入可能算成 ≤0 分，只要该行还有剩余实收且勾了 ≥1 杯，向上兜底 1 分防止退不动
            if (left > 0 && line.quantity() >= 1 && worth <= 0L) {
                worth = 1L;
            }
            values.put(line.itemId(), (int) Math.max(0L, Math.min(worth, left)));
        }
        return values;
    }

    /**
     * 一行的头 k 杯值多少（见类开头第三部分）：分到的 × k ÷ 收钱的份数，四舍五入；k 到了收钱的份数就是分到的全部，
     * 一杯一杯退完加起来正好是分到的。商家端结账页的 cupValue 跟它是同一个算法
     */
    public static int cupsWorth(int share, int chargeQty, int k) {
        if (share <= 0 || chargeQty <= 0 || k <= 0) {
            return 0;
        }
        if (k >= chargeQty) {
            return share;
        }
        return (int) roundDiv((long) share * k, chargeQty);
    }

    /**
     * 杯账上有几杯的钱已经按杯退满了（见类开头第三部分）。qty 是勾过的杯数加起来，money 是按杯退过的钱：
     * 勾过的杯数、和钱够几杯（头 k 杯值不超过 money 的最大 k），两个取小的；不超过收钱的份数。
     * 只勾了、钱没退满的那一杯不算（一杯的钱分在几笔收款里，或者少退了一点做补偿），下一笔还能接着勾；
     * 同一杯分几笔退，几笔加起来退满了才算一杯。
     * "还能勾几杯"（{@link Replay#refundableQty}）和存酒用的"从单上拿掉了几杯"（{@link Replay#takenCups}）都用这一个数
     */
    public static int fullCups(int share, int chargeQty, int qty, int money) {
        if (chargeQty <= 0 || qty <= 0) {
            return 0;
        }
        return Math.min(qty, coveredCups(share, chargeQty, money));
    }

    /** 按杯退过的钱 money 够这一行的几杯：头 k 杯值不超过它的最大 k（不超过收钱的份数） */
    private static int coveredCups(int share, int chargeQty, int money) {
        int k = 0;
        while (k < chargeQty && cupsWorth(share, chargeQty, k + 1) <= money) {
            k++;
        }
        return k;
    }

    // ========== 小工具 ==========

    /** 摊钱时一样酒的键：明细编号；老数据万一没有，用它在这条记录里的位置（负数，不会跟明细编号撞）。跟 BarPerfService 原来的一样 */
    public static long key(BarOrderSettleDO.Item item, int index) {
        return item.getItemId() != null ? item.getItemId() : -(index + 1L);
    }

    /** 这一样记在谁名下：点单的人；客人自己扫码点的（点单人是空）记在 {@link #SELF_ORDER} 下 */
    public static long userOf(BarOrderSettleDO.Item item) {
        return item.getOrderedBy() == null ? SELF_ORDER : item.getOrderedBy();
    }

    /** 四舍五入的整数除法（a、b 都不是负数） */
    private static long roundDiv(long a, long b) {
        return (2 * a + b) / (2 * b);
    }

    private static long sum(Map<Long, Integer> weights) {
        return weights.values().stream().mapToLong(Integer::longValue).sum();
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 摊的时候用的一行 */
    private static final class Row {
        final long key;
        final BarOrderSettleDO.Item item;
        final int kind;
        final long user;
        final int amount;
        /** 被预设优惠让掉的，夹在 0 和金额之间（老记录没有，当 0） */
        final int promoOff;
        /** 1.0.5 Batch 4A（3A）：结清时本行动态会员价让掉的，夹在 0 和 amount-promoOff 之间（老记录为 null 当 0） */
        final int memberOff;

        Row(long key, BarOrderSettleDO.Item item, int kind) {
            this.key = key;
            this.item = item;
            this.kind = kind;
            this.user = userOf(item);
            this.amount = nz(item.getAmount());
            this.promoOff = Math.max(0, Math.min(nz(item.getPromoOff()), Math.max(this.amount, 0)));
            this.memberOff = Math.max(0, Math.min(nz(item.getMemberOff()), Math.max(0, this.amount - this.promoOff)));
        }

        boolean isSet() {
            return kind == BarOrderItemDO.KIND_SET;
        }

        boolean isNormal() {
            return kind == BarOrderItemDO.KIND_NORMAL;
        }

        /** 折后底数 = 金额 − 预设优惠 − 会员价优惠 */
        int base() {
            return Math.max(0, amount - promoOff - memberOff);
        }

        int amountWeight() {
            return Math.max(0, amount);
        }
    }

    // ========== 结果 ==========

    /** 按杯退时勾的一样酒：明细编号、勾了几杯 */
    public record Line(Long itemId, Integer quantity) {
    }

    /**
     * 一条结清记录里的一行（单点或者套餐那一行）分到多少。金额单位是分。
     * key 是摊钱用的键（明细编号；老数据万一没有编号，是负数）；userId 是点单的人，客人自助是 {@link #SELF_ORDER}；
     * chargeQty、amount、promoOff 是结清时存下的（收钱的份数、金额、被预设优惠让掉的）；share 是这一行分到的业绩
     */
    public record ItemShare(long key, Long itemId, int kind, Long productId, String productName, String specText,
                            Long grouponId, long userId, int chargeQty, int amount, int promoOff, int memberOff, int share,
                            boolean commissionable) {

        public boolean isNormal() {
            return kind == BarOrderItemDO.KIND_NORMAL;
        }

        public boolean isSet() {
            return kind == BarOrderItemDO.KIND_SET;
        }

        /** 折后底数 = 金额 − 预设优惠 − 会员价优惠（与 Row.base 一致） */
        public int base() {
            return Math.max(0, amount - promoOff - memberOff);
        }
    }

    /**
     * 一条结清记录怎么摊（{@link #split}）。
     * items：管钱的每一行，顺序跟结清记录一样；byKey：按键找一行；
     * byUser：每个人分到多少（就是业绩），键是点单的人，客人自助是 0。只有分到钱的人、和点了套餐的人在里面（跟原来一样）；
     * weights：每个人在这条记录里收钱的酒一共多少（原价，跟 BarSettleService.weights 一样）：单数按它大于 0 数；
     * setPart：套餐部分（套餐那几行的金额之和）；
     * 0.6.4（见类开头第四部分）memberPaid：这次结清时单上会员卡扣的；perf：每一行算数的那一份（剔掉扣卡那一截以后的），键是行；
     * perfByUser：每个人算数的业绩，键跟 byUser 一样。没扣过卡的单，perf、perfByUser 跟分到的一模一样
     */
    public record Split(List<ItemShare> items, Map<Long, ItemShare> byKey, Map<Long, Integer> byUser,
                        Map<Long, Integer> weights, int setPart, int memberPaid, Map<Long, Integer> perf,
                        Map<Long, Integer> perfByUser, BarEffectivePerf.Frozen frozen, int deduct, int commAmount,
                        int noncommAmount, boolean plain, Map<Long, Integer> basePerf, int mktThreshold, long gNet) {

        public Split(List<ItemShare> items, Map<Long, ItemShare> byKey, Map<Long, Integer> byUser,
                     Map<Long, Integer> weights, int setPart, int memberPaid, Map<Long, Integer> perf,
                     Map<Long, Integer> perfByUser, BarEffectivePerf.Frozen frozen, int deduct, int commAmount,
                     int noncommAmount, boolean plain) {
            this(items, byKey, byUser, weights, setPart, memberPaid, perf, perfByUser, frozen, deduct, commAmount,
                    noncommAmount, plain, perf, 0, 0L);
        }

        /** 这一行算数的那一份（含商品/支付扣减及桌台满额起算门槛扣减）；没有这一行是 0 */
        public int perfOf(long key) {
            return perf.getOrDefault(key, 0);
        }

        /** 1.5.0 #13（P1-10）：这一行扣除门槛前的 K1 有效业绩（已剔除商品不计提与支付不计提，供双轨促销员提成与真实扣卡拆分使用） */
        public int basePerfOf(long key) {
            return basePerf.getOrDefault(key, 0);
        }

        /**
         * 这一行被支付方式不计提（如会员卡）扣减掉的那一截 = 分到的 − 门槛前有效业绩 basePerf。
         * 0.9.3：不计提商品那一行不算"扣减"，是 0；1.5.0 #13：桌台满额门槛扣减不混入会员卡扣款，杜绝纯微信单伪造 member_spend 账单
         */
        public int cardOf(long key) {
            ItemShare x = byKey.get(key);
            return x == null || !x.commissionable() ? 0 : Math.max(0, x.share() - basePerfOf(key));
        }

        /**
         * 这条记录算不算这个人的一单：有他收钱的酒；他的酒全是会员卡扣的或整单未达桌台起算门槛（G_net <= T）不算。
         * 工作台和提成表的单数都按它数
         */
        public boolean counts(long userId) {
            if (weights.getOrDefault(userId, 0) <= 0) {
                return false;
            }
            // 1.5.0 #13（P1-10）：G_net <= T 时整单不计单数
            if (mktThreshold > 0 && gNet <= mktThreshold) {
                return false;
            }
            // 0.9.3：0.6.4 的"扣过卡"推广成"不是普通单"（默认开关 + 全部商品计提时，两个说法是一回事）
            return !(!plain && byUser.getOrDefault(userId, 0) > 0 && perfByUser.getOrDefault(userId, 0) <= 0);
        }

        /** 某一行；没有是空 */
        public ItemShare line(long key) {
            return byKey.get(key);
        }

        /** 一个人点的那几行（单点和套餐那一行），顺序跟结清记录一样 */
        public List<ItemShare> linesOf(long userId) {
            return items.stream().filter(x -> x.userId() == userId).toList();
        }

        /** 这个人分到多少；不在里面是 0 */
        public int shareOf(long userId) {
            return byUser.getOrDefault(userId, 0);
        }
    }

    /**
     * 一条结清记录之后的退款一笔一笔扣下来的结果（{@link #replay}）。键：行是 ItemShare.key，退款是退款的编号。
     * taken：每笔退款从每一行扣了多少；cumulative：扣完每一笔以后，每一行累计被扣了多少（按杯扣回提成用：
     * 这一笔之前的累计是上一笔之后的，第一笔之前是 0）；deducted：全部扣完以后每一行累计被扣了多少；
     * cupQty、cupMoney：杯账，每一行按杯退过几杯（勾的杯数加起来）、按杯退过多少钱（见类开头第三部分）；
     * owners：每一行记在谁名下（按杯退的明细万一不在这次结清里，用明细上存的点单人）；
     * couponSets：每一行套餐退掉了几张套餐券（一张一份，存酒用）；
     * 0.6.4（见类开头第四部分）perfTaken：业绩账上每笔退款从每一行的业绩里扣了多少（退回会员卡里的是空的；
     * 扣过卡的单上跟 taken 不一样：每一行不超过它算数的那一份）；
     * perfCumulative：扣完每一笔以后，每一行在业绩账上累计被扣了多少
     */
    public record Replay(Split split, Map<Long, Map<Long, Integer>> taken, Map<Long, Map<Long, Integer>> cumulative,
                         Map<Long, Integer> deducted, Map<Long, Integer> cupQty, Map<Long, Integer> cupMoney,
                         Map<Long, Long> owners, Map<Long, Integer> couponSets, Map<Long, Map<Long, Integer>> perfTaken,
                         Map<Long, Map<Long, Integer>> perfCumulative, int nocommLeft,
                         Map<Long, Map<Long, Integer>> basePerfTaken, Map<Long, Map<Long, Integer>> basePerfCumulative) {

        public Replay(Split split, Map<Long, Map<Long, Integer>> taken, Map<Long, Map<Long, Integer>> cumulative,
                      Map<Long, Integer> deducted, Map<Long, Integer> cupQty, Map<Long, Integer> cupMoney,
                      Map<Long, Long> owners, Map<Long, Integer> couponSets, Map<Long, Map<Long, Integer>> perfTaken,
                      Map<Long, Map<Long, Integer>> perfCumulative, int nocommLeft) {
            this(split, taken, cumulative, deducted, cupQty, cupMoney, owners, couponSets, perfTaken, perfCumulative,
                    nocommLeft, perfTaken, perfCumulative);
        }

        public Replay(Split split, Map<Long, Map<Long, Integer>> taken, Map<Long, Map<Long, Integer>> cumulative,
                      Map<Long, Integer> deducted, Map<Long, Integer> cupQty, Map<Long, Integer> cupMoney,
                      Map<Long, Long> owners, Map<Long, Integer> couponSets, Map<Long, Map<Long, Integer>> perfTaken,
                      Map<Long, Map<Long, Integer>> perfCumulative) {
            this(split, taken, cumulative, deducted, cupQty, cupMoney, owners, couponSets, perfTaken, perfCumulative,
                    0, perfTaken, perfCumulative);
        }

        /** 1.5.0 #13（P1-10）：扣完这一笔以后，每一行在门槛前 K1 业绩账上累计被扣了多少（供双轨促销员提成扣回） */
        public Map<Long, Integer> basePerfCumulativeAfter(Long refundId) {
            return basePerfCumulative.getOrDefault(refundId, Map.of());
        }

        /** 1.5.0 #13（P1-10）：扣这一笔之前，每一行在门槛前 K1 业绩账上累计被扣了多少 */
        public Map<Long, Integer> basePerfCumulativeBefore(Long refundId) {
            Map<Long, Integer> before = Map.of();
            for (Map.Entry<Long, Map<Long, Integer>> e : basePerfCumulative.entrySet()) {
                if (Objects.equals(e.getKey(), refundId)) {
                    return before;
                }
                before = e.getValue();
            }
            return before;
        }

        /** 这一笔退款从每一行的业绩里扣了多少（业绩账）：退回会员卡里的不扣（空 map）；没扣过卡的单就是 {@link #take} */
        public Map<Long, Integer> perfTake(Long refundId) {
            return perfTaken.getOrDefault(refundId, Map.of());
        }

        /** 这一笔退款从每个人的业绩里扣了多少，键是点单的人（客人自助是 0）；退回会员卡里的不扣 */
        public Map<Long, Integer> perfByUser(Long refundId) {
            Map<Long, Integer> result = new HashMap<>();
            perfTake(refundId).forEach((key, v) -> result.merge(owners.getOrDefault(key, SELF_ORDER), v, Integer::sum));
            return result;
        }

        /** 扣完这一笔以后，每一行累计被算数的退款扣了多少（提成按行扣回用） */
        public Map<Long, Integer> perfCumulativeAfter(Long refundId) {
            return perfCumulative.getOrDefault(refundId, Map.of());
        }

        /** 扣这一笔之前，每一行累计被算数的退款扣了多少（第一笔之前是空 map） */
        public Map<Long, Integer> perfCumulativeBefore(Long refundId) {
            Map<Long, Integer> before = Map.of();
            for (Map.Entry<Long, Map<Long, Integer>> e : perfCumulative.entrySet()) {
                if (Objects.equals(e.getKey(), refundId)) {
                    return before;
                }
                before = e.getValue();
            }
            return before;
        }

        /** 这一笔退款从每一行扣了多少；没有这一笔是空 map */
        public Map<Long, Integer> take(Long refundId) {
            return taken.getOrDefault(refundId, Map.of());
        }

        /** 这一笔退款从每个人头上扣了多少，键是点单的人（客人自助是 0） */
        public Map<Long, Integer> byUser(Long refundId) {
            Map<Long, Integer> result = new HashMap<>();
            take(refundId).forEach((key, v) -> result.merge(owners.getOrDefault(key, SELF_ORDER), v, Integer::sum));
            return result;
        }

        /** 扣完这一笔以后，每一行累计被扣了多少 */
        public Map<Long, Integer> cumulativeAfter(Long refundId) {
            return cumulative.getOrDefault(refundId, Map.of());
        }

        /** 扣这一笔之前，每一行累计被扣了多少（第一笔之前是空 map） */
        public Map<Long, Integer> cumulativeBefore(Long refundId) {
            Map<Long, Integer> before = Map.of();
            for (Map.Entry<Long, Map<Long, Integer>> e : cumulative.entrySet()) {
                if (Objects.equals(e.getKey(), refundId)) {
                    return before;
                }
                before = e.getValue();
            }
            return before;
        }

        /** 这一行累计被扣了多少 */
        public int deductedOf(long key) {
            return deducted.getOrDefault(key, 0);
        }

        /** 这一行还剩多少没被扣（= 分到的 − 累计被扣的；扣过头时是负数） */
        public int left(long key) {
            ItemShare x = split.line(key);
            return (x == null ? 0 : x.share()) - deductedOf(key);
        }

        /** 这一行按杯退过多少钱（勾杯的退款落在这一行上的） */
        public int cupMoneyOf(long key) {
            return cupMoney.getOrDefault(key, 0);
        }

        /**
         * 这一行有几杯的钱已经按杯退满了（{@link BarShareService#fullCups}）：勾过的杯数、和按杯退过的钱够几杯，两个取小的。
         * 只勾了、钱没退满的那一杯不算（一杯的钱分在几笔收款里，第一笔只退得了一部分；或者少退了一点做补偿），下一笔还能接着勾
         */
        public int fullCups(long key) {
            return fullCupsAfter(key, 0, 0);
        }

        /** 这一行再按杯勾 qty 杯、退 money 以后，有几杯的钱按杯退满了 */
        public int fullCupsAfter(long key, int qty, int money) {
            ItemShare x = split.line(key);
            if (x == null || x.chargeQty() <= 0) {
                return 0;
            }
            return BarShareService.fullCups(x.share(), x.chargeQty(), cupQty.getOrDefault(key, 0) + qty, cupMoneyOf(key) + money);
        }

        /** 这一行还能勾几杯 = 结清时收钱的份数 − 钱已经按杯退满的杯 */
        public int refundableQty(long key) {
            ItemShare x = split.line(key);
            return x == null ? 0 : Math.max(0, x.chargeQty() - fullCups(key));
        }

        /**
         * 这一行有几杯从单上拿掉了（存酒用，见类开头第三部分最后一段）：
         * 1.0.8 必改 14（P0）：只要该行实收已退光（share > 0 && left <= 0），无论是否走过按比例退款/混合退款，均视为全部 chargeQty 杯已拿掉，
         * 彻底堵死“先按比例退 1 分再按杯退剩余”绕过存酒钩子白嫖酒水。
         */
        public int takenCups(long key) {
            ItemShare x = split.line(key);
            if (x != null && x.share() > 0 && left(key) <= 0) {
                return x.chargeQty();
            }
            return fullCups(key);
        }

        /**
         * 这一行再退 money（按杯勾 qty 杯或按比例 qty=0）以后，有几杯从单上拿掉了（见 BarPayService.checkRefund）。
         * 退后该行剩余实收 <= 0 时一律视为拿掉全部 chargeQty 杯。
         */
        public int takenCupsAfter(long key, int qty, int money) {
            ItemShare x = split.line(key);
            if (x != null && x.share() > 0 && left(key) - money <= 0) {
                return x.chargeQty();
            }
            return fullCupsAfter(key, qty, money);
        }

        /** 这一行套餐退掉了几张套餐券（几份）；不是套餐那一行、没退过是 0 */
        public int couponSetsOf(long key) {
            return couponSets.getOrDefault(key, 0);
        }

        /**
         * 1.0.8 必改 14（P0）：严格复刻 replayOf 二级分摊（先按点单人、再按明细行；先单点、不够再套餐）预演一笔按比例退款落到各行的金额，
         * 彻底消除一级平铺分摊与真实账本二级分摊的 1 分舍入差。
         */
        public Map<Long, Integer> previewProrate(int amount) {
            Map<Long, Integer> take = new HashMap<>();
            int rest = BarShareService.prorate(amount, split, deducted, take, ItemShare::isNormal);
            BarShareService.prorate(rest, split, deducted, take, ItemShare::isSet);
            return take;
        }
    }

}
