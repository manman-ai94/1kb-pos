package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberTxnMapper;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 会员储值（0.6.0-Batch1，2026-12-10 Gemini 拍板、用户授权）。一家店里一个手机号一张卡，本金和赠送分开记，金额都是分。
 *
 * 五条红线：
 * 1. 充卡不是酒水实收：充值只记在流水里（type 1），不记收款、不算实收、单数、客单、业绩。看板上单列"今日充值"。
 * 2. 现金充卡进钱箱：现金收的充值算进这一班的应有现金（cashTopupOfShift，交班单问 BarMemberHook），撤回的减掉。
 * 3. 扣卡消费记成一笔收款（方式 5，BarPayService.payMember）：先锁单、再锁卡，余额不够整笔不成；
 *    这一笔照常算实收（看板上是"会员消费"那一路）、照常算点单人的业绩和提成，算在消费那一天，不算在充值那一天。
 * 4. 退款原路退回卡里：退的是扣卡的那一笔（原位全退、按杯退、退余款都一样），钱回到卡上（type 3），不出钱箱。
 * 5. 建卡、充值、撤回、扣卡都要"经手现金和挂账"（can_cash，控制器里查）。
 *
 * Claude 定的细则（等用户核对）：
 * - 扣卡先扣本金、再扣赠送；退回时倒着来，先退回赠送、再退回本金，各不超过这一笔当初扣的。
 * - 充值的钱现在是店员收到以后自己记一笔（微信、支付宝、现金），接上支付通道以后微信、支付宝改成出码到账才记。
 * - 撤回一笔充值：卡里的本金、赠送都还够这一笔的数才撤得了（花掉一部分的撤不了）；撤回记在撤的那一班，现金的从那一班的应有现金里减。
 * - 手机号 11 位；本金一次 1 元到 10 万元，赠送 0 到 10 万元。卡不能删，只能停用（现在没有停用的入口）。
 *
 * 锁的顺序：有单子的先锁单（BarPayService 里），再锁卡；只动卡的（充值、撤回）锁卡是事务里的第一件事，操作编号在锁之后查。
 */
@Service
public class BarMemberService implements BarMemberHook {

    private static final int MAX = 10_000_000;

    @Resource
    private BarMemberCardMapper cardMapper;
    @Resource
    private BarMemberTxnMapper txnMapper;
    @Resource
    private BarShiftLock shiftLock;

    public BarMemberCardDO find(String phone) {
        return phone == null ? null : cardMapper.selectOne(BarMemberCardDO::getPhone, phone.trim());
    }

    public BarMemberCardDO get(Long id) {
        return id == null ? null : cardMapper.selectById(id);
    }

    /** 会员卡列表：按手机号、尾号或称呼找（不填是全部），最近动过的在前，最多 200 张 */
    public List<BarMemberCardDO> list(String q) {
        String k = q == null ? "" : q.trim();
        LambdaQueryWrapperX<BarMemberCardDO> w = new LambdaQueryWrapperX<>();
        if (!k.isEmpty()) {
            w.and(x -> x.like(BarMemberCardDO::getPhone, k).or().like(BarMemberCardDO::getName, k));
        }
        return cardMapper.selectList(w.orderByDesc(BarMemberCardDO::getUpdateTime).last("LIMIT 200"));
    }

