package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import jakarta.annotation.Resource;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

/**
 * 单上的合计变了，喊一声给要跟着重算的模块听（见 BarTotalChangedHook）。
 * 听的人是用到的时候才去找的，不是启动时就接好的：这样核心和模块之间不会绕成一个圈。
 */
@Service
public class BarTotalChangeNotifier {

    @Resource
    private ApplicationContext applicationContext;
    @Resource
    private BarMemberPricingService memberPricingService;

    /**
     * 调用前这张单必须已经锁住，order 里的合计是改完之后的。
     * 先按新明细刷新一次 memberPriceOff（防 BarPromoService.onTotalChanged 读到作废/并台/转单前的旧值），
     * 再执行各扩展钩子（含预设优惠重算），最后若钩子改写了 item.promoOff 再重算一次 memberPriceOff 确保零漂移。
     */
    public void changed(BarOrderDO order) {
        boolean needMember = order != null
                && (order.getMemberPriceCardId() != null || (order.getMemberPriceOff() != null && order.getMemberPriceOff() > 0));
        if (needMember) {
            memberPricingService.recalcMemberPrice(order);
        }
        applicationContext.getBeansOfType(BarTotalChangedHook.class).values().forEach(hook -> hook.onTotalChanged(order));
        if (needMember || (order != null && (order.getMemberPriceCardId() != null || (order.getMemberPriceOff() != null && order.getMemberPriceOff() > 0)))) {
            memberPricingService.recalcMemberPrice(order);
        }
    }

}
