package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 代金券抵多少：跟着单子重算（整改 C）。
 *
 * 一张代金券（"58 代 100"）记一笔，收入是售价 58；它抵掉的在售价和券面之间，抵掉的 − 售价 就是团购优惠，
 * 在应收里最后减掉，不看折扣权限。抵多少不是记的时候定死的，单子没结清时跟着单点部分走：
 *   Nw = 单点应收（见 BarPayService.normalPayable，含预设优惠让的）；CM = 单点部分已经收的现金、扫码、手填 = 已收净额 − 套餐券收的 − 还有效的代金券售价合计
 *   ① 少抵：所有代金券抵的加起来比 Nw 多时，从后记的那张往前减，每张最少减到售价，减到 ≤ Nw 为止
 *      （刚记了代金券的这一下减到 ≤ Nw − CM，见下面"记代金券"）
 *   ② 抵回去：能抵的 = Nw − CM；抵的加起来比能抵的少时，从先记的那张往后加，每张最多加到券面，加到正好为止
 *   ③ 变了的那几张写回 coupon_offset；订单的团购优惠 = 每张（抵的 − 售价）加起来，数据库和 order 对象都改
 *   回单点还差 D = Nw − 所有抵的 − CM（负数就是单点多收了）
 * 记的那一刻，新记的代金券按售价排在最后，单点还差够的时候只从单点还差里抵，"抵不满只抵到单点还差"就是这个算法的一种情况。
 *
 * 记代金券（fitAfterRecord，只有 BarPayService.payGroupon 用）：单点还差不够新记的售价时，先记的那几张往回缩
 * （最少到售价）给新记的让地方，也就是 ① 减到 Nw − CM。这样一张一张记跟一次记几张结果一样：
 * 单点 130 两张 58 代 100，一次记两张是 72、58；先记一张抵 100、单点还差 30，再记一张，前一张缩到 72，也是 72、58，正好收齐。
 * 记之前 BarPayService.planVoucher 已经查过：单点没多收；所有代金券的售价加上现金、扫码、手填不超过单点应收
 * （客人付的券价不会比单点应收还多）。所以缩的只是先记的代金券多抵的那部分，不会拿代金券去顶现金。
 *
 * 结果：
 * - 单点部分少了、代金券抵不满：自动少抵，最少到售价；团购优惠变少，收入（售价）不变，单子照常结。
 * - 加了单、退了现金或别的券：再抵回去，最多到券面。
 * - 售价都抵不满（还有效的代金券售价合计比 Nw 多）、或者现金手填收多了：回的 D 是负数。不是反结账的单由调用的地方报错
 *   （BarPayService.afterTotalChanged）；反结账中先停着，退款退到 D ≥ 0 才能结清。
 *
 * 为什么现金、手填收多了不拿代金券去顶（① 只减到 Nw、不减到 Nw − CM）：多收的现金要先退给客人（1e-10）。
 * 例：单点 168，代金券抵 100、现金 50；退掉 50 的酒，单点 118：代金券照抵 100，D = −32，提示先退 32 现金，
 * 退完正好收齐，客人付了一张券加 18 现金。要是先把代金券缩到 68，单子会自动结清，客人白多付 32。
 *
 * 什么时候调：记了代金券以后；没结清的单上退了任何一笔钱以后；退单、赠送以后（在 afterTotalChanged 里）；
 * 点单、并台以后（单子收过钱时）；反结账中改优惠、用和取消预设优惠以后；反结账打开以后（防御，正常不变）。
 * 现金、收款码、手填在上限内收钱不用调：照上面的算式它们不会让抵的数变。
 * 结清的单不调，调了也不动、回 0：团购优惠跟应收一起定死（1e-22）。
 *
 * 必须在事务里、锁住这张单之后调用；order 里的合计、套餐部分、折扣、减免、预设优惠让的、抹零、已收、已退、套餐券收了多少要是最新的。
 * 这里有普通读（读还有效的代金券），防重复的操作编号要在调它之前查（见 BarPayService 开头）。
 * 只依赖两个 mapper 和 BarCouponQuery（算单点应收调的是 BarPayService 的静态方法，不注入它）：BarOrderService、BarAdjustService 直接用它也不会循环依赖。
 */
