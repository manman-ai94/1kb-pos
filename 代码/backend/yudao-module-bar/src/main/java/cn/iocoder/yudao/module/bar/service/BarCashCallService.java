package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarLiveEventMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 外场呼吧台收现金（0.6.0-Batch1，6.3"服务员不收银、现金收口到吧台"）。单独一个服务，不往 BarPayService 里加。
 *
 * - 呼叫：客人要付现金，外场的人在这张桌上点"客人付现金 · 呼吧台"。人人能点（外场本来就不能自己收现金）。
 *   记成一条"待收现金"（挂在顶部任务那张表上，kind 是 cash；金额是呼叫那一刻单点部分还差多少，只是给吧台看的）。
 *   一张单同时只挂一条：已经挂着就原样返回。单子不在桌上、已经结清、没有要收的钱，都呼不了。
 * - 吧台确认入箱：要"经手现金和挂账"。收的是确认这一刻这张单单点部分还差的数（中间客人又加了酒、或者扫码付了一部分，都按最新的算），
 *   记成一笔现金收款，正好收齐就结清、桌子直接空出来（6.3 没有"待清台"）。
 *   这张单这时候已经不差钱了（比如客人改成扫码付清了）：只把这一条划掉，不收钱。
 * - 撤掉一条：呼错了、客人改扫码了。呼的人自己或者能经手现金的人都能撤。
 * - 待收现金的清单只给能经手现金的人看；顶部任务（/bar/live/list）里不出这一类，也不能用"认领"把它划掉（那样钱没收就没了）。
 *
 * 锁的顺序：确认时先锁单（事务里的第一件事），再用加锁读看这一条还在不在，这之前不做普通读。
 */
@Service
public class BarCashCallService {

    public static final String KIND_CASH = "cash";

    @Resource
    private BarLiveEventMapper eventMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarLiveService liveService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TransactionTemplate transactionTemplate;

    /** 呼吧台收现金。回这一条的编号 */
    public Long call(Long orderId) {
        return transactionTemplate.execute(tx -> {
            BarOrderDO order = lock(orderId);
            if (order.getStatus() != BarOrderDO.STATUS_OPEN || order.getOpenKey() == null) {
                throw exception(CASH_CALL_ORDER_INVALID);
            }
            // P1-9：挂审期间提前在呼叫吧台收现金这一步拦截，避免外场先收现后入箱失败产生盲盘差额
            voidApprovalService.requireNoPending(orderId);
            int due = payService.quote(order).getNormalDue();
            if (due <= 0) {
                throw exception(CASH_CALL_NOTHING);
            }
            BarLiveEventDO had = eventMapper.selectOne(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getOrderId, orderId)
                    .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN).last("LIMIT 1"));
            if (had != null) {
                return had.getId();
            }
            String who = staffNameService.getNickname(SecurityFrameworkUtils.getLoginUserId());
            return liveService.add(KIND_CASH, order.getTableNo(), orderId, (long) due,
                    order.getTableNo() + " 客人付现金 ¥" + yuan(due) + " · 请吧台收款", (who == null ? "" : who + " ") + "呼叫");
        });
    }

    /** 吧台确认现金入箱。回收了多少分（这张单已经不差钱了回 0）。expectedAmount 不空时核对锁单后实欠金额，中途加酒/改价则拒绝 */
    public int confirm(Long eventId, Integer expectedAmount, String requestId) {
        BarLiveEventDO peek = eventId == null ? null : eventMapper.selectById(eventId);
        if (peek == null || !KIND_CASH.equals(peek.getKind()) || peek.getOrderId() == null) {
            throw exception(CASH_CALL_NOT_EXISTS);
        }
        Long orderId = peek.getOrderId();
        Integer got = transactionTemplate.execute(tx -> {
            BarOrderDO order = lock(orderId);
            BarLiveEventDO e = eventMapper.selectOne(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getId, eventId).last("FOR UPDATE"));
            if (e == null || e.getStatus() != BarLiveEventDO.STATUS_OPEN) {
                throw exception(CASH_CALL_DONE);
            }
            int due = order.getStatus() == BarOrderDO.STATUS_OPEN ? payService.quote(order).getNormalDue() : 0;
            if (expectedAmount != null && due != expectedAmount) {
                throw exception(CASH_CALL_AMOUNT_CHANGED, yuan(Math.max(0, due)));
            }
            if (due > 0) {
                payService.pay(orderId, BarPaymentDO.METHOD_CASH, due, "吧台确认入箱", shopSettingService.autoClearAfterPay(), requestId);
            }
            liveService.handle(eventId);
            return Math.max(0, due);
        });
        return got == null ? 0 : got;
    }

    /** 撤掉一条待收现金（呼错了、客人改扫码了） */
    public void cancel(Long eventId, boolean canCash) {
        BarLiveEventDO e = eventId == null ? null : eventMapper.selectById(eventId);
        if (e == null || !KIND_CASH.equals(e.getKind())) {
            throw exception(CASH_CALL_NOT_EXISTS);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        if (!canCash && (me == null || !String.valueOf(me).equals(e.getCreator()))) {
            throw exception(PERM_DENIED, "撤别人的呼叫");
        }
        liveService.handle(eventId);
    }

    /** 待收现金的清单：早呼的在前。金额是现在这张单单点部分还差的数；已经不差钱的不列 */
    public List<Line> open() {
        List<BarLiveEventDO> events = eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(24))
                .orderByAsc(BarLiveEventDO::getId).last("LIMIT 50"));
        List<Line> out = new ArrayList<>();
        for (BarLiveEventDO e : events) {
            BarOrderDO order = e.getOrderId() == null ? null : orderMapper.selectById(e.getOrderId());
            if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
                continue;
            }
            int due = payService.quote(order).getNormalDue();
            if (due <= 0) {
                continue;
            }
            Line l = new Line();
            l.setId(e.getId());
            l.setOrderId(order.getId());
            l.setTableNo(order.getTableNo());
            l.setAmount(due);
            l.setSubNo(order.getSubNo());
            l.setGuests(order.getGuests());
            l.setOpenedAt(order.getOpenedAt());
            l.setCalledAt(e.getCreateTime());
            l.setCalledBy(e.getSub() == null ? "" : e.getSub().replace(" 呼叫", "").replace("呼叫", ""));
            out.add(l);
        }
        return out;
    }

    /** 这几张单里哪些挂着待收现金（桌台页给桌子打标用） */
    public List<Long> calledOrderIds() {
        return eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getKind, KIND_CASH).eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                        .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(24)))
                .stream().map(BarLiveEventDO::getOrderId).filter(java.util.Objects::nonNull).distinct().toList();
    }

    private BarOrderDO lock(Long orderId) {
        BarOrderDO order = orderId == null ? null : orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
        if (order == null) {
            throw exception(CASH_CALL_ORDER_INVALID);
        }
        return order;
    }

    private static String yuan(int fen) {
        return fen % 100 == 0 ? String.valueOf(fen / 100) : String.format("%.2f", fen / 100.0);
    }

    @Data
    public static class Line {
        private Long id;
        private Long orderId;
        private String tableNo;
        /** 现在该收多少，单位：分 */
        private Integer amount;
        /** 搭台的第几张子单（主单是 0 或空）、几位客人、几点开的台：面板上那一行要写 */
        private Integer subNo;
        private Integer guests;
        private LocalDateTime openedAt;
        private LocalDateTime calledAt;
        private String calledBy;
    }

}
