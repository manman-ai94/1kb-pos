package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.service.printer.BarPrinterDriver;
import cn.iocoder.yudao.module.bar.service.printer.BarTicketFormatter;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.3.0 Slice 6A：云打印机中心服务（经 L3 背对背双红队加固）。
 * - 支持芯烨云（xpyun）/ 汉印（hprt）/ 佳博云（gpcloud），58mm / 80mm（默认 80mm）；
 * - 4 大单据场景：出品单（按出品部门路由）、传菜单、收银台单（结账/赠酒/验券/日结）、存取酒单（存酒/取酒）；
 * - 权限纵深防御：全管理/任务接口统一校验 canAdmin + extPerms.workbenchModules("printer")；
 * - 所有业务打单严格走 TransactionSynchronization.afterCommit + 独立有界守护线程池，绝不阻塞或回滚收银主事务；
 * - 0 打印机门店快速短路，业务主锁内 0 额外 DB 查询；
 * - 强幂等：bar_print_job 唯一键 (tenant_id, request_id) 防重打；失败与超时滞留(>30s)任务支持 CAS 原子防并发重试。
 */
@Slf4j
@Service
public class BarPrinterService {

    private static final int MAX_PRINTERS_PER_SHOP = 30;
    private static final int MAX_RETRY_COUNT = 5;
    private static final int MAX_AUTO_RETRY_COUNT = 3;
    private static final long AUTO_RETRY_WINDOW_MINUTES = 15L;
    private static final long AUTO_RETRY_STALE_PENDING_SECONDS = 45L;
    private static final long[] AUTO_RETRY_BACKOFF_SECONDS = {15L, 45L, 120L};
    private static final int MAX_RATE_HITS_PER_MIN = 15;
    private static final long STALE_PENDING_SECONDS = 30L;
    private static final Pattern SN_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{2,64}$");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final ThreadPoolExecutor PRINT_POOL = new ThreadPoolExecutor(
            2, 4, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(512),
            r -> {
                Thread t = new Thread(r, "bar-cloud-printer");
                t.setDaemon(true);
                return t;
            },
            (r, executor) -> log.error("[BarPrinter] 打印异步队列已满（active={} queue={}），本次任务被拒绝丢弃，请检查云厂商网络并补打",
                    executor.getActiveCount(), executor.getQueue().size())
    );

    private final Map<String, BarPrinterDriver> driverMap = new LinkedHashMap<>();
    private final Map<String, Deque<Long>> rateWindows = new ConcurrentHashMap<>();
    /** 租户级启用打印机快速短路缓存（增改启停删与删除出品部门时按 tenantId 精准失效） */
    private final Map<Long, Boolean> tenantEnabledCache = new ConcurrentHashMap<>();

    @Resource
    private List<BarPrinterDriver> drivers;
    @Resource
    private BarPrinterMapper printerMapper;
    @Resource
    private BarPrintJobMapper printJobMapper;
    @Resource
    private BarOutputDeptMapper outputDeptMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarOrderItemMapper orderItemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private AdminUserMapper adminUserMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPermService permService;
    @Lazy
    @Resource
    private BarStaffOpLogService opLogService;
    @Lazy
    @Resource
    private BarProdSecurityGuard prodSecurityGuard;

    @PostConstruct
    void initDrivers() {
        if (drivers != null) {
            for (BarPrinterDriver d : drivers) {
                driverMap.put(d.vendor(), d);
            }
        }
    }

    @PreDestroy
    void shutdownPool() {
        PRINT_POOL.shutdown();
        try {
            if (!PRINT_POOL.awaitTermination(5, TimeUnit.SECONDS)) {
                PRINT_POOL.shutdownNow();
            }
        } catch (InterruptedException e) {
            PRINT_POOL.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** 纵深权限校验：1.4.0 #18 统一走 requireModule("printer")，显式白名单按是否含 printer 判定，未设白名单回退 canAdmin */
    private void requirePrinterAdmin() {
        permService.requireModule("云打印机管理", "printer");
    }

    private boolean hasEnabledPrinter(Long tenantId) {
        if (tenantId == null || tenantId <= 0) return false;
        Boolean cached = tenantEnabledCache.get(tenantId);
        if (cached != null) return cached;
        boolean exists = printerMapper.selectCount(new LambdaQueryWrapperX<BarPrinterDO>()
                .eq(BarPrinterDO::getEnabled, true)) > 0;
        tenantEnabledCache.put(tenantId, exists);
        return exists;
    }

    private void invalidateTenantCache() {
        Long tid = TenantContextHolder.getTenantId();
        if (tid != null) {
            tenantEnabledCache.remove(tid);
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        tenantEnabledCache.remove(tid);
                    }
                });
            }
        }
    }

    // ==================== 1. 云打印机配置管理（CRUD / 启停 / 注册 / 测试 / 任务与重试） ====================

    public List<VendorVO> listVendors() {
        requirePrinterAdmin();
        List<VendorVO> out = new ArrayList<>();
        for (BarPrinterDriver d : driverMap.values()) {
            VendorVO vo = new VendorVO();
            vo.setCode(d.vendor());
            vo.setName(d.displayName());
            vo.setLiveConfigured(d.isLiveConfigured());
            out.add(vo);
        }
        return out;
    }

    public List<PrinterVO> listPrinters() {
        requirePrinterAdmin();
        List<BarPrinterDO> rows = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>()
                .orderByDesc(BarPrinterDO::getEnabled)
                .orderByAsc(BarPrinterDO::getId));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, String> deptNameMap = outputDeptMapper.selectList(new LambdaQueryWrapperX<BarOutputDeptDO>()
                        .select(BarOutputDeptDO::getId, BarOutputDeptDO::getName))
                .stream()
                .collect(Collectors.toMap(BarOutputDeptDO::getId, d -> StrUtil.nullToEmpty(d.getName()), (a, b) -> a));
        return rows.stream().map(r -> toPrinterVO(r, deptNameMap)).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(SaveCmd cmd) {
        requirePrinterAdmin();
        shopSettingService.lockShopSettingForUpdate();
        List<BarPrinterDO> all = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>());
        if (all.size() >= MAX_PRINTERS_PER_SHOP) {
            throw exception(PRINTER_TOO_MANY);
        }
        ValidatedPrinter vp = validateAndNormalize(cmd, null, all);
        BarPrinterDO row = new BarPrinterDO();
        applyValidated(row, vp, true);
        row.setRegistered(false);
        row.setLastStatus("");
        row.setLastError("");
        printerMapper.insert(row);
        invalidateTenantCache();
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, row.getId(),
                "新增云打印机「" + row.getName() + "」（" + vendorDisplayName(row.getVendor()) + "）");
        return row.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(SaveCmd cmd) {
        requirePrinterAdmin();
        if (cmd.getId() == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        List<BarPrinterDO> all = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>());
        BarPrinterDO cur = all.stream().filter(p -> cmd.getId().equals(p.getId())).findFirst().orElse(null);
        if (cur == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        ValidatedPrinter vp = validateAndNormalize(cmd, cur, all);
        boolean hardwareChanged = !Objects.equals(cur.getVendor(), vp.vendor)
                || !Objects.equals(cur.getSn(), vp.sn)
                || (vp.secretKeyProvided && !Objects.equals(StrUtil.nullToEmpty(cur.getSecretKey()), vp.secretKey));
        BarPrinterDO upd = new BarPrinterDO();
        upd.setId(cur.getId());
        applyValidated(upd, vp, false);
        if (hardwareChanged) {
            upd.setRegistered(false);
            upd.setLastStatus("");
            upd.setLastError("");
        } else if ("offline".equals(cur.getLastStatus())) {
            upd.setLastStatus("");
            upd.setLastError("");
        }
        printerMapper.updateById(upd);
        invalidateTenantCache();
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, cur.getId(),
                "修改云打印机「" + vp.name + "」");
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggle(Long id, boolean enabled) {
        requirePrinterAdmin();
        if (id == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarPrinterDO cur = printerMapper.selectById(id);
        if (cur == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        if (enabled && isProdProfile()) {
            BarPrinterDriver driver = requireDriver(cur.getVendor());
            if (!driver.isLiveConfigured()) {
                throw exception(PRINTER_VENDOR_NOT_READY, vendorDisplayName(cur.getVendor()));
            }
        }
        BarPrinterDO upd = new BarPrinterDO();
        upd.setId(id);
        upd.setEnabled(enabled);
        printerMapper.updateById(upd);
        invalidateTenantCache();
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, id,
                (enabled ? "启用" : "停用") + "云打印机「" + cur.getName() + "」");
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requirePrinterAdmin();
        if (id == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarPrinterDO cur = printerMapper.selectById(id);
        if (cur == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        printerMapper.deleteById(id);
        invalidateTenantCache();
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, id, "删除云打印机「" + cur.getName() + "」");
    }

    /**
     * 删除出品部门时联动清理打印机残留的出品部门 ID（在 BarOutputDeptService.delete 事务内调用）。
     * 红队加固（Helium P1-2）：原限定部门的出品打印机若在移除后部门列表由非空变为空，
     * 严禁静默升级为「全量总出品兜底机」导致串单！自动关闭其 sceneOutput，若无其他场景则同步停用并写告警说明。
     */
    public void removeOutputDeptRefInTx(Long deptId) {
        if (deptId == null) return;
        List<BarPrinterDO> printers = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>()
                .isNotNull(BarPrinterDO::getOutputDeptIdsJson));
        boolean cacheDirty = false;
        for (BarPrinterDO p : printers) {
            List<Long> ids = parseDeptIds(p.getOutputDeptIdsJson());
            if (!ids.remove(deptId)) {
                continue;
            }
            BarPrinterDO upd = new BarPrinterDO();
            upd.setId(p.getId());
            upd.setOutputDeptIdsJson(JSONUtil.toJsonStr(ids));
            if (Boolean.TRUE.equals(p.getSceneOutput()) && ids.isEmpty()) {
                upd.setSceneOutput(false);
                boolean hasOtherScene = Boolean.TRUE.equals(p.getSceneRunner())
                        || Boolean.TRUE.equals(p.getSceneCashier())
                        || Boolean.TRUE.equals(p.getSceneWine());
                if (!hasOtherScene) {
                    upd.setEnabled(false);
                    cacheDirty = true;
                }
                upd.setLastStatus("offline");
                upd.setLastError("原绑定出品部门已删除，已暂停出品单防串单，请重新配置");
            }
            printerMapper.updateById(upd);
        }
        if (cacheDirty) {
            invalidateTenantCache();
        }
    }

    /** 注册云打印机到厂商云平台（未配置真实 Key 时走沙盒模拟注册） */
    public ActionResultVO register(Long id) {
        requirePrinterAdmin();
        if (id == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        BarPrinterDO printer = printerMapper.selectById(id);
        if (printer == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        enforceRateLimit("reg:" + TenantContextHolder.getTenantId() + ":" + id);
        BarPrinterDriver driver = requireDriver(printer.getVendor());
        BarPrinterDriver.DriverResult res = executeDriverRegister(driver, printer);
        BarPrinterDO upd = new BarPrinterDO();
        upd.setId(printer.getId());
        if (res.ok()) {
            upd.setRegistered(true);
            upd.setLastStatus(res.mock() ? "mock" : "ok");
            upd.setLastError("");
        } else {
            upd.setLastStatus("fail");
            upd.setLastError(truncate(res.message(), 250));
        }
        printerMapper.updateById(upd);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, printer.getId(),
                "注册云打印机「" + printer.getName() + "」：" + (res.ok() ? "成功" : res.message()));
        ActionResultVO vo = new ActionResultVO();
        vo.setOk(res.ok());
        vo.setMock(res.mock());
        vo.setRegistered(res.ok() || Boolean.TRUE.equals(printer.getRegistered()));
        vo.setExternalJobId(res.externalJobId());
        vo.setMessage(res.message());
        return vo;
    }

    /** 发送测试小票（写 bar_print_job 审计并返回小票文本预览） */
    public ActionResultVO testPrint(Long id) {
        requirePrinterAdmin();
        if (id == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        BarPrinterDO printer = printerMapper.selectById(id);
        if (printer == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(printer.getEnabled())) {
            throw exception(PRINTER_DISABLED, printer.getName());
        }
        enforceRateLimit("test:" + TenantContextHolder.getTenantId() + ":" + id);
        String shopName = resolveShopName();
        String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
        int width = normalizePaperWidth(printer.getPaperWidth());
        int copies = normalizeCopies(printer.getCopies());
        String nowStr = LocalDateTime.now().format(TIME_FMT);

        List<BarPrinterDriver.TicketLine> lines = List.of(
                new BarPrinterDriver.TicketLine("测试酒水 · 莫吉托", "少冰 · 标准糖", "x1", "¥68"),
                new BarPrinterDriver.TicketLine("纸张与厂商", width + "mm · " + vendorDisplayName(printer.getVendor()), copies + "份", "")
        );
        List<String> footers = List.of(
                "打印机：" + printer.getName() + " (" + printer.getSn() + ")",
                "功能：" + describeScenes(printer),
                "1Kb 酒吧收银系统 · 测试出票"
        );
        String rendered = BarTicketFormatter.render("云打印测试单", shopName, "测试台", opName, nowStr, width, lines, footers);
        BarPrinterDriver.PrintTicket ticket = new BarPrinterDriver.PrintTicket(
                BarPrintJobDO.BIZ_TEST, "云打印测试单", shopName, "测试台", opName, nowStr,
                width, copies, lines, footers, rendered, Map.of("printerId", printer.getId()), 1);

        String reqId = safeReqId("test:" + printer.getId() + ":" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        JobExecResult exec = persistAndExecuteJob(printer, BarPrintJobDO.BIZ_TEST, printer.getId(), reqId, ticket);

        ActionResultVO vo = new ActionResultVO();
        vo.setOk(exec.result.ok());
        vo.setMock(exec.result.mock());
        vo.setJobId(exec.jobId);
        vo.setExternalJobId(exec.result.externalJobId());
        vo.setMessage(exec.result.message());
        vo.setRenderedText(rendered);
        return vo;
    }

    /** 分页查询打印任务（status=2 时自动包含超过 30 秒滞留的 STATUS_PENDING 僵尸任务，方便店员一键补打） */
    public PageResult<PrintJobVO> pageJobs(Long printerId, Integer status, int pageNo, int pageSize) {
        requirePrinterAdmin();
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        LambdaQueryWrapperX<BarPrintJobDO> q = new LambdaQueryWrapperX<BarPrintJobDO>()
                .eqIfPresent(BarPrintJobDO::getPrinterId, printerId)
                .orderByDesc(BarPrintJobDO::getId);
        if (Objects.equals(status, BarPrintJobDO.STATUS_FAILED)) {
            LocalDateTime staleCutoff = LocalDateTime.now().minusSeconds(STALE_PENDING_SECONDS);
            q.and(w -> w.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_FAILED)
                    .or(w2 -> w2.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
                            .and(w3 -> w3.lt(BarPrintJobDO::getUpdateTime, staleCutoff)
                                    .or(w4 -> w4.isNull(BarPrintJobDO::getUpdateTime)
                                            .lt(BarPrintJobDO::getCreateTime, staleCutoff)))));
        } else if (status != null) {
            q.eq(BarPrintJobDO::getStatus, status);
        }
        Page<BarPrintJobDO> page = printJobMapper.selectPage(new Page<>(pNo, pSize), q);
        LocalDateTime now = LocalDateTime.now();
        List<PrintJobVO> rows = page.getRecords().stream().map(j -> toJobVO(j, now)).toList();
        return new PageResult<>(rows, page.getTotal());
    }

    /** 失败或超时滞留(>30s)打印任务重试（CAS 原子锁防并发重复出票） */
    public ActionResultVO retryJob(Long jobId) {
        requirePrinterAdmin();
        if (jobId == null) {
            throw exception(PRINTER_JOB_NOT_EXISTS);
        }
        BarPrintJobDO job = printJobMapper.selectById(jobId);
        if (job == null) {
            throw exception(PRINTER_JOB_NOT_EXISTS);
        }
        LocalDateTime now = LocalDateTime.now();
        boolean isFailed = Objects.equals(job.getStatus(), BarPrintJobDO.STATUS_FAILED);
        boolean isStalePending = isStalePending(job, now);
        if ((!isFailed && !isStalePending) || nz(job.getRetryCount()) >= MAX_RETRY_COUNT) {
            throw exception(PRINTER_JOB_NOT_RETRYABLE);
        }
        BarPrinterDO printer = printerMapper.selectById(job.getPrinterId());
        if (printer == null) {
            throw exception(PRINTER_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(printer.getEnabled())) {
            throw exception(PRINTER_DISABLED, printer.getName());
        }
        enforceRateLimit("retry:" + TenantContextHolder.getTenantId() + ":" + printer.getId());
        int nextRetry = nz(job.getRetryCount()) + 1;
        LambdaUpdateWrapper<BarPrintJobDO> cas = new LambdaUpdateWrapper<BarPrintJobDO>()
                .eq(BarPrintJobDO::getId, jobId)
                .eq(BarPrintJobDO::getRetryCount, nz(job.getRetryCount()))
                .set(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
                .set(BarPrintJobDO::getRetryCount, nextRetry)
                .set(BarPrintJobDO::getPrinterName, printer.getName())
                .set(BarPrintJobDO::getVendor, printer.getVendor())
                .set(BarPrintJobDO::getUpdateTime, now);
        if (isFailed) {
            cas.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_FAILED);
        } else {
            LocalDateTime staleCutoff = now.minusSeconds(STALE_PENDING_SECONDS);
            cas.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
               .and(w -> w.lt(BarPrintJobDO::getUpdateTime, staleCutoff)
                       .or(w2 -> w2.isNull(BarPrintJobDO::getUpdateTime)
                               .lt(BarPrintJobDO::getCreateTime, staleCutoff)));
        }
        int claimed = printJobMapper.update(null, cas);
        if (claimed != 1) {
            throw exception(PRINTER_JOB_NOT_RETRYABLE);
        }

        BarPrinterDriver.PrintTicket ticket = rebuildTicketFromPayload(job, printer, nextRetry + 1);
        BarPrinterDriver driver = requireDriver(printer.getVendor());
        BarPrinterDriver.DriverResult res = executeDriverPrint(driver, printer, ticket);
        updateJobAndPrinterAfterExec(jobId, printer.getId(), nextRetry, res);

        ActionResultVO vo = new ActionResultVO();
        vo.setOk(res.ok());
        vo.setMock(res.mock());
        vo.setJobId(jobId);
        vo.setExternalJobId(res.externalJobId());
        vo.setMessage(res.message());
        vo.setRenderedText(ticket.renderedText());
        return vo;
    }

    // ==================== 2. 业务触发挂钩（严格 afterCommit + 独立守护线程池） ====================

    /**
     * 下单 / 预付付清释放 / 开台例送 / 换品直出触发（出品单按 output_dept_id 分单 + 传菜单整批汇总）。
     * 红队加固（Carbon P0-1 / Helium P1-3）：
     * - 严格按 netQty = quantity - voidQuantity > 0 过滤，杜绝先付挂起批次取消/换出后释放仍打出已退商品；
     * - 严格跳过 held=true（等叫）与 swapDiffPending=true（换品待补差）行，改由叫起/补差付清时再触发出票。
     */
    public void dispatchOrderPlacedAfterCommit(BarOrderDO order, BarOrderBatchDO batch, List<BarOrderItemDO> items) {
        if (order == null || batch == null || items == null || items.isEmpty()) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            List<OpsTicketItem> snapItems = buildActiveOpsSnapItems(items);
            if (snapItems.isEmpty()) return;

            String shopName = resolveShopName();
            String opName = resolveUserName(batch.getOrderedBy() != null ? batch.getOrderedBy() : SecurityFrameworkUtils.getLoginUserId());
            String tableNo = resolveTableLabel(order);
            String remark = StrUtil.trimToEmpty(batch.getRemark());
            String timeText = (batch.getOrderedAt() != null ? batch.getOrderedAt() : LocalDateTime.now()).format(TIME_FMT);
            Long batchId = batch.getId();
            Integer batchNo = batch.getBatchNo();
            runAfterCommit(() -> executeOutputAndRunner(
                    tenantId, false, batchId, "place:batch:" + batchId,
                    shopName, tableNo, opName, timeText,
                    batchNo != null ? ("第 " + batchNo + " 轮下单") : "下单",
                    remark, snapItems));
        } catch (Exception e) {
            log.warn("[BarPrinter] 下单打单快照失败 orderId={} err={}", order.getId(), e.getMessage());
        }
    }

    /** 等叫商品叫起（fireItem）或高价换品补差付清释放触发出票（出品单按出品部门分单 + 传菜单） */
    public void dispatchItemsFiredAfterCommit(BarOrderDO order, List<BarOrderItemDO> items, Long bizId,
                                              String bizKey, String subNote) {
        if (order == null || items == null || items.isEmpty() || StrUtil.isBlank(bizKey)) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            List<OpsTicketItem> snapItems = buildActiveOpsSnapItems(items);
            if (snapItems.isEmpty()) return;

            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String tableNo = resolveTableLabel(order);
            String timeText = LocalDateTime.now().format(TIME_FMT);
            runAfterCommit(() -> executeOutputAndRunner(
                    tenantId, false, bizId, bizKey,
                    shopName, tableNo, opName, timeText,
                    StrUtil.blankToDefault(subNote, "叫起出品"), "", snapItems));
        } catch (Exception e) {
            log.warn("[BarPrinter] 叫起/释放打单快照失败 orderId={} bizKey={} err={}", order.getId(), bizKey, e.getMessage());
        }
    }

    private List<OpsTicketItem> buildActiveOpsSnapItems(List<BarOrderItemDO> items) {
        List<BarOrderItemDO> active = new ArrayList<>();
        Set<Long> pids = new HashSet<>();
        for (BarOrderItemDO it : items) {
            if (it == null || !BarOrderItemDO.countsForOps(it)) continue;
            if (Boolean.TRUE.equals(it.getHeld()) || Boolean.TRUE.equals(it.getSwapDiffPending())) continue;
            int netQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            if (netQty <= 0) continue;
            active.add(it);
            if (it.getProductId() != null) pids.add(it.getProductId());
        }
        if (active.isEmpty()) return List.of();
        Map<Long, Long> prodDeptMap = loadProductOutputDeptMap(pids);
        List<OpsTicketItem> out = new ArrayList<>(active.size());
        for (BarOrderItemDO it : active) {
            int netQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            Long deptId = it.getProductId() == null ? null : prodDeptMap.get(it.getProductId());
            String spec = StrUtil.trimToEmpty(it.getSpecText());
            if (Boolean.TRUE.equals(it.getOpenGift())) {
                spec = StrUtil.isBlank(spec) ? "开台例送" : (spec + " · 开台例送");
            } else if (StrUtil.isNotBlank(it.getCrossFrom())) {
                String cf = "跨桌赠酒(" + it.getCrossFrom() + ")";
                spec = StrUtil.isBlank(spec) ? cf : (spec + " · " + cf);
            }
            out.add(new OpsTicketItem(
                    it.getProductId(),
                    deptId,
                    StrUtil.blankToDefault(it.getProductName(), "商品"),
                    spec,
                    netQty));
        }
        return out;
    }

    /** 退品 / 换品退原品 / 撤销验券自动作废触发（出品单按 output_dept_id 通知撤出品 + 传菜单通知退品） */
    public void dispatchVoidAfterCommit(BarOrderDO order, BarOrderItemDO item, int voidQty, Long adjustId,
                                        String reason, List<BarOrderItemDO> voidedCups) {
        if (order == null || item == null || voidQty <= 0 || adjustId == null) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String tableNo = resolveTableLabel(order);
            String timeText = LocalDateTime.now().format(TIME_FMT);

            List<OpsTicketItem> snapItems = new ArrayList<>();
            if (BarOrderItemDO.isBundleParent(item) && voidedCups != null && !voidedCups.isEmpty()) {
                Set<Long> pids = voidedCups.stream().map(BarOrderItemDO::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
                Map<Long, Long> prodDeptMap = loadProductOutputDeptMap(pids);
                for (BarOrderItemDO cup : voidedCups) {
                    int cQty = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, nz(cup.getSetQty()) > 0 ? (long) nz(cup.getSetQty()) * voidQty : voidQty));
                    snapItems.add(new OpsTicketItem(
                            cup.getProductId(),
                            cup.getProductId() == null ? null : prodDeptMap.get(cup.getProductId()),
                            StrUtil.blankToDefault(cup.getProductName(), "套餐子项"),
                            "套餐退品 · " + StrUtil.blankToDefault(item.getProductName(), ""),
                            cQty));
                }
            } else {
                Map<Long, Long> prodDeptMap = item.getProductId() == null ? Map.of() : loadProductOutputDeptMap(Set.of(item.getProductId()));
                snapItems.add(new OpsTicketItem(
                        item.getProductId(),
                        item.getProductId() == null ? null : prodDeptMap.get(item.getProductId()),
                        StrUtil.blankToDefault(item.getProductName(), "商品"),
                        StrUtil.trimToEmpty(item.getSpecText()),
                        voidQty));
            }
            String cleanReason = StrUtil.blankToDefault(StrUtil.trim(reason), "退品");
            runAfterCommit(() -> executeOutputAndRunner(
                    tenantId, true, adjustId, "void:adj:" + adjustId,
                    shopName, tableNo, opName, timeText,
                    "退品原因：" + cleanReason, "", snapItems));
        } catch (Exception e) {
            log.warn("[BarPrinter] 退品打单快照失败 adjustId={} err={}", adjustId, e.getMessage());
        }
    }

    /** 手动赠酒触发收银台赠酒单（仅 isManualGift 才调，排除系统商品券与预设优惠） */
    public void dispatchGiftAfterCommit(BarOrderDO order, BarOrderItemDO item, int giftQty, Long adjustId, String reason) {
        dispatchGiftAfterCommit(order, item, giftQty, adjustId, reason, null, null);
    }

    /** v1.7.0 #1.4（Carbon P2-5）：支持透出赠额归属员工（actorUserId）与代操作人（proxyUserId） */
    public void dispatchGiftAfterCommit(BarOrderDO order, BarOrderItemDO item, int giftQty, Long adjustId, String reason,
                                        Long actorUserId, Long proxyUserId) {
        if (order == null || item == null || giftQty <= 0 || adjustId == null) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            Long effActor = actorUserId != null ? actorUserId : SecurityFrameworkUtils.getLoginUserId();
            String opName = resolveUserName(effActor);
            String tableNo = resolveTableLabel(order);
            String timeText = LocalDateTime.now().format(TIME_FMT);
            long origAmt = (long) nz(item.getUnitPrice()) * giftQty;
            List<BarPrinterDriver.TicketLine> lines = List.of(
                    new BarPrinterDriver.TicketLine(
                            StrUtil.blankToDefault(item.getProductName(), "商品"),
                            StrUtil.trimToEmpty(item.getSpecText()),
                            "x" + giftQty,
                            BarTicketFormatter.yuan(origAmt)));
            List<String> footers = new ArrayList<>();
            footers.add("赠酒原因：" + StrUtil.blankToDefault(StrUtil.trim(reason), "手动赠酒"));
            if (proxyUserId != null && !proxyUserId.equals(effActor)) {
                footers.add("归属赠送人：" + opName + "（代操作：" + resolveUserName(proxyUserId) + "）");
            }
            footers.add("赠送原价合计：" + BarTicketFormatter.yuan(origAmt) + "（实收 ¥0）");
            runAfterCommit(() -> executeCashierTicket(
                    tenantId, BarPrintJobDO.BIZ_CASHIER_GIFT, adjustId, "gift:adj:" + adjustId,
                    "收银台 · 赠酒单", shopName, tableNo, opName, timeText, lines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 赠酒打单快照失败 adjustId={} err={}", adjustId, e.getMessage());
        }
    }

    /** 结账完成触发收银台结账单（含普通结清、签单结清与同秒反结账重结防撞键） */
    public void dispatchSettleAfterCommit(BarOrderDO order, int payable, LocalDateTime closedAt) {
        if (order == null || order.getId() == null) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String tableNo = resolveTableLabel(order);
            LocalDateTime ts = closedAt != null ? closedAt : LocalDateTime.now();
            String timeText = ts.format(TIME_FMT);

            List<BarOrderItemDO> items = orderItemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId())
                    .orderByAsc(BarOrderItemDO::getId));
            List<BarPrinterDriver.TicketLine> lines = new ArrayList<>();
            for (BarOrderItemDO it : items) {
                if (!BarOrderItemDO.countsForMoney(it)) continue;
                int netQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                if (netQty <= 0) continue;
                int charged = Math.max(0, netQty - nz(it.getGiftQuantity()));
                long amt = charged > 0 ? (long) nz(it.getUnitPrice()) * charged : 0L;
                String spec = StrUtil.trimToEmpty(it.getSpecText());
                if (nz(it.getGiftQuantity()) > 0 && charged == 0) {
                    spec = StrUtil.isBlank(spec) ? "赠" : (spec + " · 赠");
                }
                lines.add(new BarPrinterDriver.TicketLine(
                        StrUtil.blankToDefault(it.getProductName(), "商品"),
                        spec,
                        "x" + netQty,
                        BarTicketFormatter.yuan(amt)));
            }

            List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            Map<String, Long> byChannel = new LinkedHashMap<>();
            for (BarPaymentDO p : pays) {
                int net = nz(p.getAmount()) - nz(p.getRefundedAmount());
                if (net <= 0) continue;
                String chName = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
                byChannel.merge(chName, (long) net, Long::sum);
            }

            int totalOrig = nz(order.getTotalAmount());
            List<String> footers = new ArrayList<>();
            footers.add("账单原价：" + BarTicketFormatter.yuan(totalOrig));
            if (totalOrig > payable) {
                footers.add("优惠/抹零：-" + BarTicketFormatter.yuan(totalOrig - payable));
            }
            footers.add("应收金额：" + BarTicketFormatter.yuan(payable));
            for (Map.Entry<String, Long> e : byChannel.entrySet()) {
                footers.add("  " + e.getKey() + "：" + BarTicketFormatter.yuan(e.getValue()));
            }
            if (nz(order.getCreditAmount()) > 0) {
                footers.add("  挂账签单：" + BarTicketFormatter.yuan(nz(order.getCreditAmount())));
            }
            footers.add("单号：#" + order.getId());

            // 纳秒精度避免同秒反结账/在座换品重结撞幂等键吞单
            String bizKey = "settle:order:" + order.getId() + ":" + ts.toEpochSecond(ZoneOffset.UTC) + "_" + ts.getNano();
            runAfterCommit(() -> executeCashierTicket(
                    tenantId, BarPrintJobDO.BIZ_CASHIER_SETTLE, order.getId(), bizKey,
                    "收银台 · 结账单", shopName, tableNo, opName, timeText, lines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 结账打单快照失败 orderId={} err={}", order.getId(), e.getMessage());
        }
    }

    /** 验券触发收银台验券单（单品项简化入口，供团购券核销使用） */
    public void dispatchVerifyAfterCommit(BarOrderDO order, Long bizId, String verifyDedupKey,
                                          String verifyTypeLabel, String couponName, int count, long amountFen, String maskedCode) {
        List<BarPrinterDriver.TicketLine> lines = List.of(
                new BarPrinterDriver.TicketLine(
                        StrUtil.blankToDefault(couponName, verifyTypeLabel),
                        StrUtil.isNotBlank(maskedCode) ? ("券码：" + maskedCode) : verifyTypeLabel,
                        "x" + Math.max(1, count),
                        amountFen > 0 ? BarTicketFormatter.yuan(amountFen) : ""));
        dispatchVerifyLinesAfterCommit(order, bizId, verifyDedupKey, verifyTypeLabel, lines, amountFen);
    }

    /** 验券触发收银台验券单（支持多张不同品名/面额礼券逐条打印） */
    public void dispatchVerifyLinesAfterCommit(BarOrderDO order, Long bizId, String verifyDedupKey,
                                               String verifyTypeLabel, List<BarPrinterDriver.TicketLine> lines, long totalAmountFen) {
        if (order == null || StrUtil.isBlank(verifyDedupKey) || lines == null || lines.isEmpty()) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String tableNo = resolveTableLabel(order);
            String timeText = LocalDateTime.now().format(TIME_FMT);
            List<BarPrinterDriver.TicketLine> snapLines = List.copyOf(lines);
            List<String> footers = new ArrayList<>();
            footers.add("验券类型：" + StrUtil.blankToDefault(verifyTypeLabel, "核销") + "（共 " + snapLines.size() + " 项）");
            if (totalAmountFen > 0) {
                footers.add("合计金额：" + BarTicketFormatter.yuan(totalAmountFen));
            }
            footers.add("单号：#" + order.getId());
            runAfterCommit(() -> executeCashierTicket(
                    tenantId, BarPrintJobDO.BIZ_CASHIER_VERIFY, bizId, "verify:" + verifyDedupKey,
                    "收银台 · 验券单", shopName, tableNo, opName, timeText, snapLines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 验券打单快照失败 bizId={} err={}", bizId, e.getMessage());
        }
    }

    /** 日结 / 交班触发收银台日结单（盲盘交班严守红线：绝不打印应有现金与差额！） */
    public void dispatchShiftCloseAfterCommit(BarShiftDO shift, BarShiftDO.Report report, int cashCounted, boolean blind) {
        if (shift == null || shift.getId() == null) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            Long loginUid = SecurityFrameworkUtils.getLoginUserId();
            String opName = loginUid == null ? "系统自动" : resolveUserName(loginUid);
            String timeText = LocalDateTime.now().format(TIME_FMT);
            List<BarPrinterDriver.TicketLine> lines = new ArrayList<>();
            List<String> footers = new ArrayList<>();
            String title;
            if (blind) {
                // 盲盘红线：提交交班单严禁暴露应有现金与现金差额
                title = "收银台 · 盲盘交班单";
                lines.add(new BarPrinterDriver.TicketLine("实点现金", "盲盘模式", "", BarTicketFormatter.yuan(cashCounted)));
                footers.add("状态：已提交盲盘，待老板验收");
            } else {
                title = "收银台 · 日结交班单";
                int received = report == null ? 0 : report.getReceived();
                int cashExp = report == null ? 0 : report.getCashExpected();
                lines.add(new BarPrinterDriver.TicketLine("本班实收合计", "", "", BarTicketFormatter.yuan(received)));
                lines.add(new BarPrinterDriver.TicketLine("应有现金", "", "", BarTicketFormatter.yuan(cashExp)));
                lines.add(new BarPrinterDriver.TicketLine("实点现金", "", "", BarTicketFormatter.yuan(cashCounted)));
                lines.add(new BarPrinterDriver.TicketLine("现金差额", "", "", BarTicketFormatter.yuan(cashCounted - cashExp)));
            }
            if (shift.getBizDate() != null) {
                footers.add("营业日：" + shift.getBizDate());
            }
            footers.add("班次编号：#" + shift.getId());
            runAfterCommit(() -> executeCashierTicket(
                    tenantId, BarPrintJobDO.BIZ_CASHIER_SHIFT, shift.getId(), "shift:close:" + shift.getId(),
                    title, shopName, "", opName, timeText, lines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 日结打单快照失败 shiftId={} err={}", shift.getId(), e.getMessage());
        }
    }

    /** 存酒触发存取酒单 */
    public void dispatchWineStoreAfterCommit(Long firstWineId, String dedupKey, String tableNo,
                                             String customerName, String customerPhone,
                                             String wineName, int count, int expireDays) {
        if (firstWineId == null) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String timeText = LocalDateTime.now().format(TIME_FMT);
            List<BarPrinterDriver.TicketLine> lines = List.of(
                    new BarPrinterDriver.TicketLine(
                            StrUtil.blankToDefault(wineName, "存酒"),
                            "有效期 " + Math.max(1, expireDays) + " 天",
                            "x" + Math.max(1, count),
                            ""));
            List<String> footers = new ArrayList<>();
            if (StrUtil.isNotBlank(customerName) || StrUtil.isNotBlank(customerPhone)) {
                footers.add("客人：" + StrUtil.blankToDefault(customerName, "贵宾")
                        + (StrUtil.isNotBlank(customerPhone) ? (" (" + maskPhone(customerPhone) + ")") : ""));
            }
            footers.add("存酒编号：#" + firstWineId);
            String key = StrUtil.blankToDefault(dedupKey, "wine:store:" + firstWineId);
            runAfterCommit(() -> executeWineTicket(
                    tenantId, BarPrintJobDO.BIZ_WINE_STORE, firstWineId, key,
                    "存取酒 · 存酒凭条", shopName, StrUtil.nullToEmpty(tableNo), opName, timeText, lines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 存酒打单快照失败 wineId={} err={}", firstWineId, e.getMessage());
        }
    }

    /** 取酒触发存取酒单（覆盖单瓶取酒、批量取酒、智能取酒及开台顺手取酒） */
    public void dispatchWineTakeAfterCommit(Long firstWineId, String dedupKey, String tableNo,
                                            String customerName, String customerPhone,
                                            List<BarPrinterDriver.TicketLine> wineLines) {
        if (firstWineId == null || wineLines == null || wineLines.isEmpty()) return;
        Long tenantId = TenantContextHolder.getTenantId();
        if (!hasEnabledPrinter(tenantId)) return;
        try {
            String shopName = resolveShopName();
            String opName = resolveUserName(SecurityFrameworkUtils.getLoginUserId());
            String timeText = LocalDateTime.now().format(TIME_FMT);
            List<BarPrinterDriver.TicketLine> snapLines = List.copyOf(wineLines);
            List<String> footers = new ArrayList<>();
            if (StrUtil.isNotBlank(customerName) || StrUtil.isNotBlank(customerPhone)) {
                footers.add("客人：" + StrUtil.blankToDefault(customerName, "贵宾")
                        + (StrUtil.isNotBlank(customerPhone) ? (" (" + maskPhone(customerPhone) + ")") : ""));
            }
            footers.add("取酒单号：#" + firstWineId);
            String key = StrUtil.blankToDefault(dedupKey, "wine:take:" + firstWineId + ":" + System.nanoTime());
            runAfterCommit(() -> executeWineTicket(
                    tenantId, BarPrintJobDO.BIZ_WINE_TAKE, firstWineId, key,
                    "存取酒 · 取酒单", shopName, StrUtil.nullToEmpty(tableNo), opName, timeText, snapLines, footers));
        } catch (Exception e) {
            log.warn("[BarPrinter] 取酒打单快照失败 wineId={} err={}", firstWineId, e.getMessage());
        }
    }

    // ==================== 3. 异步路由与落库执行 ====================

    private void runAfterCommit(Runnable asyncTask) {
        Runnable submit = () -> PRINT_POOL.execute(asyncTask);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit.run();
                }
            });
        } else {
            submit.run();
        }
    }

    private void executeOutputAndRunner(Long tenantId, boolean isVoid, Long bizId, String baseBizKey,
                                        String shopName, String tableNo, String opName, String timeText,
                                        String subNote, String remark, List<OpsTicketItem> items) {
        try {
            TenantUtils.execute(tenantId, () -> {
                List<BarPrinterDO> enabled = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>()
                        .eq(BarPrinterDO::getEnabled, true)
                        .orderByAsc(BarPrinterDO::getId));
                if (enabled.isEmpty()) return;

                Map<Long, String> deptNameMap = outputDeptMapper.selectList(new LambdaQueryWrapperX<BarOutputDeptDO>()
                                .select(BarOutputDeptDO::getId, BarOutputDeptDO::getName))
                        .stream()
                        .collect(Collectors.toMap(BarOutputDeptDO::getId, d -> StrUtil.nullToEmpty(d.getName()), (a, b) -> a));

                // A. 出品单：按各打印机绑定的 outputDeptIds 过滤对应商品；未绑部门的出品打印机接收全量兜底
                for (BarPrinterDO p : enabled) {
                    if (!Boolean.TRUE.equals(p.getSceneOutput())) continue;
                    List<Long> boundDepts = parseDeptIds(p.getOutputDeptIdsJson());
                    List<OpsTicketItem> matched;
                    if (boundDepts.isEmpty()) {
                        matched = items;
                    } else {
                        Set<Long> allow = new HashSet<>(boundDepts);
                        matched = items.stream()
                                .filter(it -> it.outputDeptId() != null && allow.contains(it.outputDeptId()))
                                .toList();
                    }
                    if (matched.isEmpty()) continue;

                    String deptLabel = boundDepts.isEmpty() ? "总出品"
                            : boundDepts.stream().map(id -> deptNameMap.getOrDefault(id, "部门#" + id)).collect(Collectors.joining("/"));
                    String title = (isVoid ? "退品出品单 · " : "出品单 · ") + deptLabel;
                    List<BarPrinterDriver.TicketLine> lines = matched.stream()
                            .map(it -> new BarPrinterDriver.TicketLine(
                                    (isVoid ? "[退] " : "") + it.name(),
                                    it.spec(),
                                    (isVoid ? "-" : "x") + it.qty(),
                                    ""))
                            .toList();
                    List<String> footers = new ArrayList<>();
                    if (StrUtil.isNotBlank(subNote)) footers.add(subNote);
                    if (StrUtil.isNotBlank(remark)) footers.add("备注：" + remark);
                    int width = normalizePaperWidth(p.getPaperWidth());
                    int copies = normalizeCopies(p.getCopies());
                    String rendered = BarTicketFormatter.render(title, shopName, tableNo, opName, timeText, width, lines, footers);
                    String bizType = isVoid ? BarPrintJobDO.BIZ_OUTPUT_VOID : BarPrintJobDO.BIZ_OUTPUT_PLACE;
                    BarPrinterDriver.PrintTicket ticket = new BarPrinterDriver.PrintTicket(
                            bizType, title, shopName, tableNo, opName, timeText,
                            width, copies, lines, footers, rendered,
                            Map.of("deptIds", boundDepts, "deptLabel", deptLabel), 1);
                    String reqId = safeReqId(baseBizKey + ":out:p:" + p.getId());
                    persistAndExecuteJob(p, bizType, bizId, reqId, ticket);
                }

                // B. 传菜单：整批全部出品明细汇总
                for (BarPrinterDO p : enabled) {
                    if (!Boolean.TRUE.equals(p.getSceneRunner())) continue;
                    String title = isVoid ? "传菜退单" : "传菜单";
                    List<BarPrinterDriver.TicketLine> lines = items.stream()
                            .map(it -> new BarPrinterDriver.TicketLine(
                                    (isVoid ? "[退] " : "") + it.name(),
                                    it.spec(),
                                    (isVoid ? "-" : "x") + it.qty(),
                                    ""))
                            .toList();
                    List<String> footers = new ArrayList<>();
                    if (StrUtil.isNotBlank(subNote)) footers.add(subNote);
                    if (StrUtil.isNotBlank(remark)) footers.add("备注：" + remark);
                    int width = normalizePaperWidth(p.getPaperWidth());
                    int copies = normalizeCopies(p.getCopies());
                    String rendered = BarTicketFormatter.render(title, shopName, tableNo, opName, timeText, width, lines, footers);
                    String bizType = isVoid ? BarPrintJobDO.BIZ_RUNNER_VOID : BarPrintJobDO.BIZ_RUNNER_PLACE;
                    BarPrinterDriver.PrintTicket ticket = new BarPrinterDriver.PrintTicket(
                            bizType, title, shopName, tableNo, opName, timeText,
                            width, copies, lines, footers, rendered, Map.of(), 1);
                    String reqId = safeReqId(baseBizKey + ":run:p:" + p.getId());
                    persistAndExecuteJob(p, bizType, bizId, reqId, ticket);
                }
            });
        } catch (Exception e) {
            log.warn("[BarPrinter] 出品/传菜打单异常 tenantId={} bizKey={} err={}", tenantId, baseBizKey, e.getMessage());
        }
    }

    private void executeCashierTicket(Long tenantId, String bizType, Long bizId, String baseBizKey,
                                      String title, String shopName, String tableNo, String opName, String timeText,
                                      List<BarPrinterDriver.TicketLine> lines, List<String> footers) {
        try {
            TenantUtils.execute(tenantId, () -> {
                List<BarPrinterDO> targets = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>()
                        .eq(BarPrinterDO::getEnabled, true)
                        .eq(BarPrinterDO::getSceneCashier, true)
                        .orderByAsc(BarPrinterDO::getId));
                for (BarPrinterDO p : targets) {
                    int width = normalizePaperWidth(p.getPaperWidth());
                    int copies = normalizeCopies(p.getCopies());
                    String rendered = BarTicketFormatter.render(title, shopName, tableNo, opName, timeText, width, lines, footers);
                    BarPrinterDriver.PrintTicket ticket = new BarPrinterDriver.PrintTicket(
                            bizType, title, shopName, tableNo, opName, timeText,
                            width, copies, lines, footers, rendered, Map.of(), 1);
                    String reqId = safeReqId(baseBizKey + ":cash:p:" + p.getId());
                    persistAndExecuteJob(p, bizType, bizId, reqId, ticket);
                }
            });
        } catch (Exception e) {
            log.warn("[BarPrinter] 收银台打单异常 tenantId={} bizKey={} err={}", tenantId, baseBizKey, e.getMessage());
        }
    }

    private void executeWineTicket(Long tenantId, String bizType, Long bizId, String baseBizKey,
                                   String title, String shopName, String tableNo, String opName, String timeText,
                                   List<BarPrinterDriver.TicketLine> lines, List<String> footers) {
        try {
            TenantUtils.execute(tenantId, () -> {
                List<BarPrinterDO> targets = printerMapper.selectList(new LambdaQueryWrapperX<BarPrinterDO>()
                        .eq(BarPrinterDO::getEnabled, true)
                        .eq(BarPrinterDO::getSceneWine, true)
                        .orderByAsc(BarPrinterDO::getId));
                for (BarPrinterDO p : targets) {
                    int width = normalizePaperWidth(p.getPaperWidth());
                    int copies = normalizeCopies(p.getCopies());
                    String rendered = BarTicketFormatter.render(title, shopName, tableNo, opName, timeText, width, lines, footers);
                    BarPrinterDriver.PrintTicket ticket = new BarPrinterDriver.PrintTicket(
                            bizType, title, shopName, tableNo, opName, timeText,
                            width, copies, lines, footers, rendered, Map.of(), 1);
                    String reqId = safeReqId(baseBizKey + ":wine:p:" + p.getId());
                    persistAndExecuteJob(p, bizType, bizId, reqId, ticket);
                }
            });
        } catch (Exception e) {
            log.warn("[BarPrinter] 存取酒打单异常 tenantId={} bizKey={} err={}", tenantId, baseBizKey, e.getMessage());
        }
    }

    /** 幂等落库 + 调驱动出票 + 回写任务与打印机状态（唯一键冲突自动跳过不重打） */
    private JobExecResult persistAndExecuteJob(BarPrinterDO printer, String bizType, Long bizId,
                                               String requestId, BarPrinterDriver.PrintTicket ticket) {
        BarPrintJobDO job = new BarPrintJobDO();
        job.setPrinterId(printer.getId());
        job.setPrinterName(printer.getName());
        job.setVendor(printer.getVendor());
        job.setBizType(bizType);
        job.setBizId(bizId);
        job.setRequestId(requestId);
        job.setPayloadJson(buildPayloadJson(ticket));
        job.setStatus(BarPrintJobDO.STATUS_PENDING);
        job.setRetryCount(0);
        job.setLastError("");
        job.setExternalJobId("");
        job.setUpdateTime(LocalDateTime.now());
        try {
            printJobMapper.insert(job);
        } catch (DuplicateKeyException dup) {
            return new JobExecResult(null, BarPrinterDriver.DriverResult.liveOk("DUP_SKIPPED", "幂等跳过重复打印任务"));
        }

        BarPrinterDriver driver = driverMap.get(printer.getVendor());
        BarPrinterDriver.DriverResult res;
        if (driver == null) {
            res = BarPrinterDriver.DriverResult.fail(true, "未找到云厂商驱动：" + printer.getVendor());
        } else {
            res = executeDriverPrint(driver, printer, ticket);
        }
        updateJobAndPrinterAfterExec(job.getId(), printer.getId(), 0, res);
        return new JobExecResult(job.getId(), res);
    }

    /** 1.3.2 生产严禁静默沙盒假成功：生产环境未配置云厂商真密钥时一律 Fail-Closed 报错并入失败队列 */
    private BarPrinterDriver.DriverResult executeDriverRegister(BarPrinterDriver driver, BarPrinterDO printer) {
        if (!driver.isLiveConfigured() && isProdProfile()) {
            String msg = "生产环境未配置云打印厂商(" + driver.vendor() + ")真实密钥，严禁模拟注册";
            log.error("[BarPrinter] {} printerId={} sn={}", msg, printer.getId(), printer.getSn());
            return BarPrinterDriver.DriverResult.fail(false, msg);
        }
        try {
            return driver.register(printer);
        } catch (Exception e) {
            return BarPrinterDriver.DriverResult.fail(!driver.isLiveConfigured(), "注册调用异常：" + e.getMessage());
        }
    }

    /** 1.3.2 生产严禁静默沙盒假成功：生产环境未配置云厂商真密钥时一律 Fail-Closed 标失败 */
    private BarPrinterDriver.DriverResult executeDriverPrint(BarPrinterDriver driver, BarPrinterDO printer,
                                                             BarPrinterDriver.PrintTicket ticket) {
        if (!driver.isLiveConfigured() && isProdProfile()) {
            String msg = "生产环境未配置云打印厂商(" + driver.vendor() + ")真实密钥，已拒绝沙盒模拟出票";
            log.error("[BarPrinter] {} printerId={} bizType={}", msg, printer.getId(), ticket.bizType());
            return BarPrinterDriver.DriverResult.fail(false, msg);
        }
        try {
            return driver.print(printer, ticket);
        } catch (Exception e) {
            return BarPrinterDriver.DriverResult.fail(!driver.isLiveConfigured(), "打印调用异常：" + e.getMessage());
        }
    }

    private boolean isProdProfile() {
        return prodSecurityGuard == null || prodSecurityGuard.isProdProfile();
    }

    /** 1.3.2 供安全体检查询：已配置真实密钥的云打印厂商清单 */
    public List<String> getLiveConfiguredVendors() {
        List<String> out = new ArrayList<>();
        for (BarPrinterDriver d : driverMap.values()) {
            if (d.isLiveConfigured()) {
                out.add(d.vendor());
            }
        }
        return out;
    }

    /** 1.3.2 供安全体检查询：全库存在“已启用”打印机但尚未配置真实云密钥的厂商清单 */
    public List<String> getEnabledUnconfiguredVendors() {
        List<String> enabledVendors = TenantUtils.executeIgnore(() -> printerMapper.selectDistinctEnabledVendorsCrossTenant());
        if (enabledVendors == null || enabledVendors.isEmpty()) {
            return List.of();
        }
        List<String> missing = new ArrayList<>();
        for (String v : enabledVendors) {
            String code = StrUtil.trim(v).toLowerCase(Locale.ROOT);
            if (code.isEmpty()) continue;
            BarPrinterDriver d = driverMap.get(code);
            if (d == null || !d.isLiveConfigured()) {
                if (!missing.contains(code)) {
                    missing.add(code);
                }
            }
        }
        return missing;
    }

    /**
     * 1.3.2 云打印失败/滞留任务指数退避自动补偿（由 BarPrinterRetryJob 分布式锁串行调用）：
     * - 仅扫近 15 分钟内、retry_count < 3 的失败（status=2）或滞留待打（status=0 且超过 45 秒）任务；
     * - 指数退避窗口：第 1 次 15s、第 2 次 45s、第 3 次 120s（第 4~5 次保留给店员手工补打）；
     * - 生产环境强制仅重试已配置真实厂商密钥的打印机（includeMock=false），绝不刷假单；
     * - 每次重试严格走 CAS 原子抢占（id + status + retry_count），杜绝并发或与人工补打重出双票。
     */
    public int autoRetryFailedJobs(LocalDateTime now, boolean includeMock) {
        LocalDateTime current = now == null ? LocalDateTime.now() : now;
        boolean allowMock = includeMock && !isProdProfile();
        List<String> eligibleVendors = allowMock ? new ArrayList<>(driverMap.keySet()) : getLiveConfiguredVendors();
        if (eligibleVendors.isEmpty()) {
            return 0;
        }
        LocalDateTime since = current.minusMinutes(AUTO_RETRY_WINDOW_MINUTES);
        LocalDateTime staleCutoff = current.minusSeconds(AUTO_RETRY_STALE_PENDING_SECONDS);
        LocalDateTime cutoff0 = current.minusSeconds(AUTO_RETRY_BACKOFF_SECONDS[0]);
        LocalDateTime cutoff1 = current.minusSeconds(AUTO_RETRY_BACKOFF_SECONDS[1]);
        LocalDateTime cutoff2 = current.minusSeconds(AUTO_RETRY_BACKOFF_SECONDS[2]);
        List<Map<String, Object>> candidates;
        try {
            candidates = TenantUtils.executeIgnore(() -> printJobMapper.selectRetryableJobsCrossTenant(
                    eligibleVendors, since, cutoff0, cutoff1, cutoff2, staleCutoff, MAX_AUTO_RETRY_COUNT, 12));
        } catch (Exception e) {
            log.warn("[BarPrinter] 自动补打扫描待重试任务失败: {}", e.getMessage());
            return 0;
        }
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(65L);
        int retried = 0;
        for (Map<String, Object> row : candidates) {
            if (System.nanoTime() >= deadlineNanos) {
                log.warn("[BarPrinter] 本轮自动补打接近锁时间预算上限，已处理 {} 条，余量留待下轮", retried);
                break;
            }
            Long jobId = mapToLong(row.get("id"));
            Long tenantId = mapToLong(row.get("tenant_id"));
            Integer status = mapToInt(row.get("status"));
            int retryCount = mapToInt(row.get("retry_count")) == null ? 0 : mapToInt(row.get("retry_count"));
            LocalDateTime lastTouch = mapToLocalDateTime(row.get("update_time"));
            if (lastTouch == null) {
                lastTouch = mapToLocalDateTime(row.get("create_time"));
            }
            if (jobId == null || tenantId == null || status == null || retryCount >= MAX_AUTO_RETRY_COUNT) {
                continue;
            }
            if (Objects.equals(status, BarPrintJobDO.STATUS_FAILED) && lastTouch != null) {
                long backoffSec = AUTO_RETRY_BACKOFF_SECONDS[Math.min(retryCount, AUTO_RETRY_BACKOFF_SECONDS.length - 1)];
                if (lastTouch.plusSeconds(backoffSec).isAfter(current)) {
                    continue;
                }
            } else if (Objects.equals(status, BarPrintJobDO.STATUS_PENDING) && lastTouch != null) {
                if (!lastTouch.isBefore(staleCutoff)) {
                    continue;
                }
            }
            try {
                boolean did = Boolean.TRUE.equals(TenantUtils.execute(tenantId,
                        () -> executeSingleAutoRetry(jobId, current, staleCutoff, allowMock)));
                if (did) {
                    retried++;
                }
            } catch (Exception e) {
                log.warn("[BarPrinter] 自动补打失败 tenant={} jobId={} err={}", tenantId, jobId, e.getMessage());
            }
        }
        return retried;
    }

    private boolean executeSingleAutoRetry(Long jobId, LocalDateTime now, LocalDateTime staleCutoff, boolean allowMock) {
        if (shopSettingService.isFrozen()) {
            return false;
        }
        BarPrintJobDO job = printJobMapper.selectById(jobId);
        if (job == null) return false;
        int curRetry = nz(job.getRetryCount());
        if (curRetry >= MAX_AUTO_RETRY_COUNT) return false;
        LocalDateTime lastTouch = job.getUpdateTime() != null ? job.getUpdateTime() : job.getCreateTime();
        boolean isFailed = Objects.equals(job.getStatus(), BarPrintJobDO.STATUS_FAILED);
        boolean isStalePending = Objects.equals(job.getStatus(), BarPrintJobDO.STATUS_PENDING)
                && lastTouch != null && lastTouch.isBefore(staleCutoff);
        if (!isFailed && !isStalePending) return false;
        if (isFailed && lastTouch != null) {
            long backoffSec = AUTO_RETRY_BACKOFF_SECONDS[Math.min(curRetry, AUTO_RETRY_BACKOFF_SECONDS.length - 1)];
            if (lastTouch.plusSeconds(backoffSec).isAfter(now)) {
                return false;
            }
        }

        BarPrinterDO printer = printerMapper.selectById(job.getPrinterId());
        if (printer == null || !Boolean.TRUE.equals(printer.getEnabled())) return false;
        BarPrinterDriver driver = driverMap.get(StrUtil.nullToEmpty(printer.getVendor()).toLowerCase(Locale.ROOT));
        if (driver == null) return false;
        if (!driver.isLiveConfigured() && !allowMock) {
            return false;
        }

        int nextRetry = curRetry + 1;
        LambdaUpdateWrapper<BarPrintJobDO> cas = new LambdaUpdateWrapper<BarPrintJobDO>()
                .eq(BarPrintJobDO::getId, jobId)
                .eq(BarPrintJobDO::getRetryCount, curRetry)
                .set(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
                .set(BarPrintJobDO::getRetryCount, nextRetry)
                .set(BarPrintJobDO::getPrinterName, printer.getName())
                .set(BarPrintJobDO::getVendor, printer.getVendor())
                .set(BarPrintJobDO::getUpdateTime, now);
        if (isFailed) {
            cas.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_FAILED);
        } else {
            cas.eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
               .and(w -> w.lt(BarPrintJobDO::getUpdateTime, staleCutoff)
                       .or(w2 -> w2.isNull(BarPrintJobDO::getUpdateTime)
                               .lt(BarPrintJobDO::getCreateTime, staleCutoff)));
        }
        int claimed = printJobMapper.update(null, cas);
        if (claimed != 1) {
            return false;
        }

        BarPrinterDriver.PrintTicket ticket = rebuildTicketFromPayload(job, printer, nextRetry + 1);
        BarPrinterDriver.DriverResult res = executeDriverPrint(driver, printer, ticket);
        updateJobAndPrinterAfterExec(jobId, printer.getId(), nextRetry, res);
        log.info("[BarPrinter] 自动补打完成 jobId={} printerId={} retry={} ok={} msg={}",
                jobId, printer.getId(), nextRetry, res.ok(), truncate(res.message(), 80));
        return true;
    }

    private static Long mapToLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static Integer mapToInt(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static LocalDateTime mapToLocalDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime dt) return dt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        try {
            return LocalDateTime.parse(String.valueOf(v).replace(' ', 'T'));
        } catch (Exception e) {
            return null;
        }
    }

    /** 1.3.2 L3 加固：终态回写带 status=PENDING + retry_count CAS 守卫，防慢旧线程覆盖新重试结果 */
    private void updateJobAndPrinterAfterExec(Long jobId, Long printerId, int expectedRetryCount, BarPrinterDriver.DriverResult res) {
        int updated = printJobMapper.update(null, new LambdaUpdateWrapper<BarPrintJobDO>()
                .eq(BarPrintJobDO::getId, jobId)
                .eq(BarPrintJobDO::getStatus, BarPrintJobDO.STATUS_PENDING)
                .eq(BarPrintJobDO::getRetryCount, expectedRetryCount)
                .set(BarPrintJobDO::getStatus, res.ok() ? BarPrintJobDO.STATUS_SUCCESS : BarPrintJobDO.STATUS_FAILED)
                .set(BarPrintJobDO::getExternalJobId, truncate(StrUtil.nullToEmpty(res.externalJobId()), 90))
                .set(BarPrintJobDO::getLastError, truncate(StrUtil.nullToEmpty(res.message()), 250))
                .set(BarPrintJobDO::getUpdateTime, LocalDateTime.now()));
        if (updated != 1) {
            return;
        }

        BarPrinterDO pUpd = new BarPrinterDO();
        pUpd.setId(printerId);
        pUpd.setLastStatus(res.ok() ? (res.mock() ? "mock" : "ok") : "fail");
        pUpd.setLastError(res.ok() ? "" : truncate(res.message(), 250));
        printerMapper.updateById(pUpd);
    }

    // ==================== 4. 校验与转换辅助 ====================

    private ValidatedPrinter validateAndNormalize(SaveCmd cmd, BarPrinterDO editing, List<BarPrinterDO> all) {
        String name = StrUtil.trim(cmd.getName());
        if (StrUtil.isBlank(name) || name.length() > 40) {
            throw invalidParamException("打印机名称必填且不超过 40 个字");
        }
        String vendor = StrUtil.trim(cmd.getVendor()).toLowerCase(Locale.ROOT);
        if (!driverMap.containsKey(vendor)) {
            throw exception(PRINTER_VENDOR_INVALID);
        }
        String sn = StrUtil.trim(cmd.getSn());
        if (StrUtil.isBlank(sn) || !SN_PATTERN.matcher(sn).matches()) {
            throw invalidParamException("打印机编号（SN）仅支持 2–64 位字母、数字及 ._-");
        }
        int paperWidth = cmd.getPaperWidth() == null ? BarPrinterDO.PAPER_80 : cmd.getPaperWidth();
        if (paperWidth != BarPrinterDO.PAPER_58 && paperWidth != BarPrinterDO.PAPER_80) {
            throw invalidParamException("纸张规格仅支持 58mm 或 80mm");
        }
        int copies = cmd.getCopies() == null ? 1 : cmd.getCopies();
        if (copies < 1 || copies > 5) {
            throw invalidParamException("打印份数须在 1 到 5 份之间");
        }
        boolean enabled = cmd.getEnabled() == null ? (editing == null || Boolean.TRUE.equals(editing.getEnabled())) : cmd.getEnabled();
        if (enabled && isProdProfile()) {
            BarPrinterDriver d = driverMap.get(vendor);
            if (d == null || !d.isLiveConfigured()) {
                throw exception(PRINTER_VENDOR_NOT_READY, vendorDisplayName(vendor));
            }
        }
        boolean sceneOutput = Boolean.TRUE.equals(cmd.getSceneOutput());
        boolean sceneRunner = Boolean.TRUE.equals(cmd.getSceneRunner());
        boolean sceneCashier = Boolean.TRUE.equals(cmd.getSceneCashier());
        boolean sceneWine = Boolean.TRUE.equals(cmd.getSceneWine());
        if (!sceneOutput && !sceneRunner && !sceneCashier && !sceneWine) {
            throw invalidParamException("请至少勾选 1 项打印单据功能");
        }

        for (BarPrinterDO other : all) {
            if (editing != null && Objects.equals(editing.getId(), other.getId())) continue;
            if (name.equalsIgnoreCase(StrUtil.trim(other.getName()))) {
                throw exception(PRINTER_NAME_DUPLICATE);
            }
            if (vendor.equalsIgnoreCase(other.getVendor()) && sn.equalsIgnoreCase(StrUtil.trim(other.getSn()))) {
                throw exception(PRINTER_SN_DUPLICATE);
            }
        }

        List<Long> cleanDeptIds = new ArrayList<>();
        if (sceneOutput && cmd.getOutputDeptIds() != null && !cmd.getOutputDeptIds().isEmpty()) {
            LinkedHashSet<Long> uniq = new LinkedHashSet<>();
            for (Long did : cmd.getOutputDeptIds()) {
                if (did != null && did > 0) uniq.add(did);
            }
            if (!uniq.isEmpty()) {
                List<BarOutputDeptDO> found = outputDeptMapper.selectList(new LambdaQueryWrapperX<BarOutputDeptDO>()
                        .select(BarOutputDeptDO::getId)
                        .in(BarOutputDeptDO::getId, uniq));
                if (found.size() != uniq.size()) {
                    throw exception(OUTPUT_DEPT_NOT_EXISTS);
                }
                cleanDeptIds.addAll(uniq);
            }
        }

        boolean secretProvided = cmd.getSecretKey() != null;
        String cleanSecret = secretProvided ? StrUtil.trim(cmd.getSecretKey()) : null;
        if (cleanSecret != null && cleanSecret.length() > 128) {
            throw invalidParamException("打印机秘钥最多 128 位");
        }

        return new ValidatedPrinter(name, enabled, paperWidth, vendor, sn, secretProvided,
                cleanSecret == null ? "" : cleanSecret, copies,
                sceneOutput, sceneRunner, sceneCashier, sceneWine, cleanDeptIds);
    }

    private void applyValidated(BarPrinterDO target, ValidatedPrinter vp, boolean isCreate) {
        target.setName(vp.name);
        target.setEnabled(vp.enabled);
        target.setPaperWidth(vp.paperWidth);
        target.setVendor(vp.vendor);
        target.setSn(vp.sn);
        if (isCreate || vp.secretKeyProvided) {
            target.setSecretKey(vp.secretKey);
        }
        target.setCopies(vp.copies);
        target.setSceneOutput(vp.sceneOutput);
        target.setSceneRunner(vp.sceneRunner);
        target.setSceneCashier(vp.sceneCashier);
        target.setSceneWine(vp.sceneWine);
        target.setOutputDeptIdsJson(JSONUtil.toJsonStr(vp.outputDeptIds));
    }

    private PrinterVO toPrinterVO(BarPrinterDO r, Map<Long, String> deptNameMap) {
        PrinterVO vo = new PrinterVO();
        vo.setId(r.getId());
        vo.setName(r.getName());
        vo.setEnabled(Boolean.TRUE.equals(r.getEnabled()));
        vo.setPaperWidth(normalizePaperWidth(r.getPaperWidth()));
        vo.setVendor(r.getVendor());
        vo.setVendorName(vendorDisplayName(r.getVendor()));
        BarPrinterDriver drv = driverMap.get(r.getVendor());
        vo.setVendorLiveConfigured(drv != null && drv.isLiveConfigured());
        vo.setSn(r.getSn());
        vo.setHasSecretKey(StrUtil.isNotBlank(r.getSecretKey()));
        vo.setSecretKeyMask(maskSecret(r.getSecretKey()));
        vo.setCopies(normalizeCopies(r.getCopies()));
        vo.setSceneOutput(Boolean.TRUE.equals(r.getSceneOutput()));
        vo.setSceneRunner(Boolean.TRUE.equals(r.getSceneRunner()));
        vo.setSceneCashier(Boolean.TRUE.equals(r.getSceneCashier()));
        vo.setSceneWine(Boolean.TRUE.equals(r.getSceneWine()));
        List<Long> deptIds = parseDeptIds(r.getOutputDeptIdsJson());
        vo.setOutputDeptIds(deptIds);
        vo.setOutputDeptNames(deptIds.stream().map(id -> deptNameMap.getOrDefault(id, "部门#" + id)).toList());
        vo.setRegistered(Boolean.TRUE.equals(r.getRegistered()));
        vo.setLastStatus(StrUtil.nullToEmpty(r.getLastStatus()));
        vo.setLastError(StrUtil.nullToEmpty(r.getLastError()));
        return vo;
    }

    private PrintJobVO toJobVO(BarPrintJobDO j, LocalDateTime now) {
        PrintJobVO vo = new PrintJobVO();
        vo.setId(j.getId());
        vo.setPrinterId(j.getPrinterId());
        vo.setPrinterName(StrUtil.nullToEmpty(j.getPrinterName()));
        vo.setVendor(StrUtil.nullToEmpty(j.getVendor()));
        vo.setVendorName(vendorDisplayName(j.getVendor()));
        vo.setBizType(j.getBizType());
        vo.setBizTypeLabel(bizTypeLabel(j.getBizType()));
        vo.setBizId(j.getBizId());
        vo.setRequestId(j.getRequestId());
        int st = j.getStatus() == null ? 0 : j.getStatus();
        boolean stale = isStalePending(j, now);
        vo.setStatus(st);
        vo.setRetryCount(nz(j.getRetryCount()));
        vo.setCanRetry((st == BarPrintJobDO.STATUS_FAILED || stale) && nz(j.getRetryCount()) < MAX_RETRY_COUNT);
        vo.setLastError(stale && StrUtil.isBlank(j.getLastError())
                ? "任务执行超时滞留，可点击重试补打"
                : StrUtil.nullToEmpty(j.getLastError()));
        vo.setExternalJobId(StrUtil.nullToEmpty(j.getExternalJobId()));
        vo.setCreateTime(j.getCreateTime() == null ? "" : j.getCreateTime().format(TIME_FMT));
        if (StrUtil.isNotBlank(j.getPayloadJson())) {
            try {
                JSONObject obj = JSONUtil.parseObj(j.getPayloadJson());
                vo.setTitle(obj.getStr("title", ""));
                vo.setTableNo(obj.getStr("tableNo", ""));
                vo.setRenderedText(obj.getStr("renderedText", ""));
            } catch (Exception ignored) {
                vo.setTitle("");
                vo.setTableNo("");
                vo.setRenderedText("");
            }
        }
        return vo;
    }

    private static boolean isStalePending(BarPrintJobDO j, LocalDateTime now) {
        if (j == null || !Objects.equals(j.getStatus(), BarPrintJobDO.STATUS_PENDING)) {
            return false;
        }
        LocalDateTime lastTouch = j.getUpdateTime() != null ? j.getUpdateTime() : j.getCreateTime();
        return lastTouch != null && lastTouch.isBefore(now.minusSeconds(STALE_PENDING_SECONDS));
    }

    private BarPrinterDriver.PrintTicket rebuildTicketFromPayload(BarPrintJobDO job, BarPrinterDO printer, int attemptNo) {
        String title = bizTypeLabel(job.getBizType());
        String shopName = resolveShopName();
        String tableNo = "";
        String opName = "";
        String timeText = LocalDateTime.now().format(TIME_FMT);
        String renderedText = "";
        int width = normalizePaperWidth(printer.getPaperWidth());
        int copies = normalizeCopies(printer.getCopies());
        if (StrUtil.isNotBlank(job.getPayloadJson())) {
            try {
                JSONObject obj = JSONUtil.parseObj(job.getPayloadJson());
                title = obj.getStr("title", title);
                shopName = obj.getStr("shopName", shopName);
                tableNo = obj.getStr("tableNo", "");
                opName = obj.getStr("operatorName", "");
                timeText = obj.getStr("timeText", timeText);
                renderedText = obj.getStr("renderedText", "");
                width = obj.getInt("paperWidth", width);
                copies = obj.getInt("copies", copies);
            } catch (Exception ignored) {
            }
        }
        if (StrUtil.isBlank(renderedText)) {
            renderedText = BarTicketFormatter.render(title, shopName, tableNo, opName, timeText, width, List.of(), List.of("重打任务 #" + job.getId()));
        }
        return new BarPrinterDriver.PrintTicket(
                job.getBizType(), title, shopName, tableNo, opName, timeText,
                width, copies, List.of(), List.of(), renderedText, Map.of("retryOf", job.getId()), attemptNo);
    }

    private String buildPayloadJson(BarPrinterDriver.PrintTicket ticket) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bizType", ticket.bizType());
        m.put("title", ticket.title());
        m.put("shopName", ticket.shopName());
        m.put("tableNo", ticket.tableNo());
        m.put("operatorName", ticket.operatorName());
        m.put("timeText", ticket.timeText());
        m.put("paperWidth", ticket.paperWidth());
        m.put("copies", ticket.copies());
        m.put("renderedText", ticket.renderedText());
        if (ticket.extra() != null && !ticket.extra().isEmpty()) {
            m.put("extra", ticket.extra());
        }
        return JSONUtil.toJsonStr(m);
    }

    private Map<Long, Long> loadProductOutputDeptMap(Set<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        Map<Long, Long> out = new HashMap<>();
        List<Long> idList = new ArrayList<>(productIds);
        for (int i = 0; i < idList.size(); i += 500) {
            List<Long> chunk = idList.subList(i, Math.min(i + 500, idList.size()));
            List<BarProductDO> prods = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .select(BarProductDO::getId, BarProductDO::getOutputDeptId)
                    .in(BarProductDO::getId, chunk));
            for (BarProductDO p : prods) {
                if (p.getId() != null && p.getOutputDeptId() != null) {
                    out.put(p.getId(), p.getOutputDeptId());
                }
            }
        }
        return out;
    }

    private static String resolveTableLabel(BarOrderDO order) {
        return StrUtil.blankToDefault(order.getTableNo(), order.isQuickOrder() ? "吧台直点" : ("#" + order.getId()));
    }

    private String resolveShopName() {
        try {
            BarShopSettingDO st = shopSettingService.get();
            if (st != null) {
                if (StrUtil.isNotBlank(st.getShortName())) return st.getShortName().trim();
                if (StrUtil.isNotBlank(st.getShopName())) return st.getShopName().trim();
            }
        } catch (Exception ignored) {
        }
        return "1Kb 酒吧";
    }

    private String resolveUserName(Long userId) {
        if (userId == null || userId <= 0) return "客人自助";
        try {
            AdminUserDO u = adminUserMapper.selectById(userId);
            if (u != null && StrUtil.isNotBlank(u.getNickname())) {
                return u.getNickname().trim();
            }
        } catch (Exception ignored) {
        }
        return "员工#" + userId;
    }

    private BarPrinterDriver requireDriver(String vendor) {
        BarPrinterDriver d = driverMap.get(StrUtil.nullToEmpty(vendor).toLowerCase(Locale.ROOT));
        if (d == null) {
            throw exception(PRINTER_VENDOR_INVALID);
        }
        return d;
    }

    private void enforceRateLimit(String key) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        if (rateWindows.size() > 2000) {
            // 仅淘汰过期键，绝不清空仍在活跃限流窗口内的其他租户记录
            rateWindows.entrySet().removeIf(e -> {
                Deque<Long> d = e.getValue();
                synchronized (d) {
                    while (!d.isEmpty() && d.peekFirst() < cutoff) d.pollFirst();
                    return d.isEmpty();
                }
            });
        }
        Deque<Long> q = rateWindows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) {
                q.pollFirst();
            }
            if (q.size() >= MAX_RATE_HITS_PER_MIN) {
                throw exception(PRINTER_RATE_LIMITED);
            }
            q.addLast(now);
        }
    }

    private String vendorDisplayName(String vendor) {
        BarPrinterDriver d = driverMap.get(StrUtil.nullToEmpty(vendor).toLowerCase(Locale.ROOT));
        return d != null ? d.displayName() : StrUtil.nullToEmpty(vendor);
    }

    private static String bizTypeLabel(String t) {
        if (t == null) return "其他单据";
        return switch (t) {
            case BarPrintJobDO.BIZ_OUTPUT_PLACE -> "出品单";
            case BarPrintJobDO.BIZ_OUTPUT_VOID -> "退品出品单";
            case BarPrintJobDO.BIZ_RUNNER_PLACE -> "传菜单";
            case BarPrintJobDO.BIZ_RUNNER_VOID -> "传菜退单";
            case BarPrintJobDO.BIZ_CASHIER_SETTLE -> "收银结账单";
            case BarPrintJobDO.BIZ_CASHIER_GIFT -> "收银赠酒单";
            case BarPrintJobDO.BIZ_CASHIER_VERIFY -> "收银验券单";
            case BarPrintJobDO.BIZ_CASHIER_SHIFT -> "日结交班单";
            case BarPrintJobDO.BIZ_WINE_STORE -> "存酒凭条";
            case BarPrintJobDO.BIZ_WINE_TAKE -> "取酒单";
            case BarPrintJobDO.BIZ_TEST -> "测试出票";
            default -> t;
        };
    }

    private static String describeScenes(BarPrinterDO p) {
        List<String> tags = new ArrayList<>();
        if (Boolean.TRUE.equals(p.getSceneOutput())) tags.add("出品单");
        if (Boolean.TRUE.equals(p.getSceneRunner())) tags.add("传菜单");
        if (Boolean.TRUE.equals(p.getSceneCashier())) tags.add("收银台单");
        if (Boolean.TRUE.equals(p.getSceneWine())) tags.add("存取酒单");
        return tags.isEmpty() ? "未勾选" : String.join("、", tags);
    }

    private static List<Long> parseDeptIds(String json) {
        if (StrUtil.isBlank(json)) return new ArrayList<>();
        try {
            JSONArray arr = JSONUtil.parseArray(json);
            List<Long> out = new ArrayList<>(arr.size());
            for (Object o : arr) {
                if (o == null) continue;
                long v = Long.parseLong(String.valueOf(o));
                if (v > 0 && !out.contains(v)) out.add(v);
            }
            return out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static int normalizePaperWidth(Integer w) {
        return Integer.valueOf(BarPrinterDO.PAPER_58).equals(w) ? BarPrinterDO.PAPER_58 : BarPrinterDO.PAPER_80;
    }

    private static int normalizeCopies(Integer c) {
        if (c == null || c < 1) return 1;
        return Math.min(5, c);
    }

    private static String safeReqId(String raw) {
        String s = StrUtil.trim(raw);
        if (s.length() <= 90) return s;
        return s.substring(0, 56) + ":" + DigestUtil.sha256Hex(s).substring(0, 32);
    }

    private static String maskSecret(String s) {
        if (StrUtil.isBlank(s)) return "";
        String t = s.trim();
        if (t.length() <= 4) return "****";
        return t.substring(0, 2) + "****" + t.substring(t.length() - 2);
    }

    public static String maskPhone(String ph) {
        if (ph == null) return "";
        String t = ph.trim();
        if (t.length() < 7) return "****";
        return t.substring(0, 3) + "****" + t.substring(t.length() - 4);
    }

    public static String maskCode(String code) {
        if (StrUtil.isBlank(code)) return "";
        String t = code.trim();
        if (t.length() <= 4) return "****";
        return t.substring(0, 2) + "****" + t.substring(t.length() - 2);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ==================== 5. 内部记录与 DTO/VO ====================

    private record OpsTicketItem(Long productId, Long outputDeptId, String name, String spec, int qty) {
    }

    private record JobExecResult(Long jobId, BarPrinterDriver.DriverResult result) {
    }

    private record ValidatedPrinter(
            String name, boolean enabled, int paperWidth, String vendor, String sn,
            boolean secretKeyProvided, String secretKey, int copies,
            boolean sceneOutput, boolean sceneRunner, boolean sceneCashier, boolean sceneWine,
            List<Long> outputDeptIds
    ) {
    }

    @Data
    public static class SaveCmd {
        private Long id;
        private String name;
        private Boolean enabled;
        private Integer paperWidth;
        private String vendor;
        private String sn;
        /** 更新时为 null 表示保持原秘钥不变；传字符串则覆盖 */
        private String secretKey;
        private Integer copies;
        private Boolean sceneOutput;
        private Boolean sceneRunner;
        private Boolean sceneCashier;
        private Boolean sceneWine;
        private List<Long> outputDeptIds;
    }

    @Data
    public static class VendorVO {
        private String code;
        private String name;
        private boolean liveConfigured;
    }

    @Data
    public static class PrinterVO {
        private Long id;
        private String name;
        private boolean enabled;
        private int paperWidth;
        private String vendor;
        private String vendorName;
        private boolean vendorLiveConfigured;
        private String sn;
        private boolean hasSecretKey;
        private String secretKeyMask;
        private int copies;
        private boolean sceneOutput;
        private boolean sceneRunner;
        private boolean sceneCashier;
        private boolean sceneWine;
        private List<Long> outputDeptIds;
        private List<String> outputDeptNames;
        private boolean registered;
        private String lastStatus;
        private String lastError;
    }

    @Data
    public static class PrintJobVO {
        private Long id;
        private Long printerId;
        private String printerName;
        private String vendor;
        private String vendorName;
        private String bizType;
        private String bizTypeLabel;
        private Long bizId;
        private String requestId;
        private int status;
        private int retryCount;
        private boolean canRetry;
        private String lastError;
        private String externalJobId;
        private String createTime;
        private String title;
        private String tableNo;
        private String renderedText;
    }

    @Data
    public static class ActionResultVO {
        private boolean ok;
        private boolean mock;
        private Boolean registered;
        private Long jobId;
        private String externalJobId;
        private String message;
        private String renderedText;
    }
}
