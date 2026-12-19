package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.*;

/**
 * 0.9.3 有效业绩引擎（交接单 0.9.3 第 ④ 节第 1 条，#12）：商品 + 支付方式双维度计提。只有算式，不查数据库，算多少次结果都一样。
 * 摊到每一行、每个人还是在 BarShareService（它调这里），工作台、提成表、销售业绩排行都从 BarShareService 拿，所以三处还是同一个数。
 *
 * 一张已结清的单（签单没回款的不算，回款那天另记的那一条才算），应收 T（分）拆两种看法：
 *   - 按商品：P计 = "是否计提"开着的商品分到的钱，P不 = 关着的（每行分到多少照旧是 BarShareService 的最大余数法，所以 P计 + P不 = T）；
 *   - 按支付方式：M不 = 被门店设成"不计提"的支付方式收的钱（结清那一刻算好、冻结在结清记录上），M计 = T − M不。
 *   扣减业绩 = max(0, M不 − P不)（等价于 max(0, P计 − M计)），有效业绩 = P计 − 扣减 = min(P计, M计)。
 *   交接单第 ④ 节的五种情况都是这一个式子：全商品不计提 → 0；全方式不计提 → 0；全商品计提 → M计；全方式计提 → P计；混合时取小的那个。
 *
 * 每一行怎么落（BarShareService.split 调 {@link #perfShares}）：
 *   - 不计提商品那几行：有效业绩 0；
 *   - 计提商品那几行：先等于它分到的，再把扣减 D 按"分到的"比例从这几行上剔掉（最大余数法，分毫不差）：
 *     先只从单点那几行剔，单点不够剔（照理不会有）再连套餐那一行一起剔。
 *   默认开关（会员本金、会员赠送不计提，别的计提）+ 全部商品计提时：P不 = 0，D = 会员卡扣的钱，剔法跟 0.6.4 原来的一模一样，
 *   所以每单、每人的业绩和提成跟 0.6.4 一分不差（老板 2026-12-16 拍板：充卡时已经算过充值业绩，扣卡消费默认不再算，免得算两遍；
 *   店主自己把"会员本金"打开，就是两头都算）。
 *
 * 多个员工（转单、拼台、几个人各点各的）之间怎么分：不另起规则。每一行先按 BarShareService 原来的归属（点单人）分到钱，
 * 有效业绩就是这几行的有效业绩加起来，所以扣减按各人计提商品分到的钱的比例摊开；不计提的商品记在谁名下，谁的那几行就是 0。
 *
 * 结清后的退款（BarShareService.replay 调 {@link Ledger}）：每退一笔，按退款之后还剩的 P计、P不、M不 重算有效业绩，
 * 少了多少（Δ）就从业绩账上扣多少：按杯退的先扣勾的那几行，扣不下的、按比例退的，按各行剩的业绩摊开（跟 0.6.4 的业绩账一个摊法）。
 *   - 退回会员卡的：先退赠送再退本金（跟 BarMemberService.giveBack 一样），各按冻结的开关算是计提还是不计提的钱；
 *   - 别的方式：按冻结的开关看这一路计不计提。
 *   默认开关下：退回卡里的 Δ = 0（不动业绩），退别的方式 X 元 Δ = X，跟 0.6.4 一样；全退完时有效业绩正好归 0。
 *   单上既没有不计提的商品、也没有不计提的方式收的钱（"普通单"），业绩账就是真金白银那本账，跟原来一样。
 *
 * 老记录（结清记录上没有冻结的开关，0.9.3 之前结的）：开关当默认（等于 0.6.4 口径），M不 当会员卡扣的钱，
 * 本金、赠送对不上时当全是本金（默认开关下两个都不计提，分不分都一样），一分不漂。
 */
public final class BarEffectivePerf {

    private BarEffectivePerf() {
    }

    /** 门店"支付方式计提"六个开关。true 是计提 */
    public record Rules(boolean wx, boolean ali, boolean cash, boolean groupon, boolean memberPrincipal, boolean memberGift) {

        /** 默认：微信、支付宝、现金、团购计提；会员本金、会员赠送不计提（老板 2026-12-16 拍板，覆盖交接单里"会员本金默认开"） */
        public static final Rules DEFAULT = new Rules(true, true, true, true, false, false);

