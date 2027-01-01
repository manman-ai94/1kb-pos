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
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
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
@Slf4j
@Service
public class BarMemberService implements BarMemberHook {

    private static final int MAX = 10_000_000;
    private static final DefaultRedisScript<Long> UNDO_UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    private final Set<Long> localUndoLocks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Resource
    private StringRedisTemplate stringRedisTemplate;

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
    private BarMemberLevelService levelService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarSmsDispatchService smsDispatchService;
    @Resource
    private BarMemberCouponService couponService;
    @Resource
    private BarCouponTemplateService couponTemplateService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPayChannelService channelService;
    @Resource
    private BarPayChannelRouteService routeService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper orderMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper orderBatchMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper orderItemMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper paymentMapper;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarDailyCloseMapper dailyCloseMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDailyCloseService dailyCloseService;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarStaffOpLogService opLogService;

    private volatile TransactionTemplate rcTx;

    private TransactionTemplate rcTx() {
        TransactionTemplate tt = this.rcTx;
        if (tt == null) {
            tt = new TransactionTemplate(transactionManager);
            tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
            this.rcTx = tt;
        }
        return tt;
    }

    public BarMemberCardDO find(String phone) {
        return phone == null ? null : cardMapper.selectOne(BarMemberCardDO::getPhone, phone.trim());
    }

    public BarMemberCardDO get(Long id) {
        return id == null ? null : cardMapper.selectById(id);
    }

    /** 会员卡列表：店主可按手机号/称呼模糊找；Carbon P0-3 非店主严禁对完整手机号 LIKE 子串枚举，仅允称呼/4位尾号/完整11位精确查 */
    public List<BarMemberCardDO> list(String q) {
        return list(q, false);
    }

    public List<BarMemberCardDO> list(String q, boolean owner) {
        String k = q == null ? "" : q.trim();
        LambdaQueryWrapperX<BarMemberCardDO> w = new LambdaQueryWrapperX<>();
        if (!k.isEmpty()) {
            if (owner) {
                w.and(x -> x.like(BarMemberCardDO::getPhone, k).or().like(BarMemberCardDO::getName, k));
            } else if (k.matches("^1\\d{10}$")) {
                w.and(x -> x.eq(BarMemberCardDO::getPhone, k).or().like(BarMemberCardDO::getName, k));
            } else if (k.matches("^\\d{4}$")) {
                w.and(x -> x.eq(BarMemberCardDO::getPhoneTail, k).or().like(BarMemberCardDO::getName, k));
            } else {
                w.like(BarMemberCardDO::getName, k);
            }
        }
        return cardMapper.selectList(w.orderByDesc(BarMemberCardDO::getUpdateTime).last("LIMIT 200"));
    }