@Service
public class BarVoucherFit {

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarCouponQuery couponQuery;

    /** 按单子现在的样子重算单上每张代金券抵多少，写回变了的几张和订单的团购优惠。回单点还差 D（负数是单点多收）。不是进行中的单不动，回 0 */
    public int fit(BarOrderDO order) {
        return fit(order, false);
    }

    /**
     * 刚记了代金券以后重算（只有 BarPayService.payGroupon 用）：跟 fit 一样，只是先记的代金券可以往回缩到
     * "单点应收 − 现金、扫码、手填"，给新记的让地方（见类开头"记代金券"）。回单点还差 D
     */
    public int fitAfterRecord(BarOrderDO order) {
        return fit(order, true);
    }

    private int fit(BarOrderDO order, boolean recording) {
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
            return 0;
        }
        int total = nz(order.getTotalAmount());
        int setPart = nz(order.getGrouponAmount());
        int rate = order.getDiscountRate() == null ? 100 : order.getDiscountRate();
        // 单点应收要减掉预设优惠、3A 动态会员价与 1.0.6 门店代金券让的：跟 BarPayService.quote 同一个算式
        int nw = Math.max(0, BarPayService.normalPayable(total - setPart, rate, nz(order.getReduceAmount()), nz(order.getPromoOff()),
                nz(order.getMemberPriceOff()), Boolean.TRUE.equals(order.getWipeZero())) - nz(order.getVoucherDiscountAmount()));

        List<BarPaymentDO> vouchers = couponQuery.activeVouchers(order.getId());
        int k = vouchers.size();
        int[] prices = new int[k];
        int[] faces = new int[k];
        int[] current = new int[k];
        long priceSum = 0;
        for (int i = 0; i < k; i++) {
            BarPaymentDO v = vouchers.get(i);
            prices[i] = nz(v.getAmount());
            faces[i] = v.getCouponFace() == null ? prices[i] : v.getCouponFace();
            current[i] = v.getCouponOffset() == null ? prices[i] : v.getCouponOffset();
            priceSum += prices[i];
        }
        long net = (long) nz(order.getPaidAmount()) - nz(order.getRefundAmount());
        // L3 Carbon P0-3：按单挂账留桌（STATUS_OPEN 且 creditAmount > 0）时必须把已挂账额计入已占用非券空间，严防团购代金券拉满抵扣打穿负应收
        int cm = Math.toIntExact(net + nz(order.getCreditAmount()) - nz(order.getGrouponPaid()) - priceSum);

        int[] fitted = BarGrouponMath.fitOffsets(prices, faces, current, nw, cm, recording);
        long offsetSum = 0;
        long off = 0;
        for (int i = 0; i < k; i++) {
            BarPaymentDO v = vouchers.get(i);
            if (!Integer.valueOf(fitted[i]).equals(v.getCouponOffset())) {
                BarPaymentDO update = new BarPaymentDO();
                update.setId(v.getId());
                update.setCouponOffset(fitted[i]);
                paymentMapper.updateById(update);
                v.setCouponOffset(fitted[i]);
            }
            offsetSum += fitted[i];
            off += fitted[i] - prices[i];
        }
        int grouponOff = Math.toIntExact(off);
        if (grouponOff != nz(order.getGrouponOff())) {
            BarOrderDO update = new BarOrderDO();
            update.setId(order.getId());
            update.setGrouponOff(grouponOff);
            orderMapper.updateById(update);
        }
        order.setGrouponOff(grouponOff);
        return Math.toIntExact(nw - offsetSum - cm);
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

}
