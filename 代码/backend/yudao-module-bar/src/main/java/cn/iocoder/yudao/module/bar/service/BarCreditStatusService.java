package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.6.0 Slice 4（#18）：挂账状况全状态机与账本统计查询服务。
 *
 * 老板拍板铁律：
 * 1. 挂账回款严禁计入当天营业实收（绝不写 bar_payment / bar_refund）；
 * 2. 挂账现金回款严禁计入当班盲盘应有现金（不绑定 shiftId、不强迫开班）；
 * 3. 签单下单当天即算业绩与提成，不随回款 / 审核 / 反审 / 撤销回款变动（绝不补插第二条 bar_order_settle）；
 * 4. 完整状态机：未回款(0) → 回款登记(1, audit=0) → 审核通过(1, audit=1) → 反审(1, audit=0) → 撤销原路退回(0) → 重新回款；
 * 5. 线上微信/支付宝通道回款走 bar_pay_channel_txn (biz_scene=4)，撤销时在事务外通过通道原路退回，防双退/防并发审核。
 */
@Slf4j
@Service
public class BarCreditStatusService {

    private static final int MAX_LIST_ROWS = 500;
    private static final int MAX_FILTER_DAYS = 366;
    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);
    private final Set<Long> localRevokeLocks = ConcurrentHashMap.newKeySet();

    @Value("${bar.fake-pay:false}")
    private boolean fakePay;

    @Resource
    private BarCreditTabMapper creditMapper;
    @Resource
    private BarCreditRepayLogMapper repayLogMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    @Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    private BarSmsDispatchService smsDispatchService;
    @Resource
    @Lazy
    private BarPayChannelService channelService;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Autowired(required = false)
    private StringRedisTemplate stringRedisTemplate;

    private TransactionTemplate freshTx;

    @PostConstruct
    void initTx() {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.freshTx = tt;
    }

    // ========== 权限与校验 ==========

    private boolean canAuditCurrent(BarPermService.Perms p) {
        return p != null && !p.isReadOnly() && (p.isOwner() || p.isCanAdmin());
    }

    private boolean canRevokeRepayCurrent(BarPermService.Perms p) {
        return p != null && !p.isReadOnly()
                && (p.isOwner() || p.isCanAdmin() || (p.isCanShift() && p.isCanRefund()));
    }

    private boolean canRepayCurrent(BarPermService.Perms p) {
        return p != null && !p.isReadOnly() && (p.isOwner() || (p.isCanShift() && p.isCanCash()));
    }

    private void requireAuditPerm(String actionName) {
        BarPermService.Perms p = permService.current();
        if (!canAuditCurrent(p)) {
            throw exception(PERM_DENIED, actionName);
        }
    }

    private void requireRevokeRepayPerm(String actionName) {
        BarPermService.Perms p = permService.current();
        if (!canRevokeRepayCurrent(p)) {
            throw exception(PERM_DENIED, actionName);
        }
    }

    private boolean isAmountMasked(BarPermService.Perms p) {
        return p != null && !p.isOwner() && p.getExtPerms() != null
                && Boolean.TRUE.equals(p.getExtPerms().getHideOrderAmount());
    }

    private static String normRid(String rid) {
        if (rid == null || rid.isBlank()) {
            return null;
        }
        String t = rid.trim();
        return t.length() > 64 ? t.substring(0, 64) : t;
    }

    private static String cleanReason(String reason, String fallback) {
        String s = (reason == null || reason.isBlank()) ? fallback : reason.trim();
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    private static boolean isScanMethod(Integer method) {
        return Integer.valueOf(BarPaymentDO.METHOD_WECHAT).equals(method)
                || Integer.valueOf(BarPaymentDO.METHOD_ALIPAY).equals(method);
    }

    private static boolean isLegacyRepay(BarCreditTabDO tab) {
        return tab != null && tab.getRepaidPaymentId() != null && tab.getRepaidLogId() == null;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static String yuan(int fen) {
        return String.format("%.2f", fen / 100.0);
    }

    // ========== 1. 挂账状况列表 + 顶部统计 + 4 维筛选 ==========

    public CreditStatusResp creditStatus(CreditStatusQuery q) {
        permService.requireShiftOrReportModule("挂账状况", "credit_tabs", "shift_close");
        BarPermService.Perms curP = permService.current();
        boolean maskAmt = isAmountMasked(curP);

        LocalDate fromDate = parseDate(q == null ? null : q.getFromDate(), "开始日期");
        LocalDate toDate = parseDate(q == null ? null : q.getToDate(), "结束日期");
        if (fromDate != null && toDate != null) {
            if (fromDate.isAfter(toDate)) {
                throw invalidParamException("开始日期不能晚于结束日期");
            }
            if (ChronoUnit.DAYS.between(fromDate, toDate) > MAX_FILTER_DAYS) {
                throw invalidParamException("日期跨度最多支持 " + MAX_FILTER_DAYS + " 天");
            }
        }
        String signerFilter = q == null || q.getSigner() == null ? "" : q.getSigner().trim().toLowerCase(Locale.ROOT);
        Long staffFilter = q == null ? null : q.getCreditStaffId();
        String tableFilter = q == null || q.getTableNo() == null ? "" : q.getTableNo().trim().toLowerCase(Locale.ROOT);
        String payMethodKey = q == null || q.getPayMethodKey() == null ? "" : q.getPayMethodKey().trim();
        String statusFilter = q == null || q.getStatusFilter() == null ? "" : q.getStatusFilter().trim().toLowerCase(Locale.ROOT);

        // 1) 轻量化加载全量活跃挂账元数据生成稳定筛选项（签单人、桌台、回款方式），避免被当前筛选条件掏空下拉选项
        List<BarCreditTabDO> optRows = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .select(BarCreditTabDO::getId, BarCreditTabDO::getSigner, BarCreditTabDO::getCreditStaffId,
                        BarCreditTabDO::getTableNo, BarCreditTabDO::getStatus,
                        BarCreditTabDO::getRepaidMethod, BarCreditTabDO::getRepaidPayMethodId,
                        BarCreditTabDO::getRepaidPayMethodName)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .orderByDesc(BarCreditTabDO::getId)
                .last("LIMIT 5000"));

        Map<Long, String> names = new HashMap<>();
        java.util.function.Function<Long, String> userName = uid -> uid == null ? "" : names.computeIfAbsent(uid, staffNameService::getNickname);

        Map<String, SignerOption> signerOptMap = new LinkedHashMap<>();
        Set<String> tableSet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, MethodOption> methodOptMap = new LinkedHashMap<>();
        // 先放入当前启用的门店收款方式
        for (BarPayMethodDO pm : payMethodService.list("pos_order")) {
            if (!Boolean.TRUE.equals(pm.getEnabled())) {
                continue;
            }
            int lm = pm.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : pm.getLegacyMethod();
            if (lm == BarPaymentDO.METHOD_GROUPON || lm == BarPaymentDO.METHOD_MEMBER) {
                continue;
            }
            String mk = methodKeyOf(lm, pm.getId());
            methodOptMap.putIfAbsent(mk, new MethodOption(mk, pm.getName(), lm, pm.getId()));
        }

        for (BarCreditTabDO t : optRows) {
            String rawSignerName = t.getCreditStaffId() != null ? userName.apply(t.getCreditStaffId()) : (t.getSigner() == null ? "" : t.getSigner());
            final String sName = (rawSignerName.isBlank() && t.getSigner() != null) ? t.getSigner() : rawSignerName;
            String sKey = t.getCreditStaffId() != null ? ("u:" + t.getCreditStaffId()) : ("n:" + sName);
            SignerOption so = signerOptMap.computeIfAbsent(sKey, k -> new SignerOption(sName, t.getCreditStaffId(), 0));
            so.setCount(so.getCount() + 1);
            if (t.getTableNo() != null && !t.getTableNo().isBlank()) {
                tableSet.add(t.getTableNo().trim());
            }
            if (Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(t.getStatus())) {
                String mk = methodKeyOf(t.getRepaidMethod(), t.getRepaidPayMethodId());
                String ml = methodLabelOf(t.getRepaidPayMethodName(), t.getRepaidMethod());
                methodOptMap.putIfAbsent(mk, new MethodOption(mk, ml, t.getRepaidMethod(), t.getRepaidPayMethodId()));
            }
        }

        // 2) 将日期与签单人 ID 下推至 SQL（命中 idx_bct_tenant_status_biz），再做精确筛选与全阶段汇总
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BarCreditTabDO> listQw = new LambdaQueryWrapperX<BarCreditTabDO>()
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .orderByDesc(BarCreditTabDO::getId);
        if (staffFilter != null) {
            listQw.eq(BarCreditTabDO::getCreditStaffId, staffFilter);
        }
        if (fromDate != null) {
            LocalDateTime fromAt = fromDate.atStartOfDay();
            listQw.and(w -> w.ge(BarCreditTabDO::getBizDate, fromDate)
                    .or(w2 -> w2.isNull(BarCreditTabDO::getBizDate).ge(BarCreditTabDO::getSignedAt, fromAt)));
        }
        if (toDate != null) {
            LocalDateTime toExcl = toDate.plusDays(1).atStartOfDay();
            listQw.and(w -> w.le(BarCreditTabDO::getBizDate, toDate)
                    .or(w2 -> w2.isNull(BarCreditTabDO::getBizDate).lt(BarCreditTabDO::getSignedAt, toExcl)));
        }
        List<BarCreditTabDO> allActive = creditMapper.selectList(listQw);

        // 过滤 + 汇总：summary 按时间/签单人/桌台/回款方式统计全阶段（不随 statusFilter 清零他态指标），list 再叠加 statusFilter
        List<BarCreditTabDO> filtered = new ArrayList<>();
        Summary summary = new Summary();
        Map<String, MethodStat> byMethodMap = new LinkedHashMap<>();

        for (BarCreditTabDO t : allActive) {
            LocalDate tabDay = t.getBizDate() != null ? t.getBizDate()
                    : (t.getSignedAt() != null ? t.getSignedAt().toLocalDate() : null);
            if (fromDate != null && (tabDay == null || tabDay.isBefore(fromDate))) {
                continue;
            }
            if (toDate != null && (tabDay == null || tabDay.isAfter(toDate))) {
                continue;
            }
            if (staffFilter != null && !staffFilter.equals(t.getCreditStaffId())) {
                continue;
            }
            if (!signerFilter.isEmpty()) {
                String s1 = t.getSigner() == null ? "" : t.getSigner().toLowerCase(Locale.ROOT);
                String s2 = t.getCreditStaffId() == null ? "" : userName.apply(t.getCreditStaffId()).toLowerCase(Locale.ROOT);
                if (!s1.contains(signerFilter) && !s2.contains(signerFilter)) {
                    continue;
                }
            }
            if (!tableFilter.isEmpty()) {
                String tb = t.getTableNo() == null ? "" : t.getTableNo().toLowerCase(Locale.ROOT);
                if (!tb.contains(tableFilter)) {
                    continue;
                }
            }
            boolean isUnpaid = Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus());
            boolean isAudited = !isUnpaid && Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(t.getAuditStatus());
            boolean isPendingAudit = !isUnpaid && !isAudited;

            if (!payMethodKey.isEmpty() && !"all".equals(payMethodKey)) {
                if ("unpaid".equals(payMethodKey)) {
                    if (!isUnpaid) continue;
                } else {
                    if (isUnpaid) continue;
                    if (!matchesMethodKey(payMethodKey, t.getRepaidMethod(), t.getRepaidPayMethodId())) {
                        continue;
                    }
                }
            }

            // 汇总基于 4 维筛选（时间/签单人/桌台/回款方式）全阶段累加，切换状态 Tab 绝不清零其他状态统计卡
            int amt = nz(t.getAmount());
            int repaidAmt = isUnpaid ? 0 : (t.getRepaidAmount() != null ? t.getRepaidAmount() : amt);
            summary.setTotalCount(summary.getTotalCount() + 1);
            summary.setTotalAmount(summary.getTotalAmount() + amt);
            if (isUnpaid) {
                summary.setUnpaidCount(summary.getUnpaidCount() + 1);
                summary.setUnpaidAmount(summary.getUnpaidAmount() + amt);
            } else {
                summary.setRepaidCount(summary.getRepaidCount() + 1);
                summary.setRepaidAmount(summary.getRepaidAmount() + repaidAmt);
                if (isAudited) {
                    summary.setAuditedCount(summary.getAuditedCount() + 1);
                    summary.setAuditedAmount(summary.getAuditedAmount() + repaidAmt);
                } else {
                    summary.setPendingAuditCount(summary.getPendingAuditCount() + 1);
                    summary.setPendingAuditAmount(summary.getPendingAuditAmount() + repaidAmt);
                }
                String mk = methodKeyOf(t.getRepaidMethod(), t.getRepaidPayMethodId());
                String ml = methodLabelOf(t.getRepaidPayMethodName(), t.getRepaidMethod());
                MethodStat ms = byMethodMap.computeIfAbsent(mk, k -> new MethodStat(mk, ml, t.getRepaidMethod(), t.getRepaidPayMethodId(), 0, 0L));
                ms.setCount(ms.getCount() + 1);
                ms.setAmount(ms.getAmount() + repaidAmt);
            }

            if (!statusFilter.isEmpty() && !"all".equals(statusFilter)) {
                if ("unpaid".equals(statusFilter) && !isUnpaid) continue;
                if ("pending_audit".equals(statusFilter) && !isPendingAudit) continue;
                if ("audited".equals(statusFilter) && !isAudited) continue;
                if ("repaid".equals(statusFilter) && isUnpaid) continue;
            }
            filtered.add(t);
        }

        // 排序：未回款(0) -> 待审核(1) -> 已审核(2)，同组按 id DESC
        filtered.sort(Comparator
                .comparingInt(BarCreditStatusService::stageSortOrder)
                .thenComparing(Comparator.comparingLong(BarCreditTabDO::getId).reversed()));

        boolean truncated = filtered.size() > MAX_LIST_ROWS;
        List<BarCreditTabDO> pageRows = truncated ? filtered.subList(0, MAX_LIST_ROWS) : filtered;
        List<CreditCardVO> cards = pageRows.stream().map(t -> toCardVO(t, userName, maskAmt)).toList();

        if (maskAmt) {
            summary.setTotalAmount(0L);
            summary.setUnpaidAmount(0L);
            summary.setPendingAuditAmount(0L);
            summary.setAuditedAmount(0L);
            summary.setRepaidAmount(0L);
            byMethodMap.values().forEach(ms -> ms.setAmount(0L));
        }
        summary.setByMethod(new ArrayList<>(byMethodMap.values()));

        CreditStatusResp resp = new CreditStatusResp();
        resp.setSummary(summary);
        resp.setList(cards);
        resp.setTruncated(truncated);
        resp.setTotalMatched(filtered.size());
        resp.setAmountMasked(maskAmt);
        resp.setSigners(new ArrayList<>(signerOptMap.values()));
        resp.setTables(new ArrayList<>(tableSet));
        resp.setRepayMethods(new ArrayList<>(methodOptMap.values()));
        resp.setCanRepay(canRepayCurrent(curP));
        resp.setCanAudit(canAuditCurrent(curP));
        resp.setCanUnaudit(canAuditCurrent(curP));
        resp.setCanRevokeRepay(canRevokeRepayCurrent(curP));
        resp.setFakePay(fakePay);
        LocalDate today = bizDayService.today();
        resp.setToday(today == null ? LocalDate.now().toString() : today.toString());
        return resp;
    }

    // ========== 2. 挂账卡片详情（含完整订单消费明细 + 回款/审核轨迹） ==========

    public CreditDetailResp creditDetail(Long tabId) {
        permService.requireShiftOrReportModule("挂账状况", "credit_tabs", "shift_close");
        if (tabId == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarCreditTabDO tab = creditMapper.selectById(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarPermService.Perms curP = permService.current();
        boolean maskAmt = isAmountMasked(curP);
        Map<Long, String> names = new HashMap<>();
        java.util.function.Function<Long, String> userName = uid -> uid == null ? "" : names.computeIfAbsent(uid, staffNameService::getNickname);

        CreditDetailResp resp = new CreditDetailResp();
        resp.setTab(toCardVO(tab, userName, maskAmt));
        resp.setAmountMasked(maskAmt);
        resp.setCanRepay(canRepayCurrent(curP));
        resp.setCanAudit(canAuditCurrent(curP));
        resp.setCanUnaudit(canAuditCurrent(curP));
        resp.setCanRevokeRepay(canRevokeRepayCurrent(curP));
        resp.setFakePay(fakePay);

        BarOrderDO order = tab.getOrderId() == null ? null : orderMapper.selectById(tab.getOrderId());
        if (order != null) {
            OrderDetailSnap ord = new OrderDetailSnap();
            ord.setOrderId(order.getId());
            ord.setTableNo(order.getTableNo());
            ord.setGuests(order.getGuests());
            ord.setStatus(order.getStatus());
            ord.setOpenedAt(order.getOpenedAt() != null ? order.getOpenedAt() : order.getCreateTime());
            ord.setClosedAt(order.getClosedAt());
            ord.setOpenedByName(userName.apply(order.getOpenedBy()));
            ord.setStaffName(order.getStaffId() == null ? "自来客" : userName.apply(order.getStaffId()));
            ord.setNote(order.getRemark());
            int total = nz(order.getTotalAmount());
            int payAmt = order.getPayAmount() != null ? order.getPayAmount() : total;
            ord.setTotalAmount(maskAmt ? 0 : total);
            ord.setPayAmount(maskAmt ? 0 : payAmt);
            ord.setDiscountAmount(maskAmt ? 0 : Math.max(0, total - payAmt));
            ord.setPaidAmount(maskAmt ? 0 : Math.max(0, nz(order.getPaidAmount()) - nz(order.getRefundAmount())));
            ord.setCreditAmount(maskAmt ? 0 : nz(order.getCreditAmount()));

            List<BarOrderBatchDO> batches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getOrderId, order.getId())
                    .orderByAsc(BarOrderBatchDO::getId));
            Map<Long, BarOrderBatchDO> batchById = new HashMap<>();
            List<Long> validBatchIds = new ArrayList<>();
            // v1.7.0 #6 + L3 Helium P2-4：按单挂账（tab.batchId / tab.markItems 非空）严格隔离本笔挂账对应的批次、明细、收款与金额汇总
            Set<Long> scopedMarkIds = new HashSet<>();
            if (tab.getMarkItems() != null && !tab.getMarkItems().isBlank()) {
                for (String tok : tab.getMarkItems().split(",")) {
                    try {
                        if (!tok.trim().isEmpty()) {
                            scopedMarkIds.add(Long.valueOf(tok.trim()));
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            boolean isScopedTab = tab.getBatchId() != null || !scopedMarkIds.isEmpty();
            for (BarOrderBatchDO b : batches) {
                if (!Boolean.TRUE.equals(b.getPrepayCanceled())) {
                    batchById.put(b.getId(), b);
                    if (!isScopedTab || (tab.getBatchId() != null && tab.getBatchId().equals(b.getId())) || !scopedMarkIds.isEmpty()) {
                        validBatchIds.add(b.getId());
                    }
                }
            }
            List<OrderItemSnap> itemSnaps = new ArrayList<>();
            Set<Long> scopedShownItemIds = new HashSet<>(scopedMarkIds);
            int scopedItemAmountSum = 0;
            if (!validBatchIds.isEmpty()) {
                List<BarOrderItemDO> rawItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getBatchId, validBatchIds)
                        .orderByAsc(BarOrderItemDO::getId));
                if (!scopedMarkIds.isEmpty()) {
                    // L3 Helium P2-4：scopedMarkIds 非空时严禁空结果回退展示整单无关明细
                    rawItems = rawItems.stream()
                            .filter(it -> it.getId() != null && scopedMarkIds.contains(it.getId()))
                            .toList();
                } else if (tab.getBatchId() != null) {
                    rawItems = rawItems.stream()
                            .filter(it -> tab.getBatchId().equals(it.getBatchId()))
                            .toList();
                }
                Set<Long> prodIds = rawItems.stream().map(BarOrderItemDO::getProductId)
                        .filter(id -> id != null && id > 0).collect(Collectors.toSet());
                Set<Long> skuIds = rawItems.stream().map(BarOrderItemDO::getSkuId)
                        .filter(id -> id != null && id > 0).collect(Collectors.toSet());
                Map<Long, String> prodUnits = prodIds.isEmpty() ? Map.of() : productMapper.selectBatchIds(prodIds).stream()
                        .filter(p -> p != null && p.getId() != null)
                        .collect(Collectors.toMap(BarProductDO::getId, p -> p.getUnitName() == null ? "份" : p.getUnitName(), (a, b) -> a));
                Map<Long, String> skuUnits = skuIds.isEmpty() ? Map.of() : skuMapper.selectBatchIds(skuIds).stream()
                        .filter(s -> s != null && s.getId() != null)
                        .collect(Collectors.toMap(BarProductSkuDO::getId, s -> s.getUnitName() == null ? "" : s.getUnitName(), (a, b) -> a));

                for (BarOrderItemDO it : rawItems) {
                    if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                        continue;
                    }
                    int qty = nz(it.getQuantity());
                    int voidQty = nz(it.getVoidQuantity());
                    int giftQty = nz(it.getGiftQuantity());
                    int effQty = Math.max(0, qty - voidQty);
                    if (effQty <= 0 && giftQty <= 0) {
                        continue;
                    }
                    if (it.getId() != null) {
                        scopedShownItemIds.add(it.getId());
                    }
                    scopedItemAmountSum += Math.max(0, nz(it.getAmount()));
                    OrderItemSnap s = new OrderItemSnap();
                    s.setId(it.getId());
                    s.setProductName(it.getProductName());
                    s.setSpecText(it.getSpecText());
                    String u = it.getSkuId() != null && skuUnits.containsKey(it.getSkuId()) && !skuUnits.get(it.getSkuId()).isBlank()
                            ? skuUnits.get(it.getSkuId())
                            : prodUnits.getOrDefault(it.getProductId(), "份");
                    s.setUnitName(u);
                    s.setQuantity(qty);
                    s.setVoidQuantity(voidQty);
                    s.setGiftQuantity(giftQty);
                    s.setUnitPrice(maskAmt ? 0 : nz(it.getUnitPrice()));
                    s.setLineAmount(maskAmt ? 0 : nz(it.getAmount()));
                    BarOrderBatchDO b = batchById.get(it.getBatchId());
                    Long ob = b == null ? null : b.getOrderedBy();
                    s.setOrderedByName(ob == null || ob == BarShareService.SELF_ORDER ? "客人自助" : userName.apply(ob));
                    itemSnaps.add(s);
                }
            }
            ord.setItems(itemSnaps);

            // 原单在签单前已实付的其他支付方式（按单挂账仅展示与本笔挂账覆盖明细相关的部分实付，不混入他单收款）
            List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .orderByAsc(BarPaymentDO::getId));
            List<OrderPaySnap> paySnaps = new ArrayList<>();
            int scopedPaySum = 0;
            for (BarPaymentDO p : pays) {
                int net = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
                if (net <= 0) continue;
                if (isScopedTab) {
                    boolean related = false;
                    if (p.getGrouponItemId() != null && scopedShownItemIds.contains(p.getGrouponItemId())) {
                        related = true;
                    } else if (p.getMarkItems() != null && !p.getMarkItems().isBlank()) {
                        for (String tok : p.getMarkItems().split(",")) {
                            try {
                                if (scopedShownItemIds.contains(Long.valueOf(tok.trim()))) {
                                    related = true;
                                    break;
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    if (!related) {
                        continue;
                    }
                }
                scopedPaySum += net;
                OrderPaySnap ps = new OrderPaySnap();
                ps.setMethod(p.getMethod());
                ps.setLabel(BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform()));
                ps.setAmount(maskAmt ? 0 : net);
                ps.setPaidAt(p.getPaidAt());
                paySnaps.add(ps);
            }
            ord.setPayments(paySnaps);
            if (isScopedTab) {
                int tabAmt = Math.max(0, nz(tab.getAmount()));
                int scopedPayable = Math.max(tabAmt, scopedPaySum + tabAmt);
                int scopedTotal = Math.max(scopedItemAmountSum, scopedPayable);
                boolean tabRepaid = Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus());
                boolean tabUnpaid = Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(tab.getStatus());
                ord.setTotalAmount(maskAmt ? 0 : scopedTotal);
                ord.setPayAmount(maskAmt ? 0 : scopedPayable);
                ord.setDiscountAmount(maskAmt ? 0 : Math.max(0, scopedTotal - scopedPayable));
                ord.setPaidAmount(maskAmt ? 0 : (scopedPaySum + (tabRepaid ? tabAmt : 0)));
                ord.setCreditAmount(maskAmt ? 0 : (tabUnpaid ? tabAmt : 0));
            }
            resp.setOrder(ord);
        }

        List<BarCreditRepayLogDO> logs = repayLogMapper.selectList(new LambdaQueryWrapperX<BarCreditRepayLogDO>()
                .eq(BarCreditRepayLogDO::getTabId, tabId)
                .orderByDesc(BarCreditRepayLogDO::getId));
        resp.setLogs(logs.stream().map(l -> {
            RepayLogVO lv = new RepayLogVO();
            lv.setId(l.getId());
            lv.setAction(l.getAction());
            lv.setActionLabel(actionLabelOf(l.getAction()));
            lv.setAmount(maskAmt ? 0 : nz(l.getAmount()));
            lv.setMethod(l.getMethod());
            lv.setPayMethodName(l.getPayMethodName());
            lv.setChannelTxnNo(l.getChannelTxnNo());
            lv.setRefundChannelTxnNo(l.getRefundChannelTxnNo());
            lv.setBizDate(l.getBizDate() == null ? null : l.getBizDate().toString());
            lv.setOperatorName(l.getOperatorId() == null ? "系统" : userName.apply(l.getOperatorId()));
            lv.setOperatedAt(l.getOperatedAt());
            lv.setReason(l.getReason());
            return lv;
        }).toList());

        return resp;
    }

    // ========== 3. 回款登记（线下/自定义/测试环境模拟微信支付宝）→ 进入待审核 ==========

    /**
     * 登记挂账回款（未回款 → 已回款待审核）：
     * - 绝不写 bar_payment（不进当天营业实收、不进当班盲盘现金、不强迫开班）；
     * - 绝不补插 bar_order_settle（业绩固定归属签单消费当日，不随回款审核变动）；
     * - 严守锁序：bar_order(FOR UPDATE) -> bar_credit_tab(FOR UPDATE) -> bar_staff(FOR UPDATE)。
     */
    @Transactional(rollbackFor = Exception.class)
    public void repayCreditOffline(Long tabId, Integer method, Long payMethodId, String requestId) {
        if (!canRepayCurrent(permService.current())) {
            throw exception(PERM_DENIED, "签单回款");
        }
        BarCreditTabDO seen = tabId == null ? null : creditMapper.selectById(tabId);
        if (seen == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        String rid = normRid(requestId);
        BarOrderDO order = lockOrder(seen.getOrderId());
        BarCreditTabDO tab = lockTab(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarPayMethodDO pm = payMethodService.resolveForCreditRepay(method, payMethodId);
        int resolvedMethod = pm.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : pm.getLegacyMethod();
        if (rid != null) {
            BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
            if (done != null) {
                if (Integer.valueOf(BarCreditRepayLogDO.ACTION_REPAY).equals(done.getAction())
                        && tabId.equals(done.getTabId())
                        && Objects.equals(done.getMethod(), resolvedMethod)
                        && Objects.equals(done.getPayMethodId(), pm.getId())) {
                    return;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        if (!fakePay && isScanMethod(resolvedMethod)) {
            throw invalidParamException("正式支付通道下微信/支付宝挂账回款请走扫码收款通道");
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.todayCurrentRead();
        applyRepayInTx(order, tab, resolvedMethod, pm.getId(), pm.getName(), null, me, now, today, rid);
    }

    // ========== 4. 线上微信/支付宝通道回款（出码 + 到账回调） ==========

    /** 事务外创建线上微信/支付宝挂账回款码（biz_scene = BIZ_CREDIT_REPAY = 4） */
    public BarPayChannelService.OrderResult createChannelRepayOrder(Long tabId, Integer method, Long payMethodId, String requestId) {
        permService.requireShift();
        permService.requireCash("签单回款");
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly()) {
            throw exception(PERM_DENIED, "签单回款");
        }
        BarCreditTabDO tab = tabId == null ? null : creditMapper.selectById(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        BarPayMethodDO pm = payMethodService.resolveForCreditRepay(method, payMethodId);
        int resolvedMethod = pm.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : pm.getLegacyMethod();
        if (!isScanMethod(resolvedMethod)) {
            throw invalidParamException("仅微信或支付宝回款支持走线上通道收款码");
        }
        Long operatorId = SecurityFrameworkUtils.getLoginUserId();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("kind", "credit_repay");
        meta.put("tabId", tab.getId());
        meta.put("orderId", tab.getOrderId());
        meta.put("method", resolvedMethod);
        meta.put("payMethodId", pm.getId());
        meta.put("payMethodName", pm.getName());
        meta.put("operatorId", operatorId);
        String metaJson = JsonUtils.toJsonString(meta);
        String rid = normRid(requestId);
        if (rid == null) {
            rid = "cr-" + tab.getId() + "-" + System.currentTimeMillis();
        }
        BarPayChannelService.OrderResult out = channelService.createCreditRepayOrder(
                tab.getId(), tab.getOrderId(), nz(tab.getAmount()), resolvedMethod, metaJson, rid);
        if (isAmountMasked(p)) {
            out.setAmount(0);
        }
        return out;
    }

    /** 支付通道到账回调履约（事务内与 markPaidInTx 原子同成同败；L3 P1-4 强制二次断言金额与订单号） */
    @Transactional(rollbackFor = Exception.class)
    public void confirmChannelRepay(Long tabId, String channelTxnNo, Integer expectedAmountFen, Long expectedOrderId,
                                    Integer method, Long payMethodId, String payMethodName, Long operatorId, Runnable markPaidInTx) {
        if (tabId == null || channelTxnNo == null || channelTxnNo.isBlank()) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarCreditTabDO seen = creditMapper.selectById(tabId);
        if (seen == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarOrderDO order = lockOrder(seen.getOrderId());
        BarCreditTabDO tab = lockTab(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus())
                && channelTxnNo.equals(tab.getRepaidChannelTxnNo())) {
            return;
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        if (expectedOrderId != null && !expectedOrderId.equals(tab.getOrderId())) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (expectedAmountFen == null || !expectedAmountFen.equals(nz(tab.getAmount()))) {
            throw exception(PAY_CHANNEL_AMOUNT_MISMATCH);
        }
        int resolvedMethod = (method != null && isScanMethod(method)) ? method : BarPaymentDO.METHOD_WECHAT;
        String resolvedName = (payMethodName == null || payMethodName.isBlank())
                ? (resolvedMethod == BarPaymentDO.METHOD_ALIPAY ? "支付宝" : "微信") : payMethodName;
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.todayCurrentRead();
        String rid = "ch-" + channelTxnNo;
        if (markPaidInTx != null) {
            markPaidInTx.run();
        }
        applyRepayInTx(order, tab, resolvedMethod, payMethodId, resolvedName, channelTxnNo, operatorId, now, today, rid);
    }

    private void applyRepayInTx(BarOrderDO order, BarCreditTabDO tab, int resolvedMethod, Long payMethodId,
                                String payMethodName, String channelTxnNo, Long operatorId, LocalDateTime now,
                                LocalDate bizDate, String rid) {
        int amt = nz(tab.getAmount());
        BarCreditRepayLogDO logDO = new BarCreditRepayLogDO();
        logDO.setTabId(tab.getId());
        logDO.setOrderId(order.getId());
        logDO.setAction(BarCreditRepayLogDO.ACTION_REPAY);
        logDO.setAmount(amt);
        logDO.setMethod(resolvedMethod);
        logDO.setPayMethodId(payMethodId);
        logDO.setPayMethodName(payMethodName);
        logDO.setChannelTxnNo(channelTxnNo);
        logDO.setBizDate(bizDate);
        logDO.setOperatorId(operatorId);
        logDO.setOperatedAt(now);
        logDO.setReason(channelTxnNo != null ? "线上通道回款待审核" : "登记回款待审核");
        logDO.setRequestId(rid);
        try {
            repayLogMapper.insert(logDO);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }

        int affected = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                .eq(BarCreditTabDO::getId, tab.getId())
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                .set(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)
                .set(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                .set(BarCreditTabDO::getRepaidPaymentId, null)
                .set(BarCreditTabDO::getRepaidAmount, amt)
                .set(BarCreditTabDO::getRepaidMethod, resolvedMethod)
                .set(BarCreditTabDO::getRepaidPayMethodId, payMethodId)
                .set(BarCreditTabDO::getRepaidPayMethodName, payMethodName)
                .set(BarCreditTabDO::getRepaidBy, operatorId)
                .set(BarCreditTabDO::getRepaidAt, now)
                .set(BarCreditTabDO::getRepaidBizDate, bizDate)
                .set(BarCreditTabDO::getRepaidChannelTxnNo, channelTxnNo)
                .set(BarCreditTabDO::getRepaidLogId, logDO.getId())
                .set(BarCreditTabDO::getAuditedBy, null)
                .set(BarCreditTabDO::getAuditedAt, null)
                .set(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE)
                .set(BarCreditTabDO::getRepayRevokeRid, null));
        if (affected != 1) {
            throw exception(CREDIT_NOT_UNPAID);
        }

        // 保持 bar_order 的 (paidAmount - refundAmount) + creditAmount 守恒，绝不写 bar_payment（不影响当日营业实收与盲盘现金）
        int nextPaid = Math.addExact(nz(order.getPaidAmount()), amt);
        int nextCredit = Math.max(0, nz(order.getCreditAmount()) - amt);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getPaidAmount, nextPaid)
                .set(BarOrderDO::getCreditAmount, nextCredit));
        order.setPaidAmount(nextPaid);
        order.setCreditAmount(nextCredit);

        Long holderId = tab.getCreditStaffId() != null ? tab.getCreditStaffId() : tab.getSignedBy();
        if (holderId != null && amt > 0) {
            adjustCreditInFlightInTx(holderId, -amt);
        }
        opLogService.record(BarStaffOpLogDO.ACT_CREDIT_REPAY, order.getId(),
                "挂账回款待审核 ¥" + yuan(amt) + "（" + tab.getTableNo() + " 桌 · " + tab.getSigner() + " · " + payMethodName + "）");
        if (order.getReservePhone() != null && order.getReservePhone().trim().matches("1\\d{10}")) {
            smsDispatchService.dispatch(BarSmsDispatchService.TYPE_CREDIT_REPAY, order.getReservePhone().trim(),
                    "您 " + order.getTableNo() + " 桌签单已回款 ¥" + yuan(amt) + "，感谢惠顾。", tab.getId());
        }
    }

    // ========== 5. 审核通过（待审核 → 已审核） ==========

    @Transactional(rollbackFor = Exception.class)
    public void auditRepay(Long tabId, String requestId) {
        requireAuditPerm("审核挂账回款");
        if (tabId == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarCreditTabDO seen = creditMapper.selectById(tabId);
        if (seen == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        String rid = normRid(requestId);
        lockOrder(seen.getOrderId());
        BarCreditTabDO tab = lockTab(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (rid != null) {
            BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
            if (done != null) {
                if (Integer.valueOf(BarCreditRepayLogDO.ACTION_AUDIT).equals(done.getAction()) && tabId.equals(done.getTabId())) {
                    return;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_REPAID);
        }
        if (Integer.valueOf(BarCreditTabDO.REVOKE_PROCESSING).equals(tab.getRepayRevokeStatus())) {
            throw exception(CREDIT_REPAY_REVOKE_BUSY);
        }
        if (Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(tab.getAuditStatus())) {
            throw exception(CREDIT_ALREADY_AUDITED);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.todayCurrentRead();
        int affected = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                .eq(BarCreditTabDO::getId, tabId)
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)
                .eq(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                .eq(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE)
                .set(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_APPROVED)
                .set(BarCreditTabDO::getAuditedBy, me)
                .set(BarCreditTabDO::getAuditedAt, now));
        if (affected != 1) {
            throw exception(CREDIT_ALREADY_AUDITED);
        }
        int amt = tab.getRepaidAmount() != null ? tab.getRepaidAmount() : nz(tab.getAmount());
        BarCreditRepayLogDO logDO = new BarCreditRepayLogDO();
        logDO.setTabId(tabId);
        logDO.setOrderId(tab.getOrderId());
        logDO.setAction(BarCreditRepayLogDO.ACTION_AUDIT);
        logDO.setAmount(amt);
        logDO.setMethod(tab.getRepaidMethod());
        logDO.setPayMethodId(tab.getRepaidPayMethodId());
        logDO.setPayMethodName(tab.getRepaidPayMethodName());
        logDO.setChannelTxnNo(tab.getRepaidChannelTxnNo());
        logDO.setBizDate(today);
        logDO.setOperatorId(me);
        logDO.setOperatedAt(now);
        logDO.setReason("审核通过");
        logDO.setRequestId(rid);
        try {
            repayLogMapper.insert(logDO);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        opLogService.record(BarStaffOpLogDO.ACT_CREDIT_REPAY, tab.getOrderId(),
                "审核通过挂账回款 ¥" + yuan(amt) + "（" + tab.getTableNo() + " 桌 · " + tab.getSigner() + "）");
    }

    // ========== 6. 反审（已审核 → 待审核） ==========

    @Transactional(rollbackFor = Exception.class)
    public void unauditRepay(Long tabId, String reason, String requestId) {
        requireAuditPerm("反审挂账回款");
        if (tabId == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarCreditTabDO seen = creditMapper.selectById(tabId);
        if (seen == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        String rid = normRid(requestId);
        lockOrder(seen.getOrderId());
        BarCreditTabDO tab = lockTab(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (rid != null) {
            BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
            if (done != null) {
                if (Integer.valueOf(BarCreditRepayLogDO.ACTION_UNAUDIT).equals(done.getAction()) && tabId.equals(done.getTabId())) {
                    return;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_REPAID);
        }
        if (isLegacyRepay(tab)) {
            throw exception(CREDIT_REPAY_LEGACY_LOCKED);
        }
        if (!Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(tab.getAuditStatus())) {
            throw exception(CREDIT_NOT_AUDITED);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.todayCurrentRead();
        String clean = cleanReason(reason, "反审回退待审核");
        int affected = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                .eq(BarCreditTabDO::getId, tabId)
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)
                .eq(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_APPROVED)
                .set(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                .set(BarCreditTabDO::getUnauditedBy, me)
                .set(BarCreditTabDO::getUnauditedAt, now)
                .set(BarCreditTabDO::getUnauditReason, clean));
        if (affected != 1) {
            throw exception(CREDIT_NOT_AUDITED);
        }
        int amt = tab.getRepaidAmount() != null ? tab.getRepaidAmount() : nz(tab.getAmount());
        BarCreditRepayLogDO logDO = new BarCreditRepayLogDO();
        logDO.setTabId(tabId);
        logDO.setOrderId(tab.getOrderId());
        logDO.setAction(BarCreditRepayLogDO.ACTION_UNAUDIT);
        logDO.setAmount(amt);
        logDO.setMethod(tab.getRepaidMethod());
        logDO.setPayMethodId(tab.getRepaidPayMethodId());
        logDO.setPayMethodName(tab.getRepaidPayMethodName());
        logDO.setChannelTxnNo(tab.getRepaidChannelTxnNo());
        logDO.setBizDate(today);
        logDO.setOperatorId(me);
        logDO.setOperatedAt(now);
        logDO.setReason(clean);
        logDO.setRequestId(rid);
        try {
            repayLogMapper.insert(logDO);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        opLogService.record(BarStaffOpLogDO.ACT_CREDIT_REPAY, tab.getOrderId(),
                "反审挂账回款 ¥" + yuan(amt) + "（" + tab.getTableNo() + " 桌 · " + tab.getSigner() + " · " + clean + "）");
    }

    // ========== 7. 撤销回款原路退回（待审核 → 未回款，可重新选支付方式回款） ==========

    /**
     * 严禁加 @Transactional：线上通道回款必须在事务外调用 BarPayChannelService.refundChannelIntentByTxnNo 原路退回。
     * Controller 必须加 @BarNoDeadlockRetry。
     */
    public void revokeRepay(Long tabId, String reason, String requestId) {
        requireRevokeRepayPerm("撤销挂账回款");
        if (tabId == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        String rid = normRid(requestId);
        if (rid != null) {
            BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
            if (done != null) {
                if (Integer.valueOf(BarCreditRepayLogDO.ACTION_REVOKE_REPAY).equals(done.getAction()) && tabId.equals(done.getTabId())) {
                    return;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        BarCreditTabDO pre = creditMapper.selectById(tabId);
        if (pre == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        String clean = cleanReason(reason, "撤销回款原路退回");
        if (pre.getRepaidChannelTxnNo() != null && !pre.getRepaidChannelTxnNo().isBlank()) {
            revokeRepayViaChannel(tabId, clean, rid);
        } else {
            cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                freshTx.executeWithoutResult(st -> executeOfflineRevokeInTx(tabId, clean, rid));
                return null;
            });
        }
    }

    private void executeOfflineRevokeInTx(Long tabId, String cleanReason, String rid) {
        BarCreditTabDO seen = creditMapper.selectById(tabId);
        if (seen == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        BarOrderDO order = lockOrder(seen.getOrderId());
        BarCreditTabDO tab = lockTab(tabId);
        if (tab == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        if (rid != null) {
            BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
            if (done != null) {
                if (Integer.valueOf(BarCreditRepayLogDO.ACTION_REVOKE_REPAY).equals(done.getAction()) && tabId.equals(done.getTabId())) {
                    return;
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (!Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus())) {
            throw exception(CREDIT_NOT_REPAID);
        }
        if (isLegacyRepay(tab)) {
            throw exception(CREDIT_REPAY_LEGACY_LOCKED);
        }
        if (Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(tab.getAuditStatus())) {
            throw exception(CREDIT_REVOKE_REQUIRES_UNAUDIT);
        }
        if (tab.getRepaidChannelTxnNo() != null && !tab.getRepaidChannelTxnNo().isBlank()) {
            throw exception(CREDIT_REPAY_REVOKE_BUSY);
        }
        if (Integer.valueOf(BarCreditTabDO.REVOKE_PROCESSING).equals(tab.getRepayRevokeStatus())) {
            throw exception(CREDIT_REPAY_REVOKE_BUSY);
        }
        finalizeRevokeInTx(order, tab, cleanReason, rid, null, null);
    }

    private void revokeRepayViaChannel(Long tabId, String cleanReason, String rid) {
        String lockToken = acquireRevokeMutex(tabId);
        if (lockToken == null) {
            throw exception(CREDIT_REPAY_REVOKE_BUSY);
        }
        try {
            // Phase 1：短事务行锁校验并置冻结态 repay_revoke_status = 1（锁死并发审核与双退）
            BarCreditTabDO frozen = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> freshTx.execute(st -> {
                BarCreditTabDO seen = creditMapper.selectById(tabId);
                if (seen == null) {
                    throw exception(CREDIT_NOT_EXISTS);
                }
                lockOrder(seen.getOrderId());
                BarCreditTabDO tab = lockTab(tabId);
                if (tab == null) {
                    throw exception(CREDIT_NOT_EXISTS);
                }
                if (rid != null) {
                    BarCreditRepayLogDO done = repayLogMapper.selectOne(BarCreditRepayLogDO::getRequestId, rid);
                    if (done != null) {
                        if (Integer.valueOf(BarCreditRepayLogDO.ACTION_REVOKE_REPAY).equals(done.getAction()) && tabId.equals(done.getTabId())) {
                            return null;
                        }
                        throw exception(REQUEST_ID_REUSED);
                    }
                }
                if (!Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(tab.getStatus())) {
                    throw exception(CREDIT_NOT_REPAID);
                }
                if (Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(tab.getAuditStatus())) {
                    throw exception(CREDIT_REVOKE_REQUIRES_UNAUDIT);
                }
                if (tab.getRepaidChannelTxnNo() == null || tab.getRepaidChannelTxnNo().isBlank()) {
                    throw exception(CREDIT_REPAY_REVOKE_BUSY);
                }
                if (Integer.valueOf(BarCreditTabDO.REVOKE_PROCESSING).equals(tab.getRepayRevokeStatus())
                        && tab.getRepayRevokeRid() != null && !tab.getRepayRevokeRid().isBlank()) {
                    return tab;
                }
                String lockedRid = rid != null ? rid : ("crv-" + tabId + "-" + System.currentTimeMillis());
                int rows = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                        .eq(BarCreditTabDO::getId, tabId)
                        .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)
                        .eq(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                        .eq(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE)
                        .set(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_PROCESSING)
                        .set(BarCreditTabDO::getRepayRevokeRid, lockedRid));
                if (rows != 1) {
                    throw exception(CREDIT_REPAY_REVOKE_BUSY);
                }
                tab.setRepayRevokeStatus(BarCreditTabDO.REVOKE_PROCESSING);
                tab.setRepayRevokeRid(lockedRid);
                return tab;
            }));
            if (frozen == null) {
                return;
            }
            final String lockedRid = frozen.getRepayRevokeRid();
            final String channelTxnNo = frozen.getRepaidChannelTxnNo();
            final int amt = frozen.getRepaidAmount() != null ? frozen.getRepaidAmount() : nz(frozen.getAmount());

            // Phase 2（事务外）：调支付通道原路退回
            BarPayChannelHook.Ticket ticket;
            try {
                ticket = channelService.refundChannelIntentByTxnNo(channelTxnNo, amt, cleanReason, lockedRid);
            } catch (ServiceException se) {
                boolean uncertain = PAY_CHANNEL_REFUND_UNKNOWN.getCode().equals(se.getCode())
                        || PAY_CHANNEL_REFUND_BUSY.getCode().equals(se.getCode())
                        || PAY_CHANNEL_REFUND_OPEN.getCode().equals(se.getCode());
                if (!uncertain) {
                    unfreezeChannelRevoke(tabId, lockedRid);
                }
                throw se;
            }
            // 1.6.0 L3 P0-2：严格 fail-closed，未找到原已到账线上流水绝不可静默回退为未回款
            if (ticket == null) {
                unfreezeChannelRevoke(tabId, lockedRid);
                throw exception(PAY_CHANNEL_REFUND_FAILED, "未找到已到账的原线上回款流水，无法原路退回");
            }
            String refundTxnNo;
            if (ticket.txnId() != null) {
                refundTxnNo = channelService.txnNoOf(ticket.txnId());
            } else {
                refundTxnNo = channelService.recordedRefundTxnNoOf(channelTxnNo, lockedRid);
                if (refundTxnNo == null) {
                    throw exception(PAY_CHANNEL_REFUND_RETRY);
                }
            }

            // Phase 3（短事务）：原子落库回退未回款 + 标通道退款已记账
            try {
                cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                    freshTx.executeWithoutResult(st -> {
                        BarCreditTabDO seen = creditMapper.selectById(tabId);
                        if (seen == null) {
                            throw exception(CREDIT_NOT_EXISTS);
                        }
                        BarOrderDO order = lockOrder(seen.getOrderId());
                        BarCreditTabDO tab = lockTab(tabId);
                        if (tab == null) {
                            throw exception(CREDIT_NOT_EXISTS);
                        }
                        if (Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(tab.getStatus())) {
                            return;
                        }
                        if (!Integer.valueOf(BarCreditTabDO.REVOKE_PROCESSING).equals(tab.getRepayRevokeStatus())
                                || !Objects.equals(lockedRid, tab.getRepayRevokeRid())) {
                            throw exception(PAY_CHANNEL_REFUND_UNKNOWN);
                        }
                        Long logId = finalizeRevokeInTx(order, tab, cleanReason, lockedRid, refundTxnNo, BarCreditTabDO.REVOKE_PROCESSING);
                        if (ticket.txnId() != null) {
                            channelService.afterRefundRecorded(ticket, logId);
                        }
                    });
                    return null;
                });
            } catch (RuntimeException e) {
                if (ticket.txnId() != null) {
                    channelService.refundNotRecorded(ticket, e);
                }
                throw e;
            }
        } finally {
            releaseRevokeMutex(tabId, lockToken);
        }
    }

    /** 1.6.0 L3 P2-2：供通道异步退款补偿 Job 在确认通道 CLOSED 拒退后自动解冻对应挂账行 */
    public void unfreezeChannelRevokeByTxn(String payTxnNo, String expectedRid) {
        if (payTxnNo == null || payTxnNo.isBlank()) {
            return;
        }
        try {
            BarCreditTabDO hit = creditMapper.selectOne(new LambdaQueryWrapperX<BarCreditTabDO>()
                    .eq(BarCreditTabDO::getRepaidChannelTxnNo, payTxnNo)
                    .eq(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_PROCESSING)
                    .last("LIMIT 1"));
            if (hit == null) {
                return;
            }
            if (expectedRid != null && !expectedRid.isBlank() && !expectedRid.equals(hit.getRepayRevokeRid())) {
                return;
            }
            unfreezeChannelRevoke(hit.getId(), hit.getRepayRevokeRid());
        } catch (Exception e) {
            log.error("[挂账回款撤销] 异步拒退自动解冻失败 payTxnNo={} rid={}", payTxnNo, expectedRid, e);
        }
    }

    private void unfreezeChannelRevoke(Long tabId, String expectedRid) {
        try {
            cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                freshTx.executeWithoutResult(st -> {
                    BarCreditTabDO seen = creditMapper.selectById(tabId);
                    if (seen == null) return;
                    lockOrder(seen.getOrderId());
                    creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                            .eq(BarCreditTabDO::getId, tabId)
                            .eq(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_PROCESSING)
                            .eq(BarCreditTabDO::getRepayRevokeRid, expectedRid)
                            .set(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE)
                            .set(BarCreditTabDO::getRepayRevokeRid, null));
                });
                return null;
            });
        } catch (Exception e) {
            log.error("[挂账回款撤销] 通道拒退解冻失败 tabId={} rid={}", tabId, expectedRid, e);
        }
    }

    private Long finalizeRevokeInTx(BarOrderDO order, BarCreditTabDO tab, String cleanReason, String rid,
                                    String refundChannelTxnNo, Integer expectedRevokeStatus) {
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = bizDayService.todayCurrentRead();
        int amt = tab.getRepaidAmount() != null ? tab.getRepaidAmount() : nz(tab.getAmount());
        String prevMethodName = methodLabelOf(tab.getRepaidPayMethodName(), tab.getRepaidMethod());

        BarCreditRepayLogDO logDO = new BarCreditRepayLogDO();
        logDO.setTabId(tab.getId());
        logDO.setOrderId(order.getId());
        logDO.setAction(BarCreditRepayLogDO.ACTION_REVOKE_REPAY);
        logDO.setAmount(amt);
        logDO.setMethod(tab.getRepaidMethod());
        logDO.setPayMethodId(tab.getRepaidPayMethodId());
        logDO.setPayMethodName(prevMethodName);
        logDO.setChannelTxnNo(tab.getRepaidChannelTxnNo());
        logDO.setRefundChannelTxnNo(refundChannelTxnNo);
        logDO.setBizDate(today);
        logDO.setOperatorId(me);
        logDO.setOperatedAt(now);
        logDO.setReason(cleanReason);
        logDO.setRequestId(rid);
        try {
            repayLogMapper.insert(logDO);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }

        LambdaUpdateWrapper<BarCreditTabDO> uw = new LambdaUpdateWrapper<BarCreditTabDO>()
                .eq(BarCreditTabDO::getId, tab.getId())
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)
                .eq(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                .set(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                .set(BarCreditTabDO::getAuditStatus, BarCreditTabDO.AUDIT_PENDING)
                .set(BarCreditTabDO::getRepaidPaymentId, null)
                .set(BarCreditTabDO::getRepaidAmount, null)
                .set(BarCreditTabDO::getRepaidMethod, null)
                .set(BarCreditTabDO::getRepaidPayMethodId, null)
                .set(BarCreditTabDO::getRepaidPayMethodName, null)
                .set(BarCreditTabDO::getRepaidBy, null)
                .set(BarCreditTabDO::getRepaidAt, null)
                .set(BarCreditTabDO::getRepaidBizDate, null)
                .set(BarCreditTabDO::getRepaidChannelTxnNo, null)
                .set(BarCreditTabDO::getRepaidLogId, null)
                .set(BarCreditTabDO::getAuditedBy, null)
                .set(BarCreditTabDO::getAuditedAt, null)
                .set(BarCreditTabDO::getRepayRevokedBy, me)
                .set(BarCreditTabDO::getRepayRevokedAt, now)
                .set(BarCreditTabDO::getRepayRevokeReason, cleanReason)
                .set(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE)
                .set(BarCreditTabDO::getRepayRevokeRid, null);
        if (expectedRevokeStatus != null) {
            uw.eq(BarCreditTabDO::getRepayRevokeStatus, expectedRevokeStatus);
        } else {
            uw.eq(BarCreditTabDO::getRepayRevokeStatus, BarCreditTabDO.REVOKE_NONE);
        }
        int affected = creditMapper.update(null, uw);
        if (affected != 1) {
            throw exception(CREDIT_REVOKE_REQUIRES_UNAUDIT);
        }

        // 对称恢复 bar_order.paidAmount 与 creditAmount（保证 netPaid + creditAmt 恒等守恒）
        int nextPaid = Math.max(0, nz(order.getPaidAmount()) - amt);
        int nextCredit = Math.addExact(nz(order.getCreditAmount()), amt);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getPaidAmount, nextPaid)
                .set(BarOrderDO::getCreditAmount, nextCredit));
        order.setPaidAmount(nextPaid);
        order.setCreditAmount(nextCredit);

        // 对称恢复挂账归属员工的在途挂账占用额（允许超过当前上限，恢复既有挂账债务）
        Long holderId = tab.getCreditStaffId() != null ? tab.getCreditStaffId() : tab.getSignedBy();
        if (holderId != null && amt > 0) {
            adjustCreditInFlightInTx(holderId, amt);
        }

        opLogService.record(BarStaffOpLogDO.ACT_CREDIT_REPAY, order.getId(),
                "撤销挂账回款（原路退回" + prevMethodName + "）¥" + yuan(amt) + "（" + tab.getTableNo() + " 桌 · " + tab.getSigner() + " · " + cleanReason + "）");
        return logDO.getId();
    }

    // ========== 锁与辅助 ==========

    private BarOrderDO lockOrder(Long orderId) {
        BarOrderDO order = orderId == null ? null : orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        return order;
    }

    private BarCreditTabDO lockTab(Long tabId) {
        return tabId == null ? null : creditMapper.selectOne(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getId, tabId).last("FOR UPDATE"));
    }

    private void adjustCreditInFlightInTx(Long userId, int deltaFen) {
        if (userId == null || deltaFen == 0 || permService.isOwner(userId)) {
            return;
        }
        BarStaffDO row = staffMapper.selectOne(new LambdaQueryWrapperX<BarStaffDO>()
                .eq(BarStaffDO::getUserId, userId).last("FOR UPDATE"));
        if (row == null) {
            return;
        }
        long next = (long) Math.max(0, nz(row.getCreditInFlight())) + deltaFen;
        int clamped = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, next));
        staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                .eq(BarStaffDO::getId, row.getId())
                .set(BarStaffDO::getCreditInFlight, clamped));
    }

    private String acquireRevokeMutex(Long tabId) {
        String token = UUID.randomUUID().toString();
        String key = "bar:credit:revoke:lock:" + tabId;
        if (stringRedisTemplate != null) {
            try {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(key, token, java.time.Duration.ofSeconds(60));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception e) {
                log.warn("[挂账回款撤销] Redis 互斥锁降级本机锁 tabId={}: {}", tabId, e.getMessage());
            }
        }
        return localRevokeLocks.add(tabId) ? ("local:" + token) : null;
    }

    private void releaseRevokeMutex(Long tabId, String token) {
        if (token == null) return;
        if (token.startsWith("local:")) {
            localRevokeLocks.remove(tabId);
            return;
        }
        try {
            if (stringRedisTemplate != null) {
                stringRedisTemplate.execute(UNLOCK_LUA, List.of("bar:credit:revoke:lock:" + tabId), token);
            }
        } catch (Exception ignored) {
        }
    }

    private static int stageSortOrder(BarCreditTabDO t) {
        if (Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus())) return 0;
        if (!Integer.valueOf(BarCreditTabDO.AUDIT_APPROVED).equals(t.getAuditStatus())) return 1;
        return 2;
    }

    private static LocalDate parseDate(String raw, String label) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception e) {
            throw invalidParamException(label + "格式不正确（应为 YYYY-MM-DD）");
        }
    }

    private static String methodKeyOf(Integer method, Long payMethodId) {
        int m = method == null ? BarPaymentDO.METHOD_CUSTOM : method;
        if (m == BarPaymentDO.METHOD_WECHAT || m == BarPaymentDO.METHOD_ALIPAY || m == BarPaymentDO.METHOD_CASH) {
            return "m:" + m;
        }
        return payMethodId != null ? ("pm:" + payMethodId) : ("m:" + m);
    }

    private static boolean matchesMethodKey(String key, Integer method, Long payMethodId) {
        if (key.startsWith("m:")) {
            try {
                int target = Integer.parseInt(key.substring(2));
                return Integer.valueOf(target).equals(method);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        if (key.startsWith("pm:")) {
            try {
                long targetId = Long.parseLong(key.substring(3));
                return Long.valueOf(targetId).equals(payMethodId);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return key.equals(methodKeyOf(method, payMethodId));
    }

    private static String methodLabelOf(String name, Integer method) {
        if (name != null && !name.isBlank()) return name;
        if (Integer.valueOf(BarPaymentDO.METHOD_WECHAT).equals(method)) return "微信";
        if (Integer.valueOf(BarPaymentDO.METHOD_ALIPAY).equals(method)) return "支付宝";
        if (Integer.valueOf(BarPaymentDO.METHOD_CASH).equals(method)) return "现金";
        return "其他方式";
    }

    private static String actionLabelOf(Integer action) {
        if (action == null) return "操作";
        return switch (action) {
            case BarCreditRepayLogDO.ACTION_REPAY -> "回款登记";
            case BarCreditRepayLogDO.ACTION_AUDIT -> "审核通过";
            case BarCreditRepayLogDO.ACTION_UNAUDIT -> "反审退回";
            case BarCreditRepayLogDO.ACTION_REVOKE_REPAY -> "撤销原路退回";
            default -> "操作";
        };
    }

    private CreditCardVO toCardVO(BarCreditTabDO t, java.util.function.Function<Long, String> userName, boolean maskAmt) {
        CreditCardVO vo = new CreditCardVO();
        vo.setId(t.getId());
        vo.setOrderId(t.getOrderId());
        vo.setTableNo(t.getTableNo());
        vo.setSigner(t.getSigner());
        vo.setCreditStaffId(t.getCreditStaffId());
        vo.setCreditStaffName(t.getCreditStaffId() == null ? t.getSigner() : userName.apply(t.getCreditStaffId()));
        vo.setAmount(maskAmt ? 0 : nz(t.getAmount()));
        vo.setNote(t.getNote());
        boolean repaid = Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(t.getStatus());
        int auditSt = repaid ? nz(t.getAuditStatus()) : BarCreditTabDO.AUDIT_PENDING;
        vo.setStatus(t.getStatus());
        vo.setSettled(repaid);
        vo.setAuditStatus(auditSt);
        vo.setStageCode(!repaid ? "unpaid" : (auditSt == BarCreditTabDO.AUDIT_APPROVED ? "audited" : "pending_audit"));
        vo.setStageLabel(!repaid ? "未回款" : (auditSt == BarCreditTabDO.AUDIT_APPROVED ? "已审核" : "待审核"));
        vo.setBizDate(t.getBizDate() == null ? null : t.getBizDate().toString());
        vo.setSignedByName(userName.apply(t.getSignedBy()));
        vo.setSignedAt(t.getSignedAt());
        int repAmt = repaid ? (t.getRepaidAmount() != null ? t.getRepaidAmount() : nz(t.getAmount())) : 0;
        vo.setRepaidAmount(maskAmt ? 0 : repAmt);
        vo.setRepaidMethod(t.getRepaidMethod());
        vo.setRepaidPayMethodId(t.getRepaidPayMethodId());
        vo.setRepaidPayMethodName(repaid ? methodLabelOf(t.getRepaidPayMethodName(), t.getRepaidMethod()) : null);
        vo.setRepaidByName(t.getRepaidBy() == null ? null : userName.apply(t.getRepaidBy()));
        vo.setRepaidAt(t.getRepaidAt());
        vo.setRepaidBizDate(t.getRepaidBizDate() == null ? null : t.getRepaidBizDate().toString());
        vo.setChannelRepay(t.getRepaidChannelTxnNo() != null && !t.getRepaidChannelTxnNo().isBlank());
        vo.setLegacyRepay(isLegacyRepay(t));
        vo.setAuditedByName(t.getAuditedBy() == null ? null : (t.getAuditedBy() == 0L ? "历史自动审核" : userName.apply(t.getAuditedBy())));
        vo.setAuditedAt(t.getAuditedAt());
        vo.setUnauditedByName(t.getUnauditedBy() == null ? null : userName.apply(t.getUnauditedBy()));
        vo.setUnauditedAt(t.getUnauditedAt());
        vo.setUnauditReason(t.getUnauditReason());
        vo.setRepayRevokedByName(t.getRepayRevokedBy() == null ? null : userName.apply(t.getRepayRevokedBy()));
        vo.setRepayRevokedAt(t.getRepayRevokedAt());
        vo.setRepayRevokeReason(t.getRepayRevokeReason());
        vo.setRepayRevokeProcessing(Integer.valueOf(BarCreditTabDO.REVOKE_PROCESSING).equals(t.getRepayRevokeStatus()));
        return vo;
    }

    // ========== DTOs ==========

    @Data
    public static class CreditStatusQuery {
        private String fromDate;
        private String toDate;
        private String signer;
        private Long creditStaffId;
        private String tableNo;
        private String payMethodKey;
        private String statusFilter;
    }

    @Data
    public static class CreditStatusResp {
        private Summary summary;
        private List<CreditCardVO> list;
        private Boolean truncated;
        private Integer totalMatched;
        private Boolean amountMasked;
        private List<SignerOption> signers;
        private List<String> tables;
        private List<MethodOption> repayMethods;
        private Boolean canRepay;
        private Boolean canAudit;
        private Boolean canUnaudit;
        private Boolean canRevokeRepay;
        private Boolean fakePay;
        private String today;
    }

    @Data
    public static class Summary {
        private int totalCount;
        private long totalAmount;
        private int unpaidCount;
        private long unpaidAmount;
        private int pendingAuditCount;
        private long pendingAuditAmount;
        private int auditedCount;
        private long auditedAmount;
        private int repaidCount;
        private long repaidAmount;
        private List<MethodStat> byMethod = new ArrayList<>();
    }

    @Data
    public static class MethodStat {
        private String key;
        private String label;
        private Integer method;
        private Long payMethodId;
        private int count;
        private long amount;

        public MethodStat(String key, String label, Integer method, Long payMethodId, int count, long amount) {
            this.key = key;
            this.label = label;
            this.method = method;
            this.payMethodId = payMethodId;
            this.count = count;
            this.amount = amount;
        }
    }

    @Data
    public static class SignerOption {
        private String signer;
        private Long creditStaffId;
        private int count;

        public SignerOption(String signer, Long creditStaffId, int count) {
            this.signer = signer;
            this.creditStaffId = creditStaffId;
            this.count = count;
        }
    }

    @Data
    public static class MethodOption {
        private String key;
        private String label;
        private Integer method;
        private Long payMethodId;

        public MethodOption(String key, String label, Integer method, Long payMethodId) {
            this.key = key;
            this.label = label;
            this.method = method;
            this.payMethodId = payMethodId;
        }
    }

    @Data
    public static class CreditCardVO {
        private Long id;
        private Long orderId;
        private String tableNo;
        private String signer;
        private Long creditStaffId;
        private String creditStaffName;
        private Integer amount;
        private String note;
        private Integer status;
        private Boolean settled;
        private Integer auditStatus;
        private String stageCode;
        private String stageLabel;
        private String bizDate;
        private String signedByName;
        private LocalDateTime signedAt;
        private Integer repaidAmount;
        private Integer repaidMethod;
        private Long repaidPayMethodId;
        private String repaidPayMethodName;
        private String repaidByName;
        private LocalDateTime repaidAt;
        private String repaidBizDate;
        private Boolean channelRepay;
        private Boolean legacyRepay;
        private String auditedByName;
        private LocalDateTime auditedAt;
        private String unauditedByName;
        private LocalDateTime unauditedAt;
        private String unauditReason;
        private String repayRevokedByName;
        private LocalDateTime repayRevokedAt;
        private String repayRevokeReason;
        private Boolean repayRevokeProcessing;
    }

    @Data
    public static class CreditDetailResp {
        private CreditCardVO tab;
        private OrderDetailSnap order;
        private List<RepayLogVO> logs = new ArrayList<>();
        private Boolean amountMasked;
        private Boolean canRepay;
        private Boolean canAudit;
        private Boolean canUnaudit;
        private Boolean canRevokeRepay;
        private Boolean fakePay;
    }

    @Data
    public static class OrderDetailSnap {
        private Long orderId;
        private String tableNo;
        private Integer guests;
        private Integer status;
        private LocalDateTime openedAt;
        private LocalDateTime closedAt;
        private String openedByName;
        private String staffName;
        private String note;
        private Integer totalAmount;
        private Integer discountAmount;
        private Integer payAmount;
        private Integer paidAmount;
        private Integer creditAmount;
        private List<OrderItemSnap> items = new ArrayList<>();
        private List<OrderPaySnap> payments = new ArrayList<>();
    }

    @Data
    public static class OrderItemSnap {
        private Long id;
        private String productName;
        private String specText;
        private String unitName;
        private Integer quantity;
        private Integer voidQuantity;
        private Integer giftQuantity;
        private Integer unitPrice;
        private Integer lineAmount;
        private String orderedByName;
    }

    @Data
    public static class OrderPaySnap {
        private Integer method;
        private String label;
        private Integer amount;
        private LocalDateTime paidAt;
    }

    @Data
    public static class RepayLogVO {
        private Long id;
        private Integer action;
        private String actionLabel;
        private Integer amount;
        private Integer method;
        private String payMethodName;
        private String channelTxnNo;
        private String refundChannelTxnNo;
        private String bizDate;
        private String operatorName;
        private LocalDateTime operatedAt;
        private String reason;
    }
}
