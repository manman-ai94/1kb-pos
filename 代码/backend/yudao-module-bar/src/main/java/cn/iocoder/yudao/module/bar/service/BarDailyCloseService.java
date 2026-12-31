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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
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
@Slf4j
@Service
public class BarDailyCloseService {

    private static final int CHUNK_SIZE = 500;
    private static final String EOD_LOCK_PREFIX = "bar:eod:close:";
    private static final String DB_EOD_LOCK_PREFIX = "bar:eod:";
    private static final String EOD_LAST_CLOSED_PREFIX = "bar:eod:last_closed:";
    private static final long EOD_LAST_CLOSED_TTL_SEC = 120L;
    private static final Duration EOD_LOCK_TTL = Duration.ofSeconds(30);
    private static final Duration EOD_CATCHUP_LOCK_TTL = Duration.ofSeconds(120);
    private static final Duration EOD_SHIFT_OPEN_LOCK_TTL = Duration.ofSeconds(10);
    private static final long EOD_CATCHUP_MAX_DAYS = 366L;
    private static final long EOD_LOCK_WAIT_MS = 1500L;
    private static final long EOD_SHIFT_OPEN_WAIT_MS = 3000L;
    private static final BarReportService.DayFinancialSnap ZERO_SNAP = new BarReportService.DayFinancialSnap(0L, 0L, 0L);
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    /** 单调推进记录已提交日结提示（格式 YYYY-MM-DD:rowId），仅在更新日期 >= 现值时覆写 */
    private static final DefaultRedisScript<Long> UPDATE_LAST_CLOSED_LUA = new DefaultRedisScript<>(
            "local cur = redis.call('GET', KEYS[1]); "
                    + "if (not cur) or (string.sub(cur, 1, 10) <= string.sub(ARGV[1], 1, 10)) then "
                    + "redis.call('SET', KEYS[1], ARGV[1], 'EX', tonumber(ARGV[2])); return 1; end; return 0",
            Long.class);
    /** Redis 缺失时的进程内兜底互斥锁，杜绝静默无锁并发 */
    private final ConcurrentHashMap<String, String> localLocks = new ConcurrentHashMap<>();
    /**
     * 单店 EOD 互斥锁句柄（1.5.0 L3+ P1-1）：
     * - 正常态：Redis UUID+Lua 分布式锁；
     * - Redis 异常降级态：MySQL GET_LOCK('bar:eod:<tenant>', timeoutSec) / RELEASE_LOCK（严禁静默无锁）；
     * - 无 Redis 且无 DataSource 单测态：进程内 ConcurrentHashMap 锁兜底。
     */
    static final class EodLock {
        enum Mode { REDIS, DB, LOCAL }
        final Mode mode;
        final String key;
        final String token;
        final Connection dbConn;
        final boolean borrowedConn;

        private EodLock(Mode mode, String key, String token, Connection dbConn, boolean borrowedConn) {
            this.mode = mode;
            this.key = key;
            this.token = token;
            this.dbConn = dbConn;
            this.borrowedConn = borrowedConn;
        }

        static EodLock redis(String key, String token) {
            return new EodLock(Mode.REDIS, key, token, null, false);
        }

        static EodLock db(String lockName, Connection conn, boolean borrowedConn) {
            return new EodLock(Mode.DB, lockName, null, conn, borrowedConn);
        }

        static EodLock local(String key, String token) {
            return new EodLock(Mode.LOCAL, key, token, null, false);
        }
    }

    /** 近期已提交日结提示（用于单连接穿透外层 RR ReadView，零 REQUIRES_NEW 连接池风险） */
    record ClosedDateHint(Long id, LocalDate bizDate) {}
    private record TimedClosedHint(Long id, LocalDate bizDate, long expireAtMs) {}
    private final ConcurrentHashMap<Long, TimedClosedHint> localLastClosed = new ConcurrentHashMap<>();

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
    private BarBizDayService bizDayService;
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
    @Autowired(required = false)
    private DataSource dataSource;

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
     * 1.5.0 Slice 4（L3 双红队 P0-2）+ L3+ P1-1：供开班 / 自动开班获取单店 EOD 互斥锁（Redis 优先，异常自动降级 MySQL GET_LOCK），
     * 彻底杜绝 Redis 抖动导致整店无法开班与无锁 Write Skew 窗口。
     */
    EodLock acquireEodLockForShiftOpen(Long tenantId) {
        return acquireEodLock(tenantId, EOD_SHIFT_OPEN_LOCK_TTL, EOD_SHIFT_OPEN_WAIT_MS);
    }

    /** 1.5.0 L3+ P1-3：供充值转单 / 改人获取单店 EOD 互斥锁（复用 P1-1 降级锁），消除与无班日结的 RR 写偏斜 */
    EodLock acquireEodLockForTopupMutation(Long tenantId) {
        return acquireEodLock(tenantId, EOD_SHIFT_OPEN_LOCK_TTL, EOD_SHIFT_OPEN_WAIT_MS);
    }

    /** 在事务提交后、释放 Redis EOD 锁前写入近期已提交日结提示，供同连接穿透外层 RR ReadView */
    private void recordLastClosedDateHint(Long tenantId, Long rowId, LocalDate bizDate) {
        if (tenantId == null || rowId == null || bizDate == null) {
            return;
        }
        long expMs = System.currentTimeMillis() + EOD_LAST_CLOSED_TTL_SEC * 1000L;
        localLastClosed.compute(tenantId, (k, cur) -> {
            if (cur == null || cur.expireAtMs() < System.currentTimeMillis() || !bizDate.isBefore(cur.bizDate())) {
                return new TimedClosedHint(rowId, bizDate, expMs);
            }
            return cur;
        });
        if (redis != null) {
            try {
                redis.execute(UPDATE_LAST_CLOSED_LUA,
                        List.of(EOD_LAST_CLOSED_PREFIX + tenantId),
                        bizDate + ":" + rowId,
                        String.valueOf(EOD_LAST_CLOSED_TTL_SEC));
            } catch (Exception ignored) {
                // DB 已提交且本地提示已落盘，忽略 Redis 次级提示写入抖动
            }
        }
    }