    public List<BarMemberTxnDO> txns(Long cardId) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getCardId, cardId).orderByDesc(BarMemberTxnDO::getId).last("LIMIT 200"));
    }

    /**
     * 充值（没有卡就建卡）。principal 本金、gift 赠送（分），payMethod 1 微信 2 支付宝 3 现金。回这一笔流水的编号。
     * requestId：同一个编号只充一次。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, String requestId) {
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            throw exception(MEMBER_PHONE_INVALID);
        }
        String nm = name == null ? "" : name.trim();
        if (nm.length() > 32) {
            throw exception(MEMBER_NAME_TOO_LONG);
        }
        int g = gift == null ? 0 : gift;
        if (principal == null || principal < 100 || principal > MAX || g < 0 || g > MAX) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        if (payMethod == null || payMethod < BarPaymentDO.METHOD_WECHAT || payMethod > BarPaymentDO.METHOD_CASH) {
            throw exception(MEMBER_METHOD_INVALID);
        }
        // 锁卡是第一件事；没有卡先建一张空的再锁（两个人同时给同一个手机号建卡，靠唯一键只成一张）
        BarMemberCardDO card = lockByPhone(ph);
        if (card == null) {
            BarMemberCardDO fresh = new BarMemberCardDO();
            fresh.setPhone(ph);
            fresh.setPhoneTail(ph.substring(7));
            fresh.setName(nm);
            fresh.setPrincipalBalance(0);
            fresh.setGiftBalance(0);
            fresh.setTotalTopup(0);
            fresh.setTotalSpend(0);
            fresh.setStatus(BarMemberCardDO.STATUS_ON);
            try {
                cardMapper.insert(fresh);
            } catch (DuplicateKeyException e) {
                // 别人刚建好
            }
            card = lockByPhone(ph);
        }
        if (requestId != null) {
            BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, requestId);
            if (done != null) {
                if (done.getCardId().equals(card.getId()) && done.getType() == BarMemberTxnDO.TYPE_TOPUP
                        && done.getPrincipalDelta().equals(principal) && done.getGiftDelta() == g) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        BarShiftLock.Held held = shiftLock.hold("会员充值");
        LambdaUpdateWrapper<BarMemberCardDO> upd = new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() + principal)
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() + g)
                .set(BarMemberCardDO::getTotalTopup, card.getTotalTopup() + principal);
        if (!nm.isEmpty()) {
            upd.set(BarMemberCardDO::getName, nm);
        }
        cardMapper.update(null, upd);
        return insert(card.getId(), BarMemberTxnDO.TYPE_TOPUP, principal, g, payMethod, null, null, null, held.id(), held.bizDate(), null, requestId);
    }

    /** 撤回一笔充值：卡里的本金、赠送都还够这一笔的数才撤得了。记在现在这一班；现金的从这一班的应有现金里减 */
    @Transactional(rollbackFor = Exception.class)
    public Long undoTopup(Long txnId, String reason, String requestId) {
        // 第一件事是锁住这笔充值（加锁读看到的是最新的），再锁卡：这之前不做普通读，
        // 不然数据库按第一次普通读那一刻的样子给数，别人刚撤过也看不到，同一笔会被撤两次
        BarMemberTxnDO topup = txnId == null ? null : txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
        if (topup == null || topup.getType() != BarMemberTxnDO.TYPE_TOPUP) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        BarMemberCardDO card = lockById(topup.getCardId());
        if (requestId != null) {
            BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, requestId);
            if (done != null) {
                if (done.getType() == BarMemberTxnDO.TYPE_UNDO && txnId.equals(done.getRefTxnId())) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (Boolean.TRUE.equals(topup.getUndone())) {
            throw exception(MEMBER_TOPUP_UNDONE);
        }
        if (card.getPrincipalBalance() < topup.getPrincipalDelta() || card.getGiftBalance() < topup.getGiftDelta()) {
            throw exception(MEMBER_TOPUP_SPENT, yuan(card.getPrincipalBalance()), yuan(card.getGiftBalance()));
        }
        BarShiftLock.Held held = shiftLock.hold("撤回充值");
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - topup.getPrincipalDelta())
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - topup.getGiftDelta())
                .set(BarMemberCardDO::getTotalTopup, card.getTotalTopup() - topup.getPrincipalDelta()));
        txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId).set(BarMemberTxnDO::getUndone, true));
        String note = reason == null || reason.isBlank() ? null : reason.trim().substring(0, Math.min(64, reason.trim().length()));
        return insert(card.getId(), BarMemberTxnDO.TYPE_UNDO, -topup.getPrincipalDelta(), -topup.getGiftDelta(), topup.getPayMethod(),
                null, null, txnId, held.id(), held.bizDate(), note, requestId);
    }

    // ========== 核心那边调过来的（BarMemberHook） ==========

    @Override
    public void deduct(Long cardId, int amount, BarPaymentDO payment, Long shiftId, LocalDate bizDate) {
        BarMemberCardDO card = lockById(cardId);
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        int have = card.getPrincipalBalance() + card.getGiftBalance();
        if (amount <= 0 || have < amount) {
            throw exception(MEMBER_BALANCE_LOW, yuan(have));
        }
        // 先扣本金，再扣赠送
        int fromPrincipal = Math.min(card.getPrincipalBalance(), amount);
        int fromGift = amount - fromPrincipal;
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, cardId)
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - fromPrincipal)
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - fromGift)
                .set(BarMemberCardDO::getTotalSpend, card.getTotalSpend() + amount));
        insert(cardId, BarMemberTxnDO.TYPE_SPEND, -fromPrincipal, -fromGift, null, payment.getOrderId(), payment.getId(), null, shiftId, bizDate, null, null);
    }

    @Override
    public void giveBack(BarPaymentDO payment, int amount, Long shiftId, LocalDate bizDate) {
        if (payment.getMemberCardId() == null || amount <= 0) {
            return;
        }
        BarMemberCardDO card = lockById(payment.getMemberCardId());
        // 这一笔当初扣了多少本金、多少赠送，已经退回过多少
        List<BarMemberTxnDO> rows = txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>().eq(BarMemberTxnDO::getPaymentId, payment.getId()));
        int principalLeft = 0, giftLeft = 0;
        for (BarMemberTxnDO t : rows) {
            // 扣卡是负数、退回是正数：加起来取反，就是还没退回的
            principalLeft -= t.getPrincipalDelta();
            giftLeft -= t.getGiftDelta();
        }
        // 倒着来：先退回赠送，再退回本金
        int toGift = Math.min(Math.max(0, giftLeft), amount);
        int toPrincipal = Math.min(Math.max(0, principalLeft), amount - toGift);
        if (toGift + toPrincipal != amount) {
            // 退的比当初扣的还多：不该发生（上面按这一笔收款的金额拦过），宁可报错也不多退
            throw exception(MEMBER_BALANCE_LOW, yuan(principalLeft + giftLeft));
        }
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() + toPrincipal)
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() + toGift)
                .set(BarMemberCardDO::getTotalSpend, card.getTotalSpend() - amount));
        insert(card.getId(), BarMemberTxnDO.TYPE_BACK, toPrincipal, toGift, null, payment.getOrderId(), payment.getId(), null, shiftId, bizDate, null, null);
    }

    @Override
    public int cashTopupOfShift(Long shiftId) {
        if (shiftId == null) {
            return 0;
        }
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .eq(BarMemberTxnDO::getShiftId, shiftId).eq(BarMemberTxnDO::getPayMethod, BarPaymentDO.METHOD_CASH)
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO))
                .stream().mapToInt(BarMemberTxnDO::getPrincipalDelta).sum();
    }

    /** 一段营业日里（两头都含）充值的本金，撤回的减掉。单位：分。看板"今日充值"用 */
    public int topupOf(DateRange range) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .ge(BarMemberTxnDO::getBizDate, range.from()).le(BarMemberTxnDO::getBizDate, range.to())
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO))
                .stream().mapToInt(BarMemberTxnDO::getPrincipalDelta).sum();
    }

    // ========== 小工具 ==========

    private BarMemberCardDO lockByPhone(String phone) {
        return cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>().eq(BarMemberCardDO::getPhone, phone).last("FOR UPDATE"));
    }

    private BarMemberCardDO lockById(Long id) {
        BarMemberCardDO card = id == null ? null : cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, id).last("FOR UPDATE"));
        if (card == null) {
            throw exception(MEMBER_CARD_NOT_EXISTS);
        }
        return card;
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long orderId, Long paymentId,
                        Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId) {
        BarMemberTxnDO t = new BarMemberTxnDO();
        t.setCardId(cardId);
        t.setType(type);
        t.setPrincipalDelta(principalDelta);
        t.setGiftDelta(giftDelta);
        t.setPayMethod(payMethod);
        t.setOrderId(orderId);
        t.setPaymentId(paymentId);
        t.setRefTxnId(refTxnId);
        t.setUndone(false);
        t.setShiftId(shiftId);
        t.setBizDate(bizDate);
        t.setOperatorId(SecurityFrameworkUtils.getLoginUserId());
        t.setOperatedAt(LocalDateTime.now());
        t.setNote(note);
        t.setRequestId(requestId);
        try {
            txnMapper.insert(t);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        return t.getId();
    }

    private static String yuan(int fen) {
        return fen % 100 == 0 ? String.valueOf(fen / 100) : String.format("%.2f", fen / 100.0);
    }

}
