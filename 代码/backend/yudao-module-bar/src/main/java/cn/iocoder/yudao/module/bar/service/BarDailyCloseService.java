package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.4.0 Slice 6（#22/#23）：收银日结与未完成项阻断闭环服务（L3 双红队全量加固版）。
 *
 * 严格遵守全仓锁序与并发铁律：
 * 1. eod-check 校验 owner || canShift；eod-close 校验 owner || (canShift && canCash)，且严禁在提交前暴露应有现金；
 * 2. eod-close 绝不锁 bar_shop_setting，绝不对 bar_order / bar_payment / bar_order_item / bar_void_request 做反向 FOR SHARE（彻底杜绝与开台/点单/付款/通道回调的 AB-BA 死锁）；
 * 3. 单租户 eod-close 由 Redis UUID+Lua 分布式锁串行化（彻底消除无开放班次下缺键 Gap Lock 1213 互锁、重复落库与跨租户 +supremum 阻塞）；
 * 4. 事务采用 ISOLATION_READ_COMMITTED：有开放班次时仅按主键 id 精确加单行 FOR UPDATE（零间隙锁、零 +supremum），
 *    此时全部持 bar_shift(id) 共享锁的业务事务均已提交，READ_COMMITTED 每次查询天然读取最新已提交数据（0 TOCTOU、0 RR 旧快照）；
 *    无开放班次时在写 bar_daily_close 前再做一次 READ_COMMITTED 复验，若并发刚自动开了新班则硬拦截 EOD_CASH_REQUIRED；
 * 5. pendingApprovals 覆盖统一管理审批中心业务单（bar_void_request status=0 与待审存酒 bar_wine status=3），严禁纳入员工入职申请 bar_staff_apply；
 * 6. unsettledTables & pendingTopups 完整覆盖物理桌、拼台、吧台直点（open_key IS NULL）、离桌反结账单、在途扫码、有效换品待补差（quantity-void_quantity>0）、
 *    有效待收现金呼叫、跨桌赠酒在途意图、订单/储值未退孤儿单、在途/待记账通道退款、储值撤回退款中（undo_status=1）与已付待清台物理桌；
 * 7. 严格遵守职位金额隐私遮罩（hideOrderAmount / hideTopupAmount）、手机号强制脱敏与盲盘红线（非店主响应不返 cashExpectedFen、无 rpt_biz 权限不返营业三额）。
 */
@Service
public class BarDailyCloseService {

    private static final int CHUNK_SIZE = 500;
    private static final String EOD_LOCK_PREFIX = "bar:eod:close:";
    private static final Duration EOD_LOCK_TTL = Duration.ofSeconds(30);
    private static final long EOD_LOCK_WAIT_MS = 1500L;
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    /** Redis 缺失时的进程内兜底互斥锁，杜绝静默无锁并发 */
    private final java.util.concurrent.ConcurrentHashMap<String, String> localLocks = new java.util.concurrent.ConcurrentHashMap<>();

    @Resource
    private BarDailyCloseMapper dailyCloseMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarStockDocMapper stockDocMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarLiveEventMapper liveEventMapper;
    @Resource
    private BarPayChannelTxnMapper payChannelTxnMapper;
    @Resource
    private BarMemberTxnMapper memberTxnMapper;
    @Resource
    private BarMemberCardMapper memberCardMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarAreaMapper areaMapper;

    @Resource
    private BarShiftService shiftService;
    @Resource
    private BarOrderService orderService;
    @Resource
    private BarReportService reportService;
    @Resource
    private BarPayService payService;
    @Resource
    private BarCashCallService cashCallService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    private StringRedisTemplate redis;

    private TransactionTemplate rcTx;

    @PostConstruct
    void initTxTemplate() {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        this.rcTx = tt;
    }

    /** 校验收银日结权限：eod-check 需 owner || canShift；eod-close 额外交验非店主必须具备 canCash 与非平台只读 */
    private BarPermService.Perms requireEodPerm(boolean write) {
        BarPermService.Perms perms = permService.current();
        if (perms == null || (!perms.isOwner() && !perms.isCanShift())) {
            throw exception(PERM_DENIED, "收银日结");
        }
        if (write) {
            if (perms.isReadOnly()) {
                throw exception(PLATFORM_VIEW_ONLY);
            }
            if (!perms.isOwner() && !perms.isCanCash()) {
                permService.requireCash("收银日结");
            }
        }
        return perms;
    }

