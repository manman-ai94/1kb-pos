package cn.iocoder.yudao.module.bar.service;

import java.util.Arrays;

/**
 * 团购的几样算法（整改 C）。只有静态方法、不碰数据库，几个地方都直接用。金额一律"分"的整数，不出现小数。
 *
 * 一张单分两部分（见 BarPayService 开头）：
 *   套餐部分 G   = 订单的 grouponAmount：单上没退的团购套餐行金额之和，不参加打折、减免、抹零、预设优惠
 *   单点部分 N   = 合计 − G
 *   打折后       = N × 折扣 ÷ 100，四舍五入到分（先乘后加 50 再整除 100，跟原来 BarPayService.payable 一样）
 *   减免后       = 打折后 − 减免（最少到 0）
 *   单点应收 Nw  = 抹零时去掉减免后的角和分，否则就是减免后
 *   应收         = Nw + G − 团购优惠（订单的 grouponOff：还有效的代金券"抵掉的 − 售价"之和）
 * 没有套餐、没有代金券的单（G = 0、团购优惠 = 0），算出来跟整改 C 之前一模一样。
 */
public final class BarGrouponMath {

    /** 券码只给人看最后几位 */
    private static final int CODE_TAIL = 6;

    private BarGrouponMath() {
    }

    /** 打折后：n × 折扣 ÷ 100，四舍五入到分 */
    public static int afterRate(int n, int rate) {
        return Math.toIntExact((Math.multiplyExact((long) n, rate) + 50) / 100);
    }

    /** 减免后：打折后 − 减免，最少到 0 */
    public static int afterReduce(int n, int rate, int reduce) {
        return Math.toIntExact(Math.max(0L, (long) afterRate(n, rate) - reduce));
    }

    /** 单点应收 Nw。n 是单点部分（合计 − 套餐部分） */
    public static int normalAfter(int n, int rate, int reduce, boolean wipe) {
        int after = afterReduce(n, rate, reduce);
        return wipe ? after - after % 100 : after;
    }

    /** 应收 = 单点应收 + 套餐部分 − 团购优惠 */
    public static int payable(int total, int grouponAmount, int rate, int reduce, boolean wipe, int grouponOff) {
        long result = (long) normalAfter(total - grouponAmount, rate, reduce, wipe) + grouponAmount - grouponOff;
        return Math.toIntExact(result);
    }

    /**
     * 手填的几张怎么分：一共 total 分、n 张，一张记一笔。
     * 一共是整元、而且够每张 1 元的，按整元平分（100 元 3 张 → 34、33、33 元）；不然按分平分（每张至少 1 分）。
     * 除不尽的零头都放在第一张。调用前要先查好 1 ≤ n ≤ total，不然报 IllegalArgumentException
     */
    public static int[] splitEven(int total, int n) {
        if (n < 1 || total < n) {
            throw new IllegalArgumentException("手填的张数要在 1 到金额（分）之间：" + n + " 张 " + total + " 分");
        }
        int unit = total % 100 == 0 && total / 100 >= n ? 100 : 1;
        int each = total / unit / n * unit;
        int[] parts = new int[n];
        Arrays.fill(parts, each);
        parts[0] = total - each * (n - 1);
        return parts;
    }

    /**
     * 代金券现在各抵多少（见 BarVoucherFit）。几张代金券按记的先后排好：prices 售价、faces 券面、current 现在抵的；
     * nw 单点应收；cm 单点部分已经收的现金、扫码、手填（= 已收净额 − 套餐券收的 − 还有效的代金券售价合计）。回每张新的抵多少。
     * ① 少抵：加起来比上限多时，从后记的那张往前减，每张最少减到售价，减到加起来 ≤ 上限为止（售价都抵不满就停在售价）。
     *    上限平常是 nw；recording（刚记了代金券的这一下）是 nw − cm。
     * ② 抵回去：能抵的 = nw − cm；加起来比能抵的少时，从先记的那张往后加，每张最多加到券面，加到正好等于能抵的为止。
     * 平常 ① 只减到 nw、不减到 nw − cm：现金、手填收多了要先退款，不拿代金券去顶（退单、打折以后都是这样）。
     * 刚记了代金券时减到 nw − cm：新记的按售价排在最后（缩不了），缩的是先记的那几张多抵的部分，给新记的让出地方。
     *   记之前已经查过单点没多收、所有代金券的售价加上 cm 不超过 nw（BarPayService.planVoucher），所以只会缩到正好，
     *   顶掉的是先记的代金券多抵的，不是现金。这样一张一张记跟一次记几张结果一样：
     *   单点 130 一次记两张 58 代 100 是 72、58；先记一张抵 100（还差 30），再记一张，前一张缩到 72，也是 72、58。
     * 新记的代金券先按售价放在最后，单点还差够的时候跑一遍就是"只从单点还差里抵"（单点 168 记一张：抵 100）。
     * 防御：现在抵的不在售价和券面之间的，先夹回去；券面比售价低的，按售价算。
     */
    public static int[] fitOffsets(int[] prices, int[] faces, int[] current, int nw, int cm, boolean recording) {
        int k = prices.length;
        if (faces.length != k || current.length != k) {
            throw new IllegalArgumentException("售价、券面、现在抵的张数对不上");
        }
        int[] o = new int[k];
        long sum = 0;
        for (int i = 0; i < k; i++) {
            o[i] = Math.min(top(prices[i], faces[i]), Math.max(prices[i], current[i]));
            sum += o[i];
        }
        // ① 少抵：从后记的那张往前减，每张最少到售价。上限平常是 nw，刚记了代金券时是 nw − cm
        long cap = recording ? (long) nw - cm : nw;
        for (int i = k - 1; i >= 0 && sum > cap; i--) {
            long cut = Math.min(o[i] - prices[i], sum - cap);
            o[i] -= (int) cut;
            sum -= cut;
        }
        // ② 抵回去：从先记的那张往后加，每张最多到券面
        long can = (long) nw - cm;
        for (int i = 0; i < k && sum < can; i++) {
            long add = Math.min(top(prices[i], faces[i]) - o[i], can - sum);
            o[i] += (int) add;
            sum += add;
        }
        return o;
    }

    /**
     * 券码洗一遍：去掉所有空白（空格、全角空格、不换行空格、换行、制表……），美团显示成"1234 5678 9012"的跟"123456789012"算同一个。
     * 去完是空的回空。存、查重都用洗过的，原样比（不用 LIKE）；长短对不对由调用的地方查
     */
    public static String cleanCode(String raw) {
        if (raw == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(raw.length());
        raw.codePoints().filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)).forEach(sb::appendCodePoint);
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 券码给人看的样子：长的只留最后 6 位，写成"…567812"；6 位以内的原样。空的回空 */
    public static String codeTail(String code) {
        if (code == null || code.isEmpty()) {
            return null;
        }
        int count = code.codePointCount(0, code.length());
        if (count <= CODE_TAIL) {
            return code;
        }
        return "…" + code.substring(code.offsetByCodePoints(0, count - CODE_TAIL));
    }

    /** 一张代金券最多抵到券面；券面比售价低（不该有）就按售价 */
    private static int top(int price, int face) {
        return Math.max(price, face);
    }

}
