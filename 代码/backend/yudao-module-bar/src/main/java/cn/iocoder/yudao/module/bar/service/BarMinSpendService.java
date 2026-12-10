package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderSettleMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 低消补差怎么算（6.2）。只有这一处算，BarPayService 算应收、BarSettleService 记结清都问这里。
 *
 * 没搭过台的单：这张单定了低消、没免、合计（单上没退的酒的原价，送的不算，打折前；邻桌送的不算）不到低消，差多少补多少。
 *
 * 搭了台的（同一张桌上几拨客人各记各的单，2026-12-10 照 Gemini 验收第 7 项改的）：按整桌算。
 * - 低消是这一拨里定得最高的那个（一般只有主单开台时定了）；这一拨里有一张免了低消，整桌都免。
 * - 消费是这一拨所有单加起来的，已经结清离桌的子单也算。以前只看主单自己，整桌明明超了低消、主单结账还要补差。
 * - 没达标：差的那一截补在最后结的那一张上。这一拨里还有别的单没结，这一张先不补（返回 0）。
 * 已经结清的单：补了多少以结清那一刻记下的为准（bar_order_settle.min_diff），不重新算——同一拨后来的变化不能把它改掉。
 */
@Service
public class BarMinSpendService {

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;

    /** 这张单的低消补差。已结清的用结清时记下的，别的现算 */
    public int of(BarOrderDO order) {
        if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
            BarOrderSettleDO last = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                    .eq(BarOrderSettleDO::getOrderId, order.getId()).orderByDesc(BarOrderSettleDO::getId).last("LIMIT 1"));
            if (last != null) {
                return nz(last.getMinDiff());
            }
        }
        return live(order);
    }

    /** 现算：照这张单和同一拨别的单现在的样子 */
    public int live(BarOrderDO order) {
        List<BarOrderDO> others = sitting(order);
        int min = nz(order.getMinSpend());
        boolean waived = Boolean.TRUE.equals(order.getMinWaived());
        int whole = spend(order);
        for (BarOrderDO o : others) {
            min = Math.max(min, nz(o.getMinSpend()));
            waived = waived || Boolean.TRUE.equals(o.getMinWaived());
            whole += spend(o);
        }
        if (min <= 0 || waived) {
            return 0;
        }
        // 这一拨里还有别的单占着桌没结：这张不是最后一张，先不补
        boolean notLast = others.stream().anyMatch(o -> Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus()) && o.getOpenKey() != null);
        return notLast ? 0 : Math.max(0, min - whole);
    }

    /** 整桌的低消和已消费（分）：{低消, 已消费}。桌台上的达标进度用它。没搭过台的就是这张单自己的 */
    public int[] table(BarOrderDO order) {
        int min = nz(order.getMinSpend());
        int whole = spend(order);
        for (BarOrderDO o : sitting(order)) {
            min = Math.max(min, nz(o.getMinSpend()));
            whole += spend(o);
        }
        return new int[]{min, whole};
    }

    /** 同一拨里别的单（进行中的、结清了的；撤掉的、并走的不算）。没搭过台是空 */
    private List<BarOrderDO> sitting(BarOrderDO order) {
        if (order.getSitId() == null) {
            return List.of();
        }
        return orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getSitId, order.getSitId()).ne(BarOrderDO::getId, order.getId())
                .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID));
    }

    /** 一张单算进低消的消费：合计减掉邻桌送的 */
    private static int spend(BarOrderDO o) {
        return Math.max(0, nz(o.getTotalAmount()) - nz(o.getCrossAmount()));
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

}
