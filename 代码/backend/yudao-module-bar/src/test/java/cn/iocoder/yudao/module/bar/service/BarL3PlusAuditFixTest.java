package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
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
import java.util.concurrent.atomic.AtomicLong;

import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 1.5.0 L3+ 守门审计修复单元测试（P0-1 / P1-1 / P1-2 / P1-4 / P1-5）。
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

    /** 构造模拟 MySQL GET_LOCK / RELEASE_LOCK 互斥语义的内存 DataSource */
    private static DataSource fakeMysqlLockDataSource(Map<String, Semaphore> locks, List<String> ops) throws Exception {
        DataSource ds = mock(DataSource.class);
        when(ds.getConnection()).thenAnswer(inv -> {
            Connection conn = mock(Connection.class);
            when(conn.isClosed()).thenReturn(false);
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
                        ops.add("GET_LOCK:" + name);
                        Semaphore sem = locks.computeIfAbsent(name, k -> new Semaphore(1));
                        boolean ok = sem.tryAcquire(Math.min(timeoutHolder[0], 1), TimeUnit.SECONDS);
                        when(rs.getInt(1)).thenReturn(ok ? 1 : 0);
                    } else if (sqlText.contains("RELEASE_LOCK")) {
                        ops.add("RELEASE_LOCK:" + name);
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

    // ========== P0-1：营业日对齐自然日 & 提前推进不倒退 & 滞后检测 ==========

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
        assertEquals(LocalDate.of(2026, 12, 30), svc.todayWithoutOpenShift(now),
                "最后日结 11-15、无开放班在 12-30 22:00 时今日营业日必须对齐 12-30");
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, now),
                "最后日结 11-15、无开放班在 12-30 22:00 自动/手动开班必须落 12-30");

        BarBizDayService.LagInfo lag = svc.inspectLag(null, now);
        assertEquals(LocalDate.of(2026, 11, 16), lag.catchupFrom());
        assertEquals(44, lag.lagDays(), "11-16 至 12-29 共滞后 44 天供看板提示与一键补结");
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

        // 12-30 03:00 的自然营业日仍是 12-29，因 12-29 已日结，须保持提前推进的 12-30 不倒退
        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 3, 0);
        assertEquals(LocalDate.of(2026, 12, 30), svc.todayWithoutOpenShift(now));
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, now));
        BarBizDayService.LagInfo lag = svc.inspectLag(null, now);
        assertEquals(0, lag.lagDays());
    }

    @Test
    void p0_1_missedOneNight_nextNightShiftDoesNotMerge() {
        BarBizDayService svc = new BarBizDayService();
        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarDailyCloseService dcService = mock(BarDailyCloseService.class);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dcMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dcService);

        // 12-28 已日结，12-29 漏日结（仅盲盘交班），12-30 20:00 开班绝不记入 12-29
        BarDailyCloseDO dec28 = new BarDailyCloseDO();
        dec28.setBizDate(LocalDate.of(2026, 12, 28));
        when(dcMapper.selectOne(any())).thenReturn(dec28);
        when(dcMapper.selectList(any())).thenReturn(List.of(dec28));

        LocalDateTime night1 = LocalDateTime.of(2026, 12, 29, 21, 0);
        LocalDateTime night2 = LocalDateTime.of(2026, 12, 30, 20, 0);
        assertEquals(LocalDate.of(2026, 12, 29), svc.resolveBizDateForNewShiftLocked(100L, night1));
        assertEquals(LocalDate.of(2026, 12, 30), svc.resolveBizDateForNewShiftLocked(100L, night2),
                "漏结 12-29 后，12-30 晚新开班必须落 12-30，绝不两晚并账");

        // 中间日缺台账（12-27 已结、12-28 漏结、12-29 已结）仍被 inspectLag 精准识别
        BarDailyCloseDO dec27 = new BarDailyCloseDO();
        dec27.setBizDate(LocalDate.of(2026, 12, 27));
        BarDailyCloseDO dec29 = new BarDailyCloseDO();
        dec29.setBizDate(LocalDate.of(2026, 12, 29));
        when(dcMapper.selectList(any())).thenReturn(List.of(dec27, dec29));
        BarBizDayService.LagInfo holeLag = svc.inspectLag(null, night2);
        assertEquals(LocalDate.of(2026, 12, 28), holeLag.catchupFrom());
        assertEquals(1, holeLag.lagDays());
    }

    // ========== P1-1：Redis 抛异常降级为 DB 互斥（开班成功 + 并发 eod-close 互斥 + 双故障 Fail-Closed） ==========

    @Test
    void p1_1_redisFailureFallsBackToMysqlGetLock_shiftOpenSucceedsAndConcurrentEodMutuallyExcluded() throws Exception {
        mockLoginUser(10L, 777L);

        // 1) Mock StringRedisTemplate：setIfAbsent 抛 RedisConnectionFailureException
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("Redis down"));

        Map<String, Semaphore> dbLocks = new ConcurrentHashMap<>();
        List<String> ops = Collections.synchronizedList(new ArrayList<>());
        DataSource fakeDs = fakeMysqlLockDataSource(dbLocks, ops);

        BarDailyCloseService dailyCloseService = new BarDailyCloseService();
        ReflectionTestUtils.setField(dailyCloseService, "redis", redis);
        ReflectionTestUtils.setField(dailyCloseService, "dataSource", fakeDs);

        // 2) 验证 Redis 异常时 BarShiftService.open 经 DB GET_LOCK 降级成功开班
        BarShiftService shiftService = new BarShiftService();
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShopSettingService shopSettingService = mock(BarShopSettingService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        ReflectionTestUtils.setField(shiftService, "shiftMapper", shiftMapper);
        ReflectionTestUtils.setField(shiftService, "shopSettingService", shopSettingService);
        ReflectionTestUtils.setField(shiftService, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(shiftService, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(shiftService, "transactionManager", noopTxManager());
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
        assertEquals(901L, shiftId, "Redis 抛异常时开班必须通过 DB GET_LOCK 降级成功");
        assertTrue(ops.contains("GET_LOCK:bar:eod:777"), "必须走 MySQL GET_LOCK('bar:eod:<tenant>')");
        assertTrue(ops.contains("RELEASE_LOCK:bar:eod:777"), "开班完成后必须调用 RELEASE_LOCK 释锁");

        // 3) 验证降级锁下的并发互斥：一方持锁期间，另一方（并发 eod-close / shift-open）必须被互斥拦截
        BarDailyCloseService.EodLock heldByEod = dailyCloseService.acquireEodLockForShiftOpen(777L);
        assertNotNull(heldByEod);
        assertEquals(BarDailyCloseService.EodLock.Mode.DB, heldByEod.mode);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<BarDailyCloseService.EodLock> contender = pool.submit(
                    () -> dailyCloseService.acquireEodLockForShiftOpen(777L));
            assertNull(contender.get(5, TimeUnit.SECONDS), "持 DB 锁期间并发方绝不可同时拿到锁");
        } finally {
            dailyCloseService.releaseEodLock(heldByEod);
            pool.shutdownNow();
        }
        // 释锁后可以再次拿锁
        BarDailyCloseService.EodLock reacquired = dailyCloseService.acquireEodLockForShiftOpen(777L);
        assertNotNull(reacquired);
        dailyCloseService.releaseEodLock(reacquired);

        // 4) Redis 和 DB 同时异常 -> Fail-Closed（绝不静默无锁放行）
        DataSource brokenDs = mock(DataSource.class);
        when(brokenDs.getConnection()).thenThrow(new SQLException("DB down"));
        ReflectionTestUtils.setField(dailyCloseService, "dataSource", brokenDs);
        assertNull(dailyCloseService.acquireEodLockForShiftOpen(777L), "Redis 与 DB 双异常必须 Fail-Closed");
    }

    // ========== P1-2：改批次下单人权限收紧 + op_log 写入受影响业绩金额 ==========

    @Test
    void p1_2_nonAdminCannotEditPaidBatch_canEditOwnOpenBatchWithPerfAmountLogged() {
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
        ReflectionTestUtils.setField(orderService, "transactionTemplate", new TransactionTemplate(noopTxManager()));

        BarPermService.Perms plainPerms = new BarPermService.Perms();
        plainPerms.setOwner(false);
        plainPerms.setCanAdmin(false);
        plainPerms.setReadOnly(false);
        when(permService.current()).thenReturn(plainPerms);

        // 1) 普通员工改本人 STATUS_PAID 已结单批次 -> 必须报 PERM_DENIED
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

        ServiceException ex = assertThrows(ServiceException.class, () -> orderService.updateBatchOrderedBy(600L, 22L));
        assertEquals(PERM_DENIED.getCode(), ex.getCode(), "无 canAdmin 的员工改已结单必须报 PERM_DENIED");

        // 2) 普通员工改本人 STATUS_OPEN 未日结批次 -> 成功，且 op_log 写入受影响的业绩金额（整数分转元）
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

        BarOrderItemDO item = new BarOrderItemDO();
        item.setId(701L);
        item.setBatchId(601L);
        item.setKind(BarOrderItemDO.KIND_NORMAL);
        item.setQuantity(2);
        item.setVoidQuantity(0);
        item.setGiftQuantity(0);
        item.setUnitPrice(8850); // 2 * 88.50 = 177.00 -> 17700 分
        item.setPromoOff(1000);  // 折后 167.00 -> 16700 分

        AdminUserDO targetUser = new AdminUserDO();
        targetUser.setId(22L);
        targetUser.setStatus(CommonStatusEnum.ENABLE.getStatus());

        when(batchMapper.selectById(601L)).thenReturn(openBatch);
        when(minSpendService.lockOrderWithSit(501L)).thenReturn(openOrder);
        when(orderMapper.selectOne(any())).thenReturn(openOrder);
        when(batchMapper.selectOne(any())).thenReturn(openBatch);
        when(dailyCloseMapper.selectCount(any())).thenReturn(0L);
        when(staffService.getTenantUser(22L)).thenReturn(targetUser);
        when(itemMapper.selectList(any())).thenReturn(List.of(item));
        when(staffNameService.getNickname(21L)).thenReturn("小张");
        when(staffNameService.getNickname(22L)).thenReturn("小李");

        orderService.updateBatchOrderedBy(601L, 22L);

        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(opLogService).record(eq(BarStaffOpLogDO.ACT_OPEN), eq(601L), detailCap.capture());
        assertTrue(detailCap.getValue().contains("¥167"), "op_log 必须写入受影响的整数分点单业绩金额，实得：" + detailCap.getValue());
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

        // 构造 620 个在桌订单，验证 onTableIds 按 500 分成 2 批（500 + 120）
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
                .thenReturn(q1)                      // Q1: (tenant, biz_date, type)
                .thenReturn(List.of(q2Dup, q2Unique)) // Q2: (tenant, undo_status=1)
                .thenReturn(List.of(q3Chunk1))        // Q3 chunk 1 (500 ids)
                .thenReturn(List.of(q3Chunk2));       // Q3 chunk 2 (120 ids)

        List<BarMemberTxnDO> result = svc.todayTopups(null);

        // 共触发 4 次 txnMapper.selectList（Q1 + Q2 + Q3两片）
        verify(txnMapper, times(4)).selectList(any());
        assertEquals(200, result.size(), "合并去重后必须截断为最多 200 条");
        assertEquals(1000L, result.get(0).getId());
        assertEquals(999L, result.get(1).getId());
        assertEquals(500L, result.get(2).getId());
        assertEquals(210L, result.get(3).getId());
        assertEquals(200, result.stream().map(BarMemberTxnDO::getId).distinct().count(), "结果必须去重无重复 id");
    }

    // ========== P1-5：一键补日结 3 天时班次现金差异落首日 + 同 rid 幂等重放恒等 ==========

    @Test
    void p1_5_catchupThreeDaysWithOpenShift_writesCashToFirstDayAndReplaysIdentically() {
        mockLoginUser(1L, 888L);

        BarDailyCloseService svc = new BarDailyCloseService();
        BarDailyCloseMapper dcMapper = mock(BarDailyCloseMapper.class);
        BarShiftMapper shiftMapper = mock(BarShiftMapper.class);
        BarShiftService shiftService = mock(BarShiftService.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarOrderService orderService = mock(BarOrderService.class);
        BarReportService reportService = mock(BarReportService.class);
        BarShopSettingService shopSettingService = mock(BarShopSettingService.class);
        BarModuleService moduleService = mock(BarModuleService.class);
        BarPermService permService = mock(BarPermService.class);
        BarVoidRequestMapper voidRequestMapper = mock(BarVoidRequestMapper.class);
        BarStockDocMapper stockDocMapper = mock(BarStockDocMapper.class);
        BarOrderMapper orderMapper = mock(BarOrderMapper.class);
        BarPaymentMapper paymentMapper = mock(BarPaymentMapper.class);
        BarLiveEventMapper liveEventMapper = mock(BarLiveEventMapper.class);
        BarPayChannelTxnMapper payChannelTxnMapper = mock(BarPayChannelTxnMapper.class);
        BarMemberTxnMapper memberTxnMapper = mock(BarMemberTxnMapper.class);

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
        ReflectionTestUtils.setField(svc, "transactionManager", noopTxManager());
        svc.initTxTemplate();

        BarPermService.Perms ownerPerms = new BarPermService.Perms();
        ownerPerms.setOwner(true);
        ownerPerms.setReadOnly(false);
        when(permService.current()).thenReturn(ownerPerms);
        when(shopSettingService.postpayAllowCancel()).thenReturn(true);
        when(moduleService.everOn(any())).thenReturn(false);

        when(voidRequestMapper.selectList(any())).thenReturn(List.of());
        when(stockDocMapper.selectList(any())).thenReturn(List.of());
        when(orderMapper.selectList(any())).thenReturn(List.of());
        when(paymentMapper.selectList(any())).thenReturn(List.of());
        when(liveEventMapper.selectList(any())).thenReturn(List.of());
        when(payChannelTxnMapper.selectList(any())).thenReturn(List.of());
        when(memberTxnMapper.selectList(any())).thenReturn(List.of());

        LocalDate today = BarBizDayService.naturalDate(LocalDateTime.now());
        LocalDate d1 = today.minusDays(3);
        LocalDate d2 = today.minusDays(2);
        LocalDate d3 = today.minusDays(1);

        BarShiftDO openShift = new BarShiftDO();
        openShift.setId(55L);
        openShift.setStatus(BarShiftDO.STATUS_OPEN);
        openShift.setOpenKey(1);
        openShift.setBizDate(d1);

        when(shiftMapper.selectOne(any(SFunction.class), eq(1))).thenReturn(openShift);
        when(shiftMapper.selectOne(any(Wrapper.class))).thenReturn(openShift);
        when(bizDayService.earliestUnclosedDate(eq(openShift), any())).thenReturn(d1);

        LocalDateTime closedAt = LocalDateTime.now().withNano(0);
        when(shiftService.closeLockedInTx(eq(openShift), eq(14800), eq(true), eq(1L)))
                .thenReturn(new BarShiftService.ClosedShiftSnap(55L, d1, 14800, 15000, -200, closedAt));

        when(dcMapper.selectOne(any())).thenReturn(null);
        when(dcMapper.selectList(any())).thenReturn(List.of());
        when(dcMapper.selectActiveBizDates(eq(888L), eq(d1), eq(d3))).thenReturn(List.of());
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

        assertEquals(3, inserted.size(), "应写入 3 天台账");
        assertFalse(res.isAlreadyDone());
        assertEquals(55L, res.getShiftId());
        assertEquals(14800, res.getCashCountedFen());
        assertEquals(15000, res.getCashExpectedFen());
        assertEquals(-200, res.getCashDiffFen());

        // 首日（d1，班次自身 bizDate）：承载 shift_id 和全部现金盘点字段，request_id = null
        BarDailyCloseDO row1 = inserted.get(0);
        assertEquals(d1, row1.getBizDate());
        assertEquals(55L, row1.getShiftId(), "P1-5：shift_id 必须落在班次自身首日 d1");
        assertEquals(14800, row1.getCashCounted());
        assertEquals(15000, row1.getCashExpected());
        assertEquals(-200, row1.getCashDiff());
        assertNull(row1.getRequestId());

        // 次日（d2）：全空
        BarDailyCloseDO row2 = inserted.get(1);
        assertEquals(d2, row2.getBizDate());
        assertNull(row2.getShiftId());
        assertNull(row2.getCashCounted());
        assertNull(row2.getRequestId());

        // 锚点日（d3）：只写 request_id 作幂等键，不含班次现金字段
        BarDailyCloseDO row3 = inserted.get(2);
        assertEquals(d3, row3.getBizDate());
        assertNull(row3.getShiftId(), "P1-5：锚点日 d3 非班次日，shift_id 必须为 null");
        assertNull(row3.getCashCounted());
        assertEquals(rid, row3.getRequestId());

        // 同 rid 重放：anchor=row3 -> prevAnchor=null -> shiftRow=row1 -> 返回 alreadyDone=true 且现金/班次字段完全一致
        when(dcMapper.selectOne(any())).thenReturn(row3, null, row1);
        BarDailyCloseService.EodCatchupResult replay = svc.eodCatchup(today.toString(), 14800, 55L, rid);
        assertTrue(replay.isAlreadyDone());
        assertEquals(row3.getId(), replay.getAnchorId());
        assertEquals(55L, replay.getShiftId());
        assertTrue(replay.isShiftClosed());
        assertEquals(14800, replay.getCashCountedFen());
        assertEquals(15000, replay.getCashExpectedFen());
        assertEquals(-200, replay.getCashDiffFen());

        // 同 rid 篡改实点现金 -> REQUEST_ID_REUSED
        when(dcMapper.selectOne(any())).thenReturn(row3, null, row1);
        ServiceException tampered = assertThrows(ServiceException.class,
                () -> svc.eodCatchup(today.toString(), 14000, 55L, rid));
        assertEquals(REQUEST_ID_REUSED.getCode(), tampered.getCode());
    }

    // ========== P1-3：充值改人 / 转单与无班日结并发防 RR 写偏斜 ==========

    @Test
    void p1_3_updateTopupStaffAcquiresEodLockAndRejectsAfterEodClose() {
        mockLoginUser(1L, 999L);

        BarMemberService svc = new BarMemberService();
        BarPermService permService = mock(BarPermService.class);
        BarStaffService staffService = mock(BarStaffService.class);
        BarShiftLock shiftLock = mock(BarShiftLock.class);
        BarMemberTxnMapper txnMapper = mock(BarMemberTxnMapper.class);
        BarBizDayService bizDayService = mock(BarBizDayService.class);
        BarDailyCloseMapper dailyCloseMapper = mock(BarDailyCloseMapper.class);
        BarDailyCloseService dailyCloseService = mock(BarDailyCloseService.class);

        ReflectionTestUtils.setField(svc, "permService", permService);
        ReflectionTestUtils.setField(svc, "staffService", staffService);
        ReflectionTestUtils.setField(svc, "shiftLock", shiftLock);
        ReflectionTestUtils.setField(svc, "txnMapper", txnMapper);
        ReflectionTestUtils.setField(svc, "bizDayService", bizDayService);
        ReflectionTestUtils.setField(svc, "dailyCloseMapper", dailyCloseMapper);
        ReflectionTestUtils.setField(svc, "dailyCloseService", dailyCloseService);
        ReflectionTestUtils.setField(svc, "transactionManager", noopTxManager());

        BarPermService.Perms ownerPerms = new BarPermService.Perms();
        ownerPerms.setOwner(true);
        ownerPerms.setReadOnly(false);
        when(permService.current()).thenReturn(ownerPerms);

        AdminUserDO target = new AdminUserDO();
        target.setId(2L);
        target.setStatus(CommonStatusEnum.ENABLE.getStatus());
        when(staffService.getTenantUser(2L)).thenReturn(target);

        BarDailyCloseService.EodLock fakeLock = BarDailyCloseService.EodLock.local("bar:eod:close:999", "tok");
        when(dailyCloseService.acquireEodLockForTopupMutation(999L)).thenReturn(fakeLock);

        LocalDate bizDay = LocalDate.of(2026, 12, 30);
        BarMemberTxnDO topup = new BarMemberTxnDO();
        topup.setId(300L);
        topup.setType(BarMemberTxnDO.TYPE_TOPUP);
        topup.setBizDate(bizDay);
        topup.setUndone(false);
        topup.setUndoStatus(0);
        when(txnMapper.selectOne(any(Wrapper.class))).thenReturn(topup);

        // 模拟 eod-close 刚提交：todayCurrentRead 仍在 bizDay 但 bar_daily_close(FOR SHARE) 当前读已可见该日台账
        when(bizDayService.todayCurrentRead()).thenReturn(bizDay);
        BarDailyCloseDO closedRow = new BarDailyCloseDO();
        closedRow.setId(10L);
        closedRow.setBizDate(bizDay);
        when(dailyCloseMapper.selectOne(any(Wrapper.class))).thenReturn(closedRow);

        ServiceException ex = assertThrows(ServiceException.class, () -> svc.updateTopupStaff(300L, 2L, null));
        assertTrue(ex.getMessage().contains("已日结"), "eod-close 提交后改人必须被拒，实得：" + ex.getMessage());
        verify(dailyCloseService).acquireEodLockForTopupMutation(999L);
        verify(dailyCloseService).releaseEodLock(fakeLock);
        verify(txnMapper, never()).update(any(), any());
    }

}
