package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.REQUEST_ID_REUSED;

/**
 * 1.1.0 Batch 3（Helium P0-3/P0-4/P1-5/P1-6/P2-15/P2-16 全量加固）：回收酒水闭环服务。
 * 锁序铁律：bar_shift(S via shiftLock) -> bar_wine_recycle(id ASC FOR UPDATE) -> bar_wine_recycle_item(id ASC FOR UPDATE) -> bar_stock_balance(product_id ASC FOR UPDATE)。
 */
@Service
public class BarWineRecycleService {

    private static final int MAX_RECYCLE_QTY = 10_000;

    @Resource
    private BarWineRecycleMapper recycleMapper;
    @Resource
    private BarWineRecycleItemMapper recycleItemMapper;
    @Resource
    private BarWineRecycleLogMapper recycleLogMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarPermService permService;
    @Resource
    private BarDeptService deptService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStockService stockService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;

    public boolean canApproveRecycle() {
        BarPermService.Perms p = permService.current();
        if (p == null) return false;
        if (p.isOwner()) return true;
        if (BarPermService.hasExplicitWbModules(p) && !BarPermService.hasWbModule(p, "wine_recycle")) {
            return false;
        }
        if (p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getApproveRecycle())) return true;
        return p.isCanAdmin();
    }

    public boolean canViewScope() {
        BarPermService.Perms p = permService.current();
        return p.isOwner() || p.isCanAdmin() || p.isCanSeeSales() || canApproveRecycle();
    }

    /** Helium P1-5 & 1.6.0 #15：供普通员工回收选酒的轻量商品列表（带分类供左分类右商品选择，严禁暴露进货成本均价与全店库存估值） */
    public List<RecycleProductOpt> listRecyclableProducts() {
        List<BarCategoryDO> cats = categoryMapper.selectList(new LambdaQueryWrapperX<BarCategoryDO>()
                .orderByAsc(BarCategoryDO::getSort)
                .orderByAsc(BarCategoryDO::getId));
        Map<Long, BarCategoryDO> catMap = new HashMap<>(cats.size());
        Map<Long, Integer> catRank = new HashMap<>(cats.size());
        for (int i = 0; i < cats.size(); i++) {
            BarCategoryDO c = cats.get(i);
            if (c != null && c.getId() != null) {
                catMap.put(c.getId(), c);
                // 按数据库已排序列表位次固化 categorySort，避免 sort=null 分类混排时反超显式 sort 分类
                catRank.put(c.getId(), i);
            }
        }
        List<BarProductDO> prods = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .eq(BarProductDO::getManageStock, true)
                .orderByAsc(BarProductDO::getSort)
                .orderByAsc(BarProductDO::getId));
        return prods.stream().map(p -> {
            RecycleProductOpt o = new RecycleProductOpt();
            o.setProductId(p.getId());
            o.setProductName(p.getName());
            o.setUnitName(StrUtil.blankToDefault(p.getUnitName(), "支"));
            o.setRecycleCommFen(p.getRecycleCommFen() == null ? 0 : Math.max(0, p.getRecycleCommFen()));
            Long cid = p.getCategoryId();
            BarCategoryDO cat = cid == null ? null : catMap.get(cid);
            o.setCategoryId(cat != null ? cat.getId() : null);
            o.setCategoryName(cat != null ? StrUtil.blankToDefault(cat.getName(), "未分类") : "未分类");
            o.setCategorySort(cat != null ? catRank.getOrDefault(cat.getId(), Integer.MAX_VALUE) : Integer.MAX_VALUE);
            return o;
        }).sorted(Comparator
                .comparing((RecycleProductOpt o) -> o.getCategorySort() == null ? Integer.MAX_VALUE : o.getCategorySort())
                .thenComparing(o -> o.getCategoryId() == null ? Long.MAX_VALUE : o.getCategoryId()))
                .toList();
    }

    /** 提交回收酒水（有回收审核权直接置已审；无权限置待审） */
    @Transactional(rollbackFor = Exception.class)
    public SubmitResult submit(SubmitCmd cmd) {
        if (cmd == null || cmd.items() == null || cmd.items().isEmpty()) {
            throw invalidParamException("请至少选择 1 款回收酒水");
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        String normRid = StrUtil.blankToDefault(StrUtil.trim(cmd.requestId()), null);
        if (normRid != null) {
            // Helium 二轮 P1-2：插入前改普通快照读消除 supremum 间隙锁互锁；撞键后再 FOR SHARE 当前读
            BarWineRecycleDO existed = recycleMapper.selectOne(new LambdaQueryWrapperX<BarWineRecycleDO>()
                    .eq(BarWineRecycleDO::getRequestId, normRid).last("LIMIT 1"));
            if (existed != null) {
                if (Objects.equals(existed.getTableId(), cmd.tableId()) && Objects.equals(existed.getStaffId(), meId)) {
                    return new SubmitResult(existed.getId(), existed.getStatus(), existed.getTotalCommFen());
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        String tableNo = StrUtil.trimToNull(cmd.tableNo());
        if (cmd.tableId() != null && cmd.tableId() > 0) {
            BarTableDO tb = tableMapper.selectById(cmd.tableId());
            if (tb == null) throw invalidParamException("所选桌台不存在");
            tableNo = tb.getNo();
        }
        Set<Long> pids = cmd.items().stream().map(ItemCmd::productId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BarProductDO> prodMap = pids.isEmpty() ? Map.of()
                : productMapper.selectBatchIds(pids).stream().collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));

        Map<Long, Integer> mergedQty = new LinkedHashMap<>();
        for (ItemCmd it : cmd.items()) {
            if (it.productId() == null || it.qty() == null || it.qty() <= 0 || it.qty() > MAX_RECYCLE_QTY) {
                throw invalidParamException("回收数量须在 1~" + MAX_RECYCLE_QTY + " 之间");
            }
            BarProductDO p = prodMap.get(it.productId());
            if (p == null) throw invalidParamException("商品不存在");
            if (!Boolean.TRUE.equals(p.getManageStock())) {
                throw invalidParamException("商品「" + p.getName() + "」未开启库存管理，无法回收");
            }
            int next = Math.addExact(mergedQty.getOrDefault(p.getId(), 0), it.qty());
            if (next > MAX_RECYCLE_QTY) {
                throw invalidParamException("单款回收数量不能超过 " + MAX_RECYCLE_QTY);
            }
            mergedQty.put(p.getId(), next);
        }

        String meName = StrUtil.blankToDefault(staffNameService.getNickname(meId), "员工#" + meId);
        boolean autoApprove = canApproveRecycle();
        LocalDateTime now = LocalDateTime.now();

        int totalComm = 0;
        List<BarWineRecycleItemDO> rows = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : mergedQty.entrySet()) {
            BarProductDO p = prodMap.get(e.getKey());
            int unitComm = p.getRecycleCommFen() != null && p.getRecycleCommFen() > 0 ? p.getRecycleCommFen() : 0;
            int lineComm = Math.multiplyExact(unitComm, e.getValue());
            totalComm = Math.addExact(totalComm, lineComm);
            BarWineRecycleItemDO row = new BarWineRecycleItemDO();
            row.setProductId(p.getId());
            row.setProductName(p.getName());
            row.setQty(e.getValue());
            row.setCommUnitFen(unitComm);
            row.setCommTotalFen(lineComm);
            rows.add(row);
        }

        BarWineRecycleDO rec = new BarWineRecycleDO();
        rec.setTableId(cmd.tableId());
        rec.setTableNo(tableNo);
        rec.setOrderId(cmd.orderId());
        rec.setStaffId(meId);
        rec.setStaffName(meName);
        rec.setStatus(autoApprove ? BarWineRecycleDO.STATUS_APPROVED : BarWineRecycleDO.STATUS_PENDING);
        rec.setTotalCommFen(totalComm);
        rec.setRemark(StrUtil.trimToNull(cmd.remark()));
        rec.setRequestId(normRid);
        if (autoApprove) {
            rec.setAuditedBy(meId);
            rec.setAuditedAt(now);
        }
        try {
            recycleMapper.insert(rec);
        } catch (DuplicateKeyException e) {
            if (normRid != null) {
                BarWineRecycleDO existed = recycleMapper.selectOne(new LambdaQueryWrapperX<BarWineRecycleDO>()
                        .eq(BarWineRecycleDO::getRequestId, normRid).last("LIMIT 1 FOR SHARE"));
                if (existed != null) {
                    if (Objects.equals(existed.getTableId(), cmd.tableId()) && Objects.equals(existed.getStaffId(), meId)) {
                        return new SubmitResult(existed.getId(), existed.getStatus(), existed.getTotalCommFen());
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            throw e;
        }
        for (BarWineRecycleItemDO row : rows) {
            row.setRecycleId(rec.getId());
            recycleItemMapper.insert(row);
        }
        writeLog(rec.getId(), BarWineRecycleLogDO.ACT_SUBMIT, meId, meName,
                autoApprove ? "提交并直接审核通过" : "提交回收报批（待审核）", now);
        return new SubmitResult(rec.getId(), rec.getStatus(), totalComm);
    }

    @Transactional(rollbackFor = Exception.class)
    public void approve(Long recycleId) {
        if (!canApproveRecycle()) throw exception(PERM_DENIED, "回收酒水审核");
        shiftLock.holdIfOpen();
        BarWineRecycleDO rec = lockRecycle(recycleId);
        if (!Objects.equals(rec.getStatus(), BarWineRecycleDO.STATUS_PENDING)) {
            throw invalidParamException("仅待审核回收单可以审核通过");
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        String meName = StrUtil.blankToDefault(staffNameService.getNickname(meId), "员工#" + meId);
        LocalDateTime now = LocalDateTime.now();
        recycleMapper.update(null, new LambdaUpdateWrapper<BarWineRecycleDO>()
                .eq(BarWineRecycleDO::getId, rec.getId())
                .eq(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_PENDING)
                .set(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_APPROVED)
                .set(BarWineRecycleDO::getAuditedBy, meId)
                .set(BarWineRecycleDO::getAuditedAt, now));
        writeLog(rec.getId(), BarWineRecycleLogDO.ACT_APPROVE, meId, meName, "审核通过，进入已审待入库", now);
        opLogService.record(BarStaffOpLogDO.ACT_STOCK, rec.getId(), "审核通过回收单#" + rec.getId());
    }

    /** 撤销审核（Helium P0-3：先持 shiftLock.holdIfOpen() 再按 recycle -> recycle_item 锁序，严防与日结并发幽灵入库） */
    @Transactional(rollbackFor = Exception.class)
    public void unapprove(Long recycleId) {
        if (!canApproveRecycle()) throw exception(PERM_DENIED, "回收酒水反审");
        shiftLock.holdIfOpen();
        BarWineRecycleDO rec = lockRecycle(recycleId);
        if (!Objects.equals(rec.getStatus(), BarWineRecycleDO.STATUS_APPROVED)) {
            throw invalidParamException("仅已审核回收单可撤销审核");
        }
        List<BarWineRecycleItemDO> items = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .eq(BarWineRecycleItemDO::getRecycleId, rec.getId())
                        .orderByAsc(BarWineRecycleItemDO::getId)
                        .last("FOR UPDATE"));
        boolean anyStocked = items.stream().anyMatch(it -> it.getInDocId() != null);
        if (anyStocked) {
            throw invalidParamException("该回收单已有酒水生成 HS 回收入库单，请先撤销审核对应 HS 入库单后再反审回收单");
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        String meName = StrUtil.blankToDefault(staffNameService.getNickname(meId), "员工#" + meId);
        LocalDateTime now = LocalDateTime.now();
        recycleMapper.update(null, new LambdaUpdateWrapper<BarWineRecycleDO>()
                .eq(BarWineRecycleDO::getId, rec.getId())
                .eq(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_APPROVED)
                .set(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_PENDING)
                .set(BarWineRecycleDO::getAuditedBy, null)
                .set(BarWineRecycleDO::getAuditedAt, null));
        writeLog(rec.getId(), BarWineRecycleLogDO.ACT_UNAPPROVE, meId, meName, "撤销回收审核，退回待审核", now);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long recycleId) {
        shiftLock.holdIfOpen();
        BarWineRecycleDO rec = lockRecycle(recycleId);
        if (!Objects.equals(rec.getStatus(), BarWineRecycleDO.STATUS_PENDING)) {
            throw invalidParamException("仅待审核回收单可取消，已审核请先撤销审核");
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        if (!canApproveRecycle() && !Objects.equals(rec.getStaffId(), meId)) {
            throw exception(PERM_DENIED, "取消他人回收单");
        }
        String meName = StrUtil.blankToDefault(staffNameService.getNickname(meId), "员工#" + meId);
        LocalDateTime now = LocalDateTime.now();
        recycleMapper.update(null, new LambdaUpdateWrapper<BarWineRecycleDO>()
                .eq(BarWineRecycleDO::getId, rec.getId())
                .eq(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_PENDING)
                .set(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_CANCELED));
        writeLog(rec.getId(), BarWineRecycleLogDO.ACT_CANCEL, meId, meName, "取消回收单", now);
    }

    /** 方式①：人工手动勾选全部或部分已审未入库明细生成 HS 入库单（Helium P0-3/P0-4：严格遵守 shiftLock -> recycle(id ASC) -> recycle_item(id ASC) -> balance(product_id ASC)） */
    @Transactional(rollbackFor = Exception.class)
    public BarStockService.DocActionResult stockInManual(List<Long> recycleItemIds, Long warehouseId, String requestId) {
        if (!canApproveRecycle() && !stockService.canApproveStock()) {
            throw exception(PERM_DENIED, "回收入库");
        }
        List<Long> sortedItemIds = recycleItemIds == null ? List.of()
                : recycleItemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sortedItemIds.isEmpty()) {
            throw invalidParamException("请至少勾选 1 条已审未入库回收明细");
        }
        // Helium 二轮 P1-1：若传入 requestId 已存在，强校验为 HS 单且关联明细集与本次完全一致方可幂等返回，否则抛 REQUEST_ID_REUSED
        String normRid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (normRid != null) {
            BarStockDocDO preDoc = stockService.findDocByRequestId(normRid);
            if (preDoc != null) {
                return verifyHsReplayOrThrow(preDoc, sortedItemIds, false);
            }
        }
        shiftLock.holdIfOpen();
        // 先无锁反查父单 ID 集合，再严格按 recycle(id ASC FOR UPDATE) -> recycle_item(id ASC FOR UPDATE) 顺序加锁！
        List<BarWineRecycleItemDO> peekItems = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getId, sortedItemIds)
                        .select(BarWineRecycleItemDO::getId, BarWineRecycleItemDO::getRecycleId));
        if (peekItems.size() != sortedItemIds.size()) {
            throw invalidParamException("部分回收明细不存在");
        }
        List<Long> sortedRecIds = peekItems.stream().map(BarWineRecycleItemDO::getRecycleId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        Map<Long, BarWineRecycleDO> recMap = recycleMapper.selectList(
                        new LambdaQueryWrapperX<BarWineRecycleDO>()
                                .in(BarWineRecycleDO::getId, sortedRecIds)
                                .orderByAsc(BarWineRecycleDO::getId)
                                .last("FOR UPDATE"))
                .stream().collect(Collectors.toMap(BarWineRecycleDO::getId, r -> r));

        List<BarWineRecycleItemDO> items = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getId, sortedItemIds)
                        .orderByAsc(BarWineRecycleItemDO::getId)
                        .last("FOR UPDATE"));

        Map<Long, Long> qtyByProd = new TreeMap<>();
        for (BarWineRecycleItemDO it : items) {
            BarWineRecycleDO parent = recMap.get(it.getRecycleId());
            if (parent == null || !Objects.equals(parent.getStatus(), BarWineRecycleDO.STATUS_APPROVED)) {
                throw invalidParamException("仅已审核通过的回收明细才能入库");
            }
            if (it.getInDocId() != null) {
                throw invalidParamException("商品「" + it.getProductName() + "」已生成回收入库单，请勿重复入库");
            }
            if (it.getQty() == null || it.getQty() <= 0) {
                throw invalidParamException("回收明细数量无效");
            }
            qtyByProd.merge(it.getProductId(), (long) it.getQty(), Long::sum);
        }
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(qtyByProd.keySet()).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        BarStockService.AutoDocResult autoRes = stockService.createAndApproveAutoDocWithFlagInTx(
                BarStockDocDO.TYPE_HS, BarStockDocDO.DIR_IN, warehouseId, null,
                qtyByProd, prodMap, "人工勾选回收入库（" + items.size() + " 条明细）", normRid);
        if (autoRes.existed()) {
            // 并发撞 uk_bsd_req 时绝不覆盖 stampInDocId，严格核验关联明细一致！
            return verifyHsReplayOrThrow(autoRes.doc(), sortedItemIds, true);
        }
        BarStockDocDO doc = autoRes.doc();
        stampInDocId(items, doc.getId(), doc.getDocNo());
        return new BarStockService.DocActionResult(doc.getId(), doc.getDocNo(), doc.getStatus());
    }

    private BarStockService.DocActionResult verifyHsReplayOrThrow(BarStockDocDO doc, List<Long> expectedSortedItemIds, boolean currentRead) {
        if (!BarStockDocDO.TYPE_HS.equals(doc.getDocType())) {
            throw exception(REQUEST_ID_REUSED);
        }
        LambdaQueryWrapperX<BarWineRecycleItemDO> q = new LambdaQueryWrapperX<>();
        q.eq(BarWineRecycleItemDO::getInDocId, doc.getId())
                .orderByAsc(BarWineRecycleItemDO::getId);
        if (currentRead) q.last("FOR SHARE");
        List<Long> linkedIds = recycleItemMapper.selectList(q).stream()
                .map(BarWineRecycleItemDO::getId).sorted().toList();
        if (!linkedIds.equals(expectedSortedItemIds)) {
            throw exception(REQUEST_ID_REUSED);
        }
        return new BarStockService.DocActionResult(doc.getId(), doc.getDocNo(), doc.getStatus());
    }

    public record PreparedRecycleStockIn(List<BarWineRecycleItemDO> items, Map<Long, Long> qtyByProd,
                                         Map<Long, BarProductDO> prodMap) {}

    /**
     * 1.6.0 #16：日结统一入库第一阶段 —— 严格先锁 bar_wine_recycle(id ASC) -> bar_wine_recycle_item(id ASC)
     * 并汇总剩余已审未入库明细（此时尚未锁 bar_stock_balance，供 BarStockService 合并全单商品一次性 product_id ASC 预锁防 AB-BA 死锁）。
     */
    public PreparedRecycleStockIn prepareRemainingForDailyCloseInTx() {
        List<BarWineRecycleDO> approved = recycleMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleDO>()
                        .eq(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_APPROVED)
                        .orderByAsc(BarWineRecycleDO::getId)
                        .last("FOR UPDATE"));
        if (approved.isEmpty()) return null;
        Set<Long> recIds = approved.stream()
                .filter(r -> Objects.equals(r.getStatus(), BarWineRecycleDO.STATUS_APPROVED))
                .map(BarWineRecycleDO::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        if (recIds.isEmpty()) return null;
        List<BarWineRecycleItemDO> unstocked = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getRecycleId, recIds)
                        .isNull(BarWineRecycleItemDO::getInDocId)
                        .orderByAsc(BarWineRecycleItemDO::getId)
                        .last("FOR UPDATE"));
        if (unstocked.isEmpty()) return null;
        Map<Long, Long> qtyByProd = new TreeMap<>();
        for (BarWineRecycleItemDO it : unstocked) {
            if (it.getQty() != null && it.getQty() > 0 && it.getProductId() != null) {
                qtyByProd.merge(it.getProductId(), (long) it.getQty(), Long::sum);
            }
        }
        if (qtyByProd.isEmpty()) return null;
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(qtyByProd.keySet()).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        return new PreparedRecycleStockIn(unstocked, qtyByProd, prodMap);
    }

    /** 1.6.0 #16：日结 HS 入库单新建成功后回填明细 in_doc_id */
    public void stampInDocIdInTx(List<BarWineRecycleItemDO> items, Long docId, String docNo) {
        stampInDocId(items, docId, docNo);
    }

    /** 方式②：收银员日结时自动汇总剩余已审未入库回收明细生成 HS 入库单（Helium P0-3/P0-4：当前读 FOR UPDATE 锁父表复核 status==APPROVED） */
    public BarStockDocDO stockInRemainingForShiftInTx(Long shiftId) {
        // FOR UPDATE 当前读穿透 RR ReadView，二次核验仅处理真实仍处于 STATUS_APPROVED 的父单！
        List<BarWineRecycleDO> approved = recycleMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleDO>()
                        .eq(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_APPROVED)
                        .orderByAsc(BarWineRecycleDO::getId)
                        .last("FOR UPDATE"));
        if (approved.isEmpty()) return null;
        Set<Long> recIds = approved.stream()
                .filter(r -> Objects.equals(r.getStatus(), BarWineRecycleDO.STATUS_APPROVED))
                .map(BarWineRecycleDO::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        if (recIds.isEmpty()) return null;
        List<BarWineRecycleItemDO> unstocked = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getRecycleId, recIds)
                        .isNull(BarWineRecycleItemDO::getInDocId)
                        .orderByAsc(BarWineRecycleItemDO::getId)
                        .last("FOR UPDATE"));
        if (unstocked.isEmpty()) return null;

        Map<Long, Long> qtyByProd = new TreeMap<>();
        for (BarWineRecycleItemDO it : unstocked) {
            if (it.getQty() != null && it.getQty() > 0) {
                qtyByProd.merge(it.getProductId(), (long) it.getQty(), Long::sum);
            }
        }
        if (qtyByProd.isEmpty()) return null;
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(qtyByProd.keySet()).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        BarStockService.AutoDocResult autoRes = stockService.createAndApproveAutoDocWithFlagInTx(
                BarStockDocDO.TYPE_HS, BarStockDocDO.DIR_IN, null, shiftId,
                qtyByProd, prodMap, "日结统一回收入库（班次#" + shiftId + "）", null);
        if (autoRes != null && !autoRes.existed()) {
            stampInDocId(unstocked, autoRes.doc().getId(), autoRes.doc().getDocNo());
        }
        return autoRes == null ? null : autoRes.doc();
    }

    /** 反审 HS 入库单时释放对应回收明细的 in_doc_id */
    public void releaseInDocIdInTx(Long inDocId) {
        if (inDocId == null) return;
        List<BarWineRecycleItemDO> linked = recycleItemMapper.selectList(
                new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .eq(BarWineRecycleItemDO::getInDocId, inDocId)
                        .orderByAsc(BarWineRecycleItemDO::getId)
                        .last("FOR UPDATE"));
        if (linked.isEmpty()) return;
        for (BarWineRecycleItemDO it : linked) {
            recycleItemMapper.update(null, new LambdaUpdateWrapper<BarWineRecycleItemDO>()
                    .eq(BarWineRecycleItemDO::getId, it.getId())
                    .set(BarWineRecycleItemDO::getInDocId, null));
        }
    }

    /** 列表 + 独立全量个人回收提成汇总（Helium P1-6 防 IN() 500 + Helium P2-16 解耦 LIMIT 200 截断） */
    public RecycleListVO list(Integer status, boolean onlyMine) {
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        BarPermService.Perms p = permService.current();
        boolean scopeAll = !onlyMine && canViewScope();
        Set<Long> allowedUsers = !scopeAll ? Set.of(meId) : deptService.allowedDeptUserIds(p);

        List<BarWineRecycleDO> list;
        if (allowedUsers != null && allowedUsers.isEmpty()) {
            list = List.of();
        } else {
            LambdaQueryWrapperX<BarWineRecycleDO> q = new LambdaQueryWrapperX<BarWineRecycleDO>()
                    .eqIfPresent(BarWineRecycleDO::getStatus, status)
                    .orderByDesc(BarWineRecycleDO::getId)
                    .last("LIMIT 200");
            if (allowedUsers != null) {
                q.in(BarWineRecycleDO::getStaffId, allowedUsers);
            }
            list = recycleMapper.selectList(q);
        }

        List<Long> ids = list.stream().map(BarWineRecycleDO::getId).toList();
        Map<Long, List<BarWineRecycleItemDO>> itemMap = ids.isEmpty() ? Map.of()
                : recycleItemMapper.selectList(new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getRecycleId, ids)
                        .orderByAsc(BarWineRecycleItemDO::getId))
                .stream().collect(Collectors.groupingBy(BarWineRecycleItemDO::getRecycleId));
        Map<Long, List<BarWineRecycleLogDO>> logMap = ids.isEmpty() ? Map.of()
                : recycleLogMapper.selectList(new LambdaQueryWrapperX<BarWineRecycleLogDO>()
                        .in(BarWineRecycleLogDO::getRecycleId, ids)
                        .orderByDesc(BarWineRecycleLogDO::getId))
                .stream().collect(Collectors.groupingBy(BarWineRecycleLogDO::getRecycleId));

        Map<Long, String> names = new HashMap<>();
        List<RecycleRowVO> rows = new ArrayList<>();
        for (BarWineRecycleDO r : list) {
            List<BarWineRecycleItemDO> items = itemMap.getOrDefault(r.getId(), List.of());
            RecycleRowVO vo = new RecycleRowVO();
            vo.setId(r.getId());
            vo.setTableId(r.getTableId());
            vo.setTableNo(r.getTableNo());
            vo.setStaffId(r.getStaffId());
            vo.setStaffName(r.getStaffName());
            vo.setStatus(r.getStatus());
            vo.setTotalCommFen(r.getTotalCommFen());
            vo.setRemark(r.getRemark());
            vo.setAuditedByName(r.getAuditedBy() == null ? null : names.computeIfAbsent(r.getAuditedBy(), staffNameService::getNickname));
            vo.setAuditedAt(r.getAuditedAt());
            vo.setCreateTime(r.getCreateTime());
            vo.setAllStocked(!items.isEmpty() && items.stream().allMatch(x -> x.getInDocId() != null));
            vo.setAnyStocked(items.stream().anyMatch(x -> x.getInDocId() != null));
            vo.setItems(items);
            vo.setLogs(logMap.getOrDefault(r.getId(), List.of()));
            rows.add(vo);
        }

        // Helium P2-16：个人回收提成汇总独立按 staff_id = meId 查询，不受列表 LIMIT 200 截断！
        int myApprovedComm = 0;
        int myPendingComm = 0;
        Map<Long, MyCommLine> myByProd = new LinkedHashMap<>();
        if (meId != null) {
            List<BarWineRecycleDO> myRecs = recycleMapper.selectList(new LambdaQueryWrapperX<BarWineRecycleDO>()
                    .eq(BarWineRecycleDO::getStaffId, meId)
                    .in(BarWineRecycleDO::getStatus, BarWineRecycleDO.STATUS_PENDING, BarWineRecycleDO.STATUS_APPROVED));
            List<Long> myApprovedIds = new ArrayList<>();
            for (BarWineRecycleDO mr : myRecs) {
                if (Objects.equals(mr.getStatus(), BarWineRecycleDO.STATUS_APPROVED)) {
                    myApprovedComm += mr.getTotalCommFen() == null ? 0 : mr.getTotalCommFen();
                    myApprovedIds.add(mr.getId());
                } else if (Objects.equals(mr.getStatus(), BarWineRecycleDO.STATUS_PENDING)) {
                    myPendingComm += mr.getTotalCommFen() == null ? 0 : mr.getTotalCommFen();
                }
            }
            if (!myApprovedIds.isEmpty()) {
                List<BarWineRecycleItemDO> myItems = recycleItemMapper.selectList(new LambdaQueryWrapperX<BarWineRecycleItemDO>()
                        .in(BarWineRecycleItemDO::getRecycleId, myApprovedIds));
                for (BarWineRecycleItemDO it : myItems) {
                    MyCommLine ml = myByProd.computeIfAbsent(it.getProductId(), k -> {
                        MyCommLine x = new MyCommLine();
                        x.setProductId(it.getProductId());
                        x.setProductName(it.getProductName());
                        x.setQty(0);
                        x.setCommFen(0);
                        return x;
                    });
                    ml.setQty(ml.getQty() + (it.getQty() == null ? 0 : it.getQty()));
                    ml.setCommFen(ml.getCommFen() + (it.getCommTotalFen() == null ? 0 : it.getCommTotalFen()));
                }
            }
        }

        RecycleListVO res = new RecycleListVO();
        res.setCanApproveRecycle(canApproveRecycle());
        res.setCanStockIn(canApproveRecycle() || stockService.canApproveStock());
        res.setCanViewScope(canViewScope());
        res.setMyApprovedCommFen(myApprovedComm);
        res.setMyPendingCommFen(myPendingComm);
        res.setMyProductComms(new ArrayList<>(myByProd.values()));
        res.setList(rows);
        return res;
    }

    private void stampInDocId(List<BarWineRecycleItemDO> items, Long docId, String docNo) {
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        String meName = meId == null ? "系统" : StrUtil.blankToDefault(staffNameService.getNickname(meId), "员工#" + meId);
        LocalDateTime now = LocalDateTime.now();
        Set<Long> recIds = new LinkedHashSet<>();
        for (BarWineRecycleItemDO it : items) {
            int upd = recycleItemMapper.update(null, new LambdaUpdateWrapper<BarWineRecycleItemDO>()
                    .eq(BarWineRecycleItemDO::getId, it.getId())
                    .isNull(BarWineRecycleItemDO::getInDocId)
                    .set(BarWineRecycleItemDO::getInDocId, docId));
            if (upd != 1) {
                throw invalidParamException("回收明细已被并发入库，请刷新后重试");
            }
            recIds.add(it.getRecycleId());
        }
        for (Long rid : recIds) {
            writeLog(rid, BarWineRecycleLogDO.ACT_STOCK_IN, meId, meName, "已生成回收入库单 " + docNo, now);
        }
    }

    private BarWineRecycleDO lockRecycle(Long id) {
        BarWineRecycleDO rec = id == null ? null : recycleMapper.selectOne(
                new LambdaQueryWrapperX<BarWineRecycleDO>().eq(BarWineRecycleDO::getId, id).last("FOR UPDATE"));
        if (rec == null) throw invalidParamException("回收单不存在");
        return rec;
    }

    private void writeLog(Long recycleId, String action, Long opId, String opName, String note, LocalDateTime at) {
        BarWineRecycleLogDO lg = new BarWineRecycleLogDO();
        lg.setRecycleId(recycleId);
        lg.setAction(action);
        lg.setOperatorId(opId);
        lg.setOperatorName(opName);
        lg.setNote(note);
        lg.setOperatedAt(at);
        recycleLogMapper.insert(lg);
    }

    public record ItemCmd(Long productId, Integer qty) {}
    public record SubmitCmd(Long tableId, String tableNo, Long orderId, String remark, String requestId, List<ItemCmd> items) {}
    public record SubmitResult(Long id, Integer status, Integer totalCommFen) {}

    @Data
    public static class RecycleProductOpt {
        private Long productId;
        private String productName;
        private String unitName;
        private Integer recycleCommFen;
        private Long categoryId;
        private String categoryName;
        private Integer categorySort;
    }

    @Data
    public static class MyCommLine {
        private Long productId;
        private String productName;
        private Integer qty;
        private Integer commFen;
    }

    @Data
    public static class RecycleRowVO {
        private Long id;
        private Long tableId;
        private String tableNo;
        private Long staffId;
        private String staffName;
        private Integer status;
        private Integer totalCommFen;
        private String remark;
        private String auditedByName;
        private LocalDateTime auditedAt;
        private LocalDateTime createTime;
        private Boolean allStocked;
        private Boolean anyStocked;
        private List<BarWineRecycleItemDO> items;
        private List<BarWineRecycleLogDO> logs;
    }

    @Data
    public static class RecycleListVO {
        private Boolean canApproveRecycle;
        private Boolean canStockIn;
        private Boolean canViewScope;
        private Integer myApprovedCommFen;
        private Integer myPendingCommFen;
        private List<MyCommLine> myProductComms;
        private List<RecycleRowVO> list;
    }
}
