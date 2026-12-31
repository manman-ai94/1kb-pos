package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 1.5.0 L3+ 守门审计修复及二次红队复审加固单元测试：
 * 覆盖 P0-1 / P0-A(06:00自动日结) / P0-B(白天无班手工日结) / P1-A(超366天滞后) /
 * P1-1+P1-B+P1-C(严格1连接池防死锁 + COMMIT后释锁 + 释锁失败abort连接 + Redis抖动双脑互斥) /
 * P1-2+P1-E+P2-B(留桌已付批次权限 + BarWaiterPerfService口径对齐) /
 * P1-3(updateTopupStaff + transferTopupTable) / P1-4 / P1-5+P1-D(开放班历史补结 + 同秒空rid隔离 + 严禁回落anchorDate)。
 */
class BarL3PlusAuditFixTest {

    @BeforeAll
    static void initMybatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entity : List.of(
                BarDailyCloseDO.class, BarOrderDO.class, BarOrderBatchDO.class, BarOrderItemDO.class,
                BarShiftDO.class, BarMemberTxnDO.class, BarPaymentDO.class, BarVoidRequestDO.class,
                BarStockDocDO.class, BarLiveEventDO.class, BarPayChannelTxnDO.class, BarWineDO.class)) {
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @AfterEach
    void cleanContexts() {
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    private static void mockLoginUser(Long userId, Long tenantId) {
        TenantContextHolder.setTenantId(tenantId);
        LoginUser loginUser = new LoginUser().setId(userId).setTenantId(tenantId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, List.of()));
    }

    private static PlatformTransactionManager noopTxManager() {
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> new SimpleTransactionStatus());
        return tm;
    }

    /**
     * 构造严格限流连接池的模拟 MySQL DataSource（配合真实 DataSourceTransactionManager）：
     * - 若同一时刻借出连接数超过 maxPoolSize（单线程测试设为 1），立刻抛 SQLException("POOL_STARVATION_DEADLOCK")，
     *   真实暴露任何"事务外借连接#1 + 事务内借连接#2"的双连接池死锁；
     * - 记录 COMMIT / ROLLBACK / GET_LOCK / RELEASE_LOCK / ABORT 精确时序，验证 RELEASE_LOCK 严格晚于 COMMIT；
     * - 可注入 failReleaseOnce 模拟 RELEASE_LOCK 异常，验证必然调用 conn.abort(...) 废弃物理连接。
     */
    private static DataSource strictPoolMysqlLockDataSource(int maxPoolSize,
                                                            Map<String, Semaphore> locks,
                                                            List<String> events,
                                                            AtomicBoolean failReleaseOnce) throws Exception {
        Semaphore pool = new Semaphore(maxPoolSize);
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenAnswer(inv -> {
            if (!pool.tryAcquire()) {
                throw new SQLException("POOL_STARVATION_DEADLOCK: maxPoolSize=" + maxPoolSize);
            }
            AtomicBoolean closed = new AtomicBoolean(false);
            AtomicBoolean autoCommit = new AtomicBoolean(true);
            AtomicInteger iso = new AtomicInteger(Connection.TRANSACTION_READ_COMMITTED);
            Connection conn = mock(Connection.class);
            when(conn.isClosed()).thenAnswer(i -> closed.get());
            when(conn.getAutoCommit()).thenAnswer(i -> autoCommit.get());
            doAnswer(i -> {
                autoCommit.set(i.getArgument(0));
                return null;
            }).when(conn).setAutoCommit(anyBoolean());
            when(conn.getTransactionIsolation()).thenAnswer(i -> iso.get());
            doAnswer(i -> {
                iso.set(i.getArgument(0));
                return null;
            }).when(conn).setTransactionIsolation(anyInt());
            doAnswer(i -> {
                events.add("COMMIT");
                return null;
            }).when(conn).commit();
            doAnswer(i -> {
                events.add("ROLLBACK");
                return null;
            }).when(conn).rollback();
            doAnswer(i -> {
                events.add("ABORT");
                if (closed.compareAndSet(false, true)) {
                    pool.release();
                }
                return null;
            }).when(conn).abort(any());
            doAnswer(i -> {
                if (closed.compareAndSet(false, true)) {
                    pool.release();
                }
                return null;
            }).when(conn).close();
            when(conn.prepareStatement(anyString())).thenAnswer(psInv -> {
                String sqlText = psInv.getArgument(0);
                PreparedStatement ps = mock(PreparedStatement.class);
                String[] lockNameHolder = new String[1];
                int[] timeoutHolder = new int[]{1};
                doAnswer(a -> {
                    lockNameHolder[0] = a.getArgument(1);
                    return null;
                }).when(ps).setString(eq(1), anyString());
                doAnswer(a -> {
                    timeoutHolder[0] = a.getArgument(1);
                    return null;
                }).when(ps).setInt(eq(2), anyInt());
                when(ps.executeQuery()).thenAnswer(qInv -> {
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.next()).thenReturn(true);
                    when(rs.wasNull()).thenReturn(false);
                    String name = lockNameHolder[0];
                    if (sqlText.contains("GET_LOCK")) {
                        events.add("GET_LOCK:" + name);
                        Semaphore sem = locks.computeIfAbsent(name, k -> new Semaphore(1));
                        boolean ok = sem.tryAcquire(Math.min(timeoutHolder[0], 1), TimeUnit.SECONDS);
                        when(rs.getInt(1)).thenReturn(ok ? 1 : 0);
                    } else if (sqlText.contains("RELEASE_LOCK")) {
                        if (failReleaseOnce != null && failReleaseOnce.compareAndSet(true, false)) {
                            Semaphore sem = locks.get(name);
                            if (sem != null) {
                                sem.release();
                            }
                            throw new SQLException("RELEASE_LOCK simulated timeout");
                        }
                        events.add("RELEASE_LOCK:" + name);
                        Semaphore sem = locks.get(name);
                        if (sem != null) {
                            sem.release();
                        }
                        when(rs.getInt(1)).thenReturn(1);
                    }
                    return rs;
                });
                return ps;
            });
            return conn;
        });
        return ds;
    }

    /** 构造带有全套空阻断 mock 的 BarDailyCloseService 便于测试日结与一键补结 */
    private static BarDailyCloseService buildDailyCloseService(
            BarDailyCloseMapper dcMapper, BarShiftMapper shiftMapper, BarShiftService shiftService,
            BarBizDayService bizDayService, BarReportService reportService, BarPermService permService,
            PlatformTransactionManager txManager, DataSource ds, StringRedisTemplate redis) {
        BarDailyCloseService svc = new BarDailyCloseService();
        BarOrderService orderService = mock(BarOrderService.class);
        BarShopSettingService shopSettingService = mock(BarShopSettingService.class);
        BarModuleService moduleService = mock(BarModuleService.class);
        BarVoidRequestMapper voidRequestMapper = mock(BarVoidRequestMapper.class);
        BarStockDocMapper stockDocMapper = mock(BarStockDocMapper.class);
        BarOrderMapper orderMapper = mock(BarOrderMapper.class);
        BarPaymentMapper paymentMapper = mock(BarPaymentMapper.class);
        BarLiveEventMapper liveEventMapper = mock(BarLiveEventMapper.class);
        BarPayChannelTxnMapper payChannelTxnMapper = mock(BarPayChannelTxnMapper.class);
        BarMemberTxnMapper memberTxnMapper = mock(BarMemberTxnMapper.class);

        when(shopSettingService.postpayAllowCancel()).thenReturn(true);
        when(moduleService.everOn(any())).thenReturn(false);
        when(voidRequestMapper.selectList(any())).thenReturn(List.of());
        when(stockDocMapper.selectList(any())).thenReturn(List.of());
        when(orderMapper.selectList(any())).thenReturn(List.of());
        when(paymentMapper.selectList(any())).thenReturn(List.of());
        when(liveEventMapper.selectList(any())).thenReturn(List.of());
        when(payChannelTxnMapper.selectList(any())).thenReturn(List.of());
        when(memberTxnMapper.selectList(any())).thenReturn(List.of());

        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dcMapper);
        ReflectionTestUtils.setField(svc, "shiftMapper", shiftMapper);
        ReflectionTestUtils.setField(svc, "shiftService", shiftService);
        ReflectionTestUtils.setField(svc, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(svc, "orderService", orderService);
        ReflectionTestUtils.setField(svc, "reportService", reportService);
        ReflectionTestUtils.setField(svc, "shopSettingService", shopSettingService);
        ReflectionTestUtils.setField(svc, "moduleService", moduleService);
        ReflectionTestUtils.setField(svc, "permService", permService);
        ReflectionTestUtils.setField(svc, "voidRequestMapper", voidRequestMapper);
        ReflectionTestUtils.setField(svc, "stockDocMapper", stockDocMapper);
        ReflectionTestUtils.setField(svc, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(svc, "paymentMapper", paymentMapper);
        ReflectionTestUtils.setField(svc, "liveEventMapper", liveEventMapper);
        ReflectionTestUtils.setField(svc, "payChannelTxnMapper", payChannelTxnMapper);
        ReflectionTestUtils.setField(svc, "memberTxnMapper", memberTxnMapper);
        ReflectionTestUtils.setField(svc, "transactionManager", txManager);
        ReflectionTestUtils.setField(svc, "dataSource", ds);
        ReflectionTestUtils.setField(svc, "redis", redis);
        svc.initTxTemplate();
        return svc;
    }

    // ========== P0-1 & P1-A：营业日对齐自然日 / 提前推进不倒退 / 漏结次晚不并账 / 超 366 天滞后保留 ==========

    @Test
    void p0_1_lastClosedNov15_nowDec30_alignsToNaturalDateAndReportsLag() {
        BarBizDayService svc = new BarBizDayService();
        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarDailyCloseService dcService = mock(BarDailyCloseService.class);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dcMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dcService);

        BarDailyCloseDO nov15 = new BarDailyCloseDO();
        nov15.setBizDate(LocalDate.of(2026, 11, 15));
        when(dcMapper.selectOne(any())).thenReturn(nov15);
        when(dcMapper.selectList(any())).thenReturn(List.of(nov15));
        when(dcService.getRecentClosedHint(100L)).thenReturn(null);

        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 22, 0);
        assertEquals(LocalDate.of(2026, 12, 30), svc.todayWithoutOpenShift(now));
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, now));

        // beforeFloor = null（11-15 在 366 天窗口内）
        when(dcMapper.selectOne(any())).thenReturn(null);
        BarBizDayService.LagInfo lag = svc.inspectLag(null, now);
        assertEquals(LocalDate.of(2026, 11, 16), lag.catchupFrom());
        assertEquals(44, lag.lagDays());
    }

    @Test
    void p0_1_preAdvancedAfterMidnight_doesNotRegress() {
        BarBizDayService svc = new BarBizDayService();
        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarDailyCloseService dcService = mock(BarDailyCloseService.class);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dcMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dcService);

        BarDailyCloseDO dec29 = new BarDailyCloseDO();
        dec29.setBizDate(LocalDate.of(2026, 12, 29));
        when(dcMapper.selectOne(any())).thenReturn(dec29);
        when(dcMapper.selectList(any())).thenReturn(List.of(dec29));
        when(dcService.getRecentClosedHint(100L)).thenReturn(null);

        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 3, 0);
        assertEquals(LocalDate.of(2026, 12, 30), svc.todayWithoutOpenShift(now));
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, now));

        when(dcMapper.selectOne(any())).thenReturn(null);
        assertEquals(0, svc.inspectLag(null, now).lagDays());
    }

    @Test
    void p0_1_missedOneNight_nextNightShiftDoesNotMerge_andP1A_preservesOver366DayGapAfterRecentClose() {
        BarBizDayService svc = new BarBizDayService();
        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarDailyCloseService dcService = mock(BarDailyCloseService.class);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dcMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dcService);

        BarDailyCloseDO dec28 = new BarDailyCloseDO();
        dec28.setBizDate(LocalDate.of(2026, 12, 28));
        when(dcMapper.selectOne(any())).thenReturn(dec28);
        when(dcMapper.selectList(any())).thenReturn(List.of(dec28));

        LocalDateTime night1 = LocalDateTime.of(2026, 12, 29, 21, 0);
        LocalDateTime night2 = LocalDateTime.of(2026, 12, 30, 20, 0);
        assertEquals(LocalDate.of(2026, 12, 29), svc.resolveBizDateForNewShiftLocked(100L, night1));
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, night2));

        // 中间空洞：12-27 已结、12-28 漏结、12-29 已结
        BarDailyCloseDO dec27 = new BarDailyCloseDO();
        dec27.setBizDate(LocalDate.of(2026, 12, 27));
        BarDailyCloseDO dec29 = new BarDailyCloseDO();
        dec29.setBizDate(LocalDate.of(2026, 12, 29));
        when(dcMapper.selectOne(any())).thenReturn(null);
        when(dcMapper.selectList(any())).thenReturn(List.of(dec27, dec29));
        BarBizDayService.LagInfo holeLag = svc.inspectLag(null, night2);
        assertEquals(LocalDate.of(2026, 12, 28), holeLag.catchupFrom());
        assertEquals(1, holeLag.lagDays());

        // P1-A：老店上次日结在 2025-11-20（早于 366 天窗口 floor=2025-12-29），今晚 2026-12-30 做了一次正常日结 ->
        // 历史 404 天缺口绝不可因 recent 非空而被清零！
        BarDailyCloseDO oldBeforeFloor = new BarDailyCloseDO();
        oldBeforeFloor.setBizDate(LocalDate.of(2025, 11, 20));
        BarDailyCloseDO tonight = new BarDailyCloseDO();
        tonight.setBizDate(LocalDate.of(2026, 12, 30));
        when(dcMapper.selectOne(any())).thenReturn(oldBeforeFloor);
        when(dcMapper.selectList(any())).thenReturn(List.of(tonight));

        BarBizDayService.LagInfo over366Lag = svc.inspectLag(null, night2);
        assertEquals(LocalDate.of(2025, 11, 21), over366Lag.catchupFrom(), "P1-A：超 366 天滞后起点必须从 beforeFloor+1 起算");
        assertEquals(404, over366Lag.lagDays(), "P1-A：2025-11-21 至 2026-12-29 共 404 天缺口不得因今晚单次日结而蒸发");
    }

    // ========== P0-A：默认 06:00 定时自动日结在无开放班时必须补结昨日、昨日已结则跳过 ==========

    @Test
    void p0_a_scheduledAutoCloseAt0600_closesYesterdayWhenUnclosedAndSkipsWhenAlreadyClosed() {
        mockLoginUser(1L, 101L);

        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShiftService shiftService = mock(BarShiftService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarReportService reportService = mock(BarReportService.class);
        BarPermService permService = mock(BarPermService.class);

        BarDailyCloseService svc = buildDailyCloseService(
                dcMapper, shiftMapper, shiftService, bizDayService, reportService, permService,
                noopTxManager(), null, null);

        // 12-28 已日结，12-29 仅盲盘交班未日结，当前 12-30 06:00 无开放班
        LocalDateTime sixAm = LocalDateTime.of(2026, 12, 30, 6, 0);
        LocalDate dec28 = LocalDate.of(2026, 12, 28);
        LocalDate dec29 = LocalDate.of(2026, 12, 29);
        LocalDate dec30 = LocalDate.of(2026, 12, 30);

        when(shiftService.getOpen()).thenReturn(null);
        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(null);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(bizDayService.todayWithoutOpenShift(sixAm)).thenReturn(dec30);
        when(bizDayService.latestClosedDate()).thenReturn(dec28);
        when(dcMapper.selectOne(any())).thenReturn(null);
        when(reportService.computeDayFinancialSnapshot(dec29))
                .thenReturn(new BarReportService.DayFinancialSnap(150000L, 150000L, 150000L));

        List<BarDailyCloseDO> inserted = new ArrayList<>();
        when(dcMapper.insert(any(BarDailyCloseDO.class))).thenAnswer(inv -> {
            BarDailyCloseDO row = inv.getArgument(0);
            row.setId(5001L);
            inserted.add(row);
            return 1;
        });

        BarDailyCloseService.EodCloseResult autoRes = svc.runScheduledAutoClose(sixAm);
        assertNotNull(autoRes, "P0-A：06:00 无开放班且昨日 12-29 未日结时，定时自动日结必须执行而非静默返回 null");
        assertEquals("2026-12-29", autoRes.getBizDate(), "P0-A：自动日结必须精准结昨日 12-29，绝不结尚未开业的今日 12-30");
        assertEquals(BarDailyCloseDO.SOURCE_AUTO, autoRes.getCloseSource());
        assertEquals(1, inserted.size());
        assertEquals(dec29, inserted.get(0).getBizDate());
        assertEquals("auto-eod-2026-12-29", inserted.get(0).getRequestId());

        // 若昨日 12-29 已日结 -> 12-30 06:00 必须返回 null，绝不提前误结 12-30
        BarDailyCloseDO closedDec29 = new BarDailyCloseDO();
        closedDec29.setId(5001L);
        closedDec29.setBizDate(dec29);
        when(bizDayService.latestClosedDate()).thenReturn(dec29);
        when(dcMapper.selectOne(any())).thenReturn(closedDec29);
        assertNull(svc.runScheduledAutoClose(sixAm), "昨日已日结时，06:00 自动日结必须跳过，绝不提前结今日 12-30");
    }

    // ========== P0-B：白天无班手工日结补结昨日、绝不错结未开业今日把今晚顶入明日 ==========

    @Test
    void p0_b_daytimeManualEodClose_closesYesterdayInsteadOfEmptyToday_andBlocksPureHistoricalHole() {
        mockLoginUser(2L, 102L);

        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShiftService shiftService = mock(BarShiftService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarReportService reportService = mock(BarReportService.class);
        BarPermService permService = mock(BarPermService.class);

        BarPermService.Perms mgrPerms = new BarPermService.Perms();
        mgrPerms.setOwner(false);
        mgrPerms.setCanShift(true);
        mgrPerms.setCanCash(true);
        mgrPerms.setReadOnly(false);
        when(permService.current()).thenReturn(mgrPerms);
        when(permService.canReportModule("rpt_biz")).thenReturn(true);

        BarDailyCloseService svc = buildDailyCloseService(
                dcMapper, shiftMapper, shiftService, bizDayService, reportService, permService,
                noopTxManager(), null, null);

        // 1) 12-30 晚营业后 03:00 盲盘交班未日结，12-31 10:00 白天今日无班无流水 -> 非店主店长点手工日结应精准结 12-30
        LocalDateTime tenAm = LocalDateTime.of(2026, 12, 31, 10, 0);
        LocalDate dec29 = LocalDate.of(2026, 12, 29);
        LocalDate dec30 = LocalDate.of(2026, 12, 30);
        LocalDate dec31 = LocalDate.of(2026, 12, 31);

        when(shiftService.getOpen()).thenReturn(null);
        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(null);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(bizDayService.todayWithoutOpenShift(tenAm)).thenReturn(dec31);
        when(bizDayService.latestClosedDate()).thenReturn(dec29);
        when(dcMapper.selectActiveBizDates(eq(102L), eq(dec31), eq(dec31))).thenReturn(List.of());
        when(dcMapper.selectOne(any())).thenReturn(null);
        when(reportService.computeDayFinancialSnapshot(dec30))
                .thenReturn(new BarReportService.DayFinancialSnap(1500000L, 1500000L, 1500000L));

        List<BarDailyCloseDO> inserted = new ArrayList<>();
        when(dcMapper.insert(any(BarDailyCloseDO.class))).thenAnswer(inv -> {
            BarDailyCloseDO row = inv.getArgument(0);
            row.setId(6001L);
            inserted.add(row);
            return 1;
        });

        BarDailyCloseService.EodCloseResult res = svc.eodCloseInternal(
                null, null, "MANUAL-DAYTIME-1", BarDailyCloseDO.SOURCE_MANUAL, false, tenAm);
        assertEquals("2026-12-30", res.getBizDate(), "P0-B：白天未开业时手工日结必须结昨日 12-30，绝不错结尚未开业的今日 12-31");
        assertEquals("2026-12-31", res.getNextBizDate());
        assertEquals(1500000L, res.getTurnoverFen());
        assertEquals(dec30, inserted.get(0).getBizDate());

        // 2) 若昨日 12-30 已结，但更早存在历史空洞（lagDays=3）且今日 12-31 尚未开业 -> 必须拦截引导走一键日结，绝不错结 12-31
        BarDailyCloseDO closedDec30 = new BarDailyCloseDO();
        closedDec30.setId(6001L);
        closedDec30.setBizDate(dec30);
        when(dcMapper.selectOne(any())).thenReturn(null, null, closedDec30); // fastHit=null, innerHit=null, isBizDateClosed(dec30)=closedDec30
        when(bizDayService.lagDays(tenAm)).thenReturn(3);

        ServiceException blocked = assertThrows(ServiceException.class, () ->
                svc.eodCloseInternal(null, null, "MANUAL-DAYTIME-2", BarDailyCloseDO.SOURCE_MANUAL, false, tenAm));
        assertEquals(EOD_CATCHUP_DATE_INVALID.getCode(), blocked.getCode(),
                "P0-B：存在历史缺口且白天今日未开业时必须拦截普通手工日结，防把今晚顶入明日");
    }

    // ========== P1-1 / P1-B / P1-C：严格单连接防池死锁 + COMMIT后释锁 + 释锁失败abort + Redis抖动防双脑 ==========

    @Test
    void p1_1_singleConnPoolNoStarvation_releaseAfterCommit_evictOnReleaseFail_andNoSplitBrain() throws Exception {
        mockLoginUser(10L, 777L);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("Redis down"));

        Map<String, Semaphore> dbLocks = new ConcurrentHashMap<>();
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean failReleaseOnce = new AtomicBoolean(false);
        // 严格 1 连接池 + 真实 DataSourceTransactionManager：若任何路径借第 2 条连接立刻抛 POOL_STARVATION_DEADLOCK！
        DataSource strict1Ds = strictPoolMysqlLockDataSource(1, dbLocks, events, failReleaseOnce);
        DataSourceTransactionManager realTxMgr = new DataSourceTransactionManager(strict1Ds);

        BarDailyCloseService dailyCloseService = new BarDailyCloseService();
        ReflectionTestUtils.setField(dailyCloseService, "redis", redis);
        ReflectionTestUtils.setField(dailyCloseService, "dataSource", strict1Ds);
        ReflectionTestUtils.setField(dailyCloseService, "transactionManager", realTxMgr);
        dailyCloseService.initTxTemplate();

        // 1) Redis 抛异常 -> BarShiftService.open 经单连接事务降级成功，绝不双占连接，且 RELEASE_LOCK 严格晚于 COMMIT
        BarShiftService shiftService = new BarShiftService();
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShopSettingService shopSettingService = mock(BarShopSettingService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        ReflectionTestUtils.setField(shiftService, "shiftMapper", shiftMapper);
        ReflectionTestUtils.setField(shiftService, "shopSettingService", shopSettingService);
        ReflectionTestUtils.setField(shiftService, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(shiftService, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(shiftService, "transactionManager", realTxMgr);
        shiftService.initShiftTx();

        when(shiftMapper.selectOne(any(SFunction.class), eq(BarShiftDO.STATUS_OPEN))).thenReturn(null);
        when(shopSettingService.fixedFloat()).thenReturn(20000);
        when(bizDayService.resolveBizDateForNewShiftLocked(eq(777L), any())).thenReturn(LocalDate.of(2026, 12, 30));
        when(shiftMapper.insert(any(BarShiftDO.class))).thenAnswer(inv -> {
            BarShiftDO s = inv.getArgument(0);
            s.setId(901L);
            return 1;
        });

        Long shiftId = shiftService.open(null);
        assertEquals(901L, shiftId, "P1-B：在严格 1 连接池下，Redis 故障开班必须复用单连接成功，0 池饥饿死锁");
        int idxGet = events.indexOf("GET_LOCK:bar:eod:777");
        int idxCommit = events.indexOf("COMMIT");
        int idxRel = events.indexOf("RELEASE_LOCK:bar:eod:777");
        assertTrue(idxGet >= 0 && idxCommit > idxGet && idxRel > idxCommit,
                "P1-B：必须严格满足 GET_LOCK -> COMMIT -> RELEASE_LOCK 时序，实得：" + events);

        // 2) 验证 RELEASE_LOCK 抛异常时强制调用 conn.abort(...) 废弃物理连接，绝不带锁回池
        events.clear();
        failReleaseOnce.set(true);
        Long shiftId2 = shiftService.open(null);
        assertEquals(901L, shiftId2);
        assertTrue(events.contains("ABORT"), "P1-B：RELEASE_LOCK 异常时必须 abort 废弃物理连接防带锁回池，实得：" + events);

        // 3) P1-C：模拟 Redis 瞬时抖动双脑场景（线程 A Redis 正常拿到 Redis锁+DB GET_LOCK；线程 B Redis 闪断降级拿 DB GET_LOCK）->
        //    两线程仍通过单源 MySQL GET_LOCK 严格互斥，绝不同时进入临界区！
        Map<String, Semaphore> raceLocks = new ConcurrentHashMap<>();
        List<String> raceEvents = Collections.synchronizedList(new ArrayList<>());
        DataSource strict2Ds = strictPoolMysqlLockDataSource(2, raceLocks, raceEvents, null);
        DataSourceTransactionManager raceTxMgr = new DataSourceTransactionManager(strict2Ds);

        StringRedisTemplate flappingRedis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> flapOps = mock(ValueOperations.class);
        when(flappingRedis.opsForValue()).thenReturn(flapOps);
        when(flapOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(true) // 线程 A 正常拿到 Redis 锁
                .thenThrow(new RedisConnectionFailureException("flapping timeout")); // 线程 B 瞬时闪断降级

        BarDailyCloseService raceDcs = new BarDailyCloseService();
        ReflectionTestUtils.setField(raceDcs, "redis", flappingRedis);
        ReflectionTestUtils.setField(raceDcs, "dataSource", strict2Ds);
        ReflectionTestUtils.setField(raceDcs, "transactionManager", raceTxMgr);
        raceDcs.initTxTemplate();

        TransactionTemplate rcTx = new TransactionTemplate(raceTxMgr);
        rcTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        CountDownLatch holderInCs = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> threadA = pool.submit(() -> raceDcs.executeInRcTxWithShiftOpenEodLock(777L, rcTx, tx -> {
                holderInCs.countDown();
                try {
                    allowRelease.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                return "A_DONE";
            }));
            assertTrue(holderInCs.await(3, TimeUnit.SECONDS));

            // 线程 B 遇 Redis 抖动切 DB GET_LOCK -> 必须被线程 A 持有的 GET_LOCK 阻塞互斥直到超时抛 SHIFT_BUSY
            Future<Throwable> threadB = pool.submit(() -> {
                try {
                    raceDcs.executeInRcTxWithShiftOpenEodLock(777L, rcTx, tx -> "B_BREACHED");
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Throwable bErr = threadB.get(5, TimeUnit.SECONDS);
            assertNotNull(bErr, "P1-C：Redis 抖动双脑时，线程 B 必须被单源 GET_LOCK 拦截，绝不可穿透互斥");
            assertInstanceOf(ServiceException.class, bErr);
            assertEquals(SHIFT_BUSY.getCode(), ((ServiceException) bErr).getCode());

            allowRelease.countDown();
            assertEquals("A_DONE", threadA.get(3, TimeUnit.SECONDS));
        } finally {
            allowRelease.countDown();
            pool.shutdownNow();
        }

        // 4) Redis 和 DB 双故障 -> Fail-Closed（绝不静默无锁放行）
        DataSource brokenDs = mock(DataSource.class);
        when(brokenDs.getConnection()).thenThrow(new SQLException("DB down"));
        ReflectionTestUtils.setField(dailyCloseService, "dataSource", brokenDs);
        assertNull(dailyCloseService.acquireEodLockForShiftOpenInTx(777L), "Redis 与 DB 双故障必须 Fail-Closed");
    }

    // ========== P1-2 / P1-E / P2-B：留桌已付批次禁非管理员改单 + BarWaiterPerfService 口径对齐 ==========

    @Test
    void p1_2_nonAdminBlockedOnPaidAndKeepOpenPaidBatches_andPerfFormulaAligned() {
        mockLoginUser(21L, 100L);

        BarOrderService orderService = new BarOrderService();
        BarOrderMapper orderMapper = mock(BarOrderMapper.class);
        BarOrderBatchMapper batchMapper = mock(BarOrderBatchMapper.class);
        BarOrderItemMapper itemMapper = mock(BarOrderItemMapper.class);
        BarOrderSettleMapper settleMapper = mock(BarOrderSettleMapper.class);
        BarDailyCloseMapper dailyCloseMapper = mock(BarDailyCloseMapper.class);
        BarPermService permService = mock(BarPermService.class);
        BarStaffService staffService = mock(BarStaffService.class);
        BarStaffNameService staffNameService = mock(BarStaffNameService.class);
        BarStaffOpLogService opLogService = mock(BarStaffOpLogService.class);
        BarMinSpendService minSpendService = mock(BarMinSpendService.class);
        BarCouponQuery couponQuery = mock(BarCouponQuery.class);

        ReflectionTestUtils.setField(orderService, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(orderService, "batchMapper", batchMapper);
        ReflectionTestUtils.setField(orderService, "itemMapper", itemMapper);
        ReflectionTestUtils.setField(orderService, "settleMapper", settleMapper);
        ReflectionTestUtils.setField(orderService, "dailyCloseMapper", dailyCloseMapper);
        ReflectionTestUtils.setField(orderService, "permService", permService);
        ReflectionTestUtils.setField(orderService, "staffService", staffService);
        ReflectionTestUtils.setField(orderService, "staffNameService", staffNameService);
        ReflectionTestUtils.setField(orderService, "opLogService", opLogService);
        ReflectionTestUtils.setField(orderService, "minSpendService", minSpendService);
        ReflectionTestUtils.setField(orderService, "couponQuery", couponQuery);
        ReflectionTestUtils.setField(orderService, "transactionTemplate", new TransactionTemplate(noopTxManager()));

        BarPermService.Perms plainPerms = new BarPermService.Perms();
        plainPerms.setOwner(false);
        plainPerms.setCanAdmin(false);
        plainPerms.setReadOnly(false);
        when(permService.current()).thenReturn(plainPerms);

        // 1) 普通员工改本人 STATUS_PAID 已结单批次 -> PERM_DENIED
        BarOrderDO paidOrder = new BarOrderDO();
        paidOrder.setId(500L);
        paidOrder.setTableNo("A1");
        paidOrder.setStatus(BarOrderDO.STATUS_PAID);
        paidOrder.setOpenKey(10L);
        BarOrderBatchDO paidBatch = new BarOrderBatchDO();
        paidBatch.setId(600L);
        paidBatch.setOrderId(500L);
        paidBatch.setBatchNo(1);
        paidBatch.setOrderedBy(21L);
        paidBatch.setBizDate(LocalDate.of(2026, 12, 30));

        when(batchMapper.selectById(600L)).thenReturn(paidBatch);
        when(minSpendService.lockOrderWithSit(500L)).thenReturn(paidOrder);
        when(orderMapper.selectOne(any())).thenReturn(paidOrder);
        when(batchMapper.selectOne(any())).thenReturn(paidBatch);
        when(itemMapper.selectList(any())).thenReturn(List.of());

        ServiceException ex1 = assertThrows(ServiceException.class, () -> orderService.updateBatchOrderedBy(600L, 22L));
        assertEquals(PERM_DENIED.getCode(), ex1.getCode(), "无 canAdmin 的员工改 STATUS_PAID 已结单必报 PERM_DENIED");

        // 2) P1-E：默认留桌模式下 STATUS_OPEN 但 batch.settledMark=true 或 item.paidMark=true -> 普通员工仍必报 PERM_DENIED
        BarOrderDO keepOpenOrder = new BarOrderDO();
        keepOpenOrder.setId(502L);
        keepOpenOrder.setTableNo("A3");
        keepOpenOrder.setStatus(BarOrderDO.STATUS_OPEN);
        keepOpenOrder.setOpenKey(12L);
        BarOrderBatchDO keepOpenBatch = new BarOrderBatchDO();
        keepOpenBatch.setId(602L);
        keepOpenBatch.setOrderId(502L);
        keepOpenBatch.setBatchNo(1);
        keepOpenBatch.setOrderedBy(21L);
        keepOpenBatch.setSettledMark(true);
        keepOpenBatch.setBizDate(LocalDate.of(2026, 12, 30));

        when(batchMapper.selectById(602L)).thenReturn(keepOpenBatch);
        when(minSpendService.lockOrderWithSit(502L)).thenReturn(keepOpenOrder);
        when(orderMapper.selectOne(any())).thenReturn(keepOpenOrder);
        when(batchMapper.selectOne(any())).thenReturn(keepOpenBatch);
        when(itemMapper.selectList(any())).thenReturn(List.of());

        ServiceException ex2 = assertThrows(ServiceException.class, () -> orderService.updateBatchOrderedBy(602L, 22L));
        assertEquals(PERM_DENIED.getCode(), ex2.getCode(), "P1-E：默认留桌下已结清批次（settledMark=true）非管理员必拦");

        // 按品已付（paidMark=true）同样必拦
        keepOpenBatch.setSettledMark(false);
        BarOrderItemDO paidItem = new BarOrderItemDO();
        paidItem.setId(709L);
        paidItem.setKind(BarOrderItemDO.KIND_NORMAL);
        paidItem.setPaidMark(true);
        when(itemMapper.selectList(any())).thenReturn(List.of(paidItem));
        ServiceException ex3 = assertThrows(ServiceException.class, () -> orderService.updateBatchOrderedBy(602L, 22L));
        assertEquals(PERM_DENIED.getCode(), ex3.getCode(), "P1-E：默认留桌下按品已付（paidMark=true）非管理员必拦");

        // 3) P2-B：普通员工改本人 STATUS_OPEN 未付未日结批次 -> 跳过 countOrderPerf=false、团购 KIND_SET 不扣 promoOff、走 FOR SHARE 当前读
        BarOrderDO openOrder = new BarOrderDO();
        openOrder.setId(501L);
        openOrder.setTableNo("A2");
        openOrder.setStatus(BarOrderDO.STATUS_OPEN);
        openOrder.setOpenKey(11L);
        BarOrderBatchDO openBatch = new BarOrderBatchDO();
        openBatch.setId(601L);
        openBatch.setOrderId(501L);
        openBatch.setBatchNo(2);
        openBatch.setOrderedBy(21L);
        openBatch.setBizDate(LocalDate.of(2026, 12, 30));

        BarOrderItemDO normalItem = new BarOrderItemDO();
        normalItem.setId(701L);
        normalItem.setBatchId(601L);
        normalItem.setKind(BarOrderItemDO.KIND_NORMAL);
        normalItem.setCountOrderPerf(true);
        normalItem.setQuantity(2);
        normalItem.setVoidQuantity(0);
        normalItem.setGiftQuantity(0);
        normalItem.setUnitPrice(8850); // 17700 - 1000 = 16700
        normalItem.setPromoOff(1000);

        BarOrderItemDO excludedItem = new BarOrderItemDO();
        excludedItem.setId(702L);
        excludedItem.setBatchId(601L);
        excludedItem.setKind(BarOrderItemDO.KIND_NORMAL);
        excludedItem.setCountOrderPerf(false); // 关闭计入点单业绩，不计入
        excludedItem.setQuantity(1);
        excludedItem.setUnitPrice(5000);

        BarOrderItemDO setItem = new BarOrderItemDO();
        setItem.setId(703L);
        setItem.setBatchId(601L);
        setItem.setKind(BarOrderItemDO.KIND_SET);
        setItem.setCountOrderPerf(true);
        setItem.setQuantity(1);
        setItem.setUnitPrice(10000); // 10000，KIND_SET 不扣 promoOff
        setItem.setPromoOff(999);

        AdminUserDO targetUser = new AdminUserDO();
        targetUser.setId(22L);
        targetUser.setStatus(CommonStatusEnum.ENABLE.getStatus());

        when(batchMapper.selectById(601L)).thenReturn(openBatch);
        when(minSpendService.lockOrderWithSit(501L)).thenReturn(openOrder);
        when(orderMapper.selectOne(any())).thenReturn(openOrder);
        when(batchMapper.selectOne(any())).thenReturn(openBatch);
        when(dailyCloseMapper.selectOne(any())).thenReturn(null);
        when(couponQuery.recordedOf(501L, 703L)).thenReturn(0);
        when(staffService.getTenantUser(22L)).thenReturn(targetUser);
        when(itemMapper.selectList(any())).thenReturn(List.of(normalItem, excludedItem, setItem));
        when(staffNameService.getNickname(21L)).thenReturn("小张");
        when(staffNameService.getNickname(22L)).thenReturn("小李");

        orderService.updateBatchOrderedBy(601L, 22L);

        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(opLogService).record(eq(BarStaffOpLogDO.ACT_OPEN), eq(601L), detailCap.capture());
        // 16700 + 10000 = 26700 分 = ¥267（excludedItem 的 5000 分被剔除，setItem 不扣 999 分）
        assertTrue(detailCap.getValue().contains("¥267"), "P2-B：op_log 业绩口径须对齐 BarWaiterPerfService，实得：" + detailCap.getValue());
        assertTrue(detailCap.getValue().contains("小张 → 小李"));
    }

    // ========== P1-4：todayTopups 拆三条索引查询、500 分片、内存去重、id 倒序限 200 ==========

    @Test
    void p1_4_todayTopupsSplitsIntoThreeIndexedQueriesChunksAt500DedupsAndLimits200() {
        BarMemberService svc = new BarMemberService();
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarMemberTxnMapper txnMapper = mock(BarMemberTxnMapper.class);
        BarOrderMapper orderMapper = mock(BarOrderMapper.class);
        ReflectionTestUtils.setField(svc, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(svc, "txnMapper", txnMapper);
        ReflectionTestUtils.setField(svc, "orderMapper", orderMapper);

        when(bizDayService.today()).thenReturn(LocalDate.of(2026, 12, 30));

        List<BarOrderDO> onTables = new ArrayList<>();
        for (long i = 1; i <= 620; i++) {
            BarOrderDO o = new BarOrderDO();
            o.setId(i);
            onTables.add(o);
        }
        when(orderMapper.selectList(any())).thenReturn(onTables);

        List<BarMemberTxnDO> q1 = new ArrayList<>();
        for (long id = 1; id <= 210; id++) {
            BarMemberTxnDO t = new BarMemberTxnDO();
            t.setId(id);
            q1.add(t);
        }
        BarMemberTxnDO q2Dup = new BarMemberTxnDO();
        q2Dup.setId(205L);
        BarMemberTxnDO q2Unique = new BarMemberTxnDO();
        q2Unique.setId(999L);
        BarMemberTxnDO q3Chunk1 = new BarMemberTxnDO();
        q3Chunk1.setId(500L);
        BarMemberTxnDO q3Chunk2 = new BarMemberTxnDO();
        q3Chunk2.setId(1000L);

        when(txnMapper.selectList(any()))
                .thenReturn(q1)
                .thenReturn(List.of(q2Dup, q2Unique))
                .thenReturn(List.of(q3Chunk1))
                .thenReturn(List.of(q3Chunk2));

        List<BarMemberTxnDO> result = svc.todayTopups(null);
        verify(txnMapper, times(4)).selectList(any());
        assertEquals(200, result.size());
        assertEquals(1000L, result.get(0).getId());
        assertEquals(999L, result.get(1).getId());
        assertEquals(500L, result.get(2).getId());
        assertEquals(210L, result.get(3).getId());
        assertEquals(200, result.stream().map(BarMemberTxnDO::getId).distinct().count());
    }

    // ========== P1-5 & P1-D：带开放班补结 3 天落首日 + 历史补结不关今晚班 + 空 rid 内部隔离键 + 严禁静默回落 anchorDate ==========

    @Test
    void p1_5_and_p1_d_catchupCashPlacement_historicalOnlyKeepsOpenShift_andNullRidIsolated() {
        mockLoginUser(1L, 888L);

        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShiftService shiftService = mock(BarShiftService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarReportService reportService = mock(BarReportService.class);
        BarPermService permService = mock(BarPermService.class);

        BarPermService.Perms ownerPerms = new BarPermService.Perms();
        ownerPerms.setOwner(true);
        ownerPerms.setReadOnly(false);
        when(permService.current()).thenReturn(ownerPerms);

        BarDailyCloseService svc = buildDailyCloseService(
                dcMapper, shiftMapper, shiftService, bizDayService, reportService, permService,
                noopTxManager(), null, null);

        LocalDate today = BarBizDayService.naturalDate(LocalDateTime.now());
        LocalDate d1 = today.minusDays(3);
        LocalDate d2 = today.minusDays(2);
        LocalDate d3 = today.minusDays(1);

        // 场景 A（P1-5）：滞留开放班在 d1，补结 3 天 [d1,d2,d3] -> 现金写 d1，锚点写 d3，同 rid 重放恒等
        BarShiftDO oldShift = new BarShiftDO();
        oldShift.setId(55L);
        oldShift.setStatus(BarShiftDO.STATUS_OPEN);
        oldShift.setOpenKey(1);
        oldShift.setBizDate(d1);

        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(oldShift);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(oldShift);
        when(bizDayService.earliestUnclosedDate(eq(oldShift), any())).thenReturn(d1);

        LocalDateTime closedAt = LocalDateTime.now().withNano(0);
        when(shiftService.closeLockedInTx(eq(oldShift), eq(14800), eq(true), eq(1L)))
                .thenReturn(new BarShiftService.ClosedShiftSnap(55L, d1, 14800, 15000, -200, closedAt));

        when(dcMapper.selectOne(any())).thenReturn(null);
        when(dcMapper.selectList(any())).thenReturn(List.of());
        when(dcMapper.selectActiveBizDates(eq(888L), any(), any())).thenReturn(List.of());
        when(reportService.computeDayFinancialSnapshotsBatch(any())).thenReturn(Map.of());

        List<BarDailyCloseDO> inserted = new ArrayList<>();
        AtomicLong idSeq = new AtomicLong(1000L);
        when(dcMapper.insert(any(BarDailyCloseDO.class))).thenAnswer(inv -> {
            BarDailyCloseDO row = inv.getArgument(0);
            row.setId(idSeq.incrementAndGet());
            inserted.add(row);
            return 1;
        });

        String rid = "CATCHUP-P15-TEST";
        BarDailyCloseService.EodCatchupResult res = svc.eodCatchup(today.toString(), 14800, 55L, rid);
        assertEquals(3, inserted.size());
        BarDailyCloseDO row1 = inserted.get(0);
        BarDailyCloseDO row2 = inserted.get(1);
        BarDailyCloseDO row3 = inserted.get(2);
        assertEquals(d1, row1.getBizDate());
        assertEquals(55L, row1.getShiftId());
        assertEquals(14800, row1.getCashCounted());
        assertNull(row1.getRequestId());
        assertNull(row2.getShiftId());
        assertNull(row3.getShiftId());
        assertEquals(rid, row3.getRequestId());

        when(dcMapper.selectOne(any())).thenReturn(row3, null, row1);
        BarDailyCloseService.EodCatchupResult replay = svc.eodCatchup(today.toString(), 14800, 55L, rid);
        assertTrue(replay.isAlreadyDone());
        assertEquals(55L, replay.getShiftId());
        assertEquals(14800, replay.getCashCountedFen());
        assertEquals(-200, replay.getCashDiffFen());

        when(dcMapper.selectOne(any())).thenReturn(row3, null, row1);
        ServiceException tampered = assertThrows(ServiceException.class,
                () -> svc.eodCatchup(today.toString(), 14000, 55L, rid));
        assertEquals(REQUEST_ID_REUSED.getCode(), tampered.getCode());

        // 场景 B（P1-D）：今晚已开班（openShift.bizDate = today），滞后 400 天 -> 仅补结早于 today 的历史区间，
        // 绝不关闭今晚开放班，且空 rid 自动写入唯一内部锚点键（防同秒串批）
        inserted.clear();
        BarShiftDO tonightShift = new BarShiftDO();
        tonightShift.setId(66L);
        tonightShift.setStatus(BarShiftDO.STATUS_OPEN);
        tonightShift.setOpenKey(1);
        tonightShift.setBizDate(today);
        LocalDate oldFrom = today.minusDays(400);
        LocalDate batch1Target = oldFrom.plusDays(3); // 远早于 today，不覆盖今晚班

        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(tonightShift);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(tonightShift);
        when(bizDayService.earliestUnclosedDate(eq(tonightShift), any())).thenReturn(oldFrom);
        when(dcMapper.selectOne(any())).thenReturn(null);
        when(dcMapper.selectList(any())).thenReturn(List.of());

        BarDailyCloseService.EodCatchupResult histRes = svc.eodCatchup(batch1Target.toString(), null, null, null);
        assertFalse(histRes.isShiftClosed(), "P1-D：目标日 <= 今晚开放班 bizDate 时，严禁关闭今晚班次");
        assertNull(histRes.getShiftId());
        assertEquals(3, histRes.getClosedDays());
        verify(shiftService, never()).closeLockedInTx(eq(tonightShift), anyInt(), anyBoolean(), any());
        BarDailyCloseDO histAnchor = inserted.get(inserted.size() - 1);
        assertNotNull(histAnchor.getRequestId(), "P1-D：空 rid 补结也必须写非空内部批次锚点键，防同秒 findCatchupShiftRow 串批");
        assertTrue(histAnchor.getRequestId().startsWith("catchup-auto-"));

        // 场景 C（P1-D）：若开放班次日 d1 已存在台账，绝不可把班次现金差异静默挪到 anchorDate（必须显式拒单）
        BarDailyCloseDO existedD1 = new BarDailyCloseDO();
        existedD1.setId(9999L);
        existedD1.setBizDate(d1);
        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(oldShift);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(oldShift);
        when(bizDayService.earliestUnclosedDate(eq(oldShift), any())).thenReturn(d1);
        when(dcMapper.selectList(any())).thenReturn(List.of(existedD1));

        ServiceException badShiftDay = assertThrows(ServiceException.class,
                () -> svc.eodCatchup(today.toString(), 14800, 55L, "CATCHUP-BAD-SHIFT-DAY"));
        assertEquals(EOD_CATCHUP_DATE_INVALID.getCode(), badShiftDay.getCode(),
                "P1-D：班次所属营业日已存在台账时必须显式拦截，严禁回落写入 anchorDate");
    }

    // ========== P1-3：updateTopupStaff 与 transferTopupTable 双入口单连接锁 + 日结后必拒 ==========

    @Test
    void p1_3_updateTopupStaffAndTransferTopupTable_bothAcquireEodLockAndRejectAfterEodClose() throws Exception {
        mockLoginUser(1L, 999L);

        Map<String, Semaphore> dbLocks = new ConcurrentHashMap<>();
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        DataSource strict1Ds = strictPoolMysqlLockDataSource(1, dbLocks, events, null);
        DataSourceTransactionManager realTxMgr = new DataSourceTransactionManager(strict1Ds);

        BarDailyCloseService dailyCloseService = new BarDailyCloseService();
        ReflectionTestUtils.setField(dailyCloseService, "dataSource", strict1Ds);
        ReflectionTestUtils.setField(dailyCloseService, "transactionManager", realTxMgr);
        dailyCloseService.initTxTemplate();

        BarMemberService svc = new BarMemberService();
        BarPermService permService = mock(BarPermService.class);
        BarStaffService staffService = mock(BarStaffService.class);
        BarShiftLock shiftLock = mock(BarShiftLock.class);
        BarMemberTxnMapper txnMapper = mock(BarMemberTxnMapper.class);
        BarOrderMapper orderMapper = mock(BarOrderMapper.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarDailyCloseMapper dailyCloseMapper = mock(BarDailyCloseMapper.class);

        ReflectionTestUtils.setField(svc, "permService", permService);
        ReflectionTestUtils.setField(svc, "staffService", staffService);
        ReflectionTestUtils.setField(svc, "shiftLock", shiftLock);
        ReflectionTestUtils.setField(svc, "txnMapper", txnMapper);
        ReflectionTestUtils.setField(svc, "orderMapper", orderMapper);
        ReflectionTestUtils.setField(svc, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dailyCloseMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(svc, "transactionManager", realTxMgr);

        BarPermService.Perms ownerPerms = new BarPermService.Perms();
        ownerPerms.setOwner(true);
        ownerPerms.setReadOnly(false);
        when(permService.current()).thenReturn(ownerPerms);

        AdminUserDO target = new AdminUserDO();
        target.setId(2L);
        target.setStatus(CommonStatusEnum.ENABLE.getStatus());
        when(staffService.getTenantUser(2L)).thenReturn(target);

        LocalDate bizDay = LocalDate.of(2026, 12, 30);
        BarMemberTxnDO topup = new BarMemberTxnDO();
        topup.setId(300L);
        topup.setType(BarMemberTxnDO.TYPE_TOPUP);
        topup.setBizDate(bizDay);
        topup.setUndone(false);
        topup.setUndoStatus(0);
        when(txnMapper.selectById(300L)).thenReturn(topup);
        when(txnMapper.selectOne(any(Wrapper.class))).thenReturn(topup);
        when(bizDayService.todayCurrentRead()).thenReturn(bizDay);

        BarDailyCloseDO closedRow = new BarDailyCloseDO();
        closedRow.setId(10L);
        closedRow.setBizDate(bizDay);
        when(dailyCloseMapper.selectOne(any(Wrapper.class))).thenReturn(closedRow);

        // 1) updateTopupStaff 在严格 1 连接池下走单连接 GET_LOCK，且 eod-close 后必拒并正确回滚释锁
        ServiceException ex1 = assertThrows(ServiceException.class, () -> svc.updateTopupStaff(300L, 2L, null));
        assertTrue(ex1.getMessage().contains("已日结"));
        assertTrue(events.contains("GET_LOCK:bar:eod:999"));
        assertTrue(events.contains("ROLLBACK"));
        assertTrue(events.contains("RELEASE_LOCK:bar:eod:999"));
        assertTrue(events.indexOf("RELEASE_LOCK:bar:eod:999") > events.indexOf("ROLLBACK"));

        // 2) transferTopupTable 在严格 1 连接池下于 bar_order(FOR SHARE) 后拿单连接 GET_LOCK，eod-close 后必拒且 COMMIT/ROLLBACK 后释锁
        events.clear();
        BarOrderDO targetOrder = new BarOrderDO();
        targetOrder.setId(800L);
        targetOrder.setTableNo("B1");
        targetOrder.setStatus(BarOrderDO.STATUS_OPEN);
        targetOrder.setOpenKey(80L);
        when(orderMapper.selectList(any(Wrapper.class))).thenReturn(List.of(targetOrder));

        ServiceException ex2 = assertThrows(ServiceException.class, () -> svc.transferTopupTable(300L, 800L));
        assertTrue(ex2.getMessage().contains("已日结"));
        assertTrue(events.contains("GET_LOCK:bar:eod:999"));
        assertTrue(events.contains("ROLLBACK"));
        assertTrue(events.contains("RELEASE_LOCK:bar:eod:999"));
        assertTrue(events.indexOf("RELEASE_LOCK:bar:eod:999") > events.indexOf("ROLLBACK"),
                "P1-3：transferTopupTable 必须在事务回滚/提交后经 afterCompletion 释锁，实得：" + events);
        verify(txnMapper, never()).update(any(), any());
    }

}
