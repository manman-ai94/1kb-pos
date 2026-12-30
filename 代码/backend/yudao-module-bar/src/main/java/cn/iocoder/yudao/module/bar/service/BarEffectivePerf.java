package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.*;

/**
 * 0.9.3 → 1.3.0 Slice 3 泛化有效业绩引擎（K1 / Helium P0-2）：商品 + 支付方式占比（0–100%）双维度计提。
 * 只有纯算式，不查数据库，算多少次结果都一样。
 *
 * 1.3.0 Slice 3 泛化规则：
 * - 每笔收款在结清时按 PaymentSnap 逐笔冻结：netAmt、perfRatio（0~100）、memberGiftPerfRatio（仅会员卡）、countInRev、name。
 * - 单笔计提部分：commPart = round(amt * ratio / 100) = (amt * ratio + 50) / 100；
 * - 单笔不计提部分：nocommPart = amt - commPart；
 * - 整单 M不 = clamp(0, pay, Σ nocommPart)；沿用 deduct = max(0, M不 − P不)，effective = P计 − deduct = min(P计, M计)；
 * - 退款冲回（Ledger.delta）：有逐笔快照时按 paymentId 定位对应冻结笔，扣减该笔剩余金额并重算所有笔的累计 nocommLeft，
 *   彻底消除非 0/100% 比例多次部分退款时的 ±1 分舍入尾差，全退归 0 分尾差；
 * - 老记录（payMethodSnapshotJson 为空）原样回退旧 Rules + Frozen.of() 逻辑，历史账 0 分漂移。
 */
public final class BarEffectivePerf {

    private BarEffectivePerf() {
    }

    /** 1.3.0 K1 四舍五入计提部分：round(amt * ratio / 100)，ratio ∈ [0, 100] */
    public static int commPart(int amount, int ratio) {
        int a = Math.max(0, amount);
        int r = Math.max(0, Math.min(100, ratio));
        if (a == 0 || r == 0) {
            return 0;
        }
        if (r == 100) {
            return a;
        }
        return (int) (((long) a * r + 50L) / 100L);
    }

    /** 1.3.0 K1 单笔不计提部分 = amt - commPart(amt, ratio) */
    public static int nocommPart(int amount, int ratio) {
        int a = Math.max(0, amount);
        return a - commPart(a, ratio);
    }

    /**
     * 1.5.0 #13（K7 / P0-12）：桌台满额起算营业计提业绩唯一闭式纯函数（营销 + 点单双引擎 100% 统一）。
     * 当对应维度开启且 T > 0 时：
     *   E_target = (G_net <= T || G_net <= 0) ? 0 : roundDiv((long) sum(E_row_0) * (G_net - T), G_net)
     * 保证多点单员等比摊扣 0 分尾差、与商品/支付不计提自然叠加、退款跌破 T 单调归零。
     */
    public static int thresholdTarget(long sumE0, long gNet, int thresholdFen) {
        if (sumE0 <= 0L) {
            return 0;
        }
        if (thresholdFen <= 0) {
            return (int) Math.min(Integer.MAX_VALUE, sumE0);
        }
        if (gNet <= thresholdFen || gNet <= 0L) {
            return 0;
        }
        long excess = gNet - thresholdFen;
        long target;
        if (excess <= Long.MAX_VALUE / sumE0) {
            target = BarPerfService.roundDiv(sumE0 * excess, gNet);
        } else {
            java.math.BigInteger num = java.math.BigInteger.valueOf(sumE0)
                    .multiply(java.math.BigInteger.valueOf(excess));
            java.math.BigInteger den = java.math.BigInteger.valueOf(gNet);
            java.math.BigInteger[] qr = num.divideAndRemainder(den);
            target = qr[0].longValueExact() + (qr[1].shiftLeft(1).compareTo(den) >= 0 ? 1L : 0L);
        }
        return (int) Math.max(0L, Math.min(sumE0, Math.min(Integer.MAX_VALUE, target)));
    }

    /**
     * 1.5.0 #13（K7 / P0-12）：按行级门槛前有效业绩 E_row_0 权重等比摊回扣减门槛后的目标业绩 E_target（0 分尾差）。
     */
    public static Map<Long, Integer> applyThreshold(Map<Long, Integer> eRow0, long gNet, int thresholdFen) {
        if (eRow0 == null || eRow0.isEmpty()) {
            return new HashMap<>();
        }
        if (thresholdFen <= 0) {
            return new HashMap<>(eRow0);
        }
        long sumE0 = 0L;
        for (Integer v : eRow0.values()) {
            if (v != null && v > 0) {
                sumE0 += v;
            }
        }
        int target = thresholdTarget(sumE0, gNet, thresholdFen);
        Map<Long, Integer> out = new HashMap<>();
        if (target <= 0) {
            eRow0.keySet().forEach(k -> out.put(k, 0));
            return out;
        }
        Map<Long, Integer> allocated = BarShareService.allocate(target, eRow0);
        for (Long k : eRow0.keySet()) {
            out.put(k, allocated.getOrDefault(k, 0));
        }
        return out;
    }