        /** 这一种收款方式（会员卡另算本金、赠送）计不计提。不认识的方式当计提（0.6.4 时也都算业绩） */
        public boolean comm(Integer method) {
            if (method == null) {
                return true;
            }
            return switch (method) {
                case BarPaymentDO.METHOD_WECHAT -> wx;
                case BarPaymentDO.METHOD_ALIPAY -> ali;
                case BarPaymentDO.METHOD_CASH -> cash;
                case BarPaymentDO.METHOD_GROUPON -> groupon;
                // 会员卡整笔不分本金赠送时（照理不会走到这里）按本金的开关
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
     * 结清那一刻不计提的支付方式一共收了多少（M不）：netByMethod 是这张单每种方式到账的净额（收到的 − 结清前退掉的），
     * 会员卡那一路另给本金、赠送。夹在 0 和应收之间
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
     * 一条结清记录上冻结的东西：开关、是不是老记录、会员卡扣的（总、本金、赠送）、不计提方式收的钱 M不。
     * 老记录（payCommissionJson 是空）按 0.6.4 口径：默认开关、M不 = 会员卡扣的
     */
    public record Frozen(Rules rules, boolean legacy, int memberPaid, int principal, int gift, int nocomm) {

        public static Frozen of(BarOrderSettleDO s, int pay) {
            int cap = Math.max(pay, 0);
            int member = Math.max(0, Math.min(nz(s.getMemberPaid()), cap));
            boolean legacy = s.getPayCommissionJson() == null || s.getPayCommissionJson().isBlank();
            Rules rules = legacy ? Rules.DEFAULT : Rules.parse(s.getPayCommissionJson());
            int p = nz(s.getMemberPrincipalPaid());
            int g = nz(s.getMemberGiftPaid());
            if (p < 0 || g < 0 || p + g != nz(s.getMemberPaid())) {
                // 老记录（没拆过本金赠送）：当全是本金
                p = member;
                g = 0;
            } else {
                g = Math.min(g, member);
                p = member - g;
            }
            int nocomm = legacy || s.getPayNocommAmount() == null ? member : Math.max(0, Math.min(s.getPayNocommAmount(), cap));
            return new Frozen(rules, legacy, member, p, g, nocomm);
        }
    }

    /**
     * 每一行的有效业绩（见类开头"每一行怎么落"）。键是行。shares 是这条结清记录摊好的每一行；
     * 回 {perf, D}：perf 是每一行算数的那一份，D 是按式子算出的扣减（max(0, M不 − P不)）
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
     * 结清后的退款一笔一笔重算有效业绩（见类开头"结清后的退款"）。一条结清记录一个账本，按退款先后调 {@link #delta}
     */
    static final class Ledger {
        private final BarShareService.Split split;
        private final Rules rules;
        private int nocommLeft;
        private int giftLeft;
        private int principalLeft;

        Ledger(BarShareService.Split split) {
            this.split = split;
            Frozen f = split.frozen();
            this.rules = f.rules();
            this.nocommLeft = f.nocomm();
            this.giftLeft = f.gift();
            this.principalLeft = f.principal();
        }

        /**
         * 这一笔退款让有效业绩少了多少。deductedBefore、deductedAfter 是真金白银那本账上每一行在这一笔之前、之后累计被退掉的
         * （BarShareService.replay 里的 deducted）；method、amount 是这一笔怎么退的、退了多少
         */
        int delta(Map<Long, Integer> deductedBefore, Map<Long, Integer> deductedAfter, Integer method, int amount) {
            return delta(deductedBefore, deductedAfter, method, amount, null);
        }

        /**
         * Carbon P1-6：支持按该笔会员卡退款真实退回的 actualMemberBack = {toPrincipal, toGift} 扣减 nocommLeft，
         * 解决“同一单多笔异构会员卡收款（B2纯赠+B1纯本）结清后退纯本金笔时与 giveBack 失步”问题；老数据无流水时回退先赠后本。
         */
        int delta(Map<Long, Integer> deductedBefore, Map<Long, Integer> deductedAfter, Integer method, int amount, int[] actualMemberBack) {
            int before = effective(deductedBefore, nocommLeft);
            int x = Math.max(0, amount);
            int nocommX;
            if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(method)) {
                int p, g;
                if (actualMemberBack != null && actualMemberBack.length >= 2 && actualMemberBack[0] + actualMemberBack[1] == x) {
                    p = actualMemberBack[0];
                    g = actualMemberBack[1];
                } else {
                    // 回退：先退赠送，再退本金（跟 BarMemberService.giveBack 默认一致）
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
            int after = effective(deductedAfter, nocommLeft);
            return Math.max(0, before - after);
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
    }

    private static long sum(Map<Long, Integer> m) {
        return m.values().stream().mapToLong(Integer::longValue).sum();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
