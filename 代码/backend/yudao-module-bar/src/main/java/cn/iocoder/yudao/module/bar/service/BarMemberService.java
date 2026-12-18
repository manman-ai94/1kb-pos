package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberTxnDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberTxnMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper;
import cn.iocoder.yudao.module.bar.service.BarBizDayService.DateRange;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 会员储值（0.6.0-Batch1，2026-12-10 Gemini 拍板、用户授权）。一家店里一个手机号一张卡，本金和赠送分开记，金额都是分。
 *
 * 五条红线：
 * 1. 充卡不是酒水实收：充值只记在流水里（type 1），不记收款、不算实收、单数、客单。看板上单列"今日充值"。
 *    0.6.4（2026-12-11 老板定的新口径）：充值的本金算业绩归属员工的业绩和提成（赠送的不算），撤回的冲减到原归属员工头上；
 *    流水上记着归谁（staff_id，不传就是经手人）和在哪一桌充的（table_no，无桌散充是空）。
 * 2. 现金充卡进钱箱：现金收的充值算进这一班的应有现金（cashTopupOfShift，交班单问 BarMemberHook），撤回的减掉。
 * 3. 扣卡消费记成一笔收款（方式 5，BarPayService.payMember）：先锁单、再锁卡，余额不够整笔不成；
 *    这一笔照常算实收（看板上是"会员消费"那一路）。0.6.4 起扣卡消费不算业绩、不算提成（充卡时已经算过了，
 *    怎么从单上剔掉见 BarShareService 开头第四部分）；0.6.0 到 0.6.3 是算点单人的业绩的，老数据由建表脚本 081 一并按新口径补了。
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
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarMemberPresetService presetService;
    @Resource
    private BarMemberCouponService couponService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;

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

    /** 0.7.1 #15 / 0.9.0 #1 当营业日充值单（含已撤销单以灰杠留痕展示；统计金额时仅计 !undone） */
    public List<BarMemberTxnDO> todayTopups(String tableNo) {
        LocalDate day = bizDayService.today();
        String tno = tableNo == null || tableNo.isBlank() ? null : tableNo.trim();
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getBizDate, day)
                .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                .eqIfPresent(BarMemberTxnDO::getTableNo, tno)
                .orderByDesc(BarMemberTxnDO::getId)
                .last("LIMIT 200"));
    }

    public Map<Long, BarMemberCardDO> cardsByIds(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return cardMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(BarMemberCardDO::getId, c -> c, (a, b) -> a));
    }

    /**
     * 充值（没有卡就建卡）。principal 本金、gift 赠送（分），payMethod 1 微信 2 支付宝 3 现金。回这一笔流水的编号。
     * requestId：同一个编号只充一次。
     * 0.6.4 staffId：业绩归属员工，不传就是现在登录的这个人；要是这家店的员工（跟开台选负责员工一个规矩）。
     * tableNo：在哪一桌充的（桌台内充卡），不传就是无桌散充
     */
    @Transactional(rollbackFor = Exception.class)
    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, Long staffId, String tableNo,
                      String requestId) {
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
        // 0.6.10 防内鬼：非店主给赠送时，要么精确命中门店预设充卡档位，要么自定义赠送不超过本金的 30%（防"充 1 元送 10 万"）
        if (g > 0 && !permService.current().isOwner()) {
            boolean matchedPreset = presetService.list().stream()
                    .anyMatch(p -> p.principal() == principal && p.gift() == g);
            if (!matchedPreset && g * 100L > principal * 30L) {
                throw exception(MEMBER_GIFT_EXCEED_CAP);
            }
        }
        if (payMethod == null || payMethod < BarPaymentDO.METHOD_WECHAT || payMethod > BarPaymentDO.METHOD_CASH) {
            throw exception(MEMBER_METHOD_INVALID);
        }
        String table = tableNo == null || tableNo.isBlank() ? null : tableNo.trim();
        if (table != null && table.length() > 32) {
            throw exception(MEMBER_TABLE_INVALID);
        }
        // 业绩归谁：不传就是经手人；传了要是这家店的员工（员工表里的人，或者现在登录的这个人——店主不一定在员工表里）
        Long me = SecurityFrameworkUtils.getLoginUserId();
        Long staff = staffId == null ? me : staffId;
        if (staffId != null && !staffId.equals(me) && staffMapper.selectCount(BarStaffDO::getUserId, staffId) == 0) {
            throw exception(ORDER_STAFF_INVALID);
        }
        String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        // 同一个编号已经充过了（先后两次点）：直接回上一次的结果，不碰班次也不碰卡
        Long replay = replayOfTopup(rid, ph, principal, g, staff, table);
        if (replay != null) {
            return replay;
        }
        // 没有卡先建一张空的。单独一个小事务里做（先普通读、没有就插、撞了唯一键就是别人刚建好）：
        // 不能"先加锁查这个手机号、查不到再插"——加锁查一个不存在的号会给手机号索引加间隙锁，两个人同时给新号充值就互相卡死（跟 BarShiftLock 里说的是一回事）。
        // 建好以后下面再锁，锁到的一定是已经在的那一行，只有行锁
        ensureCard(ph, nm);
        // 加锁的先后全系统一个顺序：订单 → 班次 → 会员卡（扣卡结账、退款退回卡里都是先按住班次再锁卡）。
        // 充值、撤回充值没有订单，也是先按住班次再锁卡，不会跟它们互相卡死
        BarShiftLock.Held held = shiftLock.hold("会员充值");
        BarMemberCardDO card = lockByPhone(ph);
        if (card == null) {
            throw exception(MEMBER_CARD_NOT_EXISTS);
        }
        // 两次同时到的同一个编号：按住班次时已经做过普通读，这里再查看不到对方刚提交的那一笔；
        // 靠流水表上操作编号的唯一键兜底——后到的那一次插流水时撞键、整个回滚、报"操作编号用过了"，钱只充一次
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        LambdaUpdateWrapper<BarMemberCardDO> upd = new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() + principal)
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() + g)
                .set(BarMemberCardDO::getTotalTopup, card.getTotalTopup() + principal);
        if (!nm.isEmpty()) {
            upd.set(BarMemberCardDO::getName, nm);
        }
        cardMapper.update(null, upd);
        Long txnId = insert(card.getId(), BarMemberTxnDO.TYPE_TOPUP, principal, g, payMethod, null, null, null, held.id(), held.bizDate(), null, rid,
                staff, table);
        // 0.9.2 #3：命中附赠商品券的充值方案时，自动签发系统商品券并绑定会员手机号
        presetService.list().stream()
                .filter(p -> p.principal() == principal && p.gift() == g && p.giftCoupons() != null && !p.giftCoupons().isEmpty())
                .findFirst()
                .ifPresent(p -> couponService.issueForTopup(card.getId(), txnId, ph, p.giftCoupons(), held.bizDate()));
        return txnId;
    }

    /** 撤回一笔充值：卡里的本金、赠送都还够这一笔的数才撤得了。记在现在这一班；现金的从这一班的应有现金里减 */
    @Transactional(rollbackFor = Exception.class)
    public Long undoTopup(Long txnId, String reason, String requestId) {
        String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        // 同一个编号已经撤过了（先后两次点）：直接回上一次的结果
        if (rid != null) {
            BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
            if (done != null) {
                if (done.getType() == BarMemberTxnDO.TYPE_UNDO && txnId != null && txnId.equals(done.getRefTxnId())) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        // 加锁的先后：班次 → 这笔充值 → 卡（见 topup 里的说明）。这笔充值和卡都用加锁读，看到的是最新的：
        // 别人刚撤过，这里读到的"已撤回"就是真的，同一笔不会被撤两次
        BarShiftLock.Held held = shiftLock.hold("撤回充值");
        BarMemberTxnDO topup = txnId == null ? null : txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
        if (topup == null || topup.getType() != BarMemberTxnDO.TYPE_TOPUP) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        BarMemberCardDO card = lockById(topup.getCardId());
        if (Boolean.TRUE.equals(topup.getUndone())) {
            throw exception(MEMBER_TOPUP_UNDONE);
        }
        // 0.9.2 #4 PM 1b：校验并作废该笔充值签发的商品券（有任一张已核销则拦撤；若已核销商品在桌台被退品，券已恢复未用则允许撤销并作废）
        couponService.validateAndVoidForUndoTopup(txnId);
        if (card.getPrincipalBalance() < topup.getPrincipalDelta() || card.getGiftBalance() < topup.getGiftDelta()) {
            throw exception(MEMBER_TOPUP_SPENT, yuan(card.getPrincipalBalance()), yuan(card.getGiftBalance()));
        }
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - topup.getPrincipalDelta())
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - topup.getGiftDelta())
                .set(BarMemberCardDO::getTotalTopup, card.getTotalTopup() - topup.getPrincipalDelta()));
        txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId).set(BarMemberTxnDO::getUndone, true));
        String note = reason == null || reason.isBlank() ? null : reason.trim().substring(0, Math.min(64, reason.trim().length()));
        // 0.6.4：撤回带上原来那一笔的业绩归属员工和桌号，业绩、提成冲减到原归属员工头上（老数据没记归属的，算经手人）
        return insert(card.getId(), BarMemberTxnDO.TYPE_UNDO, -topup.getPrincipalDelta(), -topup.getGiftDelta(), topup.getPayMethod(),
                null, null, txnId, held.id(), held.bizDate(), note, rid,
                topup.getStaffId() != null ? topup.getStaffId() : topup.getOperatorId(), topup.getTableNo());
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
        insert(cardId, BarMemberTxnDO.TYPE_SPEND, -fromPrincipal, -fromGift, null, payment.getOrderId(), payment.getId(), null, shiftId, bizDate, null, null,
                null, null);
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
        insert(card.getId(), BarMemberTxnDO.TYPE_BACK, toPrincipal, toGift, null, payment.getOrderId(), payment.getId(), null, shiftId, bizDate, null, null,
                null, null);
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

    @Override
    public List<TopupPerf> topupPerfOf(DateRange range) {
        return topupPerf(txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .ge(BarMemberTxnDO::getBizDate, range.from()).le(BarMemberTxnDO::getBizDate, range.to())
                .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO)
                .orderByAsc(BarMemberTxnDO::getId)));
    }

    @Override
    public List<TopupPerf> topupPerfOfShift(Long shiftId) {
        if (shiftId == null) {
            return new ArrayList<>();
        }
        return topupPerf(txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getShiftId, shiftId)
                .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO)
                .orderByAsc(BarMemberTxnDO::getId)));
    }

    /** 这几条充值、撤回的流水变成算业绩用的样子：补上会员的称呼和尾号；撤回的按原来那一笔充值的时间找提成规则 */
    private List<TopupPerf> topupPerf(List<BarMemberTxnDO> rows) {
        List<TopupPerf> out = new ArrayList<>();
        if (rows.isEmpty()) {
            return out;
        }
        Map<Long, BarMemberCardDO> cards = new HashMap<>();
        cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .in(BarMemberCardDO::getId, rows.stream().map(BarMemberTxnDO::getCardId).collect(Collectors.toSet())))
                .forEach(c -> cards.put(c.getId(), c));
        // 撤回的那几条：原来那一笔充值不在这一批里的（比如昨天充的今天撤），另外查一次
        Map<Long, BarMemberTxnDO> byId = new HashMap<>();
        rows.forEach(t -> byId.put(t.getId(), t));
        Set<Long> missing = rows.stream().map(BarMemberTxnDO::getRefTxnId)
                .filter(id -> id != null && !byId.containsKey(id)).collect(Collectors.toSet());
        if (!missing.isEmpty()) {
            txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>().in(BarMemberTxnDO::getId, missing))
                    .forEach(t -> byId.put(t.getId(), t));
        }
        for (BarMemberTxnDO t : rows) {
            boolean undo = t.getType() == BarMemberTxnDO.TYPE_UNDO;
            BarMemberTxnDO origin = undo && t.getRefTxnId() != null ? byId.get(t.getRefTxnId()) : null;
            BarMemberCardDO card = cards.get(t.getCardId());
            out.add(new TopupPerf(t.getId(), t.getStaffId() != null ? t.getStaffId() : t.getOperatorId(),
                    t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta(), undo, t.getRefTxnId(), Boolean.TRUE.equals(t.getUndone()),
                    t.getOperatedAt(), origin != null ? origin.getOperatedAt() : t.getOperatedAt(), t.getBizDate(), t.getShiftId(),
                    t.getTableNo(), t.getPayMethod(), card == null ? null : card.getName(), card == null ? null : card.getPhoneTail()));
        }
        return out;
    }

    @Override
    public int[] spendSplitOf(Long orderId) {
        if (orderId == null) {
            return new int[]{0, 0};
        }
        int principal = 0, gift = 0;
        for (BarMemberTxnDO t : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getOrderId, orderId)
                .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK))) {
            // 扣卡是负数、退回是正数：加起来取反就是现在净扣了多少
            principal -= t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta();
            gift -= t.getGiftDelta() == null ? 0 : t.getGiftDelta();
        }
        return new int[]{Math.max(0, principal), Math.max(0, gift)};
    }

    @Override
    public int giftSpendOf(DateRange range) {
        return -txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .ge(BarMemberTxnDO::getBizDate, range.from()).le(BarMemberTxnDO::getBizDate, range.to())
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK))
                .stream().mapToInt(t -> t.getGiftDelta() == null ? 0 : t.getGiftDelta()).sum();
    }

    @Override
    public List<TableTopup> tableTopups(String tableNo, LocalDateTime from, LocalDateTime to) {
        List<TableTopup> out = new ArrayList<>();
        if (tableNo == null || tableNo.isBlank() || from == null) {
            return out;
        }
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BarMemberTxnDO> q = new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getTableNo, tableNo).eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                .ge(BarMemberTxnDO::getOperatedAt, from);
        if (to != null) {
            q.le(BarMemberTxnDO::getOperatedAt, to);
        }
        List<BarMemberTxnDO> rows = txnMapper.selectList(q.orderByAsc(BarMemberTxnDO::getId).last("LIMIT 50"));
        if (rows.isEmpty()) {
            return out;
        }
        Map<Long, BarMemberCardDO> cards = new HashMap<>();
        cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .in(BarMemberCardDO::getId, rows.stream().map(BarMemberTxnDO::getCardId).collect(Collectors.toSet())))
                .forEach(c -> cards.put(c.getId(), c));
        for (BarMemberTxnDO t : rows) {
            BarMemberCardDO card = cards.get(t.getCardId());
            out.add(new TableTopup(t.getId(), t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta(),
                    t.getGiftDelta() == null ? 0 : t.getGiftDelta(), t.getPayMethod(),
                    t.getStaffId() != null ? t.getStaffId() : t.getOperatorId(),
                    card == null ? null : card.getName(), card == null ? null : card.getPhoneTail(), t.getOperatedAt(),
                    Boolean.TRUE.equals(t.getUndone())));
        }
        return out;
    }

    /** 一段营业日里（两头都含）充值的本金，撤回的减掉。单位：分。看板"今日充值"用 */
    public int topupOf(DateRange range) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .ge(BarMemberTxnDO::getBizDate, range.from()).le(BarMemberTxnDO::getBizDate, range.to())
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO))
                .stream().mapToInt(BarMemberTxnDO::getPrincipalDelta).sum();
    }

    // ========== 小工具 ==========

    /** 这个编号是不是已经充过这一笔：是就回那一笔流水的编号，编号用在别的事上报错，没用过回空 */
    private Long replayOfTopup(String requestId, String phone, int principal, int gift, Long staffId, String tableNo) {
        if (requestId == null) {
            return null;
        }
        BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, requestId);
        if (done == null) {
            return null;
        }
        BarMemberCardDO card = cardMapper.selectById(done.getCardId());
        if (card != null && phone.equals(card.getPhone()) && done.getType() == BarMemberTxnDO.TYPE_TOPUP
                && done.getPrincipalDelta() == principal && done.getGiftDelta() == gift
                // 0.6.4：业绩归谁、在哪一桌充的也要一样，不一样就是编号用在了别的事上
                && Objects.equals(done.getStaffId(), staffId) && Objects.equals(done.getTableNo(), tableNo)) {
            return done.getId();
        }
        throw exception(REQUEST_ID_REUSED);
    }

    /** 这个手机号没有卡就建一张空的（单独一个小事务，做完就提交）。两个人同时建，靠手机号的唯一键只成一张 */
    private void ensureCard(String phone, String name) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(st -> {
            if (cardMapper.selectOne(BarMemberCardDO::getPhone, phone) != null) {
                return;
            }
            BarMemberCardDO fresh = new BarMemberCardDO();
            fresh.setPhone(phone);
            fresh.setPhoneTail(phone.substring(7));
            fresh.setName(name);
            fresh.setPrincipalBalance(0);
            fresh.setGiftBalance(0);
            fresh.setTotalTopup(0);
            fresh.setTotalSpend(0);
            fresh.setStatus(BarMemberCardDO.STATUS_ON);
            try {
                cardMapper.insert(fresh);
            } catch (DuplicateKeyException e) {
                // 别人刚建好
                st.setRollbackOnly();
            }
        });
    }

    /** 某个营业日里撤回的充值（风控日志用），新的在前 */
    public List<BarMemberTxnDO> undosOn(LocalDate day) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getBizDate, day).eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_UNDO).orderByDesc(BarMemberTxnDO::getId));
    }

    /** 0.6.10 某个营业日里带赠金的充值（未撤回，风控日志用），新的在前 */
    public List<BarMemberTxnDO> giftTopupsOn(LocalDate day) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getBizDate, day).eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                .gt(BarMemberTxnDO::getGiftDelta, 0).ne(BarMemberTxnDO::getUndone, true)
                .orderByDesc(BarMemberTxnDO::getId));
    }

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
                        Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId, Long staffId, String tableNo) {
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
        t.setStaffId(staffId);
        t.setTableNo(tableNo);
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
