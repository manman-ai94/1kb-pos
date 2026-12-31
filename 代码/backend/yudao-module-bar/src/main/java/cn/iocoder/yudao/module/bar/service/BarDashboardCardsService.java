package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 0.9.0 #3/#11 老板看板扩展统计卡片（严格跟随顶部时间段，全部分单位计算）：
 * 1. 桌台排行（按桌台整体消费额降序）
 * 2. 酒水销售排行（支持按分类筛选）
 * 3. 出品状况（单品名称 + 出品数量 = 销售数量 + 赠送数量，忽略退品）
 * 4. 营销赠送金额（按营销人员汇总，支持点击下钻查看赠送商品明细）
 * 5. 服务员点单业绩排行（按 ordered_by 统计点单消费额，独立于营销归属业绩）
 */
@Service
public class BarDashboardCardsService {

    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarModuleService moduleService;
    @Resource
    private ApplicationContext applicationContext;
    @Resource
    private BarWaiterPerfService waiterPerfService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper skuMapper;

    /** 0.9.5 #14 每张桌最多带几张单的明细（单店单日单桌远到不了这么多轮） */
    static final int TABLE_ORDERS_MAX = 30;
    private static final int CHUNK_SIZE = 500;

    public DashboardCardsVO load(BarBizDayService.DateRange range) {
        DashboardCardsVO vo = new DashboardCardsVO();
        vo.setFrom(range.from().toString());
        vo.setTo(range.to().toString());
        vo.setVisibleCards(shopSettingService.dashboardCards());

        BarPermService.Perms curPerms = permService.current();
        boolean allowTable = allowModule(curPerms, "rpt_table");
        boolean allowSales = allowModule(curPerms, "rpt_goods", "rpt_sales");
        boolean allowOutput = allowModule(curPerms, "rpt_goods", "rpt_output");
        boolean allowGift = allowModule(curPerms, "rpt_gift");
        boolean allowStaff = allowModule(curPerms, "rpt_staff");
        Set<Long> allowedCatIds = BarPermService.allowedCategoryIds(curPerms);

        List<BarCategoryDO> cats = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .orderByAsc(BarCategoryDO::getSort).orderByAsc(BarCategoryDO::getId));
        Map<Long, String> catNames = new HashMap<>();
        List<CategoryRow> catRows = new ArrayList<>();
        for (BarCategoryDO c : cats) {
            if (allowedCatIds != null && !allowedCatIds.contains(c.getId())) {
                continue;
            }
            catNames.put(c.getId(), c.getName());
            CategoryRow cr = new CategoryRow();
            cr.setId(c.getId());
            cr.setName(c.getName());
            catRows.add(cr);
        }
        vo.setCategories(catRows);

        List<BarProductDO> allProds = productMapper.selectList();
        Map<Long, BarProductDO> prodById = allProds.stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO> allSkus = skuMapper.selectList();
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO> skuById = allSkus.stream()
                .filter(s -> s != null && s.getId() != null)
                .collect(Collectors.toMap(cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO::getId, s -> s, (a, b) -> a));
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO> mainSkuByProd =
                BarReportService.loadMainSkuByProduct(allSkus);