    /**
     * GET /bar/shift/eod-check：收银日结实时体检（只读，严禁暴露应有现金与现金实收）。
     * 对齐 clearBoard()：非平台只读访问时先惰性清理已超时 prepayPending 批次，杜绝幽灵阻断。
     */
    public EodCheckResult eodCheck() {
        BarPermService.Perms perms = requireEodPerm(false);
        if (!perms.isReadOnly()) {
            orderService.sweepExpiredPrepayForCurrentTenant();
        }
        BarShiftDO openShift = shiftService.getOpen();
        boolean allowPostpayCancel = shopSettingService.postpayAllowCancel();
        LocalDate bizDate = openShift != null
                ? BarBizDayService.bizDateOf(openShift)
                : BarBizDayService.naturalDate(LocalDateTime.now());
        EodCheckResult res = inspectBlockers(allowPostpayCancel, perms);
        res.setHasOpenShift(openShift != null);
        res.setOpenShiftId(openShift == null ? null : openShift.getId());
        res.setOpenShiftFloatFen(openShift == null ? null : nz(openShift.getFloatAmount()));
        res.setBizDate(bizDate.toString());
        BarDailyCloseDO latest = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .eq(BarDailyCloseDO::getBizDate, bizDate)
                .orderByDesc(BarDailyCloseDO::getId)
                .last("LIMIT 1"));
        if (latest != null) {
            res.setLastClosedAt(latest.getClosedAt());
        }
        return res;
    }

    /**
     * POST /bar/shift/eod-close：执行收银日结（Redis 单店串行锁 + READ_COMMITTED + PK 行锁 + 盲盘交班 + 幂等落库）。
     */
    public EodCloseResult eodClose(Integer cashCountedFen, Long expectedShiftId, String requestId) {
        BarPermService.Perms perms = requireEodPerm(true);
        boolean canSeeBizReport = permService.canReportModule("rpt_biz");
        Long operatorId = SecurityFrameworkUtils.getLoginUserId();
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);

        // 1) 事务外无锁幂等快速回放（零 Gap S-lock）
        if (rid != null) {
            BarDailyCloseDO fastHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                    .eq(BarDailyCloseDO::getRequestId, rid));
            if (fastHit != null) {
                if (!sameCloseRequest(fastHit, operatorId, cashCountedFen, expectedShiftId)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return toCloseResult(fastHit, perms.isOwner(), canSeeBizReport, true);
            }
        }

        // 2) 单租户 Redis UUID+Lua 分布式锁串行化日结（消除无班次并发双写、同 rid 间隙锁 1213 与 +supremum 跨店阻塞）
        Long tenantId = TenantContextHolder.getTenantId();
        String lockKey = EOD_LOCK_PREFIX + (tenantId == null ? 0L : tenantId);
        String lockToken = acquireEodLock(lockKey);
        if (lockToken == null) {
            // 等待后仍被占用，先检查同 rid 是否已被并发请求提交成功
            if (rid != null) {
                BarDailyCloseDO lateHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (lateHit != null) {
                    if (!sameCloseRequest(lateHit, operatorId, cashCountedFen, expectedShiftId)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCloseResult(lateHit, perms.isOwner(), canSeeBizReport, true);
                }
            }
            throw exception(SHIFT_BUSY);
        }

        try {
            // 3) 拿锁后二次幂等快查 + 惰性清理超时 prepayPending + 事务外读取门店配置（绝不锁 bar_shop_setting）
            if (rid != null) {
                BarDailyCloseDO hit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (hit != null) {
                    if (!sameCloseRequest(hit, operatorId, cashCountedFen, expectedShiftId)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCloseResult(hit, perms.isOwner(), canSeeBizReport, true);
                }
            }
            orderService.sweepExpiredPrepayForCurrentTenant();
            boolean allowPostpayCancel = shopSettingService.postpayAllowCancel();

            return rcTx.execute(tx -> {
                // 4) READ_COMMITTED 下先普通读查当前开放班次；若有班则仅按主键 id 加单行 FOR UPDATE（零间隙锁、零 +supremum）
                BarShiftDO seen = shiftMapper.selectOne(BarShiftDO::getOpenKey, 1);
                BarShiftDO openShift = null;
                if (seen != null) {
                    BarShiftDO locked = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                            .eq(BarShiftDO::getId, seen.getId())
                            .last("FOR UPDATE"));
                    if (BarShiftService.isOpen(locked)) {
                        openShift = locked;
                    }
                }

                // 5) 校验开放班次与实点现金一致性（Helium P0-6：并发刚自动开了新班但未带 cashCountedFen 硬拦截）
                if (openShift != null) {
                    if (expectedShiftId != null && !expectedShiftId.equals(openShift.getId())) {
                        throw exception(SHIFT_CHANGED);
                    }
                    if (cashCountedFen == null) {
                        throw exception(EOD_CASH_REQUIRED);
                    }
                } else {
                    if (expectedShiftId != null || cashCountedFen != null) {
                        throw exception(SHIFT_CHANGED);
                    }
                }

                // 6) READ_COMMITTED 下全量阻断项实时复验（每句读最新已提交快照，零反向 bar_order FOR SHARE 防 AB-BA 死锁）
                EodCheckResult check = inspectBlockers(allowPostpayCancel, perms);
                if (!check.isCanDailyClose()) {
                    throw exception(EOD_BLOCKED, buildBlockedSummary(check));
                }

                // 7) 存在开放班次时同事务复用 BarShiftService.closeLockedInTx 执行盲盘交班 + 日结库存单 + 异步打单
                LocalDate bizDate;
                Long closedShiftId = null;
                Integer recordedCashCounted = null;
                Integer recordedCashExpected = null;
                Integer recordedCashDiff = null;
                LocalDateTime closedAt;
                if (openShift != null) {
                    BarShiftService.ClosedShiftSnap snap = shiftService.closeLockedInTx(openShift, cashCountedFen, true);
                    bizDate = snap.bizDate();
                    closedShiftId = snap.shiftId();
                    recordedCashCounted = snap.cashCounted();
                    recordedCashExpected = snap.cashExpected();
                    recordedCashDiff = snap.cashDiff();
                    closedAt = snap.closedAt();
                } else {
                    bizDate = BarBizDayService.naturalDate(LocalDateTime.now());
                    closedAt = LocalDateTime.now();
                }

                // 8) 计算当日三大财务快照（先算快照再做落库前最终复核，收敛 READ_COMMITTED 并发窗口）
                BarReportService.DayFinancialSnap fin = reportService.computeDayFinancialSnapshot(bizDate);

                // 9) Helium 二轮 P1-R1：落库前零锁轻量复核（不加 FOR SHARE，零死锁）：
                //    - 无开放班次路径在快照之后复查 open_key=1，拦截并发 topup/open 刚自动开班导致的漏关班/快照错位；
                //    - 全路径按索引 LIMIT 1 探查不锁 bar_shift 的阻断表，有新增记录时精准回查 inspectBlockers 拦截并整事务回滚
                if (openShift == null) {
                    BarShiftDO lateOpen = shiftMapper.selectOne(BarShiftDO::getOpenKey, 1);
                    if (lateOpen != null) {
                        throw exception(EOD_CASH_REQUIRED);
                    }
                }
                if (hasAnyLateBlockerHint()) {
                    EodCheckResult recheck = inspectBlockers(allowPostpayCancel, perms);
                    if (!recheck.isCanDailyClose()) {
                        throw exception(EOD_BLOCKED, buildBlockedSummary(recheck));
                    }
                }

                // 10) 落库 bar_daily_close（uk_bar_daily_close_req 最终兜底幂等）
                BarDailyCloseDO log = new BarDailyCloseDO();
                log.setBizDate(bizDate);
                log.setShiftId(closedShiftId);
                log.setOperatorId(operatorId == null ? 0L : operatorId);
                log.setCashCounted(recordedCashCounted);
                log.setCashExpected(recordedCashExpected);
                log.setCashDiff(recordedCashDiff);
                log.setTurnoverFen(fin.turnoverFen());
                log.setActualRevFen(fin.actualRevFen());
                log.setTotalReceivedFen(fin.totalReceivedFen());
                log.setClosedAt(closedAt);
                log.setRequestId(rid);
                try {
                    dailyCloseMapper.insert(log);
                } catch (DuplicateKeyException e) {
                    // 若前面已关闭班次却撞唯一键，必须抛异常触发整事务回滚，绝不可出现班次已关但日结未记
                    if (rid == null || openShift != null) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    BarDailyCloseDO existed = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                            .eq(BarDailyCloseDO::getRequestId, rid));
                    if (existed == null || !sameCloseRequest(existed, operatorId, cashCountedFen, expectedShiftId)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCloseResult(existed, perms.isOwner(), canSeeBizReport, true);
                }
                return toCloseResult(log, perms.isOwner(), canSeeBizReport, false);
            });
        } finally {
            releaseEodLock(lockKey, lockToken);
        }
    }

    /**
     * 核心体检实现（全链路在 READ_COMMITTED 或只读态下执行，严禁查询 bar_staff_apply）：
     * - pendingApprovals：bar_void_request(status=0) + bar_wine(status=STATUS_PENDING_AUDIT，开通存酒时)
     * - pendingStockChecks：bar_stock_doc(doc_type='PD', status=0)
     * - unsettledTables + pendingClearTables：全量物理桌/拼台/吧台直点/离桌反结账/在途扫码/有效换品待补差/待收现金呼叫 + 订单场景跨桌赠酒在途/孤儿未退/通道退款处理中
     * - pendingTopups：会员储值场景扫码支付中/孤儿未退/通道退款处理中 + bar_member_txn(undo_status=1)
     */
    private EodCheckResult inspectBlockers(boolean allowPostpayCancel, BarPermService.Perms perms) {
        boolean isOwner = perms != null && perms.isOwner();
        boolean hideOrderAmount = !isOwner && perms != null && perms.getExtPerms() != null
                && Boolean.TRUE.equals(perms.getExtPerms().getHideOrderAmount());
        boolean hideTopupAmount = !isOwner && perms != null && perms.getExtPerms() != null
                && Boolean.TRUE.equals(perms.getExtPerms().getHideTopupAmount());

        // 1) 待处理业务审批：bar_void_request(status=0) + 待审存酒 bar_wine(status=3)，严禁纳入 bar_staff_apply
        List<BarVoidRequestDO> voidReqs = voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                .orderByAsc(BarVoidRequestDO::getId));

        List<BarWineDO> pendingWines = moduleService.everOn(BarModules.WINE)
                ? wineMapper.selectList(new LambdaQueryWrapperX<BarWineDO>()
                        .eq(BarWineDO::getStatus, BarWineDO.STATUS_PENDING_AUDIT)
                        .orderByAsc(BarWineDO::getId))
                : List.of();

        // 2) 待审核库存盘点单（PD status=0）
        List<BarStockDocDO> pdDocs = stockDocMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_PD)
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING)
                .orderByAsc(BarStockDocDO::getId));

        // 3) 全部 STATUS_OPEN 订单 + 全部占桌订单（索引分离查询防合并扫表）
        List<BarOrderDO> statusOpenOrders = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .orderByAsc(BarOrderDO::getId));
        List<BarOrderDO> onTableOrders = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .isNotNull(BarOrderDO::getOpenKey)
                .orderByAsc(BarOrderDO::getId));

        Map<Long, BarOrderDO> activeOrderMap = new LinkedHashMap<>();
        for (BarOrderDO o : statusOpenOrders) {
            if (o != null && o.getId() != null) activeOrderMap.put(o.getId(), o);
        }
        for (BarOrderDO o : onTableOrders) {
            if (o != null && o.getId() != null) activeOrderMap.putIfAbsent(o.getId(), o);
        }

        // 4) 全部在途扫码收款（bar_payment status=0）
        List<BarPaymentDO> pendingPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)
                .orderByAsc(BarPaymentDO::getId));

        // 5) 活跃单上的换品待补差明细（swap_diff_pending=1，过滤 quantity - void_quantity > 0）
        Set<Long> itemScanOrderIds = new LinkedHashSet<>(activeOrderMap.keySet());
        for (BarPaymentDO p : pendingPays) {
            if (p != null && p.getOrderId() != null) itemScanOrderIds.add(p.getOrderId());
        }
        List<BarOrderItemDO> swapDiffRows = new ArrayList<>();
        if (!itemScanOrderIds.isEmpty()) {
            for (List<Long> chunk : chunks(itemScanOrderIds)) {
                swapDiffRows.addAll(itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getOrderId, chunk)
                        .eq(BarOrderItemDO::getSwapDiffPending, true)
                        .orderByAsc(BarOrderItemDO::getId)));
            }
        }

        // 6) 全部开放待收现金呼叫（bar_live_event kind='cash', status=0，无 24h 截断与 BarCashCallService 同源）
        List<BarLiveEventDO> openCashEvents = liveEventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                .orderByAsc(BarLiveEventDO::getId));

        // 7) 通道在途支付/未退孤儿/在途或待记账通道退款（覆盖 BIZ_ORDER=1 与 BIZ_MEMBER_TOPUP=2，排除平台 SaaS 订阅）
        List<BarPayChannelTxnDO> pendingChannelTxns = payChannelTxnMapper.selectList(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .in(BarPayChannelTxnDO::getBizScene, BarPayChannelTxnDO.BIZ_ORDER, BarPayChannelTxnDO.BIZ_MEMBER_TOPUP)
                .in(BarPayChannelTxnDO::getStatus,
                        BarPayChannelTxnDO.PAY_PENDING,
                        BarPayChannelTxnDO.PAY_ORPHAN,
                        BarPayChannelTxnDO.REFUND_PENDING,
                        BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                .orderByAsc(BarPayChannelTxnDO::getId));

        // 8) 通道原路退款中（预扣卡余额中）的会员储值撤回（bar_member_txn undo_status=1）
        List<BarMemberTxnDO> undoingMemberTxns = memberTxnMapper.selectList(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getUndoStatus, 1)
                .orderByAsc(BarMemberTxnDO::getId));

        // ===== 分类组装 4 类 + 待清台阻断明细 =====
        EodCheckResult res = new EodCheckResult();
        Map<Long, String> staffNames = new HashMap<>();

        // -- 1. pendingApprovals（退品/换品/超额赠 + 存酒入库审核；严禁 bar_staff_apply） --
        Map<Long, Long> pendingApprByOrder = new HashMap<>();
        Set<Long> extraOrderIds = new HashSet<>();
        for (BarVoidRequestDO req : voidReqs) {
            if (req.getOrderId() != null) {
                pendingApprByOrder.merge(req.getOrderId(), 1L, Long::sum);
                if (!activeOrderMap.containsKey(req.getOrderId())) {
                    extraOrderIds.add(req.getOrderId());
                }
            }
        }
        for (BarPaymentDO p : pendingPays) {
            if (p.getOrderId() != null && !activeOrderMap.containsKey(p.getOrderId())) {
                extraOrderIds.add(p.getOrderId());
            }
        }
        for (BarPayChannelTxnDO ct : pendingChannelTxns) {
            if (ct.getOrderId() != null && ct.getOrderId() > 0 && !activeOrderMap.containsKey(ct.getOrderId())) {
                extraOrderIds.add(ct.getOrderId());
            }
        }
        Map<Long, BarOrderDO> extraOrderMap = new HashMap<>();
        if (!extraOrderIds.isEmpty()) {
            for (List<Long> chunk : chunks(extraOrderIds)) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null && o.getId() != null) extraOrderMap.put(o.getId(), o);
                });
            }
        }

        List<PendingApprovalItem> approvalItems = new ArrayList<>();
        for (BarVoidRequestDO req : voidReqs) {
            BarOrderDO o = req.getOrderId() == null ? null
                    : activeOrderMap.getOrDefault(req.getOrderId(), extraOrderMap.get(req.getOrderId()));
            int rt = BarVoidRequestDO.typeOf(req.getReqType());
            PendingApprovalItem item = new PendingApprovalItem();
            item.setId(req.getId());
            item.setOrderId(req.getOrderId());
            item.setTableNo(o == null ? "" : StrUtil.nullToEmpty(o.getTableNo()));
            item.setReqType(rt);
            item.setReqTypeLabel(reqTypeLabel(rt));
            item.setReason(StrUtil.nullToEmpty(req.getReason()));
            item.setApplicantName(resolveStaffName(staffNames, req.getApplicantId()));
            item.setAppliedAt(req.getAppliedAt());
            approvalItems.add(item);
        }
        for (BarWineDO wine : pendingWines) {
            PendingApprovalItem item = new PendingApprovalItem();
            item.setId(wine.getId());
            item.setOrderId(wine.getOrderId());
            item.setTableNo(StrUtil.nullToEmpty(wine.getTableNo()));
            item.setReqType(BarVoidRequestDO.TYPE_WINE_IN);
            item.setReqTypeLabel("存酒入库审批");
            item.setReason(StrUtil.blankToDefault(wine.getProductName(), "存酒待入柜"));
            item.setApplicantName(resolveStaffName(staffNames, wine.getStoredBy()));
            item.setAppliedAt(wine.getStoredAt() != null ? wine.getStoredAt() : wine.getCreateTime());
            approvalItems.add(item);
        }
        res.setPendingApprovals(approvalItems);

        // -- 2. pendingStockChecks --
        List<PendingStockCheckItem> stockItems = new ArrayList<>();
        for (BarStockDocDO doc : pdDocs) {
            PendingStockCheckItem item = new PendingStockCheckItem();
            item.setId(doc.getId());
            item.setDocNo(StrUtil.nullToEmpty(doc.getDocNo()));
            item.setBizDate(doc.getBizDate() == null ? "" : doc.getBizDate().toString());
            item.setCreatedByName(resolveStaffName(staffNames, doc.getCreatedBy()));
            item.setCreateTime(doc.getCreateTime());
            item.setRemark(StrUtil.nullToEmpty(doc.getRemark()));
            stockItems.add(item);
        }
        res.setPendingStockChecks(stockItems);

        // -- 3. unsettledTables & pendingClearTables --
        Set<Long> pendingScanOrders = pendingPays.stream()
                .map(BarPaymentDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> swapDiffOrders = swapDiffRows.stream()
                .filter(it -> nz(it.getQuantity()) - nz(it.getVoidQuantity()) > 0)
                .map(BarOrderItemDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> cashCalledOrders = new HashSet<>();
        for (BarLiveEventDO ev : openCashEvents) {
            if (ev.getOrderId() == null) continue;
            BarOrderDO o = activeOrderMap.get(ev.getOrderId());
            if (o != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())
                    && cashCallService.collectOf(ev, o) > 0) {
                cashCalledOrders.add(o.getId());
            }
        }

        List<UnsettledTableItem> unsettled = new ArrayList<>();
        List<PendingClearTableItem> pendingClear = new ArrayList<>();
        Set<Long> handledOrderIds = new HashSet<>();

        // 3a) 在桌物理桌（open_key IS NOT NULL 且 tableId > 0），按物理桌聚合与 getClearBoard 口径严格一致
        List<BarOrderDO> physicalOnTable = activeOrderMap.values().stream()
                .filter(o -> o.getOpenKey() != null && o.getTableId() != null && o.getTableId() > 0)
                .sorted(Comparator.comparing(BarOrderDO::getTableId)
                        .thenComparing(o -> nz(o.getSubNo()))
                        .thenComparing(BarOrderDO::getId))
                .toList();

        if (!physicalOnTable.isEmpty()) {
            Set<Long> tableIds = physicalOnTable.stream().map(BarOrderDO::getTableId).collect(Collectors.toSet());
            Set<Long> physOrderIds = physicalOnTable.stream().map(BarOrderDO::getId).collect(Collectors.toSet());
            Map<Long, BarTableDO> tableMap = tableMapper.selectBatchIds(tableIds).stream()
                    .collect(Collectors.toMap(BarTableDO::getId, t -> t, (a, b) -> a));
            Set<Long> areaIds = tableMap.values().stream().map(BarTableDO::getAreaId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, String> areaMap = areaIds.isEmpty() ? Map.of()
                    : areaMapper.selectBatchIds(areaIds).stream()
                            .collect(Collectors.toMap(BarAreaDO::getId, a -> StrUtil.nullToEmpty(a.getName()), (a, b) -> a));

            Map<Long, Integer> nonGiftLiveByOrder = new HashMap<>();
            Map<Long, Set<Long>> giftBatchIdsByOrder = new HashMap<>();
            for (List<Long> chunk : chunks(physOrderIds)) {
                for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getBatchId,
                                BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity, BarOrderItemDO::getOpenGift)
                        .in(BarOrderItemDO::getOrderId, chunk))) {
                    if (Boolean.TRUE.equals(it.getOpenGift())) {
                        if (it.getBatchId() != null) {
                            giftBatchIdsByOrder.computeIfAbsent(it.getOrderId(), k -> new HashSet<>()).add(it.getBatchId());
                        }
                        continue;
                    }
                    int liveQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                    if (liveQty > 0) {
                        nonGiftLiveByOrder.merge(it.getOrderId(), liveQty, Integer::sum);
                    }
                }
            }
            Set<Long> ordersWithPostpayHistory = new HashSet<>();
            for (List<Long> chunk : chunks(physOrderIds)) {
                for (BarOrderBatchDO b : batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .select(BarOrderBatchDO::getId, BarOrderBatchDO::getOrderId,
                                BarOrderBatchDO::getPrepayPending, BarOrderBatchDO::getPrepayCanceled)
                        .in(BarOrderBatchDO::getOrderId, chunk))) {
                    Set<Long> gSet = giftBatchIdsByOrder.getOrDefault(b.getOrderId(), Set.of());
                    if (!gSet.contains(b.getId()) && !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled())) {
                        ordersWithPostpayHistory.add(b.getOrderId());
                    }
                }
            }
            Set<Long> anyPaymentOrders = new HashSet<>();
            for (List<Long> chunk : chunks(physOrderIds)) {
                paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                                .select(BarPaymentDO::getOrderId)
                                .in(BarPaymentDO::getOrderId, chunk)
                                .in(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING, BarPaymentDO.STATUS_RECEIVED))
                        .forEach(p -> anyPaymentOrders.add(p.getOrderId()));
            }
            Set<Long> linkedParentOrders = physicalOnTable.stream()
                    .map(BarOrderDO::getLinkedOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, Long> openSitCounts = physicalOnTable.stream()
                    .filter(o -> o.getSitId() != null)
                    .collect(Collectors.groupingBy(BarOrderDO::getSitId, Collectors.counting()));

            Map<Long, List<BarOrderDO>> byTable = new LinkedHashMap<>();
            for (BarOrderDO o : physicalOnTable) {
                byTable.computeIfAbsent(o.getTableId(), k -> new ArrayList<>()).add(o);
                handledOrderIds.add(o.getId());
            }

            for (Map.Entry<Long, List<BarOrderDO>> entry : byTable.entrySet()) {
                Long tid = entry.getKey();
                List<BarOrderDO> list = entry.getValue();
                BarTableDO tbl = tableMap.get(tid);
                String tableNo = tbl != null && tbl.getNo() != null ? tbl.getNo() : StrUtil.nullToEmpty(list.get(0).getTableNo());
                String areaName = tbl != null && tbl.getAreaId() != null ? areaMap.getOrDefault(tbl.getAreaId(), "") : "";

                int paidCnt = 0;
                int emptyOpenCnt = 0;
                int openCnt = 0;
                int apprCnt = 0;
                boolean hasSwapDiff = false;
                boolean hasPendingScan = false;
                boolean hasCashCall = false;
                boolean hasOverpaid = false;
                int totalAmt = 0;
                int unpaidAmt = 0;
                int openPaidReadyCnt = 0;
                List<BarOrderDO> openPaidReadyList = new ArrayList<>();
                int groupMinGap = 0;
                BarOrderDO firstOpen = null;
                BarOrderDO firstOrder = list.get(0);

                for (BarOrderDO o : list) {
                    apprCnt += pendingApprByOrder.getOrDefault(o.getId(), 0L).intValue();
                    if (swapDiffOrders.contains(o.getId())) hasSwapDiff = true;
                    if (pendingScanOrders.contains(o.getId())) hasPendingScan = true;
                    if (cashCalledOrders.contains(o.getId())) hasCashCall = true;
                    if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                        paidCnt++;
                        totalAmt += Math.max(0, nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
                    } else {
                        BarPayService.Quote q = payService.quote(o);
                        if (q.getNormalDue() < 0) hasOverpaid = true;
                        if (payService.isFullyPaidReadyToClear(o, q)) {
                            paidCnt++;
                            openPaidReadyCnt++;
                            openPaidReadyList.add(o);
                            totalAmt += Math.max(0, nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
                        } else if (!BarSettleService.inReopen(o)
                                && nz(o.getPaidAmount()) == 0
                                && nz(o.getRefundAmount()) == 0
                                && nz(o.getDepositAmount()) == 0
                                && o.getLinkedOrderId() == null
                                && !linkedParentOrders.contains(o.getId())
                                && !(o.getSitId() != null && openSitCounts.getOrDefault(o.getSitId(), 0L) > 1
                                        && !Boolean.TRUE.equals(o.getMinWaived()) && nz(o.getMinSpend()) > 0)
                                && nonGiftLiveByOrder.getOrDefault(o.getId(), 0) == 0
                                && !anyPaymentOrders.contains(o.getId())
                                && (allowPostpayCancel || !ordersWithPostpayHistory.contains(o.getId()))) {
                            emptyOpenCnt++;
                        } else {
                            openCnt++;
                            if (firstOpen == null) firstOpen = o;
                            unpaidAmt += Math.max(0, q.getRemaining());
                        }
                    }
                }
                if (openCnt == 0 && openPaidReadyCnt >= 1) {
                    Set<Long> checkedSits = new HashSet<>();
                    for (BarOrderDO ro : openPaidReadyList) {
                        if (ro.getSitId() != null && checkedSits.add(ro.getSitId())) {
                            int gap = minSpendService.groupShortfall(ro);
                            if (gap > 0) groupMinGap += gap;
                        }
                    }
                    if (groupMinGap > 0) unpaidAmt += groupMinGap;
                }

                if (openCnt == 0 && groupMinGap == 0 && apprCnt == 0 && !hasSwapDiff && !hasPendingScan && !hasCashCall && !hasOverpaid) {
                    PendingClearTableItem pc = new PendingClearTableItem();
                    pc.setTableId(tid);
                    pc.setTableNo(tableNo);
                    pc.setAreaName(areaName);
                    pc.setOrderCount(list.size());
                    pc.setTotalAmountFen(hideOrderAmount ? 0 : totalAmt);
                    pc.setAmountMasked(hideOrderAmount);
                    pc.setEmptyOnly(paidCnt == 0 && emptyOpenCnt > 0);
                    pc.setReason(pc.isEmptyOnly() ? "开台未点单待清台" : "已结清待清台");
                    pendingClear.add(pc);
                } else {
                    BarOrderDO focus = firstOpen != null ? firstOpen : firstOrder;
                    String focusCardId = (focus.getSubNo() != null && focus.getSubNo() > 0)
                            ? (tableNo + "-拼" + focus.getSubNo()) : tableNo;
                    UnsettledTableItem u = new UnsettledTableItem();
                    u.setSource("order");
                    u.setTableId(tid);
                    u.setTableNo(tableNo);
                    u.setAreaName(areaName);
                    u.setOrderId(focus.getId());
                    u.setFocusCardId(focusCardId);
                    u.setOnTable(true);
                    u.setQuickOrder(false);
                    u.setReopened(BarSettleService.inReopen(focus));
                    u.setUnpaidAmountFen(hideOrderAmount ? 0 : unpaidAmt);
                    u.setAmountMasked(hideOrderAmount);
                    u.setReason(resolvePhysicalBlockReason(apprCnt, hasSwapDiff, hasPendingScan, hasCashCall,
                            hasOverpaid, groupMinGap, paidCnt, openCnt, allowPostpayCancel, firstOpen,
                            ordersWithPostpayHistory, unpaidAmt));
                    unsettled.add(u);
                }
            }
        }

        // 3b) 非物理在桌 STATUS_OPEN 订单：吧台直点单（open_key IS NULL, table_id=0）与离桌反结账单（open_key IS NULL, reopenCount>0）
        for (BarOrderDO o : activeOrderMap.values()) {
            if (handledOrderIds.contains(o.getId())) continue;
            handledOrderIds.add(o.getId());
            BarPayService.Quote q = payService.quote(o);
            boolean inReopen = BarSettleService.inReopen(o);
            boolean hasPendingScan = pendingScanOrders.contains(o.getId());
            boolean hasSwapDiff = swapDiffOrders.contains(o.getId());
            boolean hasCashCall = cashCalledOrders.contains(o.getId());
            boolean hasAppr = pendingApprByOrder.getOrDefault(o.getId(), 0L) > 0;
            boolean paidNotClosed = payService.isFullyPaidReadyToClear(o, q);
            boolean hasDebtOrDue = q.getRemaining() > 0 || q.getNormalDue() != 0 || q.getSetDue() > 0;
            if (!hasDebtOrDue && !inReopen && !hasPendingScan && !hasSwapDiff && !hasCashCall && !hasAppr && !paidNotClosed) {
                continue;
            }
            UnsettledTableItem u = new UnsettledTableItem();
            u.setSource("order");
            u.setTableId(o.getTableId());
            u.setTableNo(StrUtil.blankToDefault(o.getTableNo(), o.isQuickOrder() ? ("直点#" + o.getId()) : ("单#" + o.getId())));
            u.setAreaName(o.isQuickOrder() ? "吧台直点" : "");
            u.setOrderId(o.getId());
            u.setFocusCardId(u.getTableNo());
            u.setOnTable(false);
            u.setQuickOrder(o.isQuickOrder());
            u.setReopened(inReopen);
            u.setUnpaidAmountFen(hideOrderAmount ? 0 : Math.max(0, q.getRemaining()));
            u.setAmountMasked(hideOrderAmount);
            if (hasAppr) {
                u.setReason("有待处理审批");
            } else if (hasSwapDiff) {
                u.setReason("换品待补差未付清");
            } else if (hasPendingScan) {
                u.setReason("扫码支付处理中");
            } else if (hasCashCall) {
                u.setReason("待收现金呼叫中");
            } else if (inReopen) {
                u.setReason("反结账中未重新结清");
            } else if (q.getNormalDue() < 0) {
                u.setReason("多收待退款");
            } else if (q.getSetDue() > 0) {
                u.setReason("团购套餐待核券");
            } else if (paidNotClosed) {
                u.setReason("已付待结清归档");
            } else {
                u.setReason(o.isQuickOrder() ? "吧台直点单未结算" : "订单未结算");
            }
            unsettled.add(u);
        }

        // 3c) 兜底：挂在非活跃单上的滞留在途扫码或有效换品待补差
        Set<Long> orphanOrderIds = new LinkedHashSet<>();
        for (Long oid : pendingScanOrders) {
            if (!handledOrderIds.contains(oid)) orphanOrderIds.add(oid);
        }
        for (Long oid : swapDiffOrders) {
            if (!handledOrderIds.contains(oid)) orphanOrderIds.add(oid);
        }
        for (Long oid : orphanOrderIds) {
            BarOrderDO o = extraOrderMap.get(oid);
            if (o != null && (Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())
                    || Integer.valueOf(BarOrderDO.STATUS_MERGED).equals(o.getStatus()))) {
                continue;
            }
            UnsettledTableItem u = new UnsettledTableItem();
            u.setSource("order");
            u.setTableId(o == null ? null : o.getTableId());
            u.setTableNo(o == null ? ("单#" + oid) : StrUtil.blankToDefault(o.getTableNo(), "单#" + oid));
            u.setOrderId(oid);
            u.setFocusCardId(u.getTableNo());
            u.setOnTable(false);
            u.setQuickOrder(o != null && o.isQuickOrder());
            u.setReopened(false);
            u.setUnpaidAmountFen(0);
            u.setAmountMasked(hideOrderAmount);
            u.setReason(pendingScanOrders.contains(oid) ? "扫码支付处理中" : "换品待补差未付清");
            unsettled.add(u);
        }

        // -- 4. 通道流水阻断分流：BIZ_ORDER 归 unsettledTables，BIZ_MEMBER_TOPUP 归 pendingTopups --
        List<PendingTopupItem> topupItems = new ArrayList<>();
        for (BarPayChannelTxnDO txn : pendingChannelTxns) {
            int kind = txn.getKind() == null ? 0 : txn.getKind();
            int st = txn.getStatus() == null ? -1 : txn.getStatus();
            int scene = txn.getBizScene() == null ? 0 : txn.getBizScene();

            if (kind == BarPayChannelTxnDO.KIND_PAY && st == BarPayChannelTxnDO.PAY_ORPHAN) {
                // 孤儿单已原路退完则不再锁死日结
                if (Integer.valueOf(BarPayChannelTxnDO.ORPHAN_REFUND_DONE).equals(txn.getOrphanRefundStatus())) {
                    continue;
                }
                if (scene == BarPayChannelTxnDO.BIZ_MEMBER_TOPUP) {
                    PendingTopupItem item = new PendingTopupItem();
                    item.setSource("channel_orphan");
                    item.setId(txn.getId());
                    item.setTxnNo(StrUtil.nullToEmpty(txn.getTxnNo()));
                    item.setAmountFen(hideTopupAmount ? 0 : nz(txn.getAmount()));
                    item.setAmountMasked(hideTopupAmount);
                    item.setCanClose(false);
                    item.setStatusText("扫码储值孤儿单待原路退回");
                    item.setCreatedAt(txn.getCreateTime());
                    topupItems.add(item);
                } else {
                    BarOrderDO o = txn.getOrderId() == null ? null
                            : activeOrderMap.getOrDefault(txn.getOrderId(), extraOrderMap.get(txn.getOrderId()));
                    UnsettledTableItem u = new UnsettledTableItem();
                    u.setSource("channel_orphan");
                    u.setTxnId(txn.getId());
                    u.setOrderId(txn.getOrderId() == null ? 0L : txn.getOrderId());
                    u.setTableNo(o != null && StrUtil.isNotBlank(o.getTableNo()) ? o.getTableNo() : ("通道单#" + txn.getId()));
                    u.setFocusCardId(u.getTableNo());
                    u.setOnTable(false);
                    u.setUnpaidAmountFen(hideOrderAmount ? 0 : nz(txn.getAmount()));
                    u.setAmountMasked(hideOrderAmount);
                    u.setReason("扫码异常孤儿单待原路退回");
                    unsettled.add(u);
                }
                continue;
            }

            if (kind == BarPayChannelTxnDO.KIND_PAY && st == BarPayChannelTxnDO.PAY_PENDING) {
                if (scene == BarPayChannelTxnDO.BIZ_MEMBER_TOPUP) {
                    PendingTopupItem item = new PendingTopupItem();
                    item.setSource("channel_topup");
                    item.setId(txn.getId());
                    item.setTxnNo(StrUtil.nullToEmpty(txn.getTxnNo()));
                    item.setAmountFen(hideTopupAmount ? 0 : nz(txn.getAmount()));
                    item.setAmountMasked(hideTopupAmount);
                    item.setCanClose(true);
                    item.setStatusText("扫码储值支付中");
                    item.setCreatedAt(txn.getCreateTime());
                    topupItems.add(item);
                } else if (txn.getPaymentId() == null || txn.getPaymentId() == 0L) {
                    // 独立意图在途支付（payment_id=0，未写 bar_payment，避免与 bar_payment 重复统计；按 guestMeta 区分跨桌赠酒与客人预付）
                    boolean isGiftIntent = txn.getGuestMeta() != null && txn.getGuestMeta().contains("\"gift_intent\"");
                    BarOrderDO o = txn.getOrderId() == null ? null
                            : activeOrderMap.getOrDefault(txn.getOrderId(), extraOrderMap.get(txn.getOrderId()));
                    UnsettledTableItem u = new UnsettledTableItem();
                    u.setSource("channel_gift");
                    u.setTxnId(txn.getId());
                    u.setOrderId(txn.getOrderId() == null ? 0L : txn.getOrderId());
                    u.setTableNo(o != null && StrUtil.isNotBlank(o.getTableNo())
                            ? o.getTableNo() : ((isGiftIntent ? "赠酒单#" : "扫码单#") + txn.getId()));
                    u.setFocusCardId(u.getTableNo());
                    u.setOnTable(false);
                    u.setUnpaidAmountFen(hideOrderAmount ? 0 : nz(txn.getAmount()));
                    u.setAmountMasked(hideOrderAmount);
                    u.setCanClose(true);
                    u.setReason(isGiftIntent ? "跨桌赠酒支付处理中" : "客人扫码支付处理中");
                    unsettled.add(u);
                }
                continue;
            }

            if ((kind == BarPayChannelTxnDO.KIND_REFUND || kind == BarPayChannelTxnDO.KIND_ORPHAN_REFUND)
                    && (st == BarPayChannelTxnDO.REFUND_PENDING || st == BarPayChannelTxnDO.REFUND_CHANNEL_DONE)) {
                String label = st == BarPayChannelTxnDO.REFUND_CHANNEL_DONE ? "通道已退待本地记账" : "通道退款处理中";
                if (scene == BarPayChannelTxnDO.BIZ_MEMBER_TOPUP) {
                    PendingTopupItem item = new PendingTopupItem();
                    item.setSource("channel_refund");
                    item.setId(txn.getId());
                    item.setTxnNo(StrUtil.nullToEmpty(txn.getTxnNo()));
                    item.setAmountFen(hideTopupAmount ? 0 : nz(txn.getAmount()));
                    item.setAmountMasked(hideTopupAmount);
                    item.setCanClose(false);
                    item.setStatusText("储值" + label);
                    item.setCreatedAt(txn.getCreateTime());
                    topupItems.add(item);
                } else {
                    BarOrderDO o = txn.getOrderId() == null ? null
                            : activeOrderMap.getOrDefault(txn.getOrderId(), extraOrderMap.get(txn.getOrderId()));
                    UnsettledTableItem u = new UnsettledTableItem();
                    u.setSource("channel_refund");
                    u.setTxnId(txn.getId());
                    u.setOrderId(txn.getOrderId() == null ? 0L : txn.getOrderId());
                    u.setTableNo(o != null && StrUtil.isNotBlank(o.getTableNo()) ? o.getTableNo() : ("退款单#" + txn.getId()));
                    u.setFocusCardId(u.getTableNo());
                    u.setOnTable(false);
                    u.setUnpaidAmountFen(hideOrderAmount ? 0 : nz(txn.getAmount()));
                    u.setAmountMasked(hideOrderAmount);
                    u.setReason("扫码" + label);
                    unsettled.add(u);
                }
            }
        }

        // -- 5. 会员储值撤回退款中（bar_member_txn undo_status=1；手机号强制脱敏防公用平板泄密） --
        if (!undoingMemberTxns.isEmpty()) {
            Set<Long> cardIds = undoingMemberTxns.stream().map(BarMemberTxnDO::getCardId)
                    .filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarMemberCardDO> cardMap = cardIds.isEmpty() ? Map.of()
                    : memberCardMapper.selectBatchIds(cardIds).stream()
                            .collect(Collectors.toMap(BarMemberCardDO::getId, c -> c, (a, b) -> a));
            for (BarMemberTxnDO txn : undoingMemberTxns) {
                BarMemberCardDO card = txn.getCardId() == null ? null : cardMap.get(txn.getCardId());
                PendingTopupItem item = new PendingTopupItem();
                item.setSource("member_undo");
                item.setId(txn.getId());
                item.setCardId(txn.getCardId());
                item.setTxnNo(StrUtil.nullToEmpty(txn.getChannelTxnNo()));
                item.setCustomerName(card == null ? "" : StrUtil.nullToEmpty(card.getName()));
                item.setCustomerPhone(card == null ? "" : maskPhone(card.getPhone()));
                item.setAmountFen(hideTopupAmount ? 0 : Math.abs(nz(txn.getPrincipalDelta())));
                item.setAmountMasked(hideTopupAmount);
                item.setCanClose(false);
                item.setStatusText("储值撤回退款中");
                item.setCreatedAt(txn.getOperatedAt());
                topupItems.add(item);
            }
        }

        unsettled.sort(Comparator.comparing(UnsettledTableItem::isQuickOrder)
                .thenComparing(UnsettledTableItem::getTableNo, Comparator.nullsLast(String::compareTo)));
        pendingClear.sort(Comparator.comparing(PendingClearTableItem::getTableNo, Comparator.nullsLast(String::compareTo)));
        res.setUnsettledTables(unsettled);
        res.setPendingClearTables(pendingClear);
        res.setPendingTopups(topupItems);

        int totalBlockers = approvalItems.size() + stockItems.size() + unsettled.size()
                + pendingClear.size() + topupItems.size();
        res.setTotalBlockerCount(totalBlockers);
        res.setCanDailyClose(totalBlockers == 0);
        return res;
    }

    /**
     * 落库前零锁轻量探针（全索引 SELECT id ... LIMIT 1，空阻断场景 <1ms 且 0 FOR SHARE 死锁风险）：
     * 命中任意一条候选行时由调用方触发精确 inspectBlockers 复判，彻底杜绝假阳性与窄窗口漏拦。
     */
    private boolean hasAnyLateBlockerHint() {
        if (orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .select(BarOrderDO::getId)
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .select(BarOrderDO::getId)
                .isNotNull(BarOrderDO::getOpenKey)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (paymentMapper.selectOne(new LambdaQueryWrapperX<BarPaymentDO>()
                .select(BarPaymentDO::getId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (stockDocMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                .select(BarStockDocDO::getId)
                .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_PD)
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (voidRequestMapper.selectOne(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .select(BarVoidRequestDO::getId)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (moduleService.everOn(BarModules.WINE) && wineMapper.selectOne(new LambdaQueryWrapperX<BarWineDO>()
                .select(BarWineDO::getId)
                .eq(BarWineDO::getStatus, BarWineDO.STATUS_PENDING_AUDIT)
                .last("LIMIT 1")) != null) {
            return true;
        }
        if (payChannelTxnMapper.selectOne(new LambdaQueryWrapperX<BarPayChannelTxnDO>()
                .select(BarPayChannelTxnDO::getId)
                .in(BarPayChannelTxnDO::getBizScene, BarPayChannelTxnDO.BIZ_ORDER, BarPayChannelTxnDO.BIZ_MEMBER_TOPUP)
                .in(BarPayChannelTxnDO::getStatus,
                        BarPayChannelTxnDO.PAY_PENDING,
                        BarPayChannelTxnDO.PAY_ORPHAN,
                        BarPayChannelTxnDO.REFUND_PENDING,
                        BarPayChannelTxnDO.REFUND_CHANNEL_DONE)
                .and(w -> w.isNull(BarPayChannelTxnDO::getOrphanRefundStatus)
                        .or().ne(BarPayChannelTxnDO::getOrphanRefundStatus, BarPayChannelTxnDO.ORPHAN_REFUND_DONE))
                .last("LIMIT 1")) != null) {
            return true;
        }
        return memberTxnMapper.selectOne(new LambdaQueryWrapperX<BarMemberTxnDO>()
                .select(BarMemberTxnDO::getId)
                .eq(BarMemberTxnDO::getUndoStatus, 1)
                .last("LIMIT 1")) != null;
    }

    private String acquireEodLock(String key) {
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + EOD_LOCK_WAIT_MS;
        while (true) {
            if (redis == null) {
                if (localLocks.putIfAbsent(key, token) == null) {
                    return token;
                }
            } else {
                try {
                    Boolean ok = redis.opsForValue().setIfAbsent(key, token, EOD_LOCK_TTL);
                    if (Boolean.TRUE.equals(ok)) {
                        return token;
                    }
                } catch (Exception e) {
                    // Fail-Closed：Redis 异常时拒绝并发日结
                    return null;
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private void releaseEodLock(String key, String token) {
        if (token == null) return;
        if (redis == null) {
            localLocks.remove(key, token);
            return;
        }
        try {
            redis.execute(UNLOCK_LUA, List.of(key), token);
        } catch (Exception ignored) {}
    }

    private static boolean sameCloseRequest(BarDailyCloseDO existed, Long operatorId,
                                            Integer cashCountedFen, Long expectedShiftId) {
        return Objects.equals(existed.getOperatorId(), operatorId == null ? 0L : operatorId)
                && Objects.equals(existed.getCashCounted(), cashCountedFen)
                && (expectedShiftId == null || Objects.equals(existed.getShiftId(), expectedShiftId));
    }

    private static EodCloseResult toCloseResult(BarDailyCloseDO row, boolean isOwner,
                                                boolean canSeeBizReport, boolean alreadyDone) {
        EodCloseResult out = new EodCloseResult();
        out.setId(row.getId());
        out.setBizDate(row.getBizDate() == null ? "" : row.getBizDate().toString());
        out.setShiftId(row.getShiftId());
        out.setShiftClosed(row.getShiftId() != null);
        out.setCashCountedFen(row.getCashCounted());
        // Helium P2-2：严守盲盘红线，仅店主返回应有现金；非店主返回差额与实点现金（与 blindClose 口径对齐）
        out.setCashExpectedFen(isOwner ? row.getCashExpected() : null);
        out.setCashDiffFen(row.getCashDiff());
        if (canSeeBizReport) {
            out.setTurnoverFen(row.getTurnoverFen());
            out.setActualRevFen(row.getActualRevFen());
            out.setTotalReceivedFen(row.getTotalReceivedFen());
        }
        out.setClosedAt(row.getClosedAt());
        out.setAlreadyDone(alreadyDone);
        return out;
    }

    private static String buildBlockedSummary(EodCheckResult c) {
        List<String> parts = new ArrayList<>();
        if (!c.getPendingApprovals().isEmpty()) parts.add("待处理审批 " + c.getPendingApprovals().size() + " 项");
        if (!c.getPendingStockChecks().isEmpty()) parts.add("待审核盘点单 " + c.getPendingStockChecks().size() + " 张");
        if (!c.getUnsettledTables().isEmpty()) parts.add("未结/处理中订单 " + c.getUnsettledTables().size() + " 项");
        if (!c.getPendingClearTables().isEmpty()) parts.add("已付待清台 " + c.getPendingClearTables().size() + " 桌");
        if (!c.getPendingTopups().isEmpty()) parts.add("未完成会员充值/退款 " + c.getPendingTopups().size() + " 笔");
        return String.join("、", parts);
    }

    private static String resolvePhysicalBlockReason(int apprCnt, boolean hasSwapDiff, boolean hasPendingScan,
                                                     boolean hasCashCall, boolean hasOverpaid, int groupMinGap,
                                                     int paidCnt, int openCnt, boolean allowPostpayCancel,
                                                     BarOrderDO firstOpen, Set<Long> ordersWithPostpayHistory,
                                                     int unpaidAmt) {
        if (apprCnt > 0) return "有 " + apprCnt + " 项待审核";
        if (hasSwapDiff) return "换品待补差未付清";
        if (hasPendingScan) return "扫码支付处理中";
        if (hasCashCall) return "待收现金呼叫中";
        if (hasOverpaid) return "多收待退款";
        if (groupMinGap > 0) return "整桌低消差额未补齐";
        if (paidCnt > 0 && openCnt > 0) return "拼台还有 " + openCnt + " 单未结算";
        if (firstOpen != null && BarSettleService.inReopen(firstOpen)) return "反结账中未重新结清";
        if (!allowPostpayCancel && firstOpen != null && ordersWithPostpayHistory.contains(firstOpen.getId()) && unpaidAmt == 0) {
            return "有后结账订单记录，需先核查处理";
        }
        return !allowPostpayCancel ? "有未结后结账订单" : "有订单未结算";
    }

    private static String reqTypeLabel(int reqType) {
        return switch (reqType) {
            case BarVoidRequestDO.TYPE_SWAP -> "换品审批";
            case BarVoidRequestDO.TYPE_OVER_GIFT -> "超额赠酒";
            case BarVoidRequestDO.TYPE_WINE_IN -> "存酒入库审批";
            default -> "退品审批";
        };
    }

    private String resolveStaffName(Map<Long, String> cache, Long userId) {
        return userId == null ? "" : cache.computeIfAbsent(userId, staffNameService::getNickname);
    }

    private static <T> List<List<T>> chunks(Collection<T> source) {
        List<T> list = source instanceof List<T> l ? l : new ArrayList<>(source);
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CHUNK_SIZE) {
            out.add(list.subList(i, Math.min(i + CHUNK_SIZE, list.size())));
        }
        return out;
    }

    private static String maskPhone(String phone) {
        if (phone == null) return "";
        String s = phone.trim();
        if (s.length() >= 7) {
            return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
        }
        return s;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ========== DTO / Result ==========

    @Data
    public static class EodCheckResult {
        private boolean hasOpenShift;
        private Long openShiftId;
        private Integer openShiftFloatFen;
        private String bizDate;
        private boolean canDailyClose;
        private int totalBlockerCount;
        private LocalDateTime lastClosedAt;
        private List<PendingApprovalItem> pendingApprovals = new ArrayList<>();
        private List<PendingStockCheckItem> pendingStockChecks = new ArrayList<>();
        private List<UnsettledTableItem> unsettledTables = new ArrayList<>();
        private List<PendingClearTableItem> pendingClearTables = new ArrayList<>();
        private List<PendingTopupItem> pendingTopups = new ArrayList<>();
    }

    @Data
    public static class PendingApprovalItem {
        private Long id;
        private Long orderId;
        private String tableNo;
        private int reqType;
        private String reqTypeLabel;
        private String reason;
        private String applicantName;
        private LocalDateTime appliedAt;
    }

    @Data
    public static class PendingStockCheckItem {
        private Long id;
        private String docNo;
        private String bizDate;
        private String createdByName;
        private LocalDateTime createTime;
        private String remark;
    }

    @Data
    public static class UnsettledTableItem {
        /** order | channel_gift | channel_orphan | channel_refund */
        private String source = "order";
        private Long txnId;
        private Long tableId;
        private String tableNo;
        private String areaName;
        private Long orderId;
        private String focusCardId;
        private boolean onTable;
        private boolean quickOrder;
        private boolean reopened;
        private int unpaidAmountFen;
        private boolean amountMasked;
        private boolean canClose;
        private String reason;
    }

    @Data
    public static class PendingClearTableItem {
        private Long tableId;
        private String tableNo;
        private String areaName;
        private int orderCount;
        private int totalAmountFen;
        private boolean amountMasked;
        private boolean emptyOnly;
        private String reason;
    }

    @Data
    public static class PendingTopupItem {
        /** channel_topup | channel_orphan | channel_refund | member_undo */
        private String source;
        private Long id;
        private Long cardId;
        private String txnNo;
        private String customerName;
        private String customerPhone;
        private int amountFen;
        private boolean amountMasked;
        private boolean canClose;
        private String statusText;
        private LocalDateTime createdAt;
    }

    @Data
    public static class EodCloseResult {
        private Long id;
        private String bizDate;
        private Long shiftId;
        private boolean shiftClosed;
        private Integer cashCountedFen;
        private Integer cashExpectedFen;
        private Integer cashDiffFen;
        private Long turnoverFen;
        private Long actualRevFen;
        private Long totalReceivedFen;
        private LocalDateTime closedAt;
        private boolean alreadyDone;
    }

}
