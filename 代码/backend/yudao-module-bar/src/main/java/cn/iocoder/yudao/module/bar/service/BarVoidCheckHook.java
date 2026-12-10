package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;

import java.util.List;

/**
 * 从单上"拿掉"酒之前（退单、已结清的单上退款），增值模块要拦的，实现这个接口。现在只有存酒：从单上存起来的那几瓶，
 * 不能再从单上拿掉，要先在存酒里作废（跟团购的"先退券再退单"一个路子）。
 * - 退单（收尾时加，{@link #beforeVoid}）：不然先存后退，单上的酒退了、客人一分没付，存着的那瓶照样取得走。
 * - 已结清的单上退款（收尾后补，用户定的"照推荐堵上"，{@link #beforeRefund}）：按杯退把钱退满的杯、退套餐券那一份套餐下面的杯，
 *   也算从单上拿掉了。不然不反结账、直接退款，存着那瓶的钱退了，酒照样存着、客人照样取得走。
 *   按杯只退一部分（补偿）的不问（2026-12-02 用户照推荐定的）；按比例的退款不问（退的是一部分钱，不对应哪一瓶）；
 *   没结清的单（含反结账中）退款也不问（收错改回，客人还得付）。
 *
 * 照 BarTotalChangedHook、BarShiftReportHook 的写法：用到的时候才去找有哪些实现，启动时不接好，核心和模块之间不会绕成一个圈；
 * 核心不认识存酒的数据，只告诉模块"这一次单上哪几行各拿掉几份"。
 * 退单预览（BarAdjustService.preview）走的是同一条路，拦下的原因会直接写在预览里；退款没有预览，拦下就是报错。
 */
public interface BarVoidCheckHook {

    /**
     * 这一次单上的某一行拿掉几份：退单点的那一行；退团购套餐时是套餐下面的每一杯（几份 × 每份几杯）；
     * 按杯退款是勾到的那一行新拿掉的杯；退套餐券是那一份套餐下面的每一杯（每份几杯）
     */
    record Cut(BarOrderItemDO item, int quantity) {
    }

    /**
     * 调用时这张单已经锁住，这次退单还没改任何东西。不能退就抛 ServiceException（报给店员的那句话），能退什么都不做。
     * 只读，不要写数据库。看的是自己有没有相关的记录，不看这家店现在开没开这个模块（存酒关了以后，存着的酒照样能取）。
     */
    void beforeVoid(BarOrderDO order, List<Cut> cuts);

    /**
     * 已结清的单上退款之前（BarPayService.refund）：cuts 是这一次从单上拿掉的杯。
     * 按杯退是勾到的那几样单点的酒各新拿掉几杯：一杯的钱按杯退满了才算拿掉，只退一部分（补偿）的不算；同一杯分几笔退，
     * 退满的那一笔才算（按杯账算，见 BarShareService.Replay.takenCups）；这一笔一杯都没退满就不问。
     * 退套餐券是那一份套餐下面的每一杯（一张券一份，每份几杯）。
     * setName：退的是套餐券时是那份套餐的名字（报错时写"威士忌套餐里的麦卡伦 12 年"），按杯退是空。
     * 以前退款拿掉的杯（按杯退满了钱的、退了券的套餐杯），模块要用就自己问核心（BarPayService.refundTakenCups），这里只给这一次的。
     * 跟 beforeVoid 一样：调用时这张单已经锁住、操作编号查过了，这次退款还没写任何东西；不能退就抛 ServiceException，能退什么都不做；
     * 只读，不要写数据库；不看这家店现在开没开这个模块。
     */
    void beforeRefund(BarOrderDO order, List<Cut> cuts, String setName);

}