    ClosedDateHint getRecentClosedHint(Long tenantId) {
        if (tenantId == null) {
            return null;
        }
        ClosedDateHint best = null;
        long nowMs = System.currentTimeMillis();
        TimedClosedHint loc = localLastClosed.get(tenantId);
        if (loc != null) {
            if (loc.expireAtMs() >= nowMs) {
                best = new ClosedDateHint(loc.id(), loc.bizDate());
            } else {
                localLastClosed.remove(tenantId, loc);
            }
        }
        if (redis != null) {
            try {
                String raw = redis.opsForValue().get(EOD_LAST_CLOSED_PREFIX + tenantId);
                if (raw != null && raw.length() > 11 && raw.charAt(10) == ':') {
                    LocalDate d = LocalDate.parse(raw.substring(0, 10));
                    long id = Long.parseLong(raw.substring(11));
                    if (best == null || d.isAfter(best.bizDate())) {
                        best = new ClosedDateHint(id, d);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return best;
    }

    void clearRecentClosedHint(Long tenantId) {
        if (tenantId == null) {
            return;
        }
        localLastClosed.remove(tenantId);
        if (redis != null) {
            try {
                redis.delete(EOD_LAST_CLOSED_PREFIX + tenantId);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * READ_COMMITTED 下对 uk_tenant_open(tenant_id, 1) 执行零等待当前读（FOR SHARE NOWAIT）：
     * - 无开放班且无并发未提交 insertAuto：零锁、零 Gap Lock、零 Supremum Lock，立即返回 null；
     * - 并发业务事务刚插完未提交 bar_shift(open_key=1)：立即抛 CannotAcquireLockException -> 转 SHIFT_BUSY 中止日结，
     *   既彻底封死未提交事务 Write Skew 窗口，又绝不在持 Redis EOD 锁期间阻塞等待 DB 行锁（零死锁环）。
     */
    private BarShiftDO probeOpenShiftForShareNowait() {
        try {
            return shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                    .eq(BarShiftDO::getOpenKey, 1)
                    .last("FOR SHARE NOWAIT"));
        } catch (CannotAcquireLockException e) {
            throw exception(SHIFT_BUSY);
        }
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
        LocalDateTime now = LocalDateTime.now();
        LocalDate naturalToday = BarBizDayService.naturalDate(now);
        BarShiftDO openShift = shiftService.getOpen();
        boolean allowPostpayCancel = shopSettingService.postpayAllowCancel();
        LocalDate bizDate = openShift != null
                ? BarBizDayService.bizDateOf(openShift)
                : bizDayService.todayWithoutOpenShift(now);
        BarBizDayService.LagInfo lagInfo = bizDayService.inspectLag(openShift, now);
        int lagDays = lagInfo.lagDays();
        boolean preAdvanced = bizDate.isAfter(naturalToday);
        EodCheckResult res = inspectBlockers(allowPostpayCancel, perms);
        res.setHasOpenShift(openShift != null);
        res.setOpenShiftId(openShift == null ? null : openShift.getId());
        res.setOpenShiftFloatFen(openShift == null ? null : nz(openShift.getFloatAmount()));
        res.setBizDate(bizDate.toString());
        res.setCatchupFromBizDate(lagInfo.catchupFrom().toString());
        res.setNaturalBizDate(naturalToday.toString());
        res.setBizLagDays(lagDays);
        res.setPreAdvanced(preAdvanced);
        res.setMaxCatchupTargetDate(naturalToday.plusDays(1).toString());
        res.setNextBizDateIfClosed(bizDate.plusDays(1).toString());
        // 1.5.0 #11：若当前营业日已超前于自然营业日（preAdvanced=true），严禁再次日结，须走普通盲盘交班
        res.setCanDailyClose(res.getTotalBlockerCount() == 0 && !preAdvanced);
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
     * POST /bar/shift/eod-close：执行手工收银日结（Redis 单店串行锁 + READ_COMMITTED + PK 行锁 + 盲盘交班 + 幂等落库 + 营业日推进+1）。
     */
    public EodCloseResult eodClose(Integer cashCountedFen, Long expectedShiftId, String requestId) {
        return eodCloseInternal(cashCountedFen, expectedShiftId, requestId, BarDailyCloseDO.SOURCE_MANUAL, false);
    }

    /**
     * 1.5.0 Slice 4（P0-11）：供 BarShopAutoScheduleJob 定时自动日结统一调用。
     * 复用完整 4 类+待清台体检 + Redis 单店锁 + cashExpected==0 强校验 + operatorId=0L 无 NPE + close_source=2 落库。
     */
    public EodCloseResult runScheduledAutoClose(LocalDateTime now) {
        LocalDateTime refNow = now != null ? now : LocalDateTime.now();
        LocalDate naturalToday = BarBizDayService.naturalDate(refNow);
        BarShiftDO openShift = shiftService.getOpen();
        LocalDate curBiz = openShift != null
                ? BarBizDayService.bizDateOf(openShift)
                : bizDayService.todayWithoutOpenShift(refNow);
        if (curBiz.isAfter(naturalToday)) {
            return null;
        }
        // 无开放班次且已处于自然营业日当天 06:00 及之后（如默认 06:00 触发而前一日已手动日结），绝不提前误结尚未开始的今日
        if (openShift == null && !curBiz.isBefore(naturalToday) && refNow.getHour() >= BarBizDayService.CUT_HOUR) {
            return null;
        }
        String autoRid = "auto-eod-" + curBiz;
        return eodCloseInternal(null, openShift == null ? null : openShift.getId(), autoRid,
                BarDailyCloseDO.SOURCE_AUTO, true);
    }

    /**
     * 收银日结核心内核（手工收银日结 closeSource=1 与定时自动日结 closeSource=2, systemCall=true 共用）。
     */
    EodCloseResult eodCloseInternal(Integer cashCountedFen, Long expectedShiftId, String requestId,
                                    int closeSource, boolean systemCall) {
        BarPermService.Perms perms = systemCall ? null : requireEodPerm(true);
        boolean isOwner = systemCall || perms.isOwner();
        boolean canSeeBizReport = systemCall || permService.canReportModule("rpt_biz");
        Long operatorId = systemCall ? 0L : SecurityFrameworkUtils.getLoginUserId();
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);

        // 1) 事务外无锁幂等快速回放（零 Gap S-lock；优先于防超前校验，保证同 rid 网络重试恒等成功）
        if (rid != null) {
            BarDailyCloseDO fastHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                    .eq(BarDailyCloseDO::getRequestId, rid));
            if (fastHit != null) {
                if (!sameCloseRequest(fastHit, operatorId, cashCountedFen, expectedShiftId, closeSource, systemCall)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return toCloseResult(fastHit, isOwner, canSeeBizReport, true);
            }
        }

        // 1.5) 在获取 Redis 锁前惰性清理超时 prepayPending（避免持 Redis 锁期间锁 bar_order 引发跨系统等待）
        orderService.sweepExpiredPrepayForCurrentTenant();

        // 2) 单租户 EOD 互斥锁串行化日结（Redis UUID+Lua 优先，异常降级 MySQL GET_LOCK，消除无班次并发双写、同 rid 间隙锁 1213 与 +supremum 跨店阻塞）
        Long tenantId = TenantContextHolder.getTenantId();
        EodLock eodLock = acquireEodLock(tenantId, EOD_LOCK_TTL, EOD_LOCK_WAIT_MS);
        if (eodLock == null) {
            if (rid != null) {
                BarDailyCloseDO lateHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (lateHit != null) {
                    if (!sameCloseRequest(lateHit, operatorId, cashCountedFen, expectedShiftId, closeSource, systemCall)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCloseResult(lateHit, isOwner, canSeeBizReport, true);
                }
            }
            throw exception(SHIFT_BUSY);
        }

        try {
            // 3) 拿锁后二次幂等快查 + 事务外读取门店配置（绝不锁 bar_shop_setting）
            if (rid != null) {
                BarDailyCloseDO hit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (hit != null) {
                    if (!sameCloseRequest(hit, operatorId, cashCountedFen, expectedShiftId, closeSource, systemCall)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCloseResult(hit, isOwner, canSeeBizReport, true);
                }
            }
            boolean allowPostpayCancel = shopSettingService.postpayAllowCancel();

            EodCloseResult result;
            try {
                result = rcTx.execute(tx -> {
                    LocalDateTime now = LocalDateTime.now();
                    LocalDate naturalToday = BarBizDayService.naturalDate(now);

                    // 4) READ_COMMITTED 下先普通读查当前开放班次；若有班按主键 id 加单行 FOR UPDATE；
                    //    若未见开放班则对 uk_tenant_open(open_key=1) 执行 FOR SHARE NOWAIT 当前读，封死未提交 insertAuto 窗口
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
                    if (openShift == null) {
                        BarShiftDO probed = probeOpenShiftForShareNowait();
                        if (probed != null) {
                            throw exception(systemCall || cashCountedFen == null ? EOD_CASH_REQUIRED : SHIFT_CHANGED);
                        }
                    }

                    // 5) 确定当前营业日并执行防超前硬闸门（currentBizDate <= naturalDate(now)，D+1 凌晨走普通盲盘交班）
                    LocalDate bizDate = openShift != null
                            ? BarBizDayService.bizDateOf(openShift)
                            : bizDayService.todayWithoutOpenShift(now);
                    if (openShift != null && expectedShiftId != null && !expectedShiftId.equals(openShift.getId())) {
                        throw exception(SHIFT_CHANGED);
                    }
                    if (bizDate.isAfter(naturalToday)) {
                        if (systemCall) {
                            return null;
                        }
                        throw exception(EOD_ALREADY_ADVANCED, bizDate.toString(), naturalToday.toString());
                    }
                    if (systemCall && openShift == null && !bizDate.isBefore(naturalToday) && now.getHour() >= BarBizDayService.CUT_HOUR) {
                        return null;
                    }
                    if (!systemCall) {
                        if (openShift != null) {
                            if (cashCountedFen == null) {
                                throw exception(EOD_CASH_REQUIRED);
                            }
                        } else if (expectedShiftId != null || cashCountedFen != null) {
                            throw exception(SHIFT_CHANGED);
                        }
                    }

                    // 6) READ_COMMITTED 下全量阻断项实时复验（每句读最新已提交快照，零反向 bar_order FOR SHARE 防 AB-BA 死锁）
                    EodCheckResult check = inspectBlockers(allowPostpayCancel, perms);
                    if (check.getTotalBlockerCount() > 0) {
                        throw exception(EOD_BLOCKED, buildBlockedSummary(check));
                    }

                    // 7) 存在开放班次时同事务复用 BarShiftService.closeLockedInTx 执行盲盘交班 + 日结库存单 + 异步打单
                    Long closedShiftId = null;
                    Integer recordedCashCounted = null;
                    Integer recordedCashExpected = null;
                    Integer recordedCashDiff = null;
                    LocalDateTime closedAt;
                    if (openShift != null) {
                        int effectiveCash;
                        BarShiftDO.Report precomputedRpt = null;
                        if (systemCall) {
                            // 定时自动日结仅在应有现金 == 0 时自动结班，严禁伪造 0 差异盲盘（Helium P2-5 复用报表防双算）
                            precomputedRpt = shiftService.report(openShift);
                            int expected = precomputedRpt == null ? 0 : precomputedRpt.getCashExpected();
                            if (expected != 0) {
                                throw exception(EOD_CASH_REQUIRED);
                            }
                            effectiveCash = 0;
                        } else {
                            effectiveCash = cashCountedFen;
                        }
                        BarShiftService.ClosedShiftSnap snap = shiftService.closeLockedInTx(
                                openShift, effectiveCash, true, operatorId, precomputedRpt);
                        bizDate = snap.bizDate();
                        closedShiftId = snap.shiftId();
                        recordedCashCounted = snap.cashCounted();
                        recordedCashExpected = snap.cashExpected();
                        recordedCashDiff = snap.cashDiff();
                        closedAt = snap.closedAt();
                    } else {
                        closedAt = now;
                    }

                    // 8) 计算当日三大财务快照（先算快照再做落库前最终复核，收敛 READ_COMMITTED 并发窗口）
                    BarReportService.DayFinancialSnap fin = reportService.computeDayFinancialSnapshot(bizDate);

                    // 9) 落库前最终当前读复核（FOR SHARE NOWAIT 零等待、零 Gap Lock、封死并发开班窗口）
                    if (openShift == null) {
                        BarShiftDO lateOpen = probeOpenShiftForShareNowait();
                        if (lateOpen != null) {
                            throw exception(EOD_CASH_REQUIRED);
                        }
                    }
                    if (hasAnyLateBlockerHint()) {
                        EodCheckResult recheck = inspectBlockers(allowPostpayCancel, perms);
                        if (recheck.getTotalBlockerCount() > 0) {
                            throw exception(EOD_BLOCKED, buildBlockedSummary(recheck));
                        }
                    }

                    // 10) 落库 bar_daily_close（撞 uk_bar_daily_close_req 时放任 DuplicateKeyException 滚回事务再由外层幂等回放）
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
                    log.setCloseSource(closeSource);
                    dailyCloseMapper.insert(log);
                    return toCloseResult(log, isOwner, canSeeBizReport, false);
                });
            } catch (DuplicateKeyException e) {
                if (rid == null) {
                    throw exception(REQUEST_ID_REUSED);
                }
                BarDailyCloseDO existed = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (existed == null || !sameCloseRequest(existed, operatorId, cashCountedFen, expectedShiftId, closeSource, systemCall)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return toCloseResult(existed, isOwner, canSeeBizReport, true);
            }
            if (result != null && result.getId() != null && !result.isAlreadyDone() && StrUtil.isNotBlank(result.getBizDate())) {
                recordLastClosedDateHint(tenantId, result.getId(), LocalDate.parse(result.getBizDate()));
            }
            return result;
        } finally {
            releaseEodLock(eodLock);
        }
    }

    /**
     * 1.5.0 Slice 4（#12 P0-11）+ L3+ P0-1 / P1-1 / P1-5：POST /bar/shift/eod-catchup 一键补日结（仅店主，非只读）。
     * 将滞留营业日 [catchupFrom, targetDate - 1] 原子补结，营业日跳至 targetDate（默认自然今日，上限 naturalDate(now)+1，跨度<=366天）：
     * - Redis 分布式锁（TTL 120s）异常时自动降级 MySQL GET_LOCK 互斥；
     * - 完整 inspectBlockers 零脏账阻断 + 滞留开放班盲盘关班；
     * - 1 条 GROUP BY biz_date SQL 批量预查有流水营业日，空营业日直落 (0,0,0)、已存在 bar_daily_close 的中间日跳过；
     * - P1-5：shift_id 与 cash_* 写入 biz_date == 班次自身 bizDate 的那一行，request_id 仍只写锚点行作幂等键。
     */
    public EodCatchupResult eodCatchup(String targetDateStr, Integer cashCountedFen, Long expectedShiftId, String requestId) {
        BarPermService.Perms perms = permService.current();
        if (perms == null || !perms.isOwner()) {
            throw exception(OWNER_ONLY, "一键日结");
        }
        if (perms.isReadOnly()) {
            throw exception(PLATFORM_VIEW_ONLY);
        }
        Long operatorId = SecurityFrameworkUtils.getLoginUserId();
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);

        LocalDate naturalTodayPre = BarBizDayService.naturalDate(LocalDateTime.now());
        LocalDate targetDate;
        if (StrUtil.isBlank(targetDateStr)) {
            targetDate = naturalTodayPre;
        } else {
            try {
                targetDate = LocalDate.parse(targetDateStr.trim());
            } catch (DateTimeParseException e) {
                throw exception(EOD_CATCHUP_DATE_INVALID, "目标营业日格式不对，应为 YYYY-MM-DD");
            }
        }
        if (targetDate.isAfter(naturalTodayPre.plusDays(1))) {
            throw exception(EOD_CATCHUP_DATE_INVALID, "目标营业日最多只能推进至自然营业日次日（" + naturalTodayPre.plusDays(1) + "）");
        }

        // 1) 事务外无锁幂等快速回放
        if (rid != null) {
            BarDailyCloseDO fastHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                    .eq(BarDailyCloseDO::getRequestId, rid));
            if (fastHit != null) {
                BarDailyCloseDO shiftRow = findCatchupShiftRow(fastHit);
                if (!sameCatchupRequest(fastHit, shiftRow, operatorId, targetDate, cashCountedFen, expectedShiftId)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return toCatchupReplayResult(fastHit, shiftRow, targetDate);
            }
        }

        // 1.5) 拿 EOD 锁前清理超时 prepayPending，避免持锁期间锁 bar_order
        orderService.sweepExpiredPrepayForCurrentTenant();

        // 2) 单店 EOD 互斥锁（Redis TTL 120s，异常降级 MySQL GET_LOCK）
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        EodLock eodLock = acquireEodLock(tenantId, EOD_CATCHUP_LOCK_TTL, EOD_LOCK_WAIT_MS);
        if (eodLock == null) {
            if (rid != null) {
                BarDailyCloseDO lateHit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (lateHit != null) {
                    BarDailyCloseDO shiftRow = findCatchupShiftRow(lateHit);
                    if (!sameCatchupRequest(lateHit, shiftRow, operatorId, targetDate, cashCountedFen, expectedShiftId)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCatchupReplayResult(lateHit, shiftRow, targetDate);
                }
            }
            throw exception(SHIFT_BUSY);
        }

        try {
            if (rid != null) {
                BarDailyCloseDO hit = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                if (hit != null) {
                    BarDailyCloseDO shiftRow = findCatchupShiftRow(hit);
                    if (!sameCatchupRequest(hit, shiftRow, operatorId, targetDate, cashCountedFen, expectedShiftId)) {
                        throw exception(REQUEST_ID_REUSED);
                    }
                    return toCatchupReplayResult(hit, shiftRow, targetDate);
                }
            }
            boolean allowPostpayCancel = shopSettingService.postpayAllowCancel();

            AtomicReference<ClosedDateHint> committedHint = new AtomicReference<>();
            EodCatchupResult result;
            try {
                result = rcTx.execute(tx -> {
                    LocalDateTime now = LocalDateTime.now();
                    LocalDate naturalToday = BarBizDayService.naturalDate(now);
                    LocalDate maxTarget = naturalToday.plusDays(1);

                    // 3) 若有开放班次按主键加单行 FOR UPDATE；无开放班次则 FOR SHARE NOWAIT 封死未提交 insertAuto 窗口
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
                    if (openShift == null) {
                        BarShiftDO probed = probeOpenShiftForShareNowait();
                        if (probed != null) {
                            throw exception(cashCountedFen == null ? EOD_CASH_REQUIRED : SHIFT_CHANGED);
                        }
                    }

                    // 4) 校验目标营业日区间：(catchupFrom, naturalDate(now)+1] 且跨度 <= 366 天；
                    //    若存在开放班次，目标营业日还必须晚于该班次自身营业日（确保班次现金差异有对应 biz_date 台账行承载）
                    LocalDate currentBizDate = bizDayService.earliestUnclosedDate(openShift, now);
                    if (!targetDate.isAfter(currentBizDate)) {
                        throw exception(EOD_CATCHUP_DATE_INVALID,
                                "目标营业日（" + targetDate + "）必须晚于当前待补结营业日（" + currentBizDate + "）");
                    }
                    if (openShift != null) {
                        LocalDate openShiftBiz = BarBizDayService.bizDateOf(openShift);
                        if (!targetDate.isAfter(openShiftBiz)) {
                            throw exception(EOD_CATCHUP_DATE_INVALID,
                                    "当前存在营业日 " + openShiftBiz + " 的开放班次，目标营业日须晚于该班次营业日（或先交班后再补结历史营业日）");
                        }
                    }
                    if (targetDate.isAfter(maxTarget)) {
                        throw exception(EOD_CATCHUP_DATE_INVALID,
                                "目标营业日最多只能推进至自然营业日次日（" + maxTarget + "）");
                    }
                    long spanDays = ChronoUnit.DAYS.between(currentBizDate, targetDate);
                    if (spanDays > EOD_CATCHUP_MAX_DAYS) {
                        throw exception(EOD_CATCHUP_DATE_INVALID,
                                "单次补结跨度不能超过 " + EOD_CATCHUP_MAX_DAYS + " 天（当前 " + spanDays + " 天），请分批推进");
                    }

                    // 5) 校验开放班次与盲盘实点现金一致性
                    if (openShift != null) {
                        if (expectedShiftId != null && !expectedShiftId.equals(openShift.getId())) {
                            throw exception(SHIFT_CHANGED);
                        }
                        if (cashCountedFen == null) {
                            throw exception(EOD_CASH_REQUIRED);
                        }
                    } else if (expectedShiftId != null || cashCountedFen != null) {
                        throw exception(SHIFT_CHANGED);
                    }

                    // 6) 全量阻断体检，零脏账才允许一键补结
                    EodCheckResult check = inspectBlockers(allowPostpayCancel, perms);
                    if (check.getTotalBlockerCount() > 0) {
                        throw exception(EOD_BLOCKED, buildBlockedSummary(check));
                    }

                    // 7) 关闭滞留开放班次（盲盘交班 + 日结库存单 + 异步打单）；记录班次自身 bizDate 供 P1-5 精准落行
                    Long closedShiftId = null;
                    LocalDate closedShiftBizDate = null;
                    Integer recordedCashCounted = null;
                    Integer recordedCashExpected = null;
                    Integer recordedCashDiff = null;
                    LocalDateTime closedAt = now.truncatedTo(ChronoUnit.SECONDS);
                    if (openShift != null) {
                        BarShiftService.ClosedShiftSnap snap = shiftService.closeLockedInTx(openShift, cashCountedFen, true, operatorId);
                        closedShiftId = snap.shiftId();
                        closedShiftBizDate = snap.bizDate();
                        recordedCashCounted = snap.cashCounted();
                        recordedCashExpected = snap.cashExpected();
                        recordedCashDiff = snap.cashDiff();
                        closedAt = (snap.closedAt() != null ? snap.closedAt() : now).truncatedTo(ChronoUnit.SECONDS);
                    }

                    // 8) 查出 [currentBizDate, targetDate - 1] 已存在台账日期（含末端 lastCloseDate 一律跳过防双行）
                    //    + 1 条 GROUP BY SQL 预查有流水日期 + 分批 O(1) 计算全部活跃日财务快照
                    LocalDate lastCloseDate = targetDate.minusDays(1);
                    Map<LocalDate, Long> existedIdByDate = new HashMap<>();
                    for (BarDailyCloseDO ex : dailyCloseMapper.selectList(new LambdaQueryWrapperX<BarDailyCloseDO>()
                            .select(BarDailyCloseDO::getId, BarDailyCloseDO::getBizDate)
                            .ge(BarDailyCloseDO::getBizDate, currentBizDate)
                            .le(BarDailyCloseDO::getBizDate, lastCloseDate)
                            .orderByDesc(BarDailyCloseDO::getId))) {
                        if (ex.getBizDate() != null) {
                            existedIdByDate.putIfAbsent(ex.getBizDate(), ex.getId());
                        }
                    }
                    Set<LocalDate> existedDates = existedIdByDate.keySet();

                    List<LocalDate> pendingDays = new ArrayList<>();
                    for (LocalDate d = currentBizDate; !d.isAfter(lastCloseDate); d = d.plusDays(1)) {
                        if (!existedDates.contains(d)) {
                            pendingDays.add(d);
                        }
                    }
                    if (pendingDays.isEmpty()) {
                        throw exception(EOD_CATCHUP_DATE_INVALID, "所选区间内营业日均已日结，无需重复补结");
                    }
                    int skippedDays = Math.max(0, (int) spanDays - pendingDays.size());
                    LocalDate anchorDate = pendingDays.get(pendingDays.size() - 1);
                    boolean shiftDateInPending = closedShiftId != null
                            && closedShiftBizDate != null
                            && pendingDays.contains(closedShiftBizDate);

                    Set<LocalDate> activeDates = new HashSet<>(
                            dailyCloseMapper.selectActiveBizDates(tenantId, currentBizDate, lastCloseDate));
                    List<LocalDate> activePendingDates = pendingDays.stream()
                            .filter(activeDates::contains)
                            .toList();
                    Map<LocalDate, BarReportService.DayFinancialSnap> activeSnaps =
                            reportService.computeDayFinancialSnapshotsBatch(activePendingDates);

                    // 9) 落库前当前读复核，拦截并发新开班或新阻断
                    if (openShift == null) {
                        BarShiftDO lateOpen = probeOpenShiftForShareNowait();
                        if (lateOpen != null) {
                            throw exception(EOD_CASH_REQUIRED);
                        }
                    }
                    if (hasAnyLateBlockerHint()) {
                        EodCheckResult recheck = inspectBlockers(allowPostpayCancel, perms);
                        if (recheck.getTotalBlockerCount() > 0) {
                            throw exception(EOD_BLOCKED, buildBlockedSummary(recheck));
                        }
                    }

                    // 10) 批量落库 bar_daily_close：
                    //     - 空日直落 0,0,0；
                    //     - P1-5：shift_id / cash_counted / cash_expected / cash_diff 写入 biz_date == 班次自身 bizDate 的行；
                    //     - request_id 仍只写锚点行作幂等键（撞 DuplicateKeyException 原子回滚整个补结事务）
                    int activeCnt = 0;
                    int emptyCnt = 0;
                    BarDailyCloseDO anchorRow = null;
                    for (LocalDate d : pendingDays) {
                        boolean isAnchor = d.equals(anchorDate);
                        boolean isShiftRow = closedShiftId != null
                                && (shiftDateInPending ? d.equals(closedShiftBizDate) : isAnchor);
                        BarReportService.DayFinancialSnap fin;
                        if (activeDates.contains(d)) {
                            fin = activeSnaps.getOrDefault(d, ZERO_SNAP);
                            activeCnt++;
                        } else {
                            fin = ZERO_SNAP;
                            emptyCnt++;
                        }
                        BarDailyCloseDO row = new BarDailyCloseDO();
                        row.setBizDate(d);
                        row.setShiftId(isShiftRow ? closedShiftId : null);
                        row.setOperatorId(operatorId == null ? 0L : operatorId);
                        row.setCashCounted(isShiftRow ? recordedCashCounted : null);
                        row.setCashExpected(isShiftRow ? recordedCashExpected : null);
                        row.setCashDiff(isShiftRow ? recordedCashDiff : null);
                        row.setTurnoverFen(fin.turnoverFen());
                        row.setActualRevFen(fin.actualRevFen());
                        row.setTotalReceivedFen(fin.totalReceivedFen());
                        row.setClosedAt(closedAt);
                        row.setRequestId(isAnchor ? rid : null);
                        row.setCloseSource(BarDailyCloseDO.SOURCE_CATCHUP);
                        dailyCloseMapper.insert(row);
                        if (isAnchor) {
                            anchorRow = row;
                        }
                    }

                    Long endRowId = (anchorRow != null && lastCloseDate.equals(anchorDate))
                            ? anchorRow.getId()
                            : existedIdByDate.get(lastCloseDate);
                    if (endRowId != null) {
                        committedHint.set(new ClosedDateHint(endRowId, lastCloseDate));
                    } else if (anchorRow != null && anchorRow.getId() != null) {
                        committedHint.set(new ClosedDateHint(anchorRow.getId(), anchorDate));
                    }

                    EodCatchupResult out = new EodCatchupResult();
                    out.setAnchorId(anchorRow != null ? anchorRow.getId() : endRowId);
                    out.setFromBizDate(currentBizDate.toString());
                    out.setToBizDate(lastCloseDate.toString());
                    out.setTargetBizDate(targetDate.toString());
                    out.setClosedDays(pendingDays.size());
                    out.setSkippedDays(skippedDays);
                    out.setActiveDays(activeCnt);
                    out.setEmptyDays(emptyCnt);
                    out.setShiftId(closedShiftId);
                    out.setShiftClosed(closedShiftId != null);
                    out.setCashCountedFen(recordedCashCounted);
                    out.setCashExpectedFen(recordedCashExpected);
                    out.setCashDiffFen(recordedCashDiff);
                    out.setClosedAt(closedAt);
                    out.setAlreadyDone(false);
                    return out;
                });
            } catch (DuplicateKeyException e) {
                if (rid == null) {
                    throw exception(REQUEST_ID_REUSED);
                }
                BarDailyCloseDO existed = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                        .eq(BarDailyCloseDO::getRequestId, rid));
                BarDailyCloseDO shiftRow = existed == null ? null : findCatchupShiftRow(existed);
                if (existed == null || !sameCatchupRequest(existed, shiftRow, operatorId, targetDate, cashCountedFen, expectedShiftId)) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return toCatchupReplayResult(existed, shiftRow, targetDate);
            }
            ClosedDateHint hint = committedHint.get();
            if (hint != null) {
                recordLastClosedDateHint(tenantId, hint.id(), hint.bizDate());
            }
            return result;
        } finally {
            releaseEodLock(eodLock);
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

        // 3a) 在桌物理桌（open_key IS NOT NULL 且 tableId > 0），直接复用 BarOrderService.evaluatePhysicalTables 唯一共享判定（0 分叉）
        List<BarOrderDO> physicalOnTable = activeOrderMap.values().stream()
                .filter(o -> o.getOpenKey() != null && o.getTableId() != null && o.getTableId() > 0)
                .sorted(Comparator.comparing(BarOrderDO::getTableId)
                        .thenComparing(o -> nz(o.getSubNo()))
                        .thenComparing(BarOrderDO::getId))
                .toList();

        if (!physicalOnTable.isEmpty()) {
            for (BarOrderDO o : physicalOnTable) {
                handledOrderIds.add(o.getId());
            }
            List<BarOrderService.TableClearEval> evals = orderService.evaluatePhysicalTables(
                    physicalOnTable, pendingApprByOrder, pendingScanOrders, swapDiffOrders, cashCalledOrders);
            for (BarOrderService.TableClearEval ev : evals) {
                if (ev.clearable()) {
                    PendingClearTableItem pc = new PendingClearTableItem();
                    pc.setTableId(ev.tableId());
                    pc.setTableNo(ev.tableNo());
                    pc.setAreaName(ev.areaName());
                    pc.setOrderCount(ev.orderCount());
                    pc.setTotalAmountFen(hideOrderAmount ? 0 : ev.totalAmt());
                    pc.setAmountMasked(hideOrderAmount);
                    pc.setEmptyOnly(ev.emptyOnly());
                    pc.setReason(ev.emptyOnly() ? (ev.hasAllVoidedCancel() ? "退空待清台" : "开台未点单待清台") : "已结清待清台");
                    pendingClear.add(pc);
                } else {
                    UnsettledTableItem u = new UnsettledTableItem();
                    u.setSource("order");
                    u.setTableId(ev.tableId());
                    u.setTableNo(ev.tableNo());
                    u.setAreaName(ev.areaName());
                    u.setOrderId(ev.focusOrder().getId());
                    u.setFocusCardId(ev.focusCardId());
                    u.setOnTable(true);
                    u.setQuickOrder(false);
                    u.setReopened(BarSettleService.inReopen(ev.focusOrder()));
                    u.setUnpaidAmountFen(hideOrderAmount ? 0 : ev.unpaidAmt());
                    u.setAmountMasked(hideOrderAmount);
                    u.setReason(ev.blockReason());
                    unsettled.add(u);
                }
            }
        }

        // 3b) 非物理在桌 STATUS_OPEN 订单：吧台直点单（open_key IS NULL, table_id=0）与离桌反结账单（open_key IS NULL, reopenCount>0）
        // 1.5.0 Slice 1（Helium P1-2）：批量查非例送存活商品件数并调用 3 参 isFullyPaidReadyToClear，杜绝漏检 0 元纯赠品/纯商品券直点单导致 XS 漏扣
        List<BarOrderDO> offTableOrders = activeOrderMap.values().stream()
                .filter(o -> !handledOrderIds.contains(o.getId()))
                .toList();
        Map<Long, Integer> offTableNonGiftLive = new HashMap<>();
        if (!offTableOrders.isEmpty()) {
            List<Long> offIds = offTableOrders.stream().map(BarOrderDO::getId).toList();
            for (int i = 0; i < offIds.size(); i += 500) {
                List<Long> chunk = offIds.subList(i, Math.min(i + 500, offIds.size()));
                for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getKind,
                                BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity, BarOrderItemDO::getOpenGift)
                        .in(BarOrderItemDO::getOrderId, chunk))) {
                    if (Boolean.TRUE.equals(it.getOpenGift())
                            || BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                        continue;
                    }
                    int liveQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                    if (liveQty > 0) {
                        offTableNonGiftLive.merge(it.getOrderId(), liveQty, Integer::sum);
                    }
                }
            }
        }
        for (BarOrderDO o : offTableOrders) {
            if (handledOrderIds.contains(o.getId())) continue;
            handledOrderIds.add(o.getId());
            BarPayService.Quote q = payService.quote(o);
            boolean inReopen = BarSettleService.inReopen(o);
            boolean hasPendingScan = pendingScanOrders.contains(o.getId());
            boolean hasSwapDiff = swapDiffOrders.contains(o.getId());
            boolean hasCashCall = cashCalledOrders.contains(o.getId());
            boolean hasAppr = pendingApprByOrder.getOrDefault(o.getId(), 0L) > 0;
            boolean paidNotClosed = payService.isFullyPaidReadyToClear(o, q, offTableNonGiftLive.getOrDefault(o.getId(), 0) > 0);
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

    private EodLock acquireEodLock(Long tenantId, Duration ttl, long waitMs) {
        long tid = tenantId == null ? 0L : tenantId;
        String redisKey = EOD_LOCK_PREFIX + tid;
        String dbLockName = DB_EOD_LOCK_PREFIX + tid;
        int dbTimeoutSec = Math.max(1, (int) ((Math.max(1000L, waitMs) + 999L) / 1000L));
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + Math.max(0L, waitMs);
        while (true) {
            if (redis == null) {
                if (dataSource != null) {
                    return acquireDbEodLock(dbLockName, dbTimeoutSec);
                }
                if (localLocks.putIfAbsent(redisKey, token) == null) {
                    return EodLock.local(redisKey, token);
                }
            } else {
                try {
                    Boolean ok = redis.opsForValue().setIfAbsent(redisKey, token, ttl);
                    if (Boolean.TRUE.equals(ok)) {
                        return EodLock.redis(redisKey, token);
                    }
                } catch (Exception e) {
                    // 1.5.0 L3+ P1-1：Redis 抛异常时降级为 DB 互斥（MySQL GET_LOCK），严禁静默无锁或阻断整店开班
                    log.warn("[EOD锁] Redis 异常，降级为 MySQL GET_LOCK 互斥 tenantId={} err={}", tid, e.getMessage());
                    return acquireDbEodLock(dbLockName, dbTimeoutSec);
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private EodLock acquireDbEodLock(String lockName, int timeoutSec) {
        if (dataSource == null) {
            String token = UUID.randomUUID().toString();
            long deadline = System.currentTimeMillis() + timeoutSec * 1000L;
            while (true) {
                if (localLocks.putIfAbsent(lockName, token) == null) {
                    return EodLock.local(lockName, token);
                }
                if (System.currentTimeMillis() >= deadline) {
                    return null;
                }
                try {
                    Thread.sleep(25);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        boolean inTx = TransactionSynchronizationManager.isActualTransactionActive();
        Connection conn = null;
        boolean acquired = false;
        try {
            conn = inTx ? DataSourceUtils.getConnection(dataSource) : dataSource.getConnection();
            try (PreparedStatement ps = conn.prepareStatement("SELECT GET_LOCK(?, ?)")) {
                ps.setString(1, lockName);
                ps.setInt(2, timeoutSec);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        int val = rs.getInt(1);
                        if (!rs.wasNull() && val == 1) {
                            acquired = true;
                            return EodLock.db(lockName, conn, !inTx);
                        }
                    }
                }
            }
            return null;
        } catch (Exception e) {
            // DB 互斥亦不可用时 Fail-Closed，绝不静默无锁放行
            log.error("[EOD锁] MySQL GET_LOCK 降级互斥失败 lockName={} err={}", lockName, e.getMessage());
            return null;
        } finally {
            if (!acquired && conn != null) {
                releaseDbConnectionQuietly(conn, !inTx);
            }
        }
    }

    void releaseEodLock(EodLock lock) {
        if (lock == null) {
            return;
        }
        if (lock.mode == EodLock.Mode.LOCAL) {
            localLocks.remove(lock.key, lock.token);
            return;
        }
        if (lock.mode == EodLock.Mode.DB) {
            try {
                if (lock.dbConn != null && !lock.dbConn.isClosed()) {
                    try (PreparedStatement ps = lock.dbConn.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                        ps.setString(1, lock.key);
                        try (ResultSet rs = ps.executeQuery()) {
                            // 消费结果集确保驱动状态干净
                            rs.next();
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[EOD锁] MySQL RELEASE_LOCK 失败 lockName={} err={}", lock.key, e.getMessage());
            } finally {
                releaseDbConnectionQuietly(lock.dbConn, lock.borrowedConn);
            }
            return;
        }
        if (redis != null) {
            try {
                redis.execute(UNLOCK_LUA, List.of(lock.key), lock.token);
            } catch (Exception ignored) {
            }
        }
    }

    private void releaseDbConnectionQuietly(Connection conn, boolean borrowedConn) {
        if (conn == null) {
            return;
        }
        try {
            if (borrowedConn) {
                conn.close();
            } else if (dataSource != null) {
                DataSourceUtils.releaseConnection(conn, dataSource);
            }
        } catch (Exception ignored) {
        }
    }

    private boolean sameCloseRequest(BarDailyCloseDO existed, Long operatorId,
                                     Integer cashCountedFen, Long expectedShiftId,
                                     int expectedCloseSource, boolean systemCall) {
        int existedSource = existed.getCloseSource() == null ? BarDailyCloseDO.SOURCE_MANUAL : existed.getCloseSource();
        if (existedSource != expectedCloseSource) {
            return false;
        }
        // Carbon P2-1：严防跨营业日误复用历史 requestId 跳过当日日结（允许同营业日或同自然日内真实网络重试回放）
        if (existed.getBizDate() != null) {
            LocalDateTime now = LocalDateTime.now();
            LocalDate naturalToday = BarBizDayService.naturalDate(now);
            LocalDate curBiz = bizDayService.today();
            if (curBiz.isAfter(existed.getBizDate().plusDays(1))) {
                return false;
            }
            LocalDateTime naturalDayStart = naturalToday.atTime(BarBizDayService.CUT_HOUR, 0);
            if (naturalToday.isAfter(existed.getBizDate())
                    && existed.getClosedAt() != null
                    && existed.getClosedAt().isBefore(naturalDayStart)) {
                return false;
            }
        }
        if (systemCall) {
            return Objects.equals(existed.getOperatorId(), 0L);
        }
        return Objects.equals(existed.getOperatorId(), operatorId == null ? 0L : operatorId)
                && Objects.equals(existed.getCashCounted(), cashCountedFen)
                && (expectedShiftId == null || Objects.equals(existed.getShiftId(), expectedShiftId));
    }

    /**
     * 1.5.0 L3+ P1-5：从同一次一键补结写入的台账组中定位承载 shift_id 与现金盘点字段的那一行：
     * - 单日补结或班次日在锚点日时，anchor 本身即承载 shift_id；
     * - 多日补结（如 3 天）且班次在首日/中间日时，按同批次边界（prevReqRow.id < id < anchor.id、close_source=3、同 operatorId & closedAt、shift_id IS NOT NULL）精准查回。
     */
    private BarDailyCloseDO findCatchupShiftRow(BarDailyCloseDO anchor) {
        if (anchor == null) {
            return null;
        }
        if (anchor.getShiftId() != null) {
            return anchor;
        }
        if (anchor.getId() == null || anchor.getClosedAt() == null) {
            return null;
        }
        BarDailyCloseDO prevAnchor = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                .select(BarDailyCloseDO::getId)
                .lt(BarDailyCloseDO::getId, anchor.getId())
                .isNotNull(BarDailyCloseDO::getRequestId)
                .orderByDesc(BarDailyCloseDO::getId)
                .last("LIMIT 1"));
        LambdaQueryWrapperX<BarDailyCloseDO> qw = new LambdaQueryWrapperX<>();
        qw.eq(BarDailyCloseDO::getCloseSource, BarDailyCloseDO.SOURCE_CATCHUP)
                .eq(BarDailyCloseDO::getOperatorId, anchor.getOperatorId())
                .eq(BarDailyCloseDO::getClosedAt, anchor.getClosedAt())
                .isNotNull(BarDailyCloseDO::getShiftId)
                .lt(BarDailyCloseDO::getId, anchor.getId());
        if (anchor.getBizDate() != null) {
            qw.le(BarDailyCloseDO::getBizDate, anchor.getBizDate());
        }
        if (prevAnchor != null && prevAnchor.getId() != null) {
            qw.gt(BarDailyCloseDO::getId, prevAnchor.getId());
        }
        return dailyCloseMapper.selectOne(qw.orderByDesc(BarDailyCloseDO::getId).last("LIMIT 1"));
    }

    private boolean sameCatchupRequest(BarDailyCloseDO existed, BarDailyCloseDO shiftRow, Long operatorId,
                                       LocalDate targetDate, Integer cashCountedFen, Long expectedShiftId) {
        int existedSource = existed.getCloseSource() == null ? BarDailyCloseDO.SOURCE_MANUAL : existed.getCloseSource();
        if (existedSource != BarDailyCloseDO.SOURCE_CATCHUP) {
            return false;
        }
        if (existed.getBizDate() == null) {
            return false;
        }
        LocalDate expectedLastClose = targetDate.minusDays(1);
        if (!existed.getBizDate().equals(expectedLastClose)) {
            // 仅允许「末端 lastCloseDate 原已存在台账被跳过、锚点落于之前最后一个缺口日」的合法幂等重放
            if (!existed.getBizDate().isBefore(expectedLastClose)) {
                return false;
            }
            BarDailyCloseDO endRow = dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                    .select(BarDailyCloseDO::getId, BarDailyCloseDO::getClosedAt)
                    .eq(BarDailyCloseDO::getBizDate, expectedLastClose)
                    .orderByAsc(BarDailyCloseDO::getId)
                    .last("LIMIT 1"));
            if (endRow == null || (existed.getClosedAt() != null && endRow.getClosedAt() != null
                    && endRow.getClosedAt().isAfter(existed.getClosedAt()))) {
                return false;
            }
        }
        Long recordedShiftId = shiftRow != null ? shiftRow.getShiftId() : null;
        Integer recordedCashCounted = shiftRow != null ? shiftRow.getCashCounted() : null;
        return Objects.equals(existed.getOperatorId(), operatorId == null ? 0L : operatorId)
                && Objects.equals(recordedCashCounted, cashCountedFen)
                && (expectedShiftId == null || Objects.equals(recordedShiftId, expectedShiftId));
    }

    private static EodCatchupResult toCatchupReplayResult(BarDailyCloseDO anchor, BarDailyCloseDO shiftRow, LocalDate targetDate) {
        EodCatchupResult out = new EodCatchupResult();
        out.setAnchorId(anchor.getId());
        out.setFromBizDate(anchor.getBizDate() == null ? "" : anchor.getBizDate().toString());
        out.setToBizDate(anchor.getBizDate() == null ? "" : anchor.getBizDate().toString());
        out.setTargetBizDate(targetDate.toString());
        out.setClosedDays(0);
        out.setSkippedDays(0);
        out.setActiveDays(0);
        out.setEmptyDays(0);
        Long recShiftId = shiftRow != null ? shiftRow.getShiftId() : null;
        out.setShiftId(recShiftId);
        out.setShiftClosed(recShiftId != null);
        out.setCashCountedFen(shiftRow != null ? shiftRow.getCashCounted() : null);
        out.setCashExpectedFen(shiftRow != null ? shiftRow.getCashExpected() : null);
        out.setCashDiffFen(shiftRow != null ? shiftRow.getCashDiff() : null);
        out.setClosedAt(anchor.getClosedAt());
        out.setAlreadyDone(true);
        return out;
    }

    private static EodCloseResult toCloseResult(BarDailyCloseDO row, boolean isOwner,
                                                boolean canSeeBizReport, boolean alreadyDone) {
        EodCloseResult out = new EodCloseResult();
        out.setId(row.getId());
        out.setBizDate(row.getBizDate() == null ? "" : row.getBizDate().toString());
        out.setNextBizDate(row.getBizDate() == null ? "" : row.getBizDate().plusDays(1).toString());
        out.setCloseSource(row.getCloseSource() == null ? BarDailyCloseDO.SOURCE_MANUAL : row.getCloseSource());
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
        /** 1.5.0 L3+ P0-1：一键补日结待补结区间起点（最早未日结营业日，与 bizDate 解耦） */
        private String catchupFromBizDate;
        /** 1.5.0 #11/#12：当前自然营业日（06:00 切日） */
        private String naturalBizDate;
        /** 1.5.0 #11/#12：相对自然营业日的滞后天数（0=未滞后） */
        private int bizLagDays;
        /** 1.5.0 #11：当前营业日是否已提前推进至次日 */
        private boolean preAdvanced;
        /** 1.5.0 #12：一键补日结允许选到的最远目标营业日（naturalBizDate + 1） */
        private String maxCatchupTargetDate;
        /** 1.5.0 #11：若此刻日结成功将推进至的下一营业日 */
        private String nextBizDateIfClosed;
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
        /** 1.5.0 #11：日结完成后立即推进到的下一营业日（bizDate + 1） */
        private String nextBizDate;
        /** 1.5.0 #12：日结来源（1=手工 2=定时自动 3=一键补日结） */
        private int closeSource;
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

    @Data
    public static class EodCatchupResult {
        private Long anchorId;
        private String fromBizDate;
        private String toBizDate;
        private String targetBizDate;
        private int closedDays;
        private int skippedDays;
        private int activeDays;
        private int emptyDays;
        private Long shiftId;
        private boolean shiftClosed;
        private Integer cashCountedFen;
        private Integer cashExpectedFen;
        private Integer cashDiffFen;
        private LocalDateTime closedAt;
        private boolean alreadyDone;
    }

}