        // 1) 查该营业日区间内的全部下单批次
        List<BarOrderBatchDO> batches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .between(BarOrderBatchDO::getBizDate, range.from(), range.to()));

        Set<Long> orderIds = batches.stream().map(BarOrderBatchDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BarOrderDO> orders = new HashMap<>();
        for (List<Long> chunk : chunks(orderIds)) {
            orderMapper.selectBatchIds(chunk).forEach(o -> {
                if (o != null && o.getId() != null) {
                    orders.putIfAbsent(o.getId(), o);
                }
            });
        }
        Map<Long, BarOrderBatchDO> batchById = batches.stream()
                .collect(Collectors.toMap(BarOrderBatchDO::getId, b -> b, (a, b) -> a));

        List<Long> validBatchIds = batches.stream()
                .filter(b -> {
                    if (Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                        return false;
                    }
                    BarOrderDO o = orders.get(b.getOrderId());
                    return o != null && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus());
                })
                .map(BarOrderBatchDO::getId)
                .toList();

        List<BarOrderItemDO> items = new ArrayList<>();
        for (List<Long> chunk : chunks(validBatchIds)) {
            items.addAll(itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .in(BarOrderItemDO::getBatchId, chunk)));
        }

        Map<Long, String> nameCache = new HashMap<>();

        // 统计容器
        Map<String, TableAcc> tableAccMap = new LinkedHashMap<>();
        // 0.9.5 #14 每张桌这一段里落过的单（没取消的），和每张单在这一段里的明细行
        Map<String, Set<Long>> ordersByTable = new HashMap<>();
        Map<Long, List<BarOrderItemDO>> itemsByOrder = new HashMap<>();
        Map<Long, ProductAcc> prodSalesMap = new LinkedHashMap<>();
        Map<Long, OutputAcc> outputMap = new LinkedHashMap<>();

        for (BarOrderItemDO it : items) {
            BarOrderDO o = orders.get(it.getOrderId());
            if (o == null || Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())) {
                continue;
            }
            int kind = BarOrderItemDO.kindOf(it.getKind());
            ordersByTable.computeIfAbsent(tableNoOf(o), k -> new LinkedHashSet<>()).add(o.getId());
            itemsByOrder.computeIfAbsent(o.getId(), k -> new ArrayList<>()).add(it);
            int qty = nz(it.getQuantity());
            int voidQty = nz(it.getVoidQuantity());
            int giftQty = nz(it.getGiftQuantity());
            int activeQty = Math.max(0, qty - voidQty);
            int soldQty = Math.max(0, activeQty - giftQty);
            int amt = Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));

            // (A) 桌台排行：按桌台整体消费额（kind 0 单点 + kind 1 团购套餐，不含 kind 2 子杯防重复）
            if ((kind == BarOrderItemDO.KIND_NORMAL || kind == BarOrderItemDO.KIND_SET) && amt > 0) {
                String tno = tableNoOf(o);
                TableAcc ta = tableAccMap.computeIfAbsent(tno, TableAcc::new);
                ta.totalAmount += amt;
                if (ta.orderIds.add(o.getId())) {
                    ta.guests += nz(o.getGuests());
                }
            }

            // (B) 酒水销售排行：单点商品，按净售份数与销售额汇总，带分类供按类筛选（套用员工分类范围权限）
            if (kind == BarOrderItemDO.KIND_NORMAL && (soldQty > 0 || amt > 0)) {
                Long pid = it.getProductId() != null ? it.getProductId() : -Math.abs((long) Objects.hashCode(it.getProductName()));
                BarProductDO p = it.getProductId() != null ? prodById.get(it.getProductId()) : null;
                Long cid = p != null ? p.getCategoryId() : 0L;
                if (allowedCatIds == null || (cid != null && cid > 0 && allowedCatIds.contains(cid))) {
                    String cname = cid != null && catNames.containsKey(cid) ? catNames.get(cid) : "其他";
                    ProductAcc pa = prodSalesMap.computeIfAbsent(pid, k -> new ProductAcc(pid, it.getProductName(), cid == null ? 0L : cid, cname));
                    pa.soldQty += soldQty;
                    pa.soldAmount += amt;
                }
            }

            // (C) 出品状况（#11c）：单品名称 + 出品数量（销售数量 + 赠送数量，退品不计入；含普通单点与套餐子杯，不含团购/店内套餐父壳行；套用员工分类范围权限）
            if (BarOrderItemDO.countsForOps(it) && activeQty > 0) {
                Long pid = it.getProductId() != null ? it.getProductId() : -Math.abs((long) Objects.hashCode(it.getProductName()));
                BarProductDO p = it.getProductId() != null ? prodById.get(it.getProductId()) : null;
                Long cid = p != null ? p.getCategoryId() : 0L;
                if (allowedCatIds == null || (cid != null && cid > 0 && allowedCatIds.contains(cid))) {
                    String cname = cid != null && catNames.containsKey(cid) ? catNames.get(cid) : "其他";
                    String mainUnit = BarReportService.resolveMainUnit(p, it.getProductId() != null ? mainSkuByProd.get(it.getProductId()) : null);
                    // 1.5.3 #8（Helium P1-3 + Carbon P1-1）：出品状况已切主单位，数量严格乘以 unitRatio 与商品状况报表同口径
                    int ratio = it.getUnitRatio() != null && it.getUnitRatio() >= 1 ? it.getUnitRatio()
                            : (it.getSkuId() != null && skuById.containsKey(it.getSkuId()) && skuById.get(it.getSkuId()).getUnitRatio() != null
                            ? Math.max(1, skuById.get(it.getSkuId()).getUnitRatio()) : 1);
                    OutputAcc oa = outputMap.computeIfAbsent(pid, k -> new OutputAcc(pid, it.getProductName(), cid == null ? 0L : cid, cname, mainUnit));
                    oa.soldQty += Math.multiplyExact(soldQty, ratio);
                    oa.giftQty += Math.multiplyExact(Math.min(giftQty, activeQty), ratio);
                    oa.outputQty += Math.multiplyExact(activeQty, ratio);
                }
            }
        }

        // 2) 营销赠送金额情况（#11 & 1.3.0 Slice 5B #8b：共用 BarAdjustService.isManualGift 严格排除系统商品券与预设优惠，并套用部门权限与 workbenchModules 白名单）
        Set<Long> allowedWaiters = deptService.allowedDeptUserIds(curPerms);
        Map<Long, StaffGiftAcc> giftMap = new LinkedHashMap<>();
        if (allowGift) {
            List<BarOrderAdjustDO> adjusts = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                    .between(BarOrderAdjustDO::getBizDate, range.from(), range.to())
                    .orderByDesc(BarOrderAdjustDO::getOperatedAt)
                    .orderByDesc(BarOrderAdjustDO::getId));

            List<BarOrderAdjustDO> manualGifts = adjusts.stream().filter(BarAdjustService::isManualGift).toList();
            Set<Long> manualGiftIds = manualGifts.stream().map(BarOrderAdjustDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, Integer> voidedGiftQtyByRef = new HashMap<>();
            Map<Long, Integer> voidedGiftAmtByRef = new HashMap<>();
            for (List<Long> chunk : chunks(manualGiftIds)) {
                List<BarOrderAdjustDO> giftVoids = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                        .eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_VOID)
                        .eq(BarOrderAdjustDO::getFromGift, true)
                        .in(BarOrderAdjustDO::getRefId, chunk));
                for (BarOrderAdjustDO a : giftVoids) {
                    if (a.getRefId() != null) {
                        voidedGiftQtyByRef.merge(a.getRefId(), nz(a.getQuantity()), Integer::sum);
                        voidedGiftAmtByRef.merge(a.getRefId(), nz(a.getAmount()), Integer::sum);
                    }
                }
            }
            Set<Long> adjOrderIds = manualGifts.stream().map(BarOrderAdjustDO::getOrderId).filter(Objects::nonNull)
                    .filter(id -> !orders.containsKey(id)).collect(Collectors.toSet());
            Map<Long, BarOrderDO> allAdjOrders = new HashMap<>(orders);
            for (List<Long> chunk : chunks(adjOrderIds)) {
                orderMapper.selectBatchIds(chunk).forEach(o -> {
                    if (o != null && o.getId() != null) {
                        allAdjOrders.putIfAbsent(o.getId(), o);
                    }
                });
            }

            for (BarOrderAdjustDO a : manualGifts) {
                Long sid = a.getOperatedBy() != null ? a.getOperatedBy() : 0L;
                if (allowedWaiters != null && !allowedWaiters.contains(sid)) {
                    continue;
                }
                int netQty = nz(a.getQuantity()) - voidedGiftQtyByRef.getOrDefault(a.getId(), 0);
                int netAmt = nz(a.getAmount()) - voidedGiftAmtByRef.getOrDefault(a.getId(), 0);
                if (netQty <= 0 || netAmt <= 0) {
                    continue;
                }
                StaffGiftAcc ga = giftMap.computeIfAbsent(sid, k -> new StaffGiftAcc(k, k == 0L ? "系统" : userName(k, nameCache)));
                ga.totalAmount += netAmt;
                ga.totalQty += netQty;
                StaffGiftDetail det = new StaffGiftDetail();
                BarOrderDO o = allAdjOrders.get(a.getOrderId());
                det.setTableNo(o != null ? o.getTableNo() : "");
                det.setProductName(a.getProductName());
                det.setQuantity(netQty);
                det.setAmount(netAmt);
                det.setReason(a.getReason());
                det.setOperatedAt(a.getOperatedAt());
                ga.items.add(det);
            }
        }

        // 3) 排序输出
        // 0.9.5 #14 全店区域（按 sort、id），桌台排行每一行带区域和这一段落在这张桌上的单
        List<BarAreaDO> areaList = areaMapper.selectList(new LambdaQueryWrapperX<BarAreaDO>()
                .orderByAsc(BarAreaDO::getSort).orderByAsc(BarAreaDO::getId));
        Map<Long, String> areaNames = new HashMap<>();
        List<AreaRow> areaRows = new ArrayList<>();
        for (BarAreaDO a : areaList) {
            areaNames.put(a.getId(), a.getName());
            AreaRow ar = new AreaRow();
            ar.setId(a.getId());
            ar.setName(a.getName());
            areaRows.add(ar);
        }
        vo.setAreas(areaRows);
        // 桌号 → 区域：停用的桌、临时复台桌也认；「A1-复1」去掉「-复数字」按主桌 A1 的区域
        Map<String, Long> areaByNo = new HashMap<>();
        tableMapper.selectList().forEach(t -> {
            if (t.getNo() != null && t.getAreaId() != null && !Boolean.TRUE.equals(t.getTempReopen())) {
                areaByNo.putIfAbsent(t.getNo().trim(), t.getAreaId());
            }
        });
        tableMapper.selectList().forEach(t -> {
            if (t.getNo() != null && t.getAreaId() != null) {
                areaByNo.putIfAbsent(t.getNo().trim(), t.getAreaId());
            }
        });
        List<TableAcc> ranked = tableAccMap.values().stream()
                .sorted(Comparator.comparingInt((TableAcc a) -> a.totalAmount).reversed().thenComparing(a -> a.tableNo))
                .limit(30).toList();
        Set<Long> shownOrderIds = new HashSet<>();
        Map<String, List<BarOrderDO>> shownOrders = new HashMap<>();
        for (TableAcc a : ranked) {
            List<BarOrderDO> list = ordersByTable.getOrDefault(a.tableNo, Set.of()).stream().map(orders::get).filter(Objects::nonNull)
                    .sorted(Comparator.comparing((BarOrderDO o) -> o.getOpenedAt() == null ? LocalDateTime.MIN : o.getOpenedAt())
                            .thenComparing(BarOrderDO::getId).reversed())
                    .limit(TABLE_ORDERS_MAX).toList();
            shownOrders.put(a.tableNo, list);
            list.forEach(o -> shownOrderIds.add(o.getId()));
        }
        Map<Long, List<String>> methodNamesByOrder = new HashMap<>();
        if (allowTable && !shownOrderIds.isEmpty()) {
            for (List<Long> chunk : chunks(shownOrderIds)) {
                paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                                .in(BarPaymentDO::getOrderId, chunk)
                                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                                .orderByAsc(BarPaymentDO::getId))
                        .forEach(p -> {
                            List<String> ms = methodNamesByOrder.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>());
                            String lbl = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
                            if (!lbl.isEmpty() && !ms.contains(lbl)) {
                                ms.add(lbl);
                            }
                        });
            }
        }
        vo.setTableRank(!allowTable ? List.of() : ranked.stream()
                .map(a -> {
                    TableRankRow r = new TableRankRow();
                    r.setTableNo(a.tableNo);
                    r.setTotalAmount(a.totalAmount);
                    r.setOrderCount(a.orderIds.size());
                    r.setGuests(a.guests);
                    Long areaId = areaByNo.get(a.tableNo.replaceFirst("-复\\d+$", ""));
                    boolean known = areaId != null && areaNames.containsKey(areaId);
                    r.setAreaId(known ? areaId : 0L);
                    r.setAreaName(known ? areaNames.get(areaId) : "其他");
                    r.setOrders(shownOrders.getOrDefault(a.tableNo, List.of()).stream()
                            .map(o -> tableOrderOf(o, itemsByOrder.getOrDefault(o.getId(), List.of()), methodNamesByOrder.get(o.getId()), nameCache))
                            .toList());
                    return r;
                }).toList());

        vo.setProductSalesRank(!allowSales ? List.of() : prodSalesMap.values().stream()
                .sorted(Comparator.comparingInt((ProductAcc a) -> a.soldAmount)
                        .thenComparingInt((ProductAcc a) -> a.soldQty)
                        .reversed())
                .limit(100)
                .map(a -> {
                    ProductSalesRow r = new ProductSalesRow();
                    r.setProductId(a.productId);
                    r.setName(a.name);
                    r.setCategoryId(a.categoryId);
                    r.setCategoryName(a.categoryName);
                    r.setSoldQty(a.soldQty);
                    r.setSoldAmount(a.soldAmount);
                    return r;
                }).toList());

        vo.setOutputStatus(!allowOutput ? List.of() : outputMap.values().stream()
                .sorted(Comparator.comparingInt((OutputAcc a) -> a.outputQty).reversed()
                        .thenComparing(a -> a.name == null ? "" : a.name))
                .limit(100)
                .map(a -> {
                    OutputRow r = new OutputRow();
                    r.setProductId(a.productId);
                    r.setName(a.name);
                    r.setCategoryId(a.categoryId);
                    r.setCategoryName(a.categoryName);
                    r.setUnitName(a.unitName);
                    r.setSoldQty(a.soldQty);
                    r.setGiftQty(a.giftQty);
                    r.setOutputQty(a.outputQty);
                    return r;
                }).toList());

        vo.setStaffGifts(!allowGift ? List.of() : giftMap.values().stream()
                .sorted(Comparator.comparingLong((StaffGiftAcc a) -> a.totalAmount).reversed())
                .map(a -> {
                    StaffGiftRow r = new StaffGiftRow();
                    r.setStaffId(a.staffId);
                    r.setStaffName(a.staffName);
                    r.setTotalAmount((int) Math.min(Integer.MAX_VALUE, a.totalAmount));
                    r.setTotalQty(a.totalQty);
                    r.setItems(a.items);
                    return r;
                }).toList());

        // 1.3.0 Slice 4（K3）& Slice 5B：受 workbenchModules 白名单裁剪，未授权 rpt_staff 直接跳过核算防旁路泄露
        if (allowStaff) {
            BarWaiterPerfService.Summary waiterSummary = waiterPerfService.summarize(range);
            boolean showWaiterComm = curPerms.isCanSeeBooks() && moduleService.isOn(BarModules.PERF);
            vo.setWaiterOrderRank(waiterSummary.getList().stream()
                    .filter(a -> allowedWaiters == null || (a.getStaffId() != null && allowedWaiters.contains(a.getStaffId())))
                    .sorted(Comparator.comparingLong(BarWaiterPerfService.Row::getAmount).reversed()
                            .thenComparing(BarWaiterPerfService.Row::getStaffId))
                    .limit(30)
                    .map(a -> {
                        WaiterRankRow r = new WaiterRankRow();
                        r.setStaffId(a.getStaffId());
                        r.setStaffName(a.getStaffName());
                        r.setOwner(a.getOwner());
                        r.setAmount(a.getAmount());
                        r.setItemCount(a.getItemCount());
                        r.setOrderCount(a.getOrderCount());
                        r.setCommissionableAmount(a.getCommissionableAmount());
                        r.setNonCommissionableAmount(a.getNonCommissionableAmount());
                        if (showWaiterComm) {
                            r.setMatchedTierRateBp(a.getMatchedTierRateBp());
                            r.setTierCommission(a.getTierCommission());
                            r.setFixedCommission(a.getFixedCommission() == null ? 0L : a.getFixedCommission());
                            r.setTotalCommission(a.getTotalCommission());
                        }
                        return r;
                    }).toList());
        } else {
            vo.setWaiterOrderRank(List.of());
        }

        // 6) 充值支付方式明细（复用 BarMemberHook.topupPerfOf，全部分单位计算）
        fillTopupBreakdown(vo, range, nameCache);

        return vo;
    }

    private void fillTopupBreakdown(DashboardCardsVO vo, BarBizDayService.DateRange range, Map<Long, String> nameCache) {
        Map<String, TopupMethodAcc> methodAgg = new LinkedHashMap<>();
        methodAgg.put("m:" + BarPaymentDO.METHOD_WECHAT, new TopupMethodAcc(BarPaymentDO.METHOD_WECHAT, null, "微信支付"));
        methodAgg.put("m:" + BarPaymentDO.METHOD_ALIPAY, new TopupMethodAcc(BarPaymentDO.METHOD_ALIPAY, null, "支付宝"));
        methodAgg.put("m:" + BarPaymentDO.METHOD_CASH, new TopupMethodAcc(BarPaymentDO.METHOD_CASH, null, "现金"));
        List<TopupLogRow> logs = new ArrayList<>();
        if (moduleService.isOn(BarModules.MEMBER)) {
            List<BarMemberHook.TopupPerf> all = new ArrayList<>();
            applicationContext.getBeansOfType(BarMemberHook.class).values().forEach(h -> all.addAll(h.topupPerfOf(range)));
            for (BarMemberHook.TopupPerf t : all) {
                int m = t.payMethod() == null ? 0 : t.payMethod();
                String label = BarPayMethodService.displayName(t.payMethodName(), m, null);
                String key = (m == BarPaymentDO.METHOD_WECHAT || m == BarPaymentDO.METHOD_ALIPAY || m == BarPaymentDO.METHOD_CASH)
                        ? ("m:" + m)
                        : (t.payMethodId() != null ? "id:" + t.payMethodId() : "name:" + label);
                TopupMethodAcc acc = methodAgg.computeIfAbsent(key, k -> new TopupMethodAcc(m, t.payMethodId(), label));
                acc.amount += t.principal();
                acc.count += t.sign();
            }
            all.sort(Comparator.comparing(BarMemberHook.TopupPerf::at, Comparator.nullsLast(Comparator.reverseOrder())));
            int limit = Math.min(all.size(), 50);
            for (int i = 0; i < limit; i++) {
                BarMemberHook.TopupPerf t = all.get(i);
                TopupLogRow lr = new TopupLogRow();
                lr.setTxnId(t.txnId());
                lr.setPayMethod(t.payMethod());
                lr.setPayLabel(BarPayMethodService.displayName(t.payMethodName(), t.payMethod(), null));
                lr.setAmount(t.principal());
                lr.setUndo(t.undo());
                lr.setUndone(t.undone());
                lr.setTableNo(t.tableNo() == null ? "" : t.tableNo());
                lr.setCardName(t.cardName() == null ? "" : t.cardName());
                lr.setPhoneTail(t.phoneTail() == null ? "" : t.phoneTail());
                lr.setStaffName(userName(t.staffId(), nameCache));
                lr.setAt(t.at());
                logs.add(lr);
            }
        }
        List<TopupMethodRow> methodRows = new ArrayList<>();
        for (TopupMethodAcc acc : methodAgg.values()) {
            TopupMethodRow mr = new TopupMethodRow();
            mr.setMethod(acc.method);
            mr.setLabel(acc.label);
            // Opus 5.5 P1-5：保留真实净额（跨日撤单可为负），确保各支付方式合计与工作台/提成表 topupPerfOf 100% 恒等
            mr.setAmount(acc.amount);
            mr.setCount(Math.max(0, acc.count));
            methodRows.add(mr);
        }
        vo.setTopupMethods(methodRows);
        vo.setTopupLogs(logs);
    }

    private static final class TopupMethodAcc {
        final int method;
        final Long payMethodId;
        final String label;
        int amount;
        int count;

        TopupMethodAcc(int method, Long payMethodId, String label) {
            this.method = method;
            this.payMethodId = payMethodId;
            this.label = label;
        }
    }

    private String userName(Long uid, Map<Long, String> cache) {
        if (uid == null) return "";
        return cache.computeIfAbsent(uid, staffNameService::getNickname);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static boolean allowModule(BarPermService.Perms p, String... ids) {
        if (p == null || p.isOwner() || p.isReadOnly()) {
            return true;
        }
        BarPermService.ExtPerms ext = p.getExtPerms();
        if (ext == null || ext.getWorkbenchModules() == null) {
            return true;
        }
        List<String> allowed = ext.getWorkbenchModules();
        for (String id : ids) {
            if (allowed.contains(id)) {
                return true;
            }
        }
        return false;
    }

    private static <T> List<List<T>> chunks(Collection<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<T> all = source instanceof List<T> l ? l : new ArrayList<>(source);
        List<List<T>> out = new ArrayList<>((all.size() + CHUNK_SIZE - 1) / CHUNK_SIZE);
        for (int i = 0; i < all.size(); i += CHUNK_SIZE) {
            out.add(all.subList(i, Math.min(all.size(), i + CHUNK_SIZE)));
        }
        return out;
    }

    private static String tableNoOf(BarOrderDO o) {
        return o.getTableNo() == null || o.getTableNo().isBlank() ? "散客" : o.getTableNo().trim();
    }

    /**
     * 0.9.5 #14 桌台排行里一张单：金额都是分。totalAmount 是这张单的消费合计（订单上的），paidAmount 是收到的减退掉的；
     * items 是这一段里这张单点的每一样（套餐里的一杯不单列），拆成要收钱的、送的、退掉的几行
     */
    private TableRankOrder tableOrderOf(BarOrderDO o, List<BarOrderItemDO> its, List<String> methodNames, Map<Long, String> nameCache) {
        TableRankOrder t = new TableRankOrder();
        t.setOrderId(o.getId());
        t.setOrderNo(String.format("%05d", o.getId() % 100000));
        t.setOpenedAt(o.getOpenedAt());
        t.setClosedAt(o.getClosedAt());
        boolean paid = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus());
        t.setStatus(paid ? 1 : 0);
        t.setStaffName(o.getStaffId() == null ? "自来客" : userName(o.getStaffId(), nameCache));
        t.setTotalAmount(nz(o.getTotalAmount()));
        t.setPaidAmount(nz(o.getPaidAmount()) - nz(o.getRefundAmount()));
        String pay = methodNames == null ? "" : methodNames.stream().filter(x -> x != null && !x.isEmpty())
                .collect(Collectors.joining("·"));
        t.setPayText(!paid ? "未结" : nz(o.getCreditAmount()) > 0 ? (pay.isEmpty() ? "签单" : pay + "·签单") : pay);
        List<TableRankOrderItem> rows = new ArrayList<>();
        its.stream().sorted(Comparator.comparing(BarOrderItemDO::getId)).forEach(it -> {
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                return;
            }
            int voidQty = nz(it.getVoidQuantity());
            int active = Math.max(0, nz(it.getQuantity()) - voidQty);
            int gift = Math.min(nz(it.getGiftQuantity()), active);
            int charged = active - gift;
            if (charged > 0) {
                rows.add(itemRow(it.getProductName(), charged, Math.max(0, nz(it.getAmount()) - nz(it.getPromoOff()) - nz(it.getMemberPriceOff())), false, false));
            }
            if (gift > 0) {
                rows.add(itemRow(it.getProductName(), gift, 0, true, false));
            }
            if (voidQty > 0) {
                rows.add(itemRow(it.getProductName(), voidQty, Math.multiplyExact(nz(it.getUnitPrice()), voidQty), false, true));
            }
        });
        t.setItems(rows);
        return t;
    }

    private static TableRankOrderItem itemRow(String name, int qty, int amount, boolean gifted, boolean voided) {
        TableRankOrderItem r = new TableRankOrderItem();
        r.setName(name == null ? "" : name);
        r.setQuantity(qty);
        r.setAmount(amount);
        r.setGifted(gifted);
        r.setVoided(voided);
        return r;
    }

    private static String methodLabel(Integer m) {
        if (m == null) {
            return "";
        }
        return switch (m) {
            case BarPaymentDO.METHOD_WECHAT -> "微信";
            case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
            case BarPaymentDO.METHOD_CASH -> "现金";
            case BarPaymentDO.METHOD_GROUPON -> "团购券";
            case BarPaymentDO.METHOD_MEMBER -> "会员卡";
            default -> "";
        };
    }

    private static class TableAcc {
        final String tableNo;
        int totalAmount;
        int guests;
        final Set<Long> orderIds = new HashSet<>();
        TableAcc(String tableNo) { this.tableNo = tableNo; }
    }

    private static class ProductAcc {
        final Long productId;
        final String name;
        final Long categoryId;
        final String categoryName;
        int soldQty;
        int soldAmount;
        ProductAcc(Long productId, String name, Long categoryId, String categoryName) {
            this.productId = productId; this.name = name; this.categoryId = categoryId; this.categoryName = categoryName;
        }
    }

    private static class OutputAcc {
        final Long productId;
        final String name;
        final Long categoryId;
        final String categoryName;
        final String unitName;
        int soldQty;
        int giftQty;
        int outputQty;
        OutputAcc(Long productId, String name, Long categoryId, String categoryName, String unitName) {
            this.productId = productId; this.name = name; this.categoryId = categoryId; this.categoryName = categoryName; this.unitName = unitName;
        }
    }

    private static class StaffGiftAcc {
        final Long staffId;
        final String staffName;
        long totalAmount;
        int totalQty;
        final List<StaffGiftDetail> items = new ArrayList<>();
        StaffGiftAcc(Long staffId, String staffName) { this.staffId = staffId; this.staffName = staffName; }
    }

    @Data
    public static class DashboardCardsVO {
        private String from;
        private String to;
        private List<String> visibleCards;
        private List<CategoryRow> categories = List.of();
        /** 0.9.5 #14 全店区域，按 sort、id 升序 */
        private List<AreaRow> areas = List.of();
        private List<TableRankRow> tableRank = List.of();
        private List<ProductSalesRow> productSalesRank = List.of();
        private List<OutputRow> outputStatus = List.of();
        private List<StaffGiftRow> staffGifts = List.of();
        private List<WaiterRankRow> waiterOrderRank = List.of();
        private List<TopupMethodRow> topupMethods = List.of();
        private List<TopupLogRow> topupLogs = List.of();
    }

    @Data
    public static class CategoryRow {
        private Long id;
        private String name;
    }

    @Data
    public static class AreaRow {
        private Long id;
        private String name;
    }

    @Data
    public static class TableRankRow {
        private String tableNo;
        private Integer totalAmount;
        private Integer orderCount;
        private Integer guests;
        /** 0.9.5 #14 区域：没有区域、散客是 0 和"其他"；「A1-复1」按主桌 A1 的区域 */
        private Long areaId;
        private String areaName;
        /** 0.9.5 #14 这一段落在这张桌上的单（没取消的），开台晚的在前，最多 TABLE_ORDERS_MAX 张 */
        private List<TableRankOrder> orders = List.of();
    }

    @Data
    public static class TableRankOrder {
        private Long orderId;
        private String orderNo;
        private LocalDateTime openedAt;
        private LocalDateTime closedAt;
        /** 0 在座没结，1 已结清 */
        private Integer status;
        private String staffName;
        /** 分 */
        private Integer totalAmount;
        private Integer paidAmount;
        /** 收款方式："微信·现金"这种；没结是"未结" */
        private String payText;
        private List<TableRankOrderItem> items = List.of();
    }

    @Data
    public static class TableRankOrderItem {
        private String name;
        private Integer quantity;
        /** 分：要收钱的那行是折后金额，送的是 0，退掉的是原价 */
        private Integer amount;
        private Boolean gifted;
        private Boolean voided;
    }

    @Data
    public static class ProductSalesRow {
        private Long productId;
        private String name;
        private Long categoryId;
        private String categoryName;
        /** 1.5.3 #8 商品主单位（优先默认基础规格单位，兜底「份」） */
        private String unitName;
        private Integer soldQty;
        private Integer soldAmount;
    }

    @Data
    public static class OutputRow {
        private Long productId;
        private String name;
        private Long categoryId;
        private String categoryName;
        /** 1.5.3 #8 商品主单位（优先默认基础规格单位，兜底「份」） */
        private String unitName;
        private Integer soldQty;
        private Integer giftQty;
        private Integer outputQty;
    }

    @Data
    public static class StaffGiftRow {
        private Long staffId;
        private String staffName;
        private Integer totalAmount;
        private Integer totalQty;
        private List<StaffGiftDetail> items = List.of();
    }

    @Data
    public static class StaffGiftDetail {
        private String tableNo;
        private String productName;
        private Integer quantity;
        private Integer amount;
        private String reason;
        private LocalDateTime operatedAt;
    }

    @Data
    public static class WaiterRankRow {
        private Long staffId;
        private String staffName;
        private Boolean owner;
        /** 点单总额（分）= 计提金额 + 不计提金额 */
        private Long amount;
        private Integer itemCount;
        private Integer orderCount;
        /** 0.9.3 #11 计提商品金额（分） */
        private Long commissionableAmount;
        /** 0.9.3 #11 不计提商品金额（分） */
        private Long nonCommissionableAmount;
        /** 1.3.0 Slice 4 命中阶梯提成比例（万分之几；无看账权或未开通业绩模块为 null） */
        private Integer matchedTierRateBp;
        /** 1.3.0 Slice 4 阶梯业绩提成（分；无看账权或未开通业绩模块为 null） */
        private Long tierCommission;
        /** 0.9.3 #11 单品固定提成（分）：提成规则里按份设的酒款、团购套餐，每份 × 净售份数；送的、退的不算，店主是 0；无看账权或未开通业绩模块为 null */
        private Long fixedCommission;
        /** 1.3.0 Slice 4 总提成 = 阶梯业绩提成 + 单品固定提成（分；无看账权或未开通业绩模块为 null） */
        private Long totalCommission;
    }

    @Data
    public static class TopupMethodRow {
        private Integer method;
        private String label;
        private Integer amount;
        private Integer count;
    }

    @Data
    public static class TopupLogRow {
        private Long txnId;
        private Integer payMethod;
        private String payLabel;
        private Integer amount;
        private Boolean undo;
        private Boolean undone;
        private String tableNo;
        private String cardName;
        private String phoneTail;
        private String staffName;
        private LocalDateTime at;
    }

}