    public List<BarMemberTxnDO> txns(Long cardId) {
        return txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getCardId, cardId).orderByDesc(BarMemberTxnDO::getId).last("LIMIT 200"));
    }

    /**
     * 0.7.1 #15 / 0.9.0 #1 / 1.5.0 #6a-b + L3+ P1-4：
     * 拆成三条分别走索引的独立查询后在内存去重并按 id 倒序取 200，彻底避免桌台轮询热路径 OR 触发 PRIMARY/整表全扫：
     * 1) (tenant_id, biz_date, type) -> idx_tenant_biz 倒序 LIMIT 200（当营业日充值单）；
     * 2) (tenant_id, undo_status) -> idx_bar_member_txn_undo_status（全店未结案 undo_status=1 跨日续退）；
     * 3) (tenant_id, table_order_id) -> idx_bmt_tenant_table_order，onTableIds 按 500 一片分批（跨 06:00 通宵在桌单关联充值）。
     */
    public List<BarMemberTxnDO> todayTopups(String tableNo) {
        LocalDate day = bizDayService.today();
        String tno = tableNo == null || tableNo.isBlank() ? null : tableNo.trim();
        Map<Long, BarMemberTxnDO> merged = new HashMap<>();

        // 1) 当营业日充值单：走 idx_tenant_biz (tenant_id, biz_date, type) Backward index scan
        for (BarMemberTxnDO r : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getBizDate, day)
                .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                .eqIfPresent(BarMemberTxnDO::getTableNo, tno)
                .orderByDesc(BarMemberTxnDO::getId)
                .last("LIMIT 200"))) {
            if (r != null && r.getId() != null) {
                merged.put(r.getId(), r);
            }
        }

        // 2) 全店在途退款中充值单（undo_status=1）：走 idx_bar_member_txn_undo_status (tenant_id, undo_status) + SQL 级 LIMIT 200 纵深防御
        for (BarMemberTxnDO r : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getUndoStatus, 1)
                .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                .eqIfPresent(BarMemberTxnDO::getTableNo, tno)
                .orderByDesc(BarMemberTxnDO::getId)
                .last("LIMIT 200"))) {
            if (r != null && r.getId() != null) {
                merged.putIfAbsent(r.getId(), r);
            }
        }

        // 3) 当前在桌订单关联充值单：onTableIds 按 500 分片走 idx_bmt_tenant_table_order (tenant_id, table_order_id) + SQL 级 LIMIT 200 纵深防御
        List<Long> onTableIds = orderMapper.selectList(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                        .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                        .isNotNull(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getOpenKey)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getStatus,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_OPEN,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_PAID))
                .stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                .filter(Objects::nonNull).toList();
        for (int i = 0; i < onTableIds.size(); i += 500) {
            List<Long> chunk = onTableIds.subList(i, Math.min(i + 500, onTableIds.size()));
            for (BarMemberTxnDO r : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .in(BarMemberTxnDO::getTableOrderId, chunk)
                    .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                    .eqIfPresent(BarMemberTxnDO::getTableNo, tno)
                    .orderByDesc(BarMemberTxnDO::getId)
                    .last("LIMIT 200"))) {
                if (r != null && r.getId() != null) {
                    merged.putIfAbsent(r.getId(), r);
                }
            }
        }

        return merged.values().stream()
                .sorted(java.util.Comparator.comparing(BarMemberTxnDO::getId, java.util.Comparator.reverseOrder()))
                .limit(200)
                .toList();
    }

    /** 1.5.0 L3+ UX-1：获取当前营业日，供 today-topups 计算 mutable / immutableReason */
    public LocalDate currentBizDate() {
        return bizDayService.today();
    }

    /** 1.5.0 L3+ UX-1：批量查询指定营业日集合中已日结的日期（零 N+1） */
    public Set<LocalDate> closedBizDatesOf(Set<LocalDate> dates) {
        if (dates == null || dates.isEmpty()) {
            return Set.of();
        }
        return dailyCloseMapper.selectList(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO>()
                        .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getBizDate)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getBizDate, dates))
                .stream()
                .map(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getBizDate)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    public Map<Long, BarMemberCardDO> cardsByIds(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return cardMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(BarMemberCardDO::getId, c -> c, (a, b) -> a));
    }

    /** 1.0.9 #22 支持传 cardId 或 phone 充值（非店主列表页无完整 11 位号时可按 cardId 服务端解析充值） */
    public Long topupByCardOrPhone(Long cardId, String phone, String name, Integer principal, Integer gift, Integer payMethod,
                                   Long staffId, String tableNo, String requestId) {
        return topupByCardOrPhone(cardId, phone, name, principal, gift, payMethod, staffId, tableNo, requestId, null);
    }

    public Long topupByCardOrPhone(Long cardId, String phone, String name, Integer principal, Integer gift, Integer payMethod,
                                   Long staffId, String tableNo, String requestId, Long presetId) {
        return topupByCardOrPhone(cardId, phone, name, principal, gift, payMethod, null, staffId, tableNo, requestId, presetId);
    }

    public Long topupByCardOrPhone(Long cardId, String phone, String name, Integer principal, Integer gift, Integer payMethod,
                                   Long payMethodId, Long staffId, String tableNo, String requestId, Long presetId) {
        return topupByCardOrPhone(cardId, phone, name, principal, gift, payMethod, payMethodId, staffId, tableNo, null, requestId, presetId);
    }

    public Long topupByCardOrPhone(Long cardId, String phone, String name, Integer principal, Integer gift, Integer payMethod,
                                   Long payMethodId, Long staffId, String tableNo, Long tableOrderId, String requestId, Long presetId) {
        String ph = phone == null ? "" : phone.trim();
        if (ph.isEmpty() && cardId != null) {
            BarMemberCardDO card = cardMapper.selectById(cardId);
            if (card == null) {
                throw exception(MEMBER_CARD_NOT_EXISTS);
            }
            ph = card.getPhone();
        }
        return topup(ph, name, principal, gift, payMethod, payMethodId, staffId, tableNo, tableOrderId, requestId, presetId);
    }

    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, Long staffId, String tableNo,
                      String requestId) {
        return topup(phone, name, principal, gift, payMethod, null, staffId, tableNo, null, requestId, null);
    }

    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, Long staffId, String tableNo,
                      String requestId, Long presetId) {
        return topup(phone, name, principal, gift, payMethod, null, staffId, tableNo, null, requestId, presetId);
    }

    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, Long payMethodId, Long staffId, String tableNo,
                      String requestId, Long presetId) {
        return topup(phone, name, principal, gift, payMethod, payMethodId, staffId, tableNo, null, requestId, presetId);
    }

    /**
     * 充值（没有卡就建卡）。1.3.0 Slice 3：解除 payMethod∈[1,3] 硬编码，通过 BarPayMethodService.resolveForPosTopup 校验启用与 posTopupOn 开关；
     * 1.5.0 #6b（Carbon P1-1/P1-4 + Helium P1-5）：预检与 ensureCard 在事务外完成，写事务首句严格按
     * bar_order(FOR SHARE) -> bar_shift -> bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE) 加锁后再查幂等重放，
     * 并在事务外捕获 DuplicateKeyException 二次复核重放，彻底消除 InnoDB REPEATABLE READ 旧快照误杀与拼台重放误报。
     */
    public Long topup(String phone, String name, Integer principal, Integer gift, Integer payMethod, Long payMethodId, Long staffId, String tableNo,
                      Long tableOrderId, String requestId, Long presetId) {
        final String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            throw exception(MEMBER_PHONE_INVALID);
        }
        final String nm = name == null ? "" : name.trim();
        if (nm.length() > 32) {
            throw exception(MEMBER_NAME_TOO_LONG);
        }
        if (principal == null || principal < 100 || principal > MAX || (gift != null && (gift < 0 || gift > MAX))) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        final cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO pm = payMethodService.resolveForPosTopup(payMethod, payMethodId);
        final int resolvedPayMethod = pm.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : pm.getLegacyMethod();
        final String table = tableNo == null || tableNo.isBlank() ? null : tableNo.trim();
        if (table != null && table.length() > 32) {
            throw exception(MEMBER_TABLE_INVALID);
        }
        // 业绩归谁：不传就是经手人；传了要是这家店的员工（员工表里的人，或者现在登录的这个人——店主不一定在员工表里）
        final Long me = SecurityFrameworkUtils.getLoginUserId();
        final Long staff = staffId == null ? me : staffId;
        if (staffId != null && !staffId.equals(me) && staffMapper.selectCount(BarStaffDO::getUserId, staffId) == 0) {
            throw exception(ORDER_STAFF_INVALID);
        }
        final String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        // Helium R2 P2-1：先按只读方案算出权威赠金 g，校验赠金比例上限
        final int reqGift = gift == null ? 0 : gift;
        final BarMemberPresetService.MatchResult matched = presetService.matchForTopup(principal, gift, "cashier", presetId);
        final int g = (reqGift == 0 && matched != null && matched.expectedGift() > 0) ? matched.expectedGift() : reqGift;
        if (g > 0 && !permService.current().isOwner()) {
            if (matched == null && g * 100L > principal * 30L) {
                throw exception(MEMBER_GIFT_EXCEED_CAP);
            }
        }
        // 没有卡先建一张空的（独立 REQUIRES_NEW 短事务在任何外层行锁之前提交，杜绝间隙锁与双连接占池死锁）
        ensureCard(ph, nm);
        final Long[] lastResolvedOid = new Long[1];
        final String[] lastResolvedTable = new String[]{table};
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try {
            return tx.execute(st -> {
                // 1.5.0 #6b（Helium P1-5 + Carbon P1-1/P1-4）：严格锁序 bar_order(FOR SHARE) -> bar_shift -> bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE)
                // 事务内零前序普通读，确保 InnoDB REPEATABLE READ Read View 在持卡锁后才创建
                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO lockedTargetOrder = null;
                Long resolvedTableOrderId = null;
                String resolvedTableNo = table;
                if (tableOrderId != null) {
                    lockedTargetOrder = orderMapper.selectOne(
                            new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                                    .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId, tableOrderId)
                                    .last("FOR SHARE"));
                    if (lockedTargetOrder != null) {
                        resolvedTableOrderId = lockedTargetOrder.getId();
                        resolvedTableNo = lockedTargetOrder.getTableNo();
                    }
                } else if (table != null) {
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO autoOrd = resolveOnTableOrderByLabelForShare(table);
                    if (autoOrd != null) {
                        resolvedTableOrderId = autoOrd.getId();
                        resolvedTableNo = autoOrd.getTableNo();
                    }
                }
                lastResolvedOid[0] = resolvedTableOrderId;
                lastResolvedTable[0] = resolvedTableNo;
                BarShiftLock.Held held = shiftLock.hold("会员充值");
                levelService.lockAllDeductModes();
                BarMemberCardDO card = lockByPhone(ph);
                if (card == null) {
                    throw exception(MEMBER_CARD_NOT_EXISTS);
                }
                // 1.5.0 Carbon P1-4 + Helium P1-5：持锁后首次普通读即基于归一化桌单与支付方式指纹查重放
                Long replay = replayOfTopup(rid, ph, principal, reqGift, g, staff, resolvedPayMethod, pm.getId(),
                        tableOrderId, resolvedTableOrderId, resolvedTableNo);
                if (replay != null) {
                    return replay;
                }
                if (tableOrderId != null && !isOnTableOrder(lockedTargetOrder)) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选桌台未开台或已清台，无法关联充值单");
                }
                if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
                    throw exception(MEMBER_CARD_OFF);
                }
                int awardPoints = matched == null ? 0 : Math.max(0, matched.expectedPoints());
                int curPoints = card.getPoints() == null ? 0 : card.getPoints();
                int nextPrincipal = safeAddBalance(card.getPrincipalBalance(), principal);
                int nextGift = safeAddBalance(card.getGiftBalance(), g);
                int nextTotalTopup = safeAddCapped(card.getTotalTopup(), principal);
                int nextPoints = safeAddCapped(curPoints, awardPoints);
                LambdaUpdateWrapper<BarMemberCardDO> upd = new LambdaUpdateWrapper<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getId, card.getId())
                        .set(BarMemberCardDO::getPrincipalBalance, nextPrincipal)
                        .set(BarMemberCardDO::getGiftBalance, nextGift)
                        .set(BarMemberCardDO::getTotalTopup, nextTotalTopup)
                        .set(BarMemberCardDO::getPoints, nextPoints);
                if (!nm.isEmpty()) {
                    upd.set(BarMemberCardDO::getName, nm);
                }
                cardMapper.update(null, upd);
                Long txnId = insert(card.getId(), BarMemberTxnDO.TYPE_TOPUP, principal, g, resolvedPayMethod, pm.getId(), pm.getName(), null, null, null, held.id(), held.bizDate(), null, rid,
                        staff, resolvedTableNo, resolvedTableOrderId, null, me, awardPoints);
                // 0.9.2 #3 & 1.0.6 #5h：命中附赠商品券/礼券模板的充值方案时，自动签发并绑定会员手机号
                if (matched != null) {
                    if (matched.giftCoupons() != null && !matched.giftCoupons().isEmpty()) {
                        couponService.issueForTopup(card.getId(), txnId, ph, matched.giftCoupons(), held.bizDate());
                    }
                    if (matched.giftTemplates() != null && !matched.giftTemplates().isEmpty()) {
                        couponService.issueFromTemplates(card.getId(), txnId, ph, matched.giftTemplates(), held.bizDate());
                    }
                }
                levelService.evaluateAutoUpgrade(card.getId(), nextTotalTopup, card.getTotalSpend(), card.getLevelCode());
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_MEMBER_TOPUP, ph,
                        "您已成功储值 ¥" + yuan(principal) + (g > 0 ? "（赠 ¥" + yuan(g) + "）" : "") + "，当前总余额 ¥" + yuan((long) nextPrincipal + (long) nextGift) + "。",
                        txnId);
                if (matched != null && ((matched.giftCoupons() != null && !matched.giftCoupons().isEmpty())
                        || (matched.giftTemplates() != null && !matched.giftTemplates().isEmpty()))) {
                    smsDispatchService.dispatch(BarSmsDispatchService.TYPE_MEMBER_TOPUP_COUPON, ph,
                            "您的储值附赠礼券已到账，到店凭手机号即可核销。", txnId);
                }
                return txnId;
            });
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
            if (rid != null && REQUEST_ID_REUSED.getCode().equals(se.getCode())) {
                Long replay = replayOfTopup(rid, ph, principal, reqGift, g, staff, resolvedPayMethod, pm.getId(),
                        tableOrderId, lastResolvedOid[0], lastResolvedTable[0]);
                if (replay != null) {
                    return replay;
                }
            }
            throw se;
        } catch (DuplicateKeyException e) {
            if (rid == null) {
                throw e;
            }
            Long replay = replayOfTopup(rid, ph, principal, reqGift, g, staff, resolvedPayMethod, pm.getId(),
                    tableOrderId, lastResolvedOid[0], lastResolvedTable[0]);
            if (replay != null) {
                return replay;
            }
            throw exception(REQUEST_ID_REUSED);
        }
    }

    /**
     * 1.0.0 Batch 2（4C）+ 1.0.9 P1-3：通过真实支付通道发起会员扫码储值下单（biz_scene=2，事务外调通道）。
     * 支持按 cardId 在当前租户下解析手机号（非店主无 11 位全号时不断链）；到账回调后经 confirmChannelTopup 原子入账 bar_member_txn。
     */
    public BarPayChannelService.OrderResult topupChannelCreate(String phone, String name, Integer principal, Integer gift,
                                                               Integer payMethod, Long staffId, String tableNo, String requestId) {
        return topupChannelCreate(null, phone, name, principal, gift, payMethod, staffId, tableNo, requestId);
    }

    public BarPayChannelService.OrderResult topupChannelCreate(Long cardId, String phone, String name, Integer principal, Integer gift,
                                                               Integer payMethod, Long staffId, String tableNo, String requestId) {
        return topupChannelCreate(cardId, phone, name, principal, gift, payMethod, staffId, tableNo, requestId, null);
    }

    public BarPayChannelService.OrderResult topupChannelCreate(Long cardId, String phone, String name, Integer principal, Integer gift,
                                                               Integer payMethod, Long staffId, String tableNo, String requestId, Long presetId) {
        return topupChannelCreate(cardId, phone, name, principal, gift, payMethod, staffId, tableNo, null, requestId, presetId);
    }

    public BarPayChannelService.OrderResult topupChannelCreate(Long cardId, String phone, String name, Integer principal, Integer gift,
                                                               Integer payMethod, Long staffId, String tableNo, Long tableOrderId, String requestId, Long presetId) {
        String ph = phone == null ? "" : phone.trim();
        if (ph.isEmpty() && cardId != null) {
            BarMemberCardDO card = cardMapper.selectById(cardId);
            if (card == null) {
                throw exception(MEMBER_CARD_NOT_EXISTS);
            }
            ph = card.getPhone() == null ? "" : card.getPhone().trim();
        }
        if (!ph.matches("1\\d{10}")) {
            throw exception(MEMBER_PHONE_INVALID);
        }
        String nm = name == null ? "" : name.trim();
        if (nm.length() > 32) {
            throw exception(MEMBER_NAME_TOO_LONG);
        }
        int reqGift = gift == null ? 0 : gift;
        if (principal == null || principal < 100 || principal > MAX || reqGift < 0 || reqGift > MAX) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        // Helium R2 P1：扫码通道储值下单时同步匹配权威比例赠金并锁定进 meta，回调入账口径 100% 一致
        BarMemberPresetService.MatchResult chMatched = presetService.matchForTopup(principal, gift, "cashier", presetId);
        int g = (reqGift == 0 && chMatched != null && chMatched.expectedGift() > 0) ? chMatched.expectedGift() : reqGift;
        if (g > 0 && !permService.current().isOwner()) {
            if (chMatched == null && g * 100L > principal * 30L) {
                throw exception(MEMBER_GIFT_EXCEED_CAP);
            }
        }
        if (payMethod == null || (payMethod != BarPaymentDO.METHOD_WECHAT && payMethod != BarPaymentDO.METHOD_ALIPAY)) {
            throw exception(MEMBER_METHOD_INVALID);
        }
        // 1.3.0 Slice 3 (Helium P1-5 / Carbon P1-2)：真通道扫码储值前置强校验 bar_pay_method 启停与 posTopupOn 开关
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO pm = payMethodService.resolveForPosTopup(payMethod, null);
        String table = tableNo == null || tableNo.isBlank() ? null : tableNo.trim();
        if (table != null && table.length() > 32) {
            throw exception(MEMBER_TABLE_INVALID);
        }
        Long resolvedTableOrderId = null;
        if (tableOrderId != null) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO targetOrder = readOnTableOrder(tableOrderId);
            resolvedTableOrderId = targetOrder.getId();
            table = targetOrder.getTableNo();
        } else if (table != null) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO autoOrd = resolveOnTableOrderByLabelReadOnly(table);
            if (autoOrd != null) {
                resolvedTableOrderId = autoOrd.getId();
                table = autoOrd.getTableNo();
            }
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        Long staff = staffId == null ? me : staffId;
        if (staffId != null && !staffId.equals(me) && staffMapper.selectCount(BarStaffDO::getUserId, staffId) == 0) {
            throw exception(ORDER_STAFF_INVALID);
        }
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId();
        if (!routeService.isChannelReadyForShop(tenantId, cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO.SCENE_POS_QR)) {
            throw exception(MEMBER_CHANNEL_TOPUP_NOT_READY);
        }
        // Helium P1-4：出码前先校验已有会员卡未被停用，防止停用卡收款后回调回滚造成资金滞留
        BarMemberCardDO existingCard = cardMapper.selectOne(BarMemberCardDO::getPhone, ph);
        if (existingCard != null && existingCard.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        // Carbon P0-2：出码前预检关联礼券模板启用与余量，避免客付真钱后回调缺库存
        if (chMatched != null && chMatched.giftTemplates() != null) {
            for (BarMemberPresetService.TemplateDef td : chMatched.giftTemplates()) {
                if (td == null || td.templateId() == null || td.quantity() <= 0) continue;
                cn.iocoder.yudao.module.bar.dal.dataobject.BarCouponTemplateDO tpl = couponTemplateService.get(td.templateId());
                if (tpl == null || Boolean.FALSE.equals(tpl.getEnabled())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("关联赠送礼券已停用，请先调整充值方案");
                }
                int remain = (tpl.getTotalStock() == null ? 0 : tpl.getTotalStock()) - (tpl.getIssuedCount() == null ? 0 : tpl.getIssuedCount());
                if (remain < td.quantity()) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("关联赠送礼券「" + tpl.getName() + "」库存不足，请先补充库存");
                }
            }
        }
        Map<String, Object> meta = new java.util.LinkedHashMap<>();
        meta.put("kind", "member_topup");
        meta.put("phone", ph);
        meta.put("name", nm);
        meta.put("principal", principal);
        meta.put("gift", g);
        meta.put("payMethod", payMethod);
        meta.put("payMethodId", pm.getId());
        meta.put("payMethodName", pm.getName());
        meta.put("staffId", staff);
        meta.put("operatorId", me);
        meta.put("tableNo", table);
        if (resolvedTableOrderId != null) meta.put("tableOrderId", resolvedTableOrderId);
        if (presetId != null && presetId > 0) meta.put("presetId", presetId);
        return channelService.createMemberTopupOrder(principal, payMethod, null,
                cn.iocoder.yudao.framework.common.util.json.JsonUtils.toJsonString(meta), requestId);
    }

    /** 1.0.0 Batch 2（4C）：真实通道扫码储值到账后原子入卡（由 BarPayChannelService.settlePaid 在单事务内调用） */
    public Long confirmChannelTopup(String phone, String name, int principal, int gift, int payMethod,
                                    Long staffId, Long operatorId, String tableNo, String channelTxnNo, Runnable afterInTx) {
        return confirmChannelTopup(phone, name, principal, gift, payMethod, staffId, operatorId, tableNo, channelTxnNo, afterInTx, null);
    }

    public Long confirmChannelTopup(String phone, String name, int principal, int gift, int payMethod,
                                    Long staffId, Long operatorId, String tableNo, String channelTxnNo, Runnable afterInTx, Long presetId) {
        return confirmChannelTopup(phone, name, principal, gift, payMethod, null, null, staffId, operatorId, tableNo, null, channelTxnNo, afterInTx, presetId);
    }

    public Long confirmChannelTopup(String phone, String name, int principal, int gift, int payMethod,
                                    Long payMethodId, String payMethodName,
                                    Long staffId, Long operatorId, String tableNo, String channelTxnNo, Runnable afterInTx, Long presetId) {
        return confirmChannelTopup(phone, name, principal, gift, payMethod, payMethodId, payMethodName, staffId, operatorId, tableNo, null, channelTxnNo, afterInTx, presetId);
    }

    public Long confirmChannelTopup(String phone, String name, int principal, int gift, int payMethod,
                                    Long payMethodId, String payMethodName,
                                    Long staffId, Long operatorId, String tableNo, Long tableOrderId, String channelTxnNo, Runnable afterInTx, Long presetId) {
        if (channelTxnNo == null || channelTxnNo.isBlank()) {
            throw exception(PAY_CHANNEL_TXN_NOT_EXISTS);
        }
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("1\\d{10}")) {
            throw exception(MEMBER_PHONE_INVALID);
        }
        String nm = name == null ? "" : name.trim();
        if (principal < 100 || principal > MAX || gift < 0 || gift > MAX) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        String rid = "ch-" + channelTxnNo;
        BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
        if (done != null) {
            if (afterInTx != null) afterInTx.run();
            return done.getId();
        }
        // 1.5.0 #6b（Carbon P1-3 + Helium P2-1）：扫码到账回调绝不因桌台换桌/并台/已结清而拒收真钱；
        // 先建卡(REQUIRES_NEW)防持锁占双连接，再顺沿并台链（防环、最多 32 跳、首跳不存在立即清 null）并在 shiftLock 前对末端单加 FOR SHARE 锁消除并发并台 TOCTOU
        ensureCard(ph, nm);
        Long finalTableOrderId = null;
        String finalTableNo = tableNo;
        if (tableOrderId != null) {
            java.util.Set<Long> visited = new java.util.HashSet<>();
            Long curOid = tableOrderId;
            for (int hop = 0; hop < 32 && curOid != null && visited.add(curOid); hop++) {
                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = orderMapper.selectById(curOid);
                if (ord == null) {
                    break;
                }
                finalTableOrderId = ord.getId();
                if (ord.getTableNo() != null && !ord.getTableNo().isBlank()) {
                    finalTableNo = ord.getTableNo();
                }
                if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_MERGED).equals(ord.getStatus())
                        && ord.getMergedInto() != null) {
                    curOid = ord.getMergedInto();
                } else {
                    break;
                }
            }
            if (finalTableOrderId != null) {
                long lastLockedId = Long.MIN_VALUE;
                java.util.Set<Long> lockedVisited = new java.util.HashSet<>();
                Long probeId = finalTableOrderId;
                for (int hop = 0; hop < 32 && probeId != null && lockedVisited.add(probeId); hop++) {
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = probeId > lastLockedId
                            ? orderMapper.selectOne(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                                    .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId, probeId)
                                    .last("FOR SHARE"))
                            : orderMapper.selectById(probeId);
                    if (ord == null) {
                        if (hop == 0) finalTableOrderId = null;
                        break;
                    }
                    if (probeId > lastLockedId) {
                        lastLockedId = probeId;
                    }
                    finalTableOrderId = ord.getId();
                    if (ord.getTableNo() != null && !ord.getTableNo().isBlank()) {
                        finalTableNo = ord.getTableNo();
                    }
                    if (Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_MERGED).equals(ord.getStatus())
                            && ord.getMergedInto() != null) {
                        probeId = ord.getMergedInto();
                    } else {
                        break;
                    }
                }
            }
        }
        Long actor = operatorId != null ? operatorId : (staffId != null ? staffId : SecurityFrameworkUtils.getLoginUserId());
        BarShiftLock.Held held = shiftLock.hold("会员扫码充值", actor);
        // 1.5.0 Carbon P1-1：严守全局锁序 bar_order -> bar_shift -> bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE)
        levelService.lockAllDeductModes();
        BarMemberCardDO card = lockByPhone(ph);
        if (card == null) {
            throw exception(MEMBER_CARD_NOT_EXISTS);
        }
        BarMemberTxnDO doneInLock = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
        if (doneInLock != null) {
            if (afterInTx != null) afterInTx.run();
            return doneInLock.getId();
        }
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        BarMemberPresetService.MatchResult matched = presetService.matchForTopup(principal, gift, "cashier", presetId);
        int actualGift = (gift == 0 && matched != null && matched.expectedGift() > 0) ? matched.expectedGift() : gift;
        int awardPoints = matched == null ? 0 : Math.max(0, matched.expectedPoints());
        int curPoints = card.getPoints() == null ? 0 : card.getPoints();
        int nextPrincipal = safeAddBalance(card.getPrincipalBalance(), principal);
        int nextGift = safeAddBalance(card.getGiftBalance(), actualGift);
        int nextTotalTopup = safeAddCapped(card.getTotalTopup(), principal);
        int nextPoints = safeAddCapped(curPoints, awardPoints);
        LambdaUpdateWrapper<BarMemberCardDO> upd = new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, nextPrincipal)
                .set(BarMemberCardDO::getGiftBalance, nextGift)
                .set(BarMemberCardDO::getTotalTopup, nextTotalTopup)
                .set(BarMemberCardDO::getPoints, nextPoints);
        if (!nm.isEmpty()) {
            upd.set(BarMemberCardDO::getName, nm);
        }
        cardMapper.update(null, upd);
        // Helium P1-4 + Slice 3 (Helium P1-5 / Carbon P1-2) + 1.5.0 #6b：显式写入 operatorId、payMethodId/Name 与 tableOrderId
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO fallbackPm = payMethodId != null ? null : payMethodService.findByLegacy(payMethod, null);
        Long finalPmId = payMethodId != null ? payMethodId : (fallbackPm == null ? null : fallbackPm.getId());
        String finalPmName = (payMethodName != null && !payMethodName.isBlank())
                ? payMethodName
                : BarPayMethodService.displayName(fallbackPm == null ? null : fallbackPm.getName(), payMethod, null);
        Long txnId = insert(card.getId(), BarMemberTxnDO.TYPE_TOPUP, principal, actualGift, payMethod, finalPmId, finalPmName,
                null, null, null,
                held.id(), held.bizDate(), "扫码通道充值", rid, staffId != null ? staffId : actor, finalTableNo, finalTableOrderId, channelTxnNo, actor, awardPoints);
        if (matched != null) {
            if (matched.giftCoupons() != null && !matched.giftCoupons().isEmpty()) {
                couponService.issueForTopup(card.getId(), txnId, ph, matched.giftCoupons(), held.bizDate());
            }
            if (matched.giftTemplates() != null && !matched.giftTemplates().isEmpty()) {
                // Carbon P0-2 & Helium SAVEPOINT：使用 PROPAGATION_NESTED 独立保存点发放礼券；
                // 任一模板缺库/停用仅回滚该保存点（零半发脏券），绝不污染外层真实通道本金与赠金入账事务！
                try {
                    TransactionTemplate nestedTx = new TransactionTemplate(transactionManager);
                    nestedTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
                    nestedTx.executeWithoutResult(st ->
                            couponService.issueFromTemplates(card.getId(), txnId, ph, matched.giftTemplates(), held.bizDate()));
                } catch (Exception tplEx) {
                    log.error("[真实通道扫码储值][礼券模板降级补发告警] txnId={} cardId={} channelTxnNo={} 礼券未发（已保障本金与赠金入卡）: {}",
                            txnId, card.getId(), channelTxnNo, tplEx.getMessage());
                }
            }
        }
        levelService.evaluateAutoUpgrade(card.getId(), nextTotalTopup, card.getTotalSpend(), card.getLevelCode());
        if (afterInTx != null) {
            afterInTx.run();
        }
        return txnId;
    }

    /**
     * 撤回一笔充值：卡里的本金、赠送都还够这一笔的数才撤得了。记在现在这一班；现金的从这一班的应有现金里减。
     * 1.0.0 Batch 2（Helium P0-1 彻底消除 TOCTOU 双损）：
     * 对真实通道扫码储值（channel_txn_no 非空）走严格三阶段预扣状态机：
     * 1. 短事务 REQUIRES_NEW 锁班次→流水→卡，校验余额与附赠券未核销，【立即预扣卡余额并置 undo_status=1（退款中）】提交，彻底阻断并发扣卡/核券双花；
     * 2. 事务外持稳定幂等号（rid 或 "undo-" + txnId）调通道原路退回；
     * 3. 通道明确成功→短事务标 undone=true, undo_status=2、作废附赠券、插 TYPE_UNDO 流水并标 REFUND_RECORDED；
     *    通道明确失败（非 UNKNOWN）→短事务原子回滚退还卡余额并复位 undo_status=0；
     *    通道未知（UNKNOWN）→保持 undo_status=1 冻结态，再次重试沿用同一幂等号续退，绝不双花亦绝不双退！
     */
    public Long undoTopup(Long txnId, String reason, String requestId) {
        // 1.5.0 #6a（K4 + P1-6）：恢复安全受控的当营业日桌台撤销充值，服务层与控制层双层强校权限
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly()
                || (!perms.isOwner() && !(perms.isCanRefund() && perms.isCanCash()))) {
            throw exception(PERM_DENIED, "撤回会员充值");
        }
        String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (rid != null && rid.length() > 64) {
            throw exception(REQUEST_ID_REUSED);
        }
        if (rid != null) {
            BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
            if (done != null) {
                if (done.getType() == BarMemberTxnDO.TYPE_UNDO && txnId != null && txnId.equals(done.getRefTxnId())) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        BarMemberTxnDO peek = txnId == null ? null : txnMapper.selectById(txnId);
        if (peek != null && peek.getType() == BarMemberTxnDO.TYPE_TOPUP
                && peek.getChannelTxnNo() != null && !peek.getChannelTxnNo().isBlank()) {
            // Helium R3 P1-1：单笔 txnId 全程在途互斥（覆盖 Step 1~3 与解冻），杜绝并发带旧 undo_rid 撞解冻双花
            String lockToken = acquireUndoMutex(txnId);
            if (lockToken == null) {
                throw exception(PAY_CHANNEL_REFUND_BUSY);
            }
            try {
                final String candidateRid = rid != null ? rid : ("undo-" + txnId);
                TransactionTemplate freshTx = new TransactionTemplate(transactionManager);
                freshTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                // 第 1 步（独立提交短事务 + 死锁重试）：锁内二次验 rid 与 undo_rid 跨单防重、临时冻结赠券、预扣卡余额并 CAS 锁定 undo_status=1 + undo_rid
                BarMemberTxnDO frozen = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> freshTx.execute(st -> {
                    shiftLock.hold("撤回充值");
                    if (rid != null) {
                        BarMemberTxnDO doneInLock = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
                        if (doneInLock != null) {
                            if (doneInLock.getType() == BarMemberTxnDO.TYPE_UNDO && txnId.equals(doneInLock.getRefTxnId())) {
                                return doneInLock;
                            }
                            throw exception(REQUEST_ID_REUSED);
                        }
                        BarMemberTxnDO ridConflict = txnMapper.selectOne(BarMemberTxnDO::getUndoRid, rid);
                        if (ridConflict != null && !txnId.equals(ridConflict.getId())) {
                            throw exception(REQUEST_ID_REUSED);
                        }
                    }
                    BarMemberTxnDO topup = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                            .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
                    if (topup == null || topup.getType() != BarMemberTxnDO.TYPE_TOPUP) {
                        throw exception(MEMBER_TOPUP_NOT_EXISTS);
                    }
                    if (Boolean.TRUE.equals(topup.getUndone()) || Integer.valueOf(2).equals(topup.getUndoStatus())) {
                        throw exception(MEMBER_TOPUP_UNDONE);
                    }
                    if (Integer.valueOf(1).equals(topup.getUndoStatus())) {
                        if (topup.getUndoRid() == null || topup.getUndoRid().isBlank()) {
                            String fixed = "undo-" + txnId;
                            txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                                    .eq(BarMemberTxnDO::getId, txnId)
                                    .eq(BarMemberTxnDO::getUndoStatus, 1)
                                    .set(BarMemberTxnDO::getUndoRid, fixed));
                            topup.setUndoRid(fixed);
                        }
                        return topup;
                    }
                    // 1.5.0 #6a（P1-6 硬锁）：先放行上面 undo_status==1 跨日续退分支，再对新发起撤充强校当营业日且未日结
                    requireTopupMutableBizDay(topup, "撤销");
                    BarMemberCardDO card = lockById(topup.getCardId());
                    couponService.freezeForUndoTopup(card.getId(), txnId);
                    if (card.getPrincipalBalance() < topup.getPrincipalDelta() || card.getGiftBalance() < topup.getGiftDelta()) {
                        throw exception(MEMBER_TOPUP_SPENT, yuan(card.getPrincipalBalance()), yuan(card.getGiftBalance()));
                    }
                    int updated;
                    try {
                        updated = txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                                .eq(BarMemberTxnDO::getId, txnId)
                                .eq(BarMemberTxnDO::getUndoStatus, 0)
                                .eq(BarMemberTxnDO::getUndone, false)
                                .set(BarMemberTxnDO::getUndoStatus, 1)
                                .set(BarMemberTxnDO::getUndoRid, candidateRid));
                    } catch (DuplicateKeyException dup) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    if (updated != 1) {
                        throw exception(PAY_CHANNEL_REFUND_BUSY);
                    }
                    int ptsBack = topup.getPointsDelta() == null ? 0 : Math.max(0, topup.getPointsDelta());
                    int curPts0 = card.getPoints() == null ? 0 : card.getPoints();
                    // Helium P0-4：严禁积分静默截断，防止拒退解冻时凭空造分
                    if (curPts0 < ptsBack) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("卡内剩余积分不足（剩 " + curPts0 + " 分，需扣回 " + ptsBack + " 分），无法撤回充值");
                    }
                    int nextTotalTopup = Math.max(0, card.getTotalTopup() - topup.getPrincipalDelta());
                    cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                            .eq(BarMemberCardDO::getId, card.getId())
                            .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - topup.getPrincipalDelta())
                            .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - topup.getGiftDelta())
                            .set(BarMemberCardDO::getTotalTopup, nextTotalTopup)
                            .set(BarMemberCardDO::getPoints, curPts0 - ptsBack));
                    topup.setUndoStatus(1);
                    topup.setUndoRid(candidateRid);
                    return topup;
                }));
                if (frozen != null && Integer.valueOf(BarMemberTxnDO.TYPE_UNDO).equals(frozen.getType())) {
                    return frozen.getId();
                }
                final String lockedRid = frozen.getUndoRid();
                // 第 2 步（事务外）：持落库唯一 lockedRid 调真实通道原路退款
                BarPayChannelHook.Ticket ticket;
                try {
                    ticket = channelService.refundChannelIntentByTxnNo(
                            frozen.getChannelTxnNo(), frozen.getPrincipalDelta(), reason, lockedRid);
                } catch (cn.iocoder.yudao.framework.common.exception.ServiceException se) {
                    if (PAY_CHANNEL_REFUND_FAILED.getCode().equals(se.getCode())) {
                        unfreezeChannelUndo(freshTx, txnId, lockedRid);
                    }
                    throw se;
                } catch (RuntimeException e) {
                    throw e;
                }
                // 第 3 步（独立提交短事务 + 死锁重试；1.5.0 Carbon P0-1/P1-1 摆正全局锁序：shift -> txn -> level -> card -> coupon）：
                // 强校验 undo_status=1 且 undo_rid=lockedRid CAS 转 2，再锁等级与卡，最后正式作废冻结券并重评等级与插 TYPE_UNDO
                try {
                    return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> freshTx.execute(st -> {
                        BarShiftLock.Held held = shiftLock.hold("撤回充值");
                        BarMemberTxnDO topup = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                                .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
                        if (topup == null) throw exception(MEMBER_TOPUP_NOT_EXISTS);
                        if (Boolean.TRUE.equals(topup.getUndone())) {
                            BarMemberTxnDO existingUndo = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                                    .eq(BarMemberTxnDO::getRefTxnId, txnId).eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_UNDO).last("LIMIT 1"));
                            if (existingUndo != null) return existingUndo.getId();
                            throw exception(MEMBER_TOPUP_UNDONE);
                        }
                        int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                                .eq(BarMemberTxnDO::getId, txnId)
                                .eq(BarMemberTxnDO::getUndoStatus, 1)
                                .eq(BarMemberTxnDO::getUndoRid, lockedRid)
                                .eq(BarMemberTxnDO::getUndone, false)
                                .set(BarMemberTxnDO::getUndone, true)
                                .set(BarMemberTxnDO::getUndoStatus, 2));
                        if (rows != 1) {
                            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
                        }
                        levelService.lockAllDeductModes();
                        BarMemberCardDO cardAfter = lockById(topup.getCardId());
                        couponService.finalizeVoidForUndoTopup(txnId);
                        levelService.reevaluateAfterUndo(cardAfter.getId(), cardAfter.getTotalTopup(), cardAfter.getTotalSpend(), cardAfter.getLevelCode());
                        String note = reason == null || reason.isBlank() ? null : reason.trim().substring(0, Math.min(64, reason.trim().length()));
                        int ptsUndo = topup.getPointsDelta() == null ? 0 : Math.max(0, topup.getPointsDelta());
                        // 1.5.0 #6a（P1-6 硬锁）：改调 20 参 insert() 完整保留 payMethodId / payMethodName / tableOrderId
                        Long undoId = insert(topup.getCardId(), BarMemberTxnDO.TYPE_UNDO, -topup.getPrincipalDelta(), -topup.getGiftDelta(), topup.getPayMethod(),
                                topup.getPayMethodId(), topup.getPayMethodName(), null, null, txnId, held.id(), held.bizDate(), note, lockedRid,
                                topup.getStaffId() != null ? topup.getStaffId() : topup.getOperatorId(), topup.getTableNo(), topup.getTableOrderId(), topup.getChannelTxnNo(),
                                SecurityFrameworkUtils.getLoginUserId(), -ptsUndo);
                        recordUndoTopupOpLog(topup, held.id(), note);
                        if (ticket != null) {
                            channelService.afterRefundRecorded(ticket, undoId);
                        }
                        return undoId;
                    }));
                } catch (RuntimeException e) {
                    channelService.refundNotRecorded(ticket, e);
                    throw e;
                }
            } finally {
                releaseUndoMutex(txnId, lockToken);
            }
        }
        TransactionTemplate realTx = new TransactionTemplate(transactionManager);
        return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> realTx.execute(st -> executeLocalUndo(txnId, reason, rid, null, null)));
    }

    private String acquireUndoMutex(Long txnId) {
        String token = java.util.UUID.randomUUID().toString();
        String key = "bar:member:undo:lock:" + txnId;
        if (stringRedisTemplate != null) {
            try {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, token, java.time.Duration.ofSeconds(60));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception e) {
                log.warn("[会员扫码储值撤回] Redis 互斥锁异常降级本机锁 txnId={}: {}", txnId, e.getMessage());
            }
        }
        return localUndoLocks.add(txnId) ? ("local:" + token) : null;
    }

    private void releaseUndoMutex(Long txnId, String token) {
        if (token == null) return;
        if (token.startsWith("local:")) {
            localUndoLocks.remove(txnId);
            return;
        }
        try {
            if (stringRedisTemplate != null) {
                stringRedisTemplate.execute(UNDO_UNLOCK_LUA, List.of("bar:member:undo:lock:" + txnId), token);
            }
        } catch (Exception ignored) {
        }
    }

    /** 通道明确返回 PAY_CHANNEL_REFUND_FAILED 时，严格按 班次→流水→卡→券 锁序 CAS 解冻并恢复余额与冻结赠券（带死锁重试） */
    private void unfreezeChannelUndo(TransactionTemplate freshTx, Long txnId, String expectedUndoRid) {
        try {
            cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                freshTx.executeWithoutResult(st -> {
                    shiftLock.hold("撤回充值解冻");
                    BarMemberTxnDO topup = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                            .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
                    if (topup == null || !Integer.valueOf(1).equals(topup.getUndoStatus())
                            || Boolean.TRUE.equals(topup.getUndone())
                            || !Objects.equals(expectedUndoRid, topup.getUndoRid())) {
                        return;
                    }
                    int rows = txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                            .eq(BarMemberTxnDO::getId, txnId)
                            .eq(BarMemberTxnDO::getUndoStatus, 1)
                            .eq(BarMemberTxnDO::getUndone, false)
                            .eq(BarMemberTxnDO::getUndoRid, expectedUndoRid)
                            .set(BarMemberTxnDO::getUndoStatus, 0)
                            .set(BarMemberTxnDO::getUndoRid, null));
                    if (rows != 1) {
                        return;
                    }
                    BarMemberCardDO card = lockById(topup.getCardId());
                    int ptsRestore = topup.getPointsDelta() == null ? 0 : Math.max(0, topup.getPointsDelta());
                    int curPtsR = card.getPoints() == null ? 0 : card.getPoints();
                    cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                            .eq(BarMemberCardDO::getId, card.getId())
                            .set(BarMemberCardDO::getPrincipalBalance, safeAddBalance(card.getPrincipalBalance(), topup.getPrincipalDelta()))
                            .set(BarMemberCardDO::getGiftBalance, safeAddBalance(card.getGiftBalance(), topup.getGiftDelta()))
                            .set(BarMemberCardDO::getTotalTopup, safeAddCapped(card.getTotalTopup(), topup.getPrincipalDelta()))
                            .set(BarMemberCardDO::getPoints, safeAddCapped(curPtsR, ptsRestore)));
                    couponService.unfreezeForUndoTopup(txnId);
                });
                return true;
            });
        } catch (Exception e) {
            log.error("[会员扫码储值撤回] 解冻预扣余额失败 txnId={} undoRid={}，请人工核查", txnId, expectedUndoRid, e);
        }
    }

    private Long executeLocalUndo(Long txnId, String reason, String rid, String channelTxnNo, BarPayChannelHook.Ticket ticket) {
        if (rid != null) {
            BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
            if (done != null) {
                if (done.getType() == BarMemberTxnDO.TYPE_UNDO && txnId != null && txnId.equals(done.getRefTxnId())) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        BarShiftLock.Held held = shiftLock.hold("撤回充值");
        BarMemberTxnDO topup = txnId == null ? null : txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
        if (topup == null || topup.getType() != BarMemberTxnDO.TYPE_TOPUP) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        // 1.5.0 Carbon P1-1：严守全局锁序 bar_shift -> bar_member_txn -> bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE)
        levelService.lockAllDeductModes();
        BarMemberCardDO card = lockById(topup.getCardId());
        if (Boolean.TRUE.equals(topup.getUndone()) || Integer.valueOf(2).equals(topup.getUndoStatus())) {
            throw exception(MEMBER_TOPUP_UNDONE);
        }
        // 1.5.0 #6a（K4 + P1-6）：离线撤充同样在行锁内强校当营业日且未日结
        requireTopupMutableBizDay(topup, "撤销");
        if (ticket == null) {
            payMethodService.requireRefundAllowedByMethod(topup.getPayMethodId(), topup.getPayMethod(), topup.getPayMethodName());
        }
        couponService.validateAndVoidForUndoTopup(card.getId(), txnId);
        if (card.getPrincipalBalance() < topup.getPrincipalDelta() || card.getGiftBalance() < topup.getGiftDelta()) {
            throw exception(MEMBER_TOPUP_SPENT, yuan(card.getPrincipalBalance()), yuan(card.getGiftBalance()));
        }
        int ptsRollback = topup.getPointsDelta() == null ? 0 : Math.max(0, topup.getPointsDelta());
        int curPts = card.getPoints() == null ? 0 : card.getPoints();
        if (curPts < ptsRollback) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("卡内剩余积分不足（剩 " + curPts + " 分，需扣回 " + ptsRollback + " 分），无法撤回充值");
        }
        int nextTopup = Math.max(0, card.getTotalTopup() - topup.getPrincipalDelta());
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - topup.getPrincipalDelta())
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - topup.getGiftDelta())
                .set(BarMemberCardDO::getTotalTopup, nextTopup)
                .set(BarMemberCardDO::getPoints, curPts - ptsRollback));
        levelService.reevaluateAfterUndo(card.getId(), nextTopup, card.getTotalSpend(), card.getLevelCode());
        txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getId, txnId)
                .set(BarMemberTxnDO::getUndone, true)
                .set(BarMemberTxnDO::getUndoStatus, 2));
        String note = reason == null || reason.isBlank() ? null : reason.trim().substring(0, Math.min(64, reason.trim().length()));
        Long undoId = insert(card.getId(), BarMemberTxnDO.TYPE_UNDO, -topup.getPrincipalDelta(), -topup.getGiftDelta(), topup.getPayMethod(),
                topup.getPayMethodId(), topup.getPayMethodName(), null, null, txnId, held.id(), held.bizDate(), note, rid,
                topup.getStaffId() != null ? topup.getStaffId() : topup.getOperatorId(), topup.getTableNo(), topup.getTableOrderId(), channelTxnNo,
                SecurityFrameworkUtils.getLoginUserId(), -ptsRollback);
        recordUndoTopupOpLog(topup, held.id(), note);
        if (ticket != null) {
            channelService.afterRefundRecorded(ticket, undoId);
        }
        return undoId;
    }

    /**
     * 1.5.0 #6b（K4 + P1-7）+ L3+ P1-3：充值单转单至本店其他在桌订单（STATUS_OPEN 或 STATUS_PAID && open_key != null）。
     * - 预查 seen 在事务外完成，写事务采用 ISOLATION_READ_COMMITTED + 复用 P1-1 单店 EOD 互斥锁 + bar_daily_close FOR SHARE 当前读，
     *   彻底消除 RR 快照与"无班日结"之间的写偏斜；
     * - 严守全仓锁序：bar_order(id ASC FOR SHARE) -> EOD Lock -> bar_shift(holdIfOpen) -> bar_member_txn(FOR UPDATE) -> bar_daily_close(FOR SHARE)，零反向锁序。
     */
    public void transferTopupTable(Long txnId, Long targetOrderId) {
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly() || (!perms.isOwner() && !perms.isCanCash())) {
            throw exception(PERM_DENIED, "充值转单");
        }
        if (txnId == null) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        if (targetOrderId == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请选择转单目标桌台");
        }
        BarMemberTxnDO seen = txnMapper.selectById(txnId);
        if (seen == null || !Integer.valueOf(BarMemberTxnDO.TYPE_TOPUP).equals(seen.getType())) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        java.util.TreeSet<Long> lockOrderIds = new java.util.TreeSet<>();
        lockOrderIds.add(targetOrderId);
        if (seen.getTableOrderId() != null) {
            lockOrderIds.add(seen.getTableOrderId());
        }
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
        rcTx().executeWithoutResult(st -> {
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> lockedOrders = orderMapper.selectList(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                            .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId, lockOrderIds)
                            .orderByAsc(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                            .last("FOR SHARE"));
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO targetOrder = lockedOrders.stream()
                    .filter(o -> targetOrderId.equals(o.getId())).findFirst().orElse(null);
            if (targetOrder == null || !isOnTableOrder(targetOrder)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("目标桌台未开台或已清台，无法转入充值单");
            }
            // P1-3 / P1-B / P1-C：在 bar_order(FOR SHARE) 之后复用当前事务单连接拿 EOD 锁（RedisLock -> GET_LOCK），
            // 并将释放绑定至 TransactionSynchronization.afterCompletion（严格在 COMMIT/ROLLBACK 之后释锁，0 双连接、0 提早释锁）
            BarDailyCloseService.EodLock eodLock = dailyCloseService.acquireEodLockForTopupMutationInTx(tenantId);
            if (eodLock == null) {
                throw exception(SHIFT_BUSY);
            }
            try {
                shiftLock.holdIfOpen();
                BarMemberTxnDO topup = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
                if (topup == null || !Integer.valueOf(BarMemberTxnDO.TYPE_TOPUP).equals(topup.getType())) {
                    throw exception(MEMBER_TOPUP_NOT_EXISTS);
                }
                if (Boolean.TRUE.equals(topup.getUndone()) || Integer.valueOf(1).equals(topup.getUndoStatus())
                        || Integer.valueOf(2).equals(topup.getUndoStatus())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("已撤销或退款中的充值单不可转单");
                }
                requireTopupMutableBizDay(topup, "转单");
                if (targetOrder.getId().equals(topup.getTableOrderId()) && Objects.equals(targetOrder.getTableNo(), topup.getTableNo())) {
                    return;
                }
                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO oldOrder = topup.getTableOrderId() == null ? null
                        : lockedOrders.stream().filter(o -> topup.getTableOrderId().equals(o.getId())).findFirst()
                                .orElseGet(() -> orderMapper.selectById(topup.getTableOrderId()));
                String oldTbl = formatOrderTableLabel(oldOrder, topup.getTableNo());
                String newTbl = formatOrderTableLabel(targetOrder, targetOrder.getTableNo());
                txnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                        .eq(BarMemberTxnDO::getId, txnId)
                        .set(BarMemberTxnDO::getTableOrderId, targetOrder.getId())
                        .set(BarMemberTxnDO::getTableNo, targetOrder.getTableNo()));
                opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_OPEN, txnId,
                        "充值单#" + String.format("%05d", txnId % 100000) + "转单：" + oldTbl + " → " + newTbl
                                + "（¥" + yuan(topup.getPrincipalDelta() == null ? 0 : topup.getPrincipalDelta()) + "）");
            } finally {
                dailyCloseService.releaseEodLock(eodLock);
            }
        });
    }

    /**
     * 1.5.0 #6c/#6d（K4）+ L3+ P1-3：修改充值单下单人（operatorId）和/或业绩归属（staffId）。
     * - 改下单人需 owner || canAdmin || canCash；
     * - 改业绩归属需 owner || canAdmin（防普通收银私自抢单）；
     * - P1-3：事务外先获取单店 EOD 互斥锁（不碰 bar_order，严守 EOD Lock -> bar_shift -> bar_member_txn -> bar_daily_close），
     *   事务采用 ISOLATION_READ_COMMITTED + bar_daily_close FOR SHARE 当前读，彻底杜绝与无班日结的 RR 写偏斜；
     * - 仅允许当营业日未日结、未撤销未退款中的充值单；目标须为本店在职员工或店主；记 bar_staff_op_log。
     */
    public void updateTopupStaff(Long txnId, Long operatorId, Long staffId) {
        if (txnId == null) {
            throw exception(MEMBER_TOPUP_NOT_EXISTS);
        }
        if (operatorId == null && staffId == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请指定要修改的下单人或业绩归属");
        }
        BarPermService.Perms perms = permService.current();
        if (perms == null || perms.isReadOnly()) {
            throw exception(PERM_DENIED, "修改充值单人员");
        }
        if (operatorId != null && !perms.isOwner() && !perms.isCanAdmin() && !perms.isCanCash()) {
            throw exception(PERM_DENIED, "修改充值下单人");
        }
        if (staffId != null && !perms.isOwner() && !perms.isCanAdmin()) {
            throw exception(PERM_DENIED, "修改充值业绩归属");
        }
        if (operatorId != null) {
            requireActiveTenantUser(operatorId);
        }
        if (staffId != null) {
            requireActiveTenantUser(staffId);
        }
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
        dailyCloseService.executeInRcTxWithShiftOpenEodLock(tenantId, rcTx(), st -> {
            shiftLock.holdIfOpen();
            BarMemberTxnDO topup = txnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .eq(BarMemberTxnDO::getId, txnId).last("FOR UPDATE"));
            if (topup == null || !Integer.valueOf(BarMemberTxnDO.TYPE_TOPUP).equals(topup.getType())) {
                throw exception(MEMBER_TOPUP_NOT_EXISTS);
            }
            if (Boolean.TRUE.equals(topup.getUndone()) || Integer.valueOf(1).equals(topup.getUndoStatus())
                    || Integer.valueOf(2).equals(topup.getUndoStatus())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("已撤销或退款中的充值单不可修改人员");
            }
            requireTopupMutableBizDay(topup, "修改人员");
            LambdaUpdateWrapper<BarMemberTxnDO> uw = new LambdaUpdateWrapper<BarMemberTxnDO>()
                    .eq(BarMemberTxnDO::getId, txnId);
            List<String> changes = new ArrayList<>();
            if (operatorId != null && !Objects.equals(topup.getOperatorId(), operatorId)) {
                String oldOp = topup.getOperatorId() == null ? "未指定" : staffNameService.getNickname(topup.getOperatorId());
                String newOp = staffNameService.getNickname(operatorId);
                uw.set(BarMemberTxnDO::getOperatorId, operatorId);
                // 1.5.0 Helium P1-1 + Carbon P2-1：若原充值单 staff_id 为 NULL 且本次仅改下单人，同步将原 operatorId 锚定写入 staff_id，彻底杜绝借改下单人越权抢占业绩归属
                if (staffId == null && topup.getStaffId() == null && topup.getOperatorId() != null) {
                    uw.set(BarMemberTxnDO::getStaffId, topup.getOperatorId());
                }
                changes.add("下单人 " + oldOp + " → " + newOp);
            }
            if (staffId != null && !Objects.equals(topup.getStaffId(), staffId)) {
                String oldSt = topup.getStaffId() == null ? "未指定" : staffNameService.getNickname(topup.getStaffId());
                String newSt = staffNameService.getNickname(staffId);
                uw.set(BarMemberTxnDO::getStaffId, staffId);
                changes.add("业绩归属 " + oldSt + " → " + newSt);
            }
            if (changes.isEmpty()) {
                return null;
            }
            txnMapper.update(null, uw);
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_OPEN, txnId,
                    "改充值单#" + String.format("%05d", txnId % 100000) + "（" + (topup.getTableNo() == null ? "散充" : topup.getTableNo())
                            + "）：" + String.join("，", changes));
            return null;
        });
    }

    private void requireTopupMutableBizDay(BarMemberTxnDO topup, String actionLabel) {
        LocalDate today = bizDayService.todayCurrentRead();
        if (topup.getBizDate() == null || !topup.getBizDate().equals(today)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("仅支持" + actionLabel + "当前营业日内的充值单");
        }
        cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO closed = dailyCloseMapper.selectOne(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO>()
                        .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getId)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarDailyCloseDO::getBizDate, topup.getBizDate())
                        .last("LIMIT 1 FOR SHARE"));
        if (closed != null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该营业日已日结，不可" + actionLabel + "充值单");
        }
    }

    private void recordUndoTopupOpLog(BarMemberTxnDO topup, Long undoShiftId, String note) {
        boolean crossShift = topup.getShiftId() != null && undoShiftId != null && !topup.getShiftId().equals(undoShiftId);
        String crossNote = crossShift ? "（跨班撤销：原班#" + topup.getShiftId() + "→当班#" + undoShiftId + "）" : "";
        String tbl = (topup.getTableNo() == null || topup.getTableNo().isBlank()) ? "散充" : topup.getTableNo();
        String rsn = (note == null || note.isBlank()) ? "" : "，原因：" + note;
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_REFUND, topup.getId(),
                "撤销充值单#" + String.format("%05d", topup.getId() % 100000) + "（" + tbl
                        + "，本金¥" + yuan(topup.getPrincipalDelta() == null ? 0 : topup.getPrincipalDelta())
                        + "）" + crossNote + rsn);
    }

    private void requireActiveTenantUser(Long userId) {
        cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO targetUser = staffService.getTenantUser(userId);
        if (targetUser == null || !cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(targetUser.getStatus())) {
            throw exception(ORDER_STAFF_INVALID);
        }
    }

    private static boolean isOnTableOrder(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o) {
        if (o == null || o.isQuickOrder() || o.getOpenKey() == null) {
            return false;
        }
        return Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_OPEN).equals(o.getStatus())
                || Integer.valueOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_PAID).equals(o.getStatus());
    }

    private cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO lockOnTableOrderForShare(Long orderId) {
        cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = orderMapper.selectOne(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId, orderId)
                        .last("FOR SHARE"));
        if (!isOnTableOrder(ord)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选桌台未开台或已清台，无法关联充值单");
        }
        return ord;
    }

    private cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO readOnTableOrder(Long orderId) {
        cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = orderMapper.selectById(orderId);
        if (!isOnTableOrder(ord)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选桌台未开台或已清台，无法关联充值单");
        }
        return ord;
    }

    private cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO resolveOnTableOrderByLabelForShare(String label) {
        return resolveOnTableOrderByLabel(label, true);
    }

    private cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO resolveOnTableOrderByLabelReadOnly(String label) {
        return resolveOnTableOrderByLabel(label, false);
    }

    private cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO resolveOnTableOrderByLabel(String label, boolean forShare) {
        if (label == null || label.isBlank()) {
            return null;
        }
        String raw = label.trim();
        String baseNo = raw;
        int subNo = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.+)-拼(\\d+)$").matcher(raw);
        if (m.matches()) {
            baseNo = m.group(1);
            subNo = Integer.parseInt(m.group(2));
        }
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> q =
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getTableNo, baseNo)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getSubNo, subNo)
                        .isNotNull(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getOpenKey)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getStatus,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_OPEN,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO.STATUS_PAID)
                        .orderByDesc(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                        .last(forShare ? "LIMIT 1 FOR SHARE" : "LIMIT 1");
        cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO hit = orderMapper.selectOne(q);
        return isOnTableOrder(hit) ? hit : null;
    }

    // ========== 核心那边调过来的（BarMemberHook） ==========

    @Override
    public CardBalance lockCardBalance(Long cardId) {
        // 1.5.0 #3（K3 锁序）：严守 bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE)
        Map<String, Integer> modes = levelService.lockAllDeductModes();
        BarMemberCardDO card = lockById(cardId);
        int deductMode = BarMemberLevelService.resolveDeductMode(card.getLevelCode(), modes);
        return new CardBalance(card.getId(), card.getStatus(), card.getPrincipalBalance(), card.getGiftBalance(), deductMode);
    }

    @Override
    public CardBalance readCardBalance(Long cardId) {
        BarMemberCardDO card = cardId == null ? null : cardMapper.selectById(cardId);
        if (card == null) {
            throw exception(MEMBER_CARD_NOT_EXISTS);
        }
        Map<String, Integer> modes = levelService.readAllDeductModes();
        int deductMode = BarMemberLevelService.resolveDeductMode(card.getLevelCode(), modes);
        return new CardBalance(card.getId(), card.getStatus(), card.getPrincipalBalance(), card.getGiftBalance(), deductMode);
    }

    @Override
    public void deductSplit(Long cardId, int fromPrincipal, int fromGift, BarPaymentDO payment, Long shiftId, LocalDate bizDate) {
        BarMemberCardDO card = lockById(cardId);
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        int amount = Math.addExact(fromPrincipal, fromGift);
        long have = (long) card.getPrincipalBalance() + (long) card.getGiftBalance();
        if (fromPrincipal < 0 || fromGift < 0 || amount <= 0 || have < (long) amount
                || card.getPrincipalBalance() < fromPrincipal || card.getGiftBalance() < fromGift) {
            throw exception(MEMBER_BALANCE_LOW, yuan(have));
        }
        int nextTotalSpend = safeAddCapped(card.getTotalSpend(), amount);
        int rows = cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, cardId)
                .ge(BarMemberCardDO::getPrincipalBalance, fromPrincipal)
                .ge(BarMemberCardDO::getGiftBalance, fromGift)
                .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - fromPrincipal)
                .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - fromGift)
                .set(BarMemberCardDO::getTotalSpend, nextTotalSpend));
        if (rows != 1) {
            throw exception(MEMBER_BALANCE_LOW, yuan(have));
        }
        String spendTableNo = null;
        if (payment != null && payment.getOrderId() != null) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = orderMapper.selectById(payment.getOrderId());
            if (ord != null && ord.getTableNo() != null && !ord.getTableNo().isBlank()) {
                spendTableNo = ord.getTableNo().trim();
            }
        }
        insert(cardId, BarMemberTxnDO.TYPE_SPEND, -fromPrincipal, -fromGift, null, payment.getOrderId(), payment.getId(), null, shiftId, bizDate, null, null,
                null, spendTableNo);
        levelService.evaluateAutoUpgrade(cardId, card.getTotalTopup(), nextTotalSpend, card.getLevelCode());
        smsDispatchService.dispatch(BarSmsDispatchService.TYPE_MEMBER_SPEND, card.getPhone(),
                "您的会员卡消费 ¥" + yuan(amount) + "，剩余总余额 ¥" + yuan(Math.max(0L, have - amount)) + "。",
                payment.getId());
    }

    /** 1.0.13 #4：按订单 ID 批量反查桌台号，补齐历史会员消费/退款流水中的消费桌台号 */
    public Map<Long, String> tableNosByOrderIds(java.util.Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        java.util.Set<Long> clean = orderIds.stream().filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new java.util.HashMap<>(clean.size() * 2);
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o : orderMapper.selectBatchIds(clean)) {
            if (o != null && o.getId() != null && o.getTableNo() != null && !o.getTableNo().isBlank()) {
                map.put(o.getId(), o.getTableNo().trim());
            }
        }
        return map;
    }

    // ========== 1.0.6 #9 会员等级/价格类型/停启用/手工积分调整 ==========

    @Transactional(rollbackFor = Exception.class)
    public void updateCardProfile(Long cardId, String levelCode, Integer priceType, Integer discountRate, Integer status) {
        updateCardProfile(cardId, null, null, levelCode, priceType, discountRate, status);
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateCardProfile(Long cardId, String name, String phone, String levelCode, Integer priceType, Integer discountRate, Integer status) {
        String normLc = null;
        BarMemberLevelService.LevelItem lockedLv = null;
        if (levelCode != null && !levelCode.isBlank()) {
            normLc = levelCode.trim().toUpperCase(java.util.Locale.ROOT);
            if (!normLc.matches("^V[0-9]$")) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("等级编码只能为 V0 到 V9");
            }
            // 1.0.10-rc2 P1-6：与 deleteLevel/save 保持统一锁序（level -> card），并对非 V0 等级强校存在性防并发悬空等级
            lockedLv = levelService.lockAndFindByCode(normLc);
            if (!"V0".equals(normLc) && lockedLv == null) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("等级 " + normLc + " 不存在或已被删除");
            }
        }
        BarMemberCardDO card = lockById(cardId);
        LambdaUpdateWrapper<BarMemberCardDO> uw = new LambdaUpdateWrapper<BarMemberCardDO>().eq(BarMemberCardDO::getId, card.getId());
        boolean dirty = false;
        if (name != null) {
            String nm = name.trim();
            if (nm.isEmpty()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("会员姓名不能为空");
            }
            if (nm.length() > 32) {
                throw exception(MEMBER_NAME_TOO_LONG);
            }
            uw.set(BarMemberCardDO::getName, nm);
            dirty = true;
        }
        String newPhoneMigrated = null;
        String oldPhone = card.getPhone();
        if (phone != null && !phone.isBlank()) {
            // 1.0.11 #7 & 1.4.0 #18（Carbon P0-1）：仅店主/会员管理权（member_card）可改手机号，全店唯一，同事务迁移未核销礼券 phone
            if (!permService.canModule("member_card")) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("仅店主或管理员可修改会员手机号");
            }
            String ph = phone.trim();
            if (!ph.matches("^1\\d{10}$")) {
                throw exception(MEMBER_PHONE_INVALID);
            }
            if (!ph.equals(oldPhone)) {
                BarMemberCardDO dup = cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getPhone, ph).last("FOR UPDATE"));
                if (dup != null && !dup.getId().equals(card.getId())) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该手机号已被其他会员使用，无法修改");
                }
                uw.set(BarMemberCardDO::getPhone, ph);
                uw.set(BarMemberCardDO::getPhoneTail, ph.substring(7));
                newPhoneMigrated = ph;
                dirty = true;
            }
        }
        if (normLc != null) {
            uw.set(BarMemberCardDO::getLevelCode, normLc);
            dirty = true;
            if (lockedLv != null) {
                if (priceType == null) {
                    uw.set(BarMemberCardDO::getPriceType, lockedLv.priceType());
                }
                if (discountRate == null) {
                    int lvRate = lockedLv.discountMode() == cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO.DISCOUNT_MODE_PROMO ? 100 : lockedLv.discountRate();
                    uw.set(BarMemberCardDO::getDiscountRate, lvRate);
                }
            }
        }
        if (priceType != null) {
            uw.set(BarMemberCardDO::getPriceType, priceType == 1 ? 1 : 0);
            dirty = true;
        }
        if (discountRate != null) {
            if (discountRate < 10 || discountRate > 100) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("折扣须填 10~100（如 8.5 折请填 85）");
            }
            uw.set(BarMemberCardDO::getDiscountRate, discountRate);
            dirty = true;
        }
        if (status != null) {
            uw.set(BarMemberCardDO::getStatus, status == BarMemberCardDO.STATUS_OFF ? BarMemberCardDO.STATUS_OFF : BarMemberCardDO.STATUS_ON);
            dirty = true;
        }
        if (dirty) {
            try {
                cardMapper.update(null, uw);
            } catch (DuplicateKeyException e) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该手机号已被其他会员使用，无法修改");
            }
            if (newPhoneMigrated != null) {
                couponService.migrateUnusedPhoneInTx(card.getId(), oldPhone, newPhoneMigrated);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public int adjustPoints(Long cardId, int delta, String reason) {
        if (delta == 0 || Math.abs(delta) > 1_000_000) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("积分变动不能为 0 且单次不超过 100 万");
        }
        BarShiftLock.Held held = shiftLock.holdIfOpen();
        BarMemberCardDO card = lockById(cardId);
        int cur = card.getPoints() == null ? 0 : card.getPoints();
        int next = Math.addExact(cur, delta);
        if (next < 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("积分不足，当前仅剩 " + cur + " 分");
        }
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPoints, next));
        String note = reason == null || reason.isBlank() ? (delta > 0 ? "手工加积分" : "手工扣积分") : reason.trim().substring(0, Math.min(64, reason.trim().length()));
        LocalDate bd = held != null ? held.bizDate() : bizDayService.today();
        insert(card.getId(), BarMemberTxnDO.TYPE_POINTS_ADJUST, 0, 0, null, null, null, null,
                held == null ? null : held.id(), bd, note, null, SecurityFrameworkUtils.getLoginUserId(), null, null,
                SecurityFrameworkUtils.getLoginUserId(), delta);
        return next;
    }

    /** 1.0.9 #22 / 1.0.10 昨日-24：新增会员卡（0 余额开卡，可选等级/卡号；选非 V0 等级强制要求管理员/店主权限防 0 元薅高折） */
    public Long createCard(String phone, String name, String levelCode, Integer priceType, Integer discountRate) {
        return createCard(phone, name, levelCode, priceType, discountRate, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createCard(String phone, String name, String levelCode, Integer priceType, Integer discountRate, String cardNo) {
        String ph = phone == null ? "" : phone.trim();
        if (!ph.matches("^1\\d{10}$")) {
            throw exception(MEMBER_PHONE_INVALID);
        }
        String nm = name == null ? "" : name.trim();
        if (nm.length() > 32) {
            throw exception(MEMBER_NAME_TOO_LONG);
        }
        if (nm.isEmpty()) {
            nm = "尾号" + ph.substring(7);
        }
        String cleanCardNo = cardNo == null || cardNo.isBlank() ? null : cardNo.trim();
        if (cleanCardNo != null && cleanCardNo.length() > 32) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("会员卡号最多 32 个字符");
        }
        if (cardMapper.selectOne(BarMemberCardDO::getPhone, ph) != null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该手机号已是会员，无需重复新增");
        }
        if (cleanCardNo != null && cardMapper.selectOne(BarMemberCardDO::getCardNo, cleanCardNo) != null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该会员卡号已被使用，请更换");
        }
        String lc = (levelCode == null || levelCode.isBlank()) ? "V0" : levelCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!lc.matches("^V[0-9]$")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("等级编码只能为 V0 到 V9");
        }
        // 高危内控防 0 元开顶级折扣卡：非 V0 等级或自定义价/折扣仅管理员/店主（member_card）可办
        if ((!"V0".equals(lc) || priceType != null || discountRate != null) && !permService.canModule("member_card")) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("仅管理员/店主可直接办理高阶等级或定制折扣卡，普通收银仅可办 V0 卡");
        }
        // 1.0.10-rc2 P1-6：当前读复核非 V0 等级存在性，防并发删级造成悬空等级
        BarMemberLevelService.LevelItem lv = levelService.lockAndFindByCode(lc);
        if (!"V0".equals(lc) && lv == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("等级 " + lc + " 不存在或已被删除");
        }
        int pt = priceType != null ? (priceType == 1 ? 1 : 0) : (lv != null ? lv.priceType() : 0);
        int lvDefaultRate = (lv != null && lv.discountMode() != cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO.DISCOUNT_MODE_PROMO) ? lv.discountRate() : 100;
        int dr = discountRate != null ? discountRate : lvDefaultRate;
        if (dr < 10 || dr > 100) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("折扣须填 10~100（如 8.5 折请填 85）");
        }
        BarMemberCardDO fresh = new BarMemberCardDO();
        fresh.setPhone(ph);
        fresh.setPhoneTail(ph.substring(7));
        fresh.setCardNo(cleanCardNo);
        fresh.setName(nm);
        fresh.setPrincipalBalance(0);
        fresh.setGiftBalance(0);
        fresh.setTotalTopup(0);
        fresh.setTotalSpend(0);
        fresh.setPoints(0);
        fresh.setLevelCode(lc);
        fresh.setPriceType(pt);
        fresh.setDiscountRate(dr);
        fresh.setStatus(BarMemberCardDO.STATUS_ON);
        try {
            cardMapper.insert(fresh);
        } catch (DuplicateKeyException e) {
            String msg = (e.getMessage() != null ? e.getMessage() : "")
                    + (e.getCause() != null && e.getCause().getMessage() != null ? e.getCause().getMessage() : "");
            if (cleanCardNo != null && (msg.contains("card_no")
                    || cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>().eq(BarMemberCardDO::getCardNo, cleanCardNo).last("FOR UPDATE")) != null)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该会员卡号已被使用，请更换");
            }
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("该手机号已是会员，无需重复新增");
        }
        return fresh.getId();
    }

    /** 1.0.10 今日-10 & 1.4.0 #9 & 1.5.0 #5：会员交易记录全维查询（限 31 天时间窗防拖库 + 0 N+1 + 非店主手机号脱敏 + 职位金额隐私遮罩 + 交易后余额快照与 undoStatus + 按品刷卡商品集合） */
    public record MemberTxnQueryRow(
            Long id,
            Long cardId,
            String customerName,
            String phoneDisplay,
            String cardNo,
            Integer type,
            Integer principalDelta,
            Integer giftDelta,
            Integer pointsDelta,
            Integer payMethod,
            Long payMethodId,
            String payMethodName,
            Long orderId,
            String tableNo,
            Long marketingStaffId,
            String marketingName,
            String waiterName,
            String itemsSummary,
            List<Long> paidItemIds,
            Boolean undone,
            Integer undoStatus,
            Integer afterPrincipal,
            Integer afterGift,
            Long afterBalance,
            Integer afterPoints,
            Boolean amountMasked,
            Boolean balanceMasked,
            LocalDateTime operatedAt,
            String bizDate,
            String note
    ) {}

    /** 1.5.0 #5 & Carbon P1-4：有效消费数量 = max(0, quantity - voidQuantity - min(giftQuantity, left))；严格仅保留 KIND_NORMAL，彻底剔除团购套餐(KIND_SET)、套餐子杯(KIND_IN_SET)、开台例送、邻桌赠酒、会员商品券与全退/纯赠行 */
    private static int chargedQtyOf(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO it) {
        if (it == null) {
            return 0;
        }
        if (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.kindOf(it.getKind())
                != cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.KIND_NORMAL) {
            return 0;
        }
        if (Boolean.TRUE.equals(it.getOpenGift())) {
            return 0;
        }
        if (it.getCrossFrom() != null && !it.getCrossFrom().isBlank()) {
            return 0;
        }
        int qty = it.getQuantity() == null ? 0 : it.getQuantity();
        int voidQty = it.getVoidQuantity() == null ? 0 : it.getVoidQuantity();
        int left = Math.max(0, qty - voidQty);
        if (left <= 0) {
            return 0;
        }
        int giftQty = Math.min(it.getGiftQuantity() == null ? 0 : it.getGiftQuantity(), left);
        return Math.max(0, left - giftQty);
    }

    public List<MemberTxnQueryRow> queryTxns(LocalDate startDate, LocalDate endDate, String customerName, String phone,
                                             String tableNo, Long staffId, String waiterName, String productName, boolean isOwner) {
        return queryTxns(startDate, endDate, customerName, phone, tableNo, staffId, waiterName, productName,
                null, (Long) null, (Long) null, isOwner, false, false);
    }

    public List<MemberTxnQueryRow> queryTxns(LocalDate startDate, LocalDate endDate, String customerName, String phone,
                                             String tableNo, Long staffId, String waiterName, String productName,
                                             String txnType, Integer minAmountFen, Integer maxAmountFen, boolean isOwner) {
        return queryTxns(startDate, endDate, customerName, phone, tableNo, staffId, waiterName, productName,
                txnType,
                minAmountFen == null ? null : minAmountFen.longValue(),
                maxAmountFen == null ? null : maxAmountFen.longValue(),
                isOwner, false, false);
    }

    private static boolean isTopupMaskType(int tp) {
        return tp == BarMemberTxnDO.TYPE_TOPUP
                || tp == BarMemberTxnDO.TYPE_UNDO
                || tp == BarMemberTxnDO.TYPE_MIGRATION_INIT;
    }

    private static boolean isOrderMaskType(int tp) {
        return tp == BarMemberTxnDO.TYPE_SPEND
                || tp == BarMemberTxnDO.TYPE_BACK;
    }

    public List<MemberTxnQueryRow> queryTxns(LocalDate startDate, LocalDate endDate, String customerName, String phone,
                                             String tableNo, Long staffId, String waiterName, String productName,
                                             String txnType, Long minAmountFen, Long maxAmountFen,
                                             boolean isOwner, boolean hideTopup, boolean hideOrder) {
        LocalDate today = bizDayService.today();
        LocalDate from = startDate != null ? startDate : today.minusDays(6);
        LocalDate to = endDate != null ? endDate : today;
        if (to.isBefore(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to) > 31) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("交易记录查询时间跨度最多 31 天");
        }
        String normType = (txnType == null || txnType.isBlank()) ? "all" : txnType.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"all".equals(normType) && !"topup".equals(normType) && !"spend".equals(normType) && !"revoke".equals(normType)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("交易类型仅支持 all、topup、spend 或 revoke");
        }
        if ((minAmountFen != null && minAmountFen < 0L) || (maxAmountFen != null && maxAmountFen < 0L)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("金额筛选区间不能为负数");
        }
        final long MAX_QUERY_AMOUNT_FEN = 100_000_000_00L; // 单笔上限 10 亿元，防整型溢出与恶意超大值
        if ((minAmountFen != null && minAmountFen > MAX_QUERY_AMOUNT_FEN)
                || (maxAmountFen != null && maxAmountFen > MAX_QUERY_AMOUNT_FEN)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("金额筛选上限不能超过 10 亿元");
        }
        if (minAmountFen != null && maxAmountFen != null && minAmountFen > maxAmountFen) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("最小金额不能大于最大金额");
        }
        // Carbon L3 P1-1：职位开启金额隐藏时严禁通过 minAmountFen/maxAmountFen 做二分侧信道反推受遮罩交易金额
        boolean effHideTopup = !isOwner && hideTopup;
        boolean effHideOrder = !isOwner && hideOrder;
        boolean hideBalance = effHideTopup || effHideOrder;
        boolean hasAmtFilter = minAmountFen != null || maxAmountFen != null;
        if (hasAmtFilter) {
            if ((effHideTopup && effHideOrder)
                    || ("topup".equals(normType) && effHideTopup)
                    || ("spend".equals(normType) && effHideOrder)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception(
                        cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED, "当前职位已隐藏金额，不可按金额区间筛选");
            }
        }
        String cnKw = customerName == null ? "" : customerName.trim().toLowerCase(java.util.Locale.ROOT);
        String phKw = phone == null ? "" : phone.replaceAll("\\D", "").trim();
        String tbKw = tableNo == null ? "" : tableNo.trim();
        String waiterKw = waiterName == null ? "" : waiterName.trim().toLowerCase(java.util.Locale.ROOT);
        String prodKw = productName == null ? "" : productName.trim().toLowerCase(java.util.Locale.ROOT);

        // Helium P1-7 & Carbon P2-1：将会员名/手机号、酒水商品名、桌台号、营销员过滤下推至 DB 层，避免高活跃店先 LIMIT 2000 漏查
        Set<Long> preCardIds = null;
        if (!cnKw.isEmpty() || !phKw.isEmpty()) {
            List<BarMemberCardDO> candCards = cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                    .likeIfPresent(BarMemberCardDO::getName, cnKw.isEmpty() ? null : customerName.trim()));
            preCardIds = new java.util.HashSet<>();
            for (BarMemberCardDO c : candCards) {
                if (!cnKw.isEmpty() && (c.getName() == null || !c.getName().toLowerCase(java.util.Locale.ROOT).contains(cnKw))) continue;
                if (!phKw.isEmpty()) {
                    boolean matchFull = isOwner && c.getPhone() != null && c.getPhone().contains(phKw);
                    boolean matchTail = c.getPhoneTail() != null && c.getPhoneTail().contains(phKw);
                    boolean matchExact = c.getPhone() != null && c.getPhone().equals(phKw);
                    if (!matchFull && !matchTail && !matchExact) continue;
                }
                preCardIds.add(c.getId());
            }
            if (preCardIds.isEmpty()) {
                return List.of();
            }
        }
        Set<Long> preProdOrderIds = null;
        if (!prodKw.isEmpty()) {
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> prodHits = orderItemMapper.selectList(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO>()
                            .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getOrderId)
                            .like(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getProductName, productName.trim()));
            preProdOrderIds = new java.util.HashSet<>();
            for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO it : prodHits) {
                if (it.getOrderId() != null) preProdOrderIds.add(it.getOrderId());
            }
            if (preProdOrderIds.isEmpty()) {
                return List.of();
            }
        }
        Set<Long> preTableOrderIds = null;
        if (!tbKw.isEmpty()) {
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> tbOrders = orderMapper.selectList(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                            .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getTableNo, tbKw));
            preTableOrderIds = new java.util.HashSet<>();
            for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o : tbOrders) {
                if (o.getId() != null) preTableOrderIds.add(o.getId());
            }
        }
        Set<Long> preStaffOrderIds = null;
        if (staffId != null) {
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> stOrders = orderMapper.selectList(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO>()
                            .select(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getId)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO::getStaffId, staffId));
            preStaffOrderIds = new java.util.HashSet<>();
            for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o : stOrders) {
                if (o.getId() != null) preStaffOrderIds.add(o.getId());
            }
        }
        // 1.0.10-rc2 P1-5 & 1.4.0 #9：将 txnType 与 |principalDelta + giftDelta| 金额区间同步下推 DB 层防高活跃店 LIMIT 截断
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BarMemberTxnDO> txnQ = new LambdaQueryWrapperX<BarMemberTxnDO>()
                .ge(BarMemberTxnDO::getBizDate, from)
                .le(BarMemberTxnDO::getBizDate, to);
        if (preCardIds != null) {
            txnQ.in(BarMemberTxnDO::getCardId, preCardIds);
        }
        if ("topup".equals(normType)) {
            txnQ.eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP);
        } else if ("spend".equals(normType)) {
            txnQ.eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND);
        } else if ("revoke".equals(normType)) {
            txnQ.and(w -> w.in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_BACK, BarMemberTxnDO.TYPE_UNDO)
                    .or(w2 -> w2.eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP).eq(BarMemberTxnDO::getUndoStatus, 1)));
        }
        if (hasAmtFilter) {
            if (effHideTopup) {
                txnQ.notIn(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP, BarMemberTxnDO.TYPE_UNDO, BarMemberTxnDO.TYPE_MIGRATION_INIT);
            }
            if (effHideOrder) {
                txnQ.notIn(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK);
            }
        }
        if (minAmountFen != null) {
            txnQ.apply("ABS(CAST(COALESCE(principal_delta, 0) AS SIGNED) + CAST(COALESCE(gift_delta, 0) AS SIGNED)) >= {0}", minAmountFen);
        }
        if (maxAmountFen != null) {
            txnQ.apply("ABS(CAST(COALESCE(principal_delta, 0) AS SIGNED) + CAST(COALESCE(gift_delta, 0) AS SIGNED)) <= {0}", maxAmountFen);
        }
        if (preProdOrderIds != null) {
            // 1.5.0 #5：按商品名筛选仅匹配消费扣卡记录（TYPE_SPEND），并将在内存按 chargedQty > 0 与 payment.markItems 精确复核
            txnQ.eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND);
            if (preProdOrderIds.size() <= 2000) {
                txnQ.in(BarMemberTxnDO::getOrderId, preProdOrderIds);
            } else {
                txnQ.isNotNull(BarMemberTxnDO::getOrderId);
            }
        }
        if (preTableOrderIds != null && preTableOrderIds.size() <= 2000) {
            final Set<Long> tbOids = preTableOrderIds;
            txnQ.and(w -> {
                w.eq(BarMemberTxnDO::getTableNo, tbKw);
                if (!tbOids.isEmpty()) {
                    w.or().in(BarMemberTxnDO::getOrderId, tbOids);
                }
            });
        }
        if (preStaffOrderIds != null && preStaffOrderIds.size() <= 2000) {
            final Set<Long> stOids = preStaffOrderIds;
            txnQ.and(w -> {
                w.eq(BarMemberTxnDO::getStaffId, staffId);
                if (!stOids.isEmpty()) {
                    w.or(w2 -> w2.isNull(BarMemberTxnDO::getStaffId).in(BarMemberTxnDO::getOrderId, stOids));
                }
            });
        }
        List<BarMemberTxnDO> txns = txnMapper.selectList(txnQ
                .orderByDesc(BarMemberTxnDO::getOperatedAt)
                .orderByDesc(BarMemberTxnDO::getId)
                .last("LIMIT 2000"));
        if (txns.isEmpty()) {
            return List.of();
        }

        Set<Long> cardIds = new java.util.HashSet<>();
        Set<Long> orderIds = new java.util.HashSet<>();
        Set<Long> itemQueryOrderIds = new java.util.HashSet<>();
        Set<Long> txnPaymentIds = new java.util.HashSet<>();
        Set<Long> userIds = new java.util.HashSet<>();
        for (BarMemberTxnDO tx : txns) {
            if (tx.getCardId() != null) cardIds.add(tx.getCardId());
            boolean isSpendOrBack = Integer.valueOf(BarMemberTxnDO.TYPE_SPEND).equals(tx.getType())
                    || Integer.valueOf(BarMemberTxnDO.TYPE_BACK).equals(tx.getType());
            if (tx.getOrderId() != null) {
                orderIds.add(tx.getOrderId());
                if (isSpendOrBack) {
                    itemQueryOrderIds.add(tx.getOrderId());
                }
            }
            if (isSpendOrBack && tx.getPaymentId() != null) {
                txnPaymentIds.add(tx.getPaymentId());
            }
            if (tx.getStaffId() != null) userIds.add(tx.getStaffId());
            if (tx.getOperatorId() != null) userIds.add(tx.getOperatorId());
        }
        Map<Long, BarMemberCardDO> cardMap = new HashMap<>();
        if (!cardIds.isEmpty()) {
            List<Long> cList = new ArrayList<>(cardIds);
            for (int i = 0; i < cList.size(); i += 500) {
                for (BarMemberCardDO c : cardMapper.selectBatchIds(cList.subList(i, Math.min(cList.size(), i + 500)))) {
                    if (c != null && c.getId() != null) cardMap.put(c.getId(), c);
                }
            }
        }
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO> orderMap = new HashMap<>();
        if (!orderIds.isEmpty()) {
            List<Long> oList = new ArrayList<>(orderIds);
            for (int i = 0; i < oList.size(); i += 500) {
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o : orderMapper.selectBatchIds(oList.subList(i, Math.min(oList.size(), i + 500)))) {
                    if (o != null && o.getId() != null) orderMap.put(o.getId(), o);
                }
            }
        }
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO o : orderMap.values()) {
            if (o.getStaffId() != null) userIds.add(o.getStaffId());
            if (o.getOpenedBy() != null) userIds.add(o.getOpenedBy());
        }
        // 1.5.0 #5 & Carbon P1-4：批量拉取消费/退回卡关联支付的 markItems + 同单其他净额>0按品收款的 markItems（0 N+1）
        Map<Long, List<Long>> markItemIdsByPayment = new HashMap<>();
        if (!txnPaymentIds.isEmpty()) {
            List<Long> pList = new ArrayList<>(txnPaymentIds);
            for (int i = 0; i < pList.size(); i += 500) {
                List<Long> chunk = pList.subList(i, Math.min(pList.size(), i + 500));
                for (BarPaymentDO p : paymentMapper.selectBatchIds(chunk)) {
                    if (p != null && p.getId() != null && p.getMarkItems() != null && !p.getMarkItems().isBlank()) {
                        List<Long> parsed = BarPayService.parseMarkItemIdList(p.getMarkItems());
                        if (!parsed.isEmpty()) {
                            markItemIdsByPayment.put(p.getId(), parsed);
                        }
                    }
                }
            }
        }
        Map<Long, Set<Long>> activeMarkedItemsByOrder = new HashMap<>();
        if (!itemQueryOrderIds.isEmpty()) {
            List<Long> oList = new ArrayList<>(itemQueryOrderIds);
            for (int i = 0; i < oList.size(); i += 500) {
                List<Long> chunk = oList.subList(i, Math.min(oList.size(), i + 500));
                for (BarPaymentDO p : paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .in(BarPaymentDO::getOrderId, chunk)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .isNotNull(BarPaymentDO::getMarkItems))) {
                    int net = Math.max(0, (p.getAmount() == null ? 0 : p.getAmount()) - (p.getRefundedAmount() == null ? 0 : p.getRefundedAmount()));
                    if (net <= 0 || p.getOrderId() == null) continue;
                    List<Long> parsed = BarPayService.parseMarkItemIdList(p.getMarkItems());
                    if (!parsed.isEmpty()) {
                        activeMarkedItemsByOrder.computeIfAbsent(p.getOrderId(), k -> new java.util.HashSet<>()).addAll(parsed);
                    }
                }
            }
        }
        // 1.5.0 #5：批量预取有效消费商品（严格剔除 prepayCanceled、团购套餐、赠品、例送、商品券、退品）+ 店内套餐未退子杯名称（兼容按子杯名检索不漏单）
        Set<Long> canceledBatchIds = new java.util.HashSet<>();
        if (!itemQueryOrderIds.isEmpty()) {
            List<Long> oList = new ArrayList<>(itemQueryOrderIds);
            for (int i = 0; i < oList.size(); i += 500) {
                List<Long> chunk = oList.subList(i, Math.min(oList.size(), i + 500));
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO b : orderBatchMapper.selectList(
                        new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO>()
                                .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getOrderId, chunk)
                                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO::getPrepayCanceled, true))) {
                    if (b.getId() != null) {
                        canceledBatchIds.add(b.getId());
                    }
                }
            }
        }
        Map<Long, List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO>> itemsByOrder = new HashMap<>();
        Map<Long, List<String>> childNamesByParentItemId = new HashMap<>();
        if (!itemQueryOrderIds.isEmpty()) {
            List<Long> oList = new ArrayList<>(itemQueryOrderIds);
            for (int i = 0; i < oList.size(); i += 500) {
                List<Long> chunk = oList.subList(i, Math.min(oList.size(), i + 500));
                List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> allItems = orderItemMapper.selectList(
                        new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO>()
                                .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getOrderId, chunk)
                                .orderByAsc(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getId));
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO it : allItems) {
                    if (it.getBatchId() != null && canceledBatchIds.contains(it.getBatchId())) {
                        continue;
                    }
                    int kind = cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.kindOf(it.getKind());
                    if (kind == cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.KIND_IN_SET) {
                        int left = Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()));
                        if (left > 0 && it.getParentId() != null && it.getProductName() != null && !it.getProductName().isBlank()) {
                            childNamesByParentItemId.computeIfAbsent(it.getParentId(), k -> new ArrayList<>()).add(it.getProductName());
                        }
                        continue;
                    }
                    if (chargedQtyOf(it) > 0) {
                        itemsByOrder.computeIfAbsent(it.getOrderId(), k -> new ArrayList<>()).add(it);
                    }
                }
            }
        }
        Map<Long, String> staffNames = new HashMap<>();
        for (Long uid : userIds) {
            String nm = staffNameService.getNickname(uid);
            if (nm != null) staffNames.put(uid, nm);
        }

        List<MemberTxnQueryRow> out = new ArrayList<>();
        for (BarMemberTxnDO tx : txns) {
            BarMemberCardDO card = cardMap.get(tx.getCardId());
            if (card == null) continue;
            int tp = tx.getType() == null ? 0 : tx.getType();
            boolean maskAmt = (effHideTopup && isTopupMaskType(tp)) || (effHideOrder && isOrderMaskType(tp));
            if (hasAmtFilter && maskAmt) continue;
            long absAmt = Math.abs((long) (tx.getPrincipalDelta() == null ? 0 : tx.getPrincipalDelta())
                    + (long) (tx.getGiftDelta() == null ? 0 : tx.getGiftDelta()));
            if (minAmountFen != null && absAmt < minAmountFen) continue;
            if (maxAmountFen != null && absAmt > maxAmountFen) continue;
            if (!cnKw.isEmpty() && (card.getName() == null || !card.getName().toLowerCase(java.util.Locale.ROOT).contains(cnKw))) {
                continue;
            }
            if (!phKw.isEmpty()) {
                boolean matchFull = isOwner && card.getPhone() != null && card.getPhone().contains(phKw);
                boolean matchTail = card.getPhoneTail() != null && card.getPhoneTail().contains(phKw);
                boolean matchExact = card.getPhone() != null && card.getPhone().equals(phKw);
                if (!matchFull && !matchTail && !matchExact) continue;
            }
            cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord = tx.getOrderId() == null ? null : orderMap.get(tx.getOrderId());
            String resolvedTable = tx.getTableNo() != null && !tx.getTableNo().isBlank()
                    ? tx.getTableNo() : (ord != null ? ord.getTableNo() : null);
            if (!tbKw.isEmpty() && (resolvedTable == null || !resolvedTable.equalsIgnoreCase(tbKw))) {
                continue;
            }
            Long mktId = tx.getStaffId() != null ? tx.getStaffId() : (ord != null ? ord.getStaffId() : null);
            if (staffId != null && !staffId.equals(mktId)) {
                continue;
            }
            String mktName = mktId == null ? null : staffNames.get(mktId);
            Long wId = tx.getOperatorId() != null ? tx.getOperatorId() : (ord != null ? ord.getOpenedBy() : null);
            String wName = wId == null ? null : staffNames.get(wId);
            if (!waiterKw.isEmpty() && (wName == null || !wName.toLowerCase(java.util.Locale.ROOT).contains(waiterKw))) {
                continue;
            }
            // 1.5.0 #5 & Carbon P1-4：仅 TYPE_SPEND 拼 itemsSummary（严格仅含 KIND_NORMAL 且 chargedQty > 0；按品刷卡仅取 markItems；
            // 整单余款刷卡排除同单已按品买断商品；TYPE_BACK 同步透传 paidItemIds 供前端详情精滤但不拼 itemsSummary）
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> spendItems = List.of();
            List<Long> paidItemIds = null;
            if ((tp == BarMemberTxnDO.TYPE_SPEND || tp == BarMemberTxnDO.TYPE_BACK) && tx.getOrderId() != null) {
                List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> orderCharged = itemsByOrder.getOrDefault(tx.getOrderId(), List.of());
                List<Long> rawMarks = tx.getPaymentId() == null ? null : markItemIdsByPayment.get(tx.getPaymentId());
                if (rawMarks != null && !rawMarks.isEmpty()) {
                    Set<Long> markSet = new java.util.HashSet<>(rawMarks);
                    List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> matched = orderCharged.stream()
                            .filter(it -> markSet.contains(it.getId())).toList();
                    paidItemIds = matched.stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getId).toList();
                    if (tp == BarMemberTxnDO.TYPE_SPEND) {
                        spendItems = matched;
                    }
                } else {
                    Set<Long> excl = activeMarkedItemsByOrder.get(tx.getOrderId());
                    List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> resolved = orderCharged;
                    if (excl != null && !excl.isEmpty()) {
                        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO> rem = orderCharged.stream()
                                .filter(it -> !excl.contains(it.getId())).toList();
                        resolved = rem;
                        paidItemIds = rem.stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO::getId).toList();
                    }
                    if (tp == BarMemberTxnDO.TYPE_SPEND) {
                        spendItems = resolved;
                    }
                }
            }
            if (!prodKw.isEmpty()) {
                boolean hitProd = spendItems.stream().anyMatch(it -> {
                    if (it.getProductName() != null && it.getProductName().toLowerCase(java.util.Locale.ROOT).contains(prodKw)) {
                        return true;
                    }
                    List<String> cNames = it.getId() == null ? null : childNamesByParentItemId.get(it.getId());
                    return cNames != null && cNames.stream().anyMatch(cn -> cn.toLowerCase(java.util.Locale.ROOT).contains(prodKw));
                });
                if (!hitProd) continue;
            }
            String summary = (tp != BarMemberTxnDO.TYPE_SPEND || spendItems.isEmpty()) ? null : spendItems.stream()
                    .limit(4)
                    .map(it -> it.getProductName() + "×" + chargedQtyOf(it))
                    .collect(java.util.stream.Collectors.joining("、"));
            String phoneDisp = isOwner ? card.getPhone()
                    : ("****" + (card.getPhoneTail() == null ? "" : card.getPhoneTail()));
            int resolvedUndoStatus = tx.getUndoStatus() == null
                    ? (Boolean.TRUE.equals(tx.getUndone()) ? 2 : 0)
                    : tx.getUndoStatus();
            Integer pDelta = maskAmt ? 0 : tx.getPrincipalDelta();
            Integer gDelta = maskAmt ? 0 : tx.getGiftDelta();
            Integer ap = hideBalance ? null : tx.getAfterPrincipal();
            Integer ag = hideBalance ? null : tx.getAfterGift();
            Long ab = (ap != null && ag != null) ? ((long) ap + (long) ag) : null;
            out.add(new MemberTxnQueryRow(
                    tx.getId(), card.getId(), card.getName(), phoneDisp, card.getCardNo(),
                    tx.getType(), pDelta, gDelta, tx.getPointsDelta(),
                    tx.getPayMethod(), tx.getPayMethodId(),
                    tx.getPayMethod() == null ? null : BarPayMethodService.displayName(tx.getPayMethodName(), tx.getPayMethod(), null),
                    tx.getOrderId(), resolvedTable, mktId, mktName, wName,
                    summary, paidItemIds, Boolean.TRUE.equals(tx.getUndone()), resolvedUndoStatus,
                    ap, ag, ab, tx.getAfterPoints(), maskAmt, hideBalance, tx.getOperatedAt(),
                    tx.getBizDate() == null ? null : tx.getBizDate().toString(), tx.getNote()
            ));
            if (out.size() >= 200) break;
        }
        return out;
    }

    /**
     * 1.0.9 #22 会员列表手工消费扣减余额（先本后赠，整数分校验，绝不生成虚假订单收款，严禁扣成负余额）。
     * Helium P1-2：锁序 班次(holdIfOpen) → 会员卡(FOR UPDATE)，锁前不做普通读避免 REPEATABLE READ 旧 ReadView；
     * 事务外捕获 DuplicateKeyException 二次核对同 rid 幂等重放。
     */
    public Long manualConsume(Long cardId, Integer amount, String reason, String requestId) {
        if (cardId == null) {
            throw exception(MEMBER_CARD_NOT_EXISTS);
        }
        if (amount == null || amount < 1 || amount > MAX) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        final String rid = requestId == null || requestId.isBlank() ? null : requestId.trim();
        if (rid != null && rid.length() > 64) {
            throw exception(REQUEST_ID_REUSED);
        }
        final String note = (reason == null || reason.isBlank()) ? "手工消费扣减"
                : reason.trim().substring(0, Math.min(64, reason.trim().length()));
        final Long me = SecurityFrameworkUtils.getLoginUserId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try {
            return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> tx.execute(st -> {
                BarShiftLock.Held held = shiftLock.holdIfOpen();
                // 1.5.0 #3（K3 + P1-5 硬锁）：严守全局锁序 bar_shift -> bar_member_level(FOR SHARE) -> bar_member_card(FOR UPDATE)
                Map<String, Integer> levelModes = levelService.lockAllDeductModes();
                BarMemberCardDO card = lockById(cardId);
                // 锁卡后首次普通读（InnoDB REPEATABLE READ 下能立即读到前序并发提交的同 rid 流水）
                if (rid != null) {
                    Long replayId = replayOfManualConsume(rid, cardId, amount);
                    if (replayId != null) {
                        return replayId;
                    }
                }
                if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
                    throw exception(MEMBER_CARD_OFF);
                }
                long have = (long) card.getPrincipalBalance() + (long) card.getGiftBalance();
                if (have < (long) amount) {
                    throw exception(MEMBER_BALANCE_LOW, yuan(have));
                }
                int deductMode = BarMemberLevelService.resolveDeductMode(card.getLevelCode(), levelModes);
                int[] split = BarMemberPricingService.solveSimpleSplit(amount, card.getPrincipalBalance(), card.getGiftBalance(), deductMode);
                int fromPrincipal = split[0];
                int fromGift = split[1];
                int nextTotalSpend = safeAddCapped(card.getTotalSpend(), amount);
                int rows = cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getId, card.getId())
                        .ge(BarMemberCardDO::getPrincipalBalance, fromPrincipal)
                        .ge(BarMemberCardDO::getGiftBalance, fromGift)
                        .set(BarMemberCardDO::getPrincipalBalance, card.getPrincipalBalance() - fromPrincipal)
                        .set(BarMemberCardDO::getGiftBalance, card.getGiftBalance() - fromGift)
                        .set(BarMemberCardDO::getTotalSpend, nextTotalSpend));
                if (rows != 1) {
                    throw exception(MEMBER_BALANCE_LOW, yuan(have));
                }
                LocalDate bd = held != null ? held.bizDate() : bizDayService.today();
                Long txnId = insert(card.getId(), BarMemberTxnDO.TYPE_SPEND, -fromPrincipal, -fromGift, null, null, null, null,
                        held == null ? null : held.id(), bd, note, rid, me, null, null, me, 0);
                levelService.evaluateAutoUpgrade(card.getId(), card.getTotalTopup(), nextTotalSpend, card.getLevelCode());
                smsDispatchService.dispatch(BarSmsDispatchService.TYPE_MEMBER_ADMIN_ADJUST, card.getPhone(),
                        "您的会员卡后台消费扣减 ¥" + yuan(amount) + "，当前总余额 ¥" + yuan(Math.max(0L, have - amount)) + "。", txnId);
                return txnId;
            }));
        } catch (DuplicateKeyException e) {
            if (rid == null) {
                throw e;
            }
            Long replayId = replayOfManualConsume(rid, cardId, amount);
            if (replayId != null) {
                return replayId;
            }
            throw exception(REQUEST_ID_REUSED);
        }
    }

    private Long replayOfManualConsume(String rid, Long cardId, int amount) {
        BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, rid);
        if (done == null) {
            return null;
        }
        int deducted = -((done.getPrincipalDelta() == null ? 0 : done.getPrincipalDelta())
                + (done.getGiftDelta() == null ? 0 : done.getGiftDelta()));
        if (Objects.equals(done.getType(), BarMemberTxnDO.TYPE_SPEND)
                && cardId.equals(done.getCardId())
                && done.getOrderId() == null
                && deducted == amount) {
            return done.getId();
        }
        throw exception(REQUEST_ID_REUSED);
    }

    @Override
    public void deduct(Long cardId, int amount, BarPaymentDO payment, Long shiftId, LocalDate bizDate) {
        Map<String, Integer> modes = levelService.lockAllDeductModes();
        BarMemberCardDO card = lockById(cardId);
        if (card.getStatus() != BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        long have = (long) card.getPrincipalBalance() + (long) card.getGiftBalance();
        if (amount <= 0 || have < (long) amount) {
            throw exception(MEMBER_BALANCE_LOW, yuan(have));
        }
        int deductMode = BarMemberLevelService.resolveDeductMode(card.getLevelCode(), modes);
        int[] split = BarMemberPricingService.solveSimpleSplit(amount, card.getPrincipalBalance(), card.getGiftBalance(), deductMode);
        deductSplit(cardId, split[0], split[1], payment, shiftId, bizDate);
    }

    @Override
    public void giveBack(BarPaymentDO payment, int amount, Long shiftId, LocalDate bizDate) {
        giveBack(payment, amount, GiveBackMode.PROPORTIONAL, null, shiftId, bizDate);
    }

    @Override
    public void giveBack(BarPaymentDO payment, int amount, boolean principalFirst, Long shiftId, LocalDate bizDate) {
        giveBack(payment, amount, principalFirst ? GiveBackMode.PRINCIPAL_FIRST : GiveBackMode.PROPORTIONAL, null, shiftId, bizDate);
    }

    @Override
    public void giveBack(BarPaymentDO payment, int amount, GiveBackMode mode, Long refundId, Long shiftId, LocalDate bizDate) {
        if (payment.getMemberCardId() == null || amount <= 0) {
            return;
        }
        GiveBackMode resolvedMode = mode == null ? GiveBackMode.PROPORTIONAL : mode;
        BarMemberCardDO card = lockById(payment.getMemberCardId());
        // 这一笔当初扣了多少本金、多少赠送，已经退回过多少
        List<BarMemberTxnDO> rows = txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>().eq(BarMemberTxnDO::getPaymentId, payment.getId()));
        int principalLeft = 0, giftLeft = 0;
        for (BarMemberTxnDO t : rows) {
            // 扣卡是负数、退回是正数：加起来取反，就是还没退回的
            principalLeft -= t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta();
            giftLeft -= t.getGiftDelta() == null ? 0 : t.getGiftDelta();
        }
        int toGift;
        int toPrincipal;
        if (resolvedMode == GiveBackMode.PRINCIPAL_FIRST) {
            // 结清前为解除 B1 桶约束保留优先退本金，再退赠送（K3 + P1-4）
            toPrincipal = Math.min(Math.max(0, principalLeft), amount);
            toGift = Math.min(Math.max(0, giftLeft), amount - toPrincipal);
        } else if (resolvedMode == GiveBackMode.GIFT_FIRST) {
            // 1.5.0 Helium P1-2：结清前为解除 B2 桶约束保留优先退赠金，再退本金
            toGift = Math.min(Math.max(0, giftLeft), amount);
            toPrincipal = Math.min(Math.max(0, principalLeft), amount - toGift);
        } else {
            // 1.5.0 #4（K3 + P1-4）：累计目标等比差分法按原笔实扣 (origP, origG) 等比退回，多次部分退款全退 0 分尾差
            int[] split = computeProportionalGiveBack(rows, amount);
            if (split[0] < 0) {
                throw exception(MEMBER_BALANCE_LOW, yuan((long) principalLeft + (long) giftLeft));
            }
            toPrincipal = split[0];
            toGift = split[1];
        }
        if (toGift + toPrincipal != amount) {
            // 退的比当初扣的还多：不该发生（上面按这一笔收款的金额拦过），宁可报错也不多退
            throw exception(MEMBER_BALANCE_LOW, yuan((long) principalLeft + (long) giftLeft));
        }
        cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                .eq(BarMemberCardDO::getId, card.getId())
                .set(BarMemberCardDO::getPrincipalBalance, safeAddBalance(card.getPrincipalBalance(), toPrincipal))
                .set(BarMemberCardDO::getGiftBalance, safeAddBalance(card.getGiftBalance(), toGift))
                .set(BarMemberCardDO::getTotalSpend, Math.max(0, card.getTotalSpend() - amount)));
        // 1.5.0 Carbon P0-2：将 bar_refund.id 写入 TYPE_BACK.ref_txn_id，保障反结账重结后 BarShareService 1:1 精准回放
        insert(card.getId(), BarMemberTxnDO.TYPE_BACK, toPrincipal, toGift, null, payment.getOrderId(), payment.getId(), refundId, shiftId, bizDate, null, null,
                null, null);
    }

    private static int[] computeProportionalGiveBack(List<BarMemberTxnDO> rows, int amount) {
        int origP = 0, origG = 0, backedP = 0, backedG = 0;
        for (BarMemberTxnDO t : rows) {
            int p = t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta();
            int g = t.getGiftDelta() == null ? 0 : t.getGiftDelta();
            if (Integer.valueOf(BarMemberTxnDO.TYPE_SPEND).equals(t.getType())) {
                origP += Math.max(0, -p);
                origG += Math.max(0, -g);
            } else if (Integer.valueOf(BarMemberTxnDO.TYPE_BACK).equals(t.getType())) {
                backedP += Math.max(0, p);
                backedG += Math.max(0, g);
            }
        }
        int principalLeft = Math.max(0, origP - backedP);
        int giftLeft = Math.max(0, origG - backedG);
        long origTotal = (long) origP + (long) origG;
        if (amount <= 0 || (long) principalLeft + (long) giftLeft < (long) amount) {
            return new int[]{-1, -1};
        }
        if (principalLeft + giftLeft == amount) {
            return new int[]{principalLeft, giftLeft};
        }
        int minToP = Math.max(0, amount - giftLeft);
        int maxToP = Math.min(amount, principalLeft);
        long totalBackedAfter = (long) backedP + (long) backedG + (long) amount;
        long cumTargetP = origTotal > 0L ? BarMemberPricingService.roundMulDiv(totalBackedAfter, origP, origTotal) : 0L;
        long rawToP = cumTargetP - backedP;
        int toPrincipal = (int) Math.max(minToP, Math.min(maxToP, rawToP));
        int toGift = amount - toPrincipal;
        return new int[]{toPrincipal, toGift};
    }

    @Override
    public int[] originalSpendSplitOfPayment(Long paymentId) {
        if (paymentId == null) {
            return null;
        }
        List<BarMemberTxnDO> rows = txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getPaymentId, paymentId)
                .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND));
        if (rows.isEmpty()) {
            return null;
        }
        int p = 0, g = 0;
        for (BarMemberTxnDO t : rows) {
            p += Math.max(0, -(t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta()));
            g += Math.max(0, -(t.getGiftDelta() == null ? 0 : t.getGiftDelta()));
        }
        return new int[]{p, g};
    }

    @Override
    public int[] previewGiveBackSplit(Long paymentId, int amount) {
        if (paymentId == null || amount <= 0) {
            return null;
        }
        List<BarMemberTxnDO> rows = txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getPaymentId, paymentId));
        int[] split = computeProportionalGiveBack(rows, amount);
        return split[0] >= 0 ? split : null;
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
                    t.getTableNo(), t.getPayMethod(), t.getPayMethodId(), t.getPayMethodName(),
                    card == null ? null : card.getName(), card == null ? null : card.getPhoneTail()));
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
    public int[] spendSplitOfPayments(java.util.Collection<Long> paymentIds) {
        if (paymentIds == null || paymentIds.isEmpty()) {
            return new int[]{0, 0};
        }
        int principal = 0, gift = 0;
        for (BarMemberTxnDO t : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .in(BarMemberTxnDO::getPaymentId, paymentIds)
                .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK))) {
            principal -= t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta();
            gift -= t.getGiftDelta() == null ? 0 : t.getGiftDelta();
        }
        return new int[]{Math.max(0, principal), Math.max(0, gift)};
    }

    @Override
    public Map<Long, int[]> netSplitByPaymentIds(java.util.Collection<Long> paymentIds) {
        if (paymentIds == null || paymentIds.isEmpty()) {
            return Map.of();
        }
        List<Long> clean = paymentIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Long, int[]> acc = new HashMap<>();
        final int step = 500;
        for (int i = 0; i < clean.size(); i += step) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + step));
            for (BarMemberTxnDO t : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .in(BarMemberTxnDO::getPaymentId, chunk)
                    .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK))) {
                if (t.getPaymentId() == null) {
                    continue;
                }
                int[] pair = acc.computeIfAbsent(t.getPaymentId(), k -> new int[]{0, 0});
                pair[0] -= t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta();
                pair[1] -= t.getGiftDelta() == null ? 0 : t.getGiftDelta();
            }
        }
        Map<Long, int[]> out = new HashMap<>(acc.size() * 2);
        acc.forEach((pid, pair) -> out.put(pid, new int[]{Math.max(0, pair[0]), Math.max(0, pair[1])}));
        return out;
    }

    @Override
    public Map<Long, List<MemberBack>> memberRefundBacksOfPayments(java.util.Collection<Long> paymentIds) {
        Map<Long, List<MemberBack>> out = new HashMap<>();
        if (paymentIds == null || paymentIds.isEmpty()) {
            return out;
        }
        for (BarMemberTxnDO t : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .in(BarMemberTxnDO::getPaymentId, paymentIds)
                .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_BACK)
                .orderByAsc(BarMemberTxnDO::getId))) {
            if (t.getPaymentId() == null) continue;
            int p = Math.max(0, t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta());
            int g = Math.max(0, t.getGiftDelta() == null ? 0 : t.getGiftDelta());
            out.computeIfAbsent(t.getPaymentId(), k -> new ArrayList<>()).add(new MemberBack(t.getRefTxnId(), p, g));
        }
        return out;
    }

    @Override
    public int giftSpendOf(DateRange range) {
        // 1.0.9 P0-1：仅统计关联了真实订单收款单（paymentId 非空）的赠金消费，严禁 manualConsume 手工扣赠金污染老板看板本赠拆分
        return -txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                        .ge(BarMemberTxnDO::getBizDate, range.from()).le(BarMemberTxnDO::getBizDate, range.to())
                        .in(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_SPEND, BarMemberTxnDO.TYPE_BACK)
                        .isNotNull(BarMemberTxnDO::getPaymentId))
                .stream().mapToInt(t -> t.getGiftDelta() == null ? 0 : t.getGiftDelta()).sum();
    }

    @Override
    public List<TableTopup> tableTopups(String tableNo, LocalDateTime from, LocalDateTime to) {
        return tableTopupsForOrder(null, tableNo, true, from, to);
    }

    @Override
    public List<TableTopup> tableTopupsForOrder(Long orderId, String tableNo, boolean includeLegacyTableNo, LocalDateTime from, LocalDateTime to) {
        List<BarMemberTxnDO> rows = new ArrayList<>();
        Set<Long> seenIds = new java.util.HashSet<>();
        if (orderId != null) {
            for (BarMemberTxnDO t : txnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .eq(BarMemberTxnDO::getTableOrderId, orderId)
                    .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                    .orderByAsc(BarMemberTxnDO::getId)
                    .last("LIMIT 50"))) {
                if (seenIds.add(t.getId())) {
                    rows.add(t);
                }
            }
        }
        if (includeLegacyTableNo && tableNo != null && !tableNo.isBlank() && from != null) {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BarMemberTxnDO> q = new LambdaQueryWrapperX<BarMemberTxnDO>()
                    .isNull(BarMemberTxnDO::getTableOrderId)
                    .eq(BarMemberTxnDO::getTableNo, tableNo)
                    .eq(BarMemberTxnDO::getType, BarMemberTxnDO.TYPE_TOPUP)
                    .ge(BarMemberTxnDO::getOperatedAt, from);
            if (to != null) {
                q.le(BarMemberTxnDO::getOperatedAt, to);
            }
            for (BarMemberTxnDO t : txnMapper.selectList(q.orderByAsc(BarMemberTxnDO::getId).last("LIMIT 50"))) {
                if (seenIds.add(t.getId())) {
                    rows.add(t);
                }
            }
        }
        if (rows.isEmpty()) {
            return List.of();
        }
        rows.sort(java.util.Comparator.comparingLong(BarMemberTxnDO::getId));
        Map<Long, BarMemberCardDO> cards = new HashMap<>();
        cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .in(BarMemberCardDO::getId, rows.stream().map(BarMemberTxnDO::getCardId).collect(Collectors.toSet())))
                .forEach(c -> cards.put(c.getId(), c));
        List<TableTopup> out = new ArrayList<>(rows.size());
        for (BarMemberTxnDO t : rows) {
            BarMemberCardDO card = cards.get(t.getCardId());
            out.add(new TableTopup(t.getId(), t.getPrincipalDelta() == null ? 0 : t.getPrincipalDelta(),
                    t.getGiftDelta() == null ? 0 : t.getGiftDelta(), t.getPayMethod(),
                    t.getPayMethod() == null ? null : BarPayMethodService.displayName(t.getPayMethodName(), t.getPayMethod(), null),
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

    /** 这个编号是不是已经充过这一笔：是就回那一笔流水的编号，编号用在别的事上报错，没用过回空（1.5.0 Helium P1-5 + Carbon P1-4：持锁后基于归一化桌单与支付方式精确核对） */
    private Long replayOfTopup(String requestId, String phone, int principal, int reqGift, int matchedGift, Long staffId,
                               int resolvedPayMethod, Long resolvedPayMethodId, Long reqTableOrderId, Long resolvedTableOrderId, String resolvedTableNo) {
        if (requestId == null) {
            return null;
        }
        BarMemberTxnDO done = txnMapper.selectOne(BarMemberTxnDO::getRequestId, requestId);
        if (done == null) {
            return null;
        }
        BarMemberCardDO card = cardMapper.selectById(done.getCardId());
        boolean tableMatch;
        if (reqTableOrderId != null) {
            tableMatch = Objects.equals(done.getTableOrderId(), reqTableOrderId);
        } else if (resolvedTableOrderId != null) {
            tableMatch = Objects.equals(done.getTableOrderId(), resolvedTableOrderId)
                    && Objects.equals(done.getTableNo(), resolvedTableNo);
        } else {
            tableMatch = done.getTableOrderId() == null && Objects.equals(done.getTableNo(), resolvedTableNo);
        }
        boolean payMatch = Objects.equals(done.getPayMethod(), resolvedPayMethod)
                && (done.getPayMethodId() == null || resolvedPayMethodId == null || Objects.equals(done.getPayMethodId(), resolvedPayMethodId));
        if (card != null && phone.equals(card.getPhone()) && done.getType() == BarMemberTxnDO.TYPE_TOPUP
                && done.getPrincipalDelta() == principal
                && (done.getGiftDelta() == reqGift || done.getGiftDelta() == matchedGift)
                // 0.6.4 / 1.5.0 #6b：业绩归谁、支付方式、在哪一桌/哪张在桌单充的也要一样，不一样就是编号用在了别的事上
                && Objects.equals(done.getStaffId(), staffId) && payMatch && tableMatch) {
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
        return insert(cardId, type, principalDelta, giftDelta, payMethod, orderId, paymentId, refTxnId, shiftId, bizDate, note, requestId, staffId, tableNo, null);
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long orderId, Long paymentId,
                        Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId, Long staffId, String tableNo, String channelTxnNo) {
        return insert(cardId, type, principalDelta, giftDelta, payMethod, orderId, paymentId, refTxnId, shiftId, bizDate, note, requestId, staffId, tableNo, channelTxnNo, SecurityFrameworkUtils.getLoginUserId());
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long orderId, Long paymentId,
                        Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId, Long staffId, String tableNo, String channelTxnNo, Long operatorId) {
        return insert(cardId, type, principalDelta, giftDelta, payMethod, orderId, paymentId, refTxnId, shiftId, bizDate, note, requestId, staffId, tableNo, channelTxnNo, operatorId, 0);
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long orderId, Long paymentId,
                        Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId, Long staffId, String tableNo, String channelTxnNo, Long operatorId, int pointsDelta) {
        return insert(cardId, type, principalDelta, giftDelta, payMethod, null, null, orderId, paymentId, refTxnId, shiftId, bizDate, note, requestId, staffId, tableNo, null, channelTxnNo, operatorId, pointsDelta);
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long payMethodId, String payMethodName,
                        Long orderId, Long paymentId, Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId,
                        Long staffId, String tableNo, String channelTxnNo, Long operatorId, int pointsDelta) {
        return insert(cardId, type, principalDelta, giftDelta, payMethod, payMethodId, payMethodName, orderId, paymentId, refTxnId, shiftId, bizDate, note, requestId, staffId, tableNo, null, channelTxnNo, operatorId, pointsDelta);
    }

    private Long insert(Long cardId, int type, int principalDelta, int giftDelta, Integer payMethod, Long payMethodId, String payMethodName,
                        Long orderId, Long paymentId, Long refTxnId, Long shiftId, LocalDate bizDate, String note, String requestId,
                        Long staffId, String tableNo, Long tableOrderId, String channelTxnNo, Long operatorId, int pointsDelta) {
        BarMemberTxnDO t = new BarMemberTxnDO();
        t.setCardId(cardId);
        t.setType(type);
        t.setPrincipalDelta(principalDelta);
        t.setGiftDelta(giftDelta);
        t.setPointsDelta(pointsDelta);
        // 1.4.0 #9（Helium P1-4 硬锁）：在持卡 FOR UPDATE 且卡表已更新后读取当前权威余额落入快照
        // （含通道撤回 step 3 已预扣完成的 cardAfter，绝不二次扣减）
        BarMemberCardDO cardAfter = cardId == null ? null : cardMapper.selectById(cardId);
        if (cardAfter != null) {
            t.setAfterPrincipal(cardAfter.getPrincipalBalance() == null ? 0 : cardAfter.getPrincipalBalance());
            t.setAfterGift(cardAfter.getGiftBalance() == null ? 0 : cardAfter.getGiftBalance());
            t.setAfterPoints(cardAfter.getPoints() == null ? 0 : cardAfter.getPoints());
        }
        t.setPayMethod(payMethod);
        t.setPayMethodId(payMethodId);
        t.setPayMethodName(payMethodName);
        t.setOrderId(orderId);
        t.setPaymentId(paymentId);
        t.setRefTxnId(refTxnId);
        t.setUndone(false);
        t.setUndoStatus(0);
        t.setShiftId(shiftId);
        t.setBizDate(bizDate);
        t.setOperatorId(operatorId != null ? operatorId : SecurityFrameworkUtils.getLoginUserId());
        t.setStaffId(staffId);
        t.setTableNo(tableNo);
        t.setTableOrderId(tableOrderId);
        t.setOperatedAt(LocalDateTime.now());
        t.setNote(note);
        t.setRequestId(requestId);
        t.setChannelTxnNo(channelTxnNo);
        try {
            txnMapper.insert(t);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        return t.getId();
    }

    private static int safeAddBalance(Integer current, int delta) {
        long sum = (long) (current == null ? 0 : current) + (long) delta;
        if (sum < 0L || sum > Integer.MAX_VALUE) {
            throw exception(MEMBER_AMOUNT_INVALID);
        }
        return (int) sum;
    }

    private static int safeAddCapped(Integer current, int delta) {
        long sum = (long) (current == null ? 0 : current) + (long) delta;
        if (sum <= 0L) return 0;
        return (int) Math.min(Integer.MAX_VALUE, sum);
    }

    private static String formatOrderTableLabel(cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO ord, String fallbackTableNo) {
        String base = (ord != null && ord.getTableNo() != null && !ord.getTableNo().isBlank())
                ? ord.getTableNo().trim()
                : ((fallbackTableNo == null || fallbackTableNo.isBlank()) ? "吧台散充" : fallbackTableNo.trim());
        if (ord != null && ord.getSubNo() != null && ord.getSubNo() > 0 && !base.contains("-拼")) {
            return base + "-拼" + ord.getSubNo();
        }
        return base;
    }

    private static String yuan(int fen) {
        return yuan((long) fen);
    }

    private static String yuan(long fen) {
        return fen % 100L == 0L ? String.valueOf(fen / 100L) : String.format("%.2f", fen / 100.0);
    }

}