    /**
     * 1.3.0 Slice 3（Helium P0-2）：结清那一刻逐笔冻结的收款快照。
     * 严禁按 legacyMethod 合并压缩，保证同 legacyMethod=90 的多笔自定义方式与不同占比独立冻结、精准冲回。
     */
    public record PaymentSnap(
            Long paymentId,
            int legacyMethod,
            Integer grouponPlatform,
            Long payMethodId,
            String name,
            int netAmt,
            boolean countInRev,
            int perfRatio,
            int memberGiftPerfRatio,
            int memberPrincipal,
            int memberGift
    ) {
        public int nocomm() {
            if (legacyMethod == BarPaymentDO.METHOD_MEMBER) {
                int p = Math.max(0, memberPrincipal);
                int g = Math.max(0, memberGift);
                if (p + g != Math.max(0, netAmt)) {
                    p = Math.max(0, netAmt);
                    g = 0;
                }
                return nocommPart(p, perfRatio) + nocommPart(g, memberGiftPerfRatio);
            }
            return nocommPart(netAmt, perfRatio);
        }

        public static List<PaymentSnap> parseList(String json) {
            if (json == null || json.isBlank()) {
                return List.of();
            }
            try {
                List<PaymentSnap> list = JsonUtils.parseObject(json, new TypeReference<List<PaymentSnap>>() {
                }.getType());
                return list == null ? List.of() : list;
            } catch (RuntimeException e) {
                return List.of();
            }
        }

        public static String toJson(List<PaymentSnap> snaps) {
            return JsonUtils.toJsonString(snaps == null ? List.of() : snaps);
        }
    }

    /** 按逐笔快照计算结清时的 M不（夹在 0 和应收之间） */
    public static int nocommOfSnaps(List<PaymentSnap> snaps, int pay) {
        if (snaps == null || snaps.isEmpty()) {
            return 0;
        }
        long sum = 0;
        for (PaymentSnap sn : snaps) {
            if (sn != null && sn.netAmt() > 0) {
                sum += sn.nocomm();
            }
        }
        return (int) Math.max(0, Math.min(sum, Math.max(pay, 0)));
    }

    /** 门店"支付方式计提"六个开关（向下兼容 0.9.3 老记录与旧接口）。true 是计提 */
    public record Rules(boolean wx, boolean ali, boolean cash, boolean groupon, boolean memberPrincipal, boolean memberGift) {

        /** 默认：微信、支付宝、现金、团购计提；会员本金、会员赠送不计提 */
        public static final Rules DEFAULT = new Rules(true, true, true, true, false, false);

        /** 这一种收款方式（会员卡另算本金、赠送）计不计提。不认识的方式当计提 */
        public boolean comm(Integer method) {
            if (method == null) {
                return true;
            }
            return switch (method) {
                case BarPaymentDO.METHOD_WECHAT -> wx;
                case BarPaymentDO.METHOD_ALIPAY -> ali;
                case BarPaymentDO.METHOD_CASH -> cash;
                case BarPaymentDO.METHOD_GROUPON -> groupon;
                case BarPaymentDO.METHOD_MEMBER -> memberPrincipal;
                default -> true;
            };
        }

        public Map<String, Boolean> toMap() {
            Map<String, Boolean> m = new LinkedHashMap<>();
            m.put("wx", wx);
            m.put("ali", ali);
            m.put("cash", cash);
            m.put("groupon", groupon);
            m.put("memberPrincipal", memberPrincipal);
            m.put("memberGift", memberGift);
            return m;
        }

        public String toJson() {
            return JsonUtils.toJsonString(toMap());
        }

        /** 从 JSON 读；空、读不出的按默认；缺哪一项那一项按默认 */
        public static Rules parse(String json) {
            if (json == null || json.isBlank()) {
                return DEFAULT;
            }
            try {
                Map<String, Boolean> m = JsonUtils.parseObject(json, new TypeReference<Map<String, Boolean>>() {
                }.getType());
                if (m == null) {
                    return DEFAULT;
                }
                return new Rules(pick(m, "wx", DEFAULT.wx), pick(m, "ali", DEFAULT.ali), pick(m, "cash", DEFAULT.cash),
                        pick(m, "groupon", DEFAULT.groupon), pick(m, "memberPrincipal", DEFAULT.memberPrincipal),
                        pick(m, "memberGift", DEFAULT.memberGift));
            } catch (RuntimeException e) {
                return DEFAULT;
            }
        }

        private static boolean pick(Map<String, Boolean> m, String key, boolean def) {
            Boolean v = m.get(key);
            return v == null ? def : v;
        }
    }

    /**
     * 结清那一刻不计提的支付方式一共收了多少（M不，旧口径）
     */
    public static int nocommOf(Rules rules, Map<Integer, Integer> netByMethod, int principal, int gift, int pay) {
        long sum = 0;
        for (Map.Entry<Integer, Integer> e : netByMethod.entrySet()) {
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(e.getKey())) {
                continue;
            }
            if (!rules.comm(e.getKey())) {
                sum += Math.max(0, e.getValue() == null ? 0 : e.getValue());
            }
        }
        if (!rules.memberPrincipal()) {
            sum += Math.max(0, principal);
        }
        if (!rules.memberGift()) {
            sum += Math.max(0, gift);
        }
        return (int) Math.max(0, Math.min(sum, Math.max(pay, 0)));
    }

    /**
     * 一条结清记录上冻结的东西：开关、是不是老记录、会员卡扣的（总、本金、赠送）、不计提方式收的钱 M不、逐笔快照（1.3.0+）。
     * 老记录（payMethodSnapshotJson 和 payCommissionJson 均空）按 0.6.4 口径：默认开关、M不 = 会员卡扣的，一分不漂。
     */
    public record Frozen(Rules rules, boolean legacy, int memberPaid, int principal, int gift, int nocomm, List<PaymentSnap> snaps) {

        public Frozen(Rules rules, boolean legacy, int memberPaid, int principal, int gift, int nocomm) {
            this(rules, legacy, memberPaid, principal, gift, nocomm, List.of());
        }

        public boolean hasSnaps() {
            return snaps != null && !snaps.isEmpty();
        }

        public static Frozen of(BarOrderSettleDO s, int pay) {
            int cap = Math.max(pay, 0);
            int member = Math.max(0, Math.min(nz(s.getMemberPaid()), cap));
            List<PaymentSnap> snaps = PaymentSnap.parseList(s.getPayMethodSnapshotJson());
            boolean legacy = snaps.isEmpty() && (s.getPayCommissionJson() == null || s.getPayCommissionJson().isBlank());
            Rules rules = (s.getPayCommissionJson() == null || s.getPayCommissionJson().isBlank())
                    ? Rules.DEFAULT : Rules.parse(s.getPayCommissionJson());
            int p = nz(s.getMemberPrincipalPaid());
            int g = nz(s.getMemberGiftPaid());
            if (p < 0 || g < 0 || p + g != nz(s.getMemberPaid())) {
                p = member;
                g = 0;
            } else {
                g = Math.min(g, member);
                p = member - g;
            }
            int nocomm;
            if (!snaps.isEmpty()) {
                nocomm = s.getPayNocommAmount() != null
                        ? Math.max(0, Math.min(s.getPayNocommAmount(), cap))
                        : nocommOfSnaps(snaps, cap);
            } else {
                nocomm = legacy || s.getPayNocommAmount() == null ? member : Math.max(0, Math.min(s.getPayNocommAmount(), cap));
            }
            return new Frozen(rules, legacy, member, p, g, nocomm, snaps);
        }
    }

    /**
     * 每一行的有效业绩：不计提商品那几行为 0；扣减 D = max(0, M不 − P不) 从计提商品按比例剔除。
     */
    static Result perfShares(List<BarShareService.ItemShare> shares, Frozen f) {
        Map<Long, Integer> perf = new HashMap<>();
        long noncomm = 0;
        for (BarShareService.ItemShare x : shares) {
            if (x.commissionable()) {
                perf.put(x.key(), x.share());
            } else {
                perf.put(x.key(), 0);
                noncomm += Math.max(0, x.share());
            }
        }
        int d = (int) Math.max(0, f.nocomm() - noncomm);
        if (d <= 0) {
            return new Result(perf, 0);
        }
        Map<Long, Integer> normal = new HashMap<>();
        Map<Long, Integer> all = new HashMap<>();
        for (BarShareService.ItemShare x : shares) {
            if (x.commissionable() && x.share() > 0) {
                all.put(x.key(), x.share());
                if (x.isNormal()) {
                    normal.put(x.key(), x.share());
                }
            }
        }
        Map<Long, Integer> pool = sum(normal) >= d ? normal : all;
        int keep = (int) Math.max(0, sum(pool) - d);
        Map<Long, Integer> kept = BarShareService.allocate(keep, pool);
        pool.keySet().forEach(key -> perf.put(key, kept.getOrDefault(key, 0)));
        return new Result(perf, d);
    }

    record Result(Map<Long, Integer> perf, int deduct) {
    }

    /**
     * 结清后的退款一笔一笔重算有效业绩。
     * 1.3.0 Slice 3：有逐笔快照时按 paymentId 精准更新该笔剩余金额并重算累计 nocommLeft，消除非 0/100% 多次部分退款 1 分舍入尾差，全退归 0 分。
     */
    static final class Ledger {
        private final BarShareService.Split split;
        private final Rules rules;
        private final boolean useSnaps;
        private final List<SnapState> snapStates;
        private final Map<Long, SnapState> snapByPaymentId;
        /** 1.5.0 #13（K7）：结清时商品折后净消费基准（payAmount - minDiff），退款逐笔扣减计算 G_net */
        private final long payMinusMinDiff;
        /** 1.5.0 #13（K7）：本账本生效的桌台业绩起算门槛（分；0 表示不套用门槛，供促销员 pre-threshold 账本复用） */
        private final int thresholdFen;
        private long refundedTotal;
        private int nocommLeft;
        private int giftLeft;
        private int principalLeft;

        Ledger(BarShareService.Split split) {
            this(split, split.mktThreshold());
        }

        Ledger(BarShareService.Split split, int thresholdFen) {
            this.split = split;
            Frozen f = split.frozen();
            this.rules = f.rules();
            this.payMinusMinDiff = split.gNet();
            this.thresholdFen = Math.max(0, thresholdFen);
            this.refundedTotal = 0L;
            this.nocommLeft = f.nocomm();
            this.giftLeft = f.gift();
            this.principalLeft = f.principal();
            this.useSnaps = f.hasSnaps();
            if (this.useSnaps) {
                this.snapStates = new ArrayList<>(f.snaps().size());
                this.snapByPaymentId = new HashMap<>();
                for (PaymentSnap sn : f.snaps()) {
                    if (sn == null || sn.netAmt() <= 0) {
                        continue;
                    }
                    SnapState st = new SnapState(sn);
                    this.snapStates.add(st);
                    if (sn.paymentId() != null) {
                        this.snapByPaymentId.put(sn.paymentId(), st);
                    }
                }
            } else {
                this.snapStates = List.of();
                this.snapByPaymentId = Map.of();
            }
        }

        int delta(Map<Long, Integer> deductedBefore, Map<Long, Integer> deductedAfter, Integer method, int amount) {
            return delta(deductedBefore, deductedAfter, null, method, amount, null, null);
        }

        int delta(Map<Long, Integer> deductedBefore, Map<Long, Integer> deductedAfter, Integer method, int amount, int[] actualMemberBack) {
            return delta(deductedBefore, deductedAfter, null, method, amount, null, actualMemberBack);
        }

        /**
         * 1.3.0 Slice 3 逐笔快照精准冲回 + 向下兼容老记录：
         * - 有逐笔快照：按 paymentId 扣减对应快照余额后，直接重算全部快照剩余 nocomm 之和（钳制在剩余应收内）；
         * - 老记录：沿用原有 Carbon P1-6 逻辑，历史账 0 分漂移。
         */
        int delta(Map<Long, Integer> deductedBefore, Map<Long, Integer> deductedAfter, Long paymentId, Integer method,
                  int amount, Integer refundPerfRatio, int[] actualMemberBack) {
            long gNetBefore = Math.max(0L, payMinusMinDiff - refundedTotal);
            int before = thresholdTarget(effective(deductedBefore, nocommLeft), gNetBefore, thresholdFen);
            int x = Math.max(0, amount);
            if (useSnaps) {
                SnapState hit = paymentId != null ? snapByPaymentId.get(paymentId) : null;
                if (hit == null && method != null) {
                    for (SnapState st : snapStates) {
                        if (st.snap.legacyMethod() == method && st.leftAmt > 0) {
                            hit = st;
                            break;
                        }
                    }
                }
                if (hit != null) {
                    hit.deduct(x, actualMemberBack);
                    long remNocomm = 0;
                    for (SnapState st : snapStates) {
                        remNocomm += st.nocommLeft();
                    }
                    long remPay = remainingTotal(deductedAfter);
                    nocommLeft = (int) Math.max(0L, Math.min(remNocomm, remPay));
                } else {
                    int ratio = refundPerfRatio == null ? (rules.comm(method) ? 100 : 0) : refundPerfRatio;
                    nocommLeft = Math.max(0, nocommLeft - nocommPart(x, ratio));
                }
            } else {
                int nocommX;
                if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(method)) {
                    int p, g;
                    if (actualMemberBack != null && actualMemberBack.length >= 2 && actualMemberBack[0] + actualMemberBack[1] == x) {
                        p = actualMemberBack[0];
                        g = actualMemberBack[1];
                    } else {
                        g = Math.min(x, Math.max(0, giftLeft));
                        p = x - g;
                    }
                    giftLeft = Math.max(0, giftLeft - g);
                    principalLeft = Math.max(0, principalLeft - p);
                    nocommX = (rules.memberGift() ? 0 : g) + (rules.memberPrincipal() ? 0 : p);
                } else {
                    nocommX = rules.comm(method) ? 0 : x;
                }
                nocommLeft = Math.max(0, nocommLeft - nocommX);
            }
            refundedTotal += x;
            long gNetAfter = Math.max(0L, payMinusMinDiff - refundedTotal);
            int after = thresholdTarget(effective(deductedAfter, nocommLeft), gNetAfter, thresholdFen);
            return Math.max(0, before - after);
        }

        /** 1.3.0 Slice 4：返回当前历经退款冲回后的净不计提支付额 M不_left（分） */
        int nocommLeft() {
            return nocommLeft;
        }

        private long remainingTotal(Map<Long, Integer> deducted) {
            long sum = 0;
            for (BarShareService.ItemShare x : split.items()) {
                sum += Math.max(0, x.share() - deducted.getOrDefault(x.key(), 0));
            }
            return sum;
        }

        /** 按还剩的算有效业绩：max(0, P计剩 − max(0, M不剩 − P不剩)) */
        private int effective(Map<Long, Integer> deducted, int nocomm) {
            long comm = 0, noncomm = 0;
            for (BarShareService.ItemShare x : split.items()) {
                long left = Math.max(0, x.share() - deducted.getOrDefault(x.key(), 0));
                if (x.commissionable()) {
                    comm += left;
                } else {
                    noncomm += left;
                }
            }
            long d = Math.max(0, nocomm - noncomm);
            return (int) Math.max(0, comm - d);
        }

        private static final class SnapState {
            final PaymentSnap snap;
            int leftAmt;
            int leftP;
            int leftG;

            SnapState(PaymentSnap snap) {
                this.snap = snap;
                this.leftAmt = Math.max(0, snap.netAmt());
                if (snap.legacyMethod() == BarPaymentDO.METHOD_MEMBER) {
                    int p = Math.max(0, snap.memberPrincipal());
                    int g = Math.max(0, snap.memberGift());
                    if (p + g != this.leftAmt) {
                        p = this.leftAmt;
                        g = 0;
                    }
                    this.leftP = p;
                    this.leftG = g;
                }
            }

            void deduct(int x, int[] actualMemberBack) {
                int cut = Math.min(Math.max(0, x), leftAmt);
                if (snap.legacyMethod() == BarPaymentDO.METHOD_MEMBER) {
                    int p, g;
                    if (actualMemberBack != null && actualMemberBack.length >= 2 && actualMemberBack[0] + actualMemberBack[1] == x) {
                        p = Math.min(Math.max(0, actualMemberBack[0]), leftP);
                        g = Math.min(Math.max(0, actualMemberBack[1]), leftG);
                        int rem = cut - p - g;
                        if (rem > 0) {
                            int extraG = Math.min(rem, leftG - g);
                            g += extraG;
                            p += Math.min(rem - extraG, leftP - p);
                        }
                    } else {
                        g = Math.min(cut, Math.max(0, leftG));
                        p = Math.min(cut - g, Math.max(0, leftP));
                    }
                    leftG = Math.max(0, leftG - g);
                    leftP = Math.max(0, leftP - p);
                    leftAmt = leftP + leftG;
                } else {
                    leftAmt = Math.max(0, leftAmt - cut);
                }
            }

            int nocommLeft() {
                if (leftAmt <= 0) {
                    return 0;
                }
                if (snap.legacyMethod() == BarPaymentDO.METHOD_MEMBER) {
                    return nocommPart(leftP, snap.perfRatio()) + nocommPart(leftG, snap.memberGiftPerfRatio());
                }
                return nocommPart(leftAmt, snap.perfRatio());
            }
        }
    }

    private static long sum(Map<Long, Integer> m) {
        return m.values().stream().mapToLong(Integer::longValue).sum();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
