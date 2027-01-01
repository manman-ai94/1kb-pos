package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PERM_DENIED;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.REQUEST_ID_REUSED;

/**
 * 1.1.0 Batch 3（含 Helium xhigh 全量加固）：酒水进销存核心服务。
 * 全局锁序铁律：bar_shift -> bar_wine -> bar_stock_doc -> bar_wine_recycle(id ASC) -> bar_wine_recycle_item(id ASC) -> bar_stock_balance(product_id ASC)。
 */
@Service
public class BarStockService {

    public static final String DEFAULT_WAREHOUSE_NAME = "默认总库房";
    private static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final long MAX_DOC_ITEM_QTY = 100_000L;
    private static final long MAX_DOC_AMOUNT_FEN = 1_000_000_000L; // 1000 万元

    public static final Set<String> IN_TYPES = Set.of(
            BarStockDocDO.TYPE_CG, BarStockDocDO.TYPE_TL, BarStockDocDO.TYPE_BY,
            BarStockDocDO.TYPE_HS, BarStockDocDO.TYPE_CJ);
    public static final Set<String> MANUAL_IN_TYPES = Set.of(
            BarStockDocDO.TYPE_CG, BarStockDocDO.TYPE_TL, BarStockDocDO.TYPE_BY);
    public static final Set<String> OUT_TYPES = Set.of(
            BarStockDocDO.TYPE_TH, BarStockDocDO.TYPE_BS, BarStockDocDO.TYPE_LY,
            BarStockDocDO.TYPE_XS, BarStockDocDO.TYPE_QJ);
    public static final Set<String> MANUAL_OUT_TYPES = Set.of(
            BarStockDocDO.TYPE_TH, BarStockDocDO.TYPE_BS, BarStockDocDO.TYPE_LY);
    public static final Set<String> MANUAL_APPROVABLE_TYPES = Set.of(
            BarStockDocDO.TYPE_CG, BarStockDocDO.TYPE_TL, BarStockDocDO.TYPE_BY,
            BarStockDocDO.TYPE_TH, BarStockDocDO.TYPE_BS, BarStockDocDO.TYPE_LY, BarStockDocDO.TYPE_PD);
    private static final Set<String> STOCK_WB_IDS = Set.of("stock", "stock_in", "stock_out", "stock_check");

    @Resource
    private BarStockWarehouseMapper warehouseMapper;
    @Resource
    private BarStockSupplierMapper supplierMapper;
    @Resource
    private BarStockBalanceMapper balanceMapper;
    @Resource
    private BarStockDocMapper docMapper;
    @Resource
    private BarStockDocItemMapper docItemMapper;
    @Resource
    private BarStockLedgerMapper ledgerMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarOrderItemMapper orderItemMapper;
    @Resource
    private BarWineMapper wineMapper;
    @Resource
    private BarWineLogMapper wineLogMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarWineRecycleService wineRecycleService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;

    // ========== 权限判定（Helium P1-5 & 1.1.2 #16 安全漏洞修复：仅店主默认放行，非店主含 canAdmin 必须显式勾选 approveStock） ==========

    public boolean canApproveStock() {
        BarPermService.Perms p = permService.current();
        if (p == null) return false;
        if (p.isOwner()) return true;
        if (BarPermService.hasExplicitWbModules(p)
                && !BarPermService.hasWbModule(p, "stock", "stock_in", "stock_out", "stock_check")) {
            return false;
        }
        return p.getExtPerms() != null && Boolean.TRUE.equals(p.getExtPerms().getApproveStock());
    }

    /** 1.4.0 #18 (Helium P1-3 + Carbon P1-3)：按细模块校验库存访问权；开启显式白名单时严格按白名单模块判定，严禁旧 canAdmin/canSeeBooks 绕过 */
    public boolean canAccessStockModule(String... moduleIds) {
        BarPermService.Perms p = permService.current();
        if (p == null) return false;
        if (p.isOwner() || p.isReadOnly()) return true;
        if (BarPermService.hasExplicitWbModules(p)) {
            return BarPermService.hasWbModule(p, moduleIds);
        }
        if (p.isCanShift() && moduleIds != null) {
            for (String m : moduleIds) {
                if ("stock_check".equals(m)) {
                    return true;
                }
            }
        }
        return canApproveStock() || p.isCanAdmin() || p.isCanSeeBooks();
    }

    /** 能否访问库存只读总览/流水/库房/供应商列表 */
    public boolean canAccessStock() {
        return canAccessStockModule("stock", "stock_in", "stock_out", "stock_check");
    }

    public boolean canSeeStockCost() {
        BarPermService.Perms p = permService.current();
        if (p == null) return false;
        if (p.isOwner() || p.isReadOnly() || canApproveStock()) return true;
        if (BarPermService.hasExplicitWbModules(p)) {
            return BarPermService.hasWbModule(p, "stock", "stock_in", "stock_out", "stock_check")
                    && (p.isCanAdmin() || p.isCanSeeBooks());
        }
        return p.isCanAdmin() || p.isCanSeeBooks();
    }

    /** 1.1.2 Helium P1-1 & P2-1 & 1.4.0 #18：修改商品进价权限（严格排除 canSeeBooks 只读看账与平台只读，遵守显式白名单） */
    public boolean canEditStockCost() {
        BarPermService.Perms p = permService.current();
        if (p == null || p.isReadOnly()) return false;
        if (p.isOwner() || canApproveStock()) return true;
        if (BarPermService.hasExplicitWbModules(p)) {
            return BarPermService.hasWbModule(p, "stock", "stock_in") && p.isCanAdmin();
        }
        return p.isCanAdmin();
    }

    public void requireStockAccess() {
        if (!canAccessStock()) {
            throw exception(PERM_DENIED, "访问库存管理");
        }
    }

    public void requireStockModule(String label, String... moduleIds) {
        if (!canAccessStockModule(moduleIds)) {
            throw exception(PERM_DENIED, label);
        }
    }

    public void requireApproveStock() {
        if (!canApproveStock()) {
            throw exception(PERM_DENIED, "库存审核");
        }
    }

    // ========== 库房 & 供应商 ==========

    public List<BarStockWarehouseDO> listWarehouses() {
        requireStockAccess();
        List<BarStockWarehouseDO> list = warehouseMapper.selectList(
                new LambdaQueryWrapperX<BarStockWarehouseDO>()
                        .orderByDesc(BarStockWarehouseDO::getIsDefault)
                        .orderByAsc(BarStockWarehouseDO::getSort)
                        .orderByAsc(BarStockWarehouseDO::getId));
        if (list.isEmpty() && !permService.visiting()) {
            ensureDefaultWarehouseId();
            list = warehouseMapper.selectList(
                    new LambdaQueryWrapperX<BarStockWarehouseDO>()
                            .orderByDesc(BarStockWarehouseDO::getIsDefault)
                            .orderByAsc(BarStockWarehouseDO::getId));
        }
        return list;
    }

    /** 并发安全静默种子「默认总库房」（平台只读进店时绝不写库） */
    public Long ensureDefaultWarehouseId() {
        List<BarStockWarehouseDO> existing = warehouseMapper.selectList(
                new LambdaQueryWrapperX<BarStockWarehouseDO>()
                        .orderByDesc(BarStockWarehouseDO::getIsDefault)
                        .orderByAsc(BarStockWarehouseDO::getId));
        if (!existing.isEmpty()) {
            return existing.get(0).getId();
        }
        if (permService.visiting()) {
            return null;
        }
        // 1.1.4 P1-4：先在进入本层 REQUIRES_NEW 前补齐 bar_shop_setting，避免嵌套双层 REQUIRES_NEW 占 3 条连接
        shopSettingService.ensureRowSeeded();
        TransactionTemplate reqNew = new TransactionTemplate(transactionTemplate.getTransactionManager());
        reqNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return reqNew.execute(tx -> {
            shopSettingService.lockShopSettingForUpdate();
            List<BarStockWarehouseDO> recheck = warehouseMapper.selectList(
                    new LambdaQueryWrapperX<BarStockWarehouseDO>()
                            .orderByDesc(BarStockWarehouseDO::getIsDefault)
                            .orderByAsc(BarStockWarehouseDO::getId));
            if (!recheck.isEmpty()) {
                return recheck.get(0).getId();
            }
            BarStockWarehouseDO wh = new BarStockWarehouseDO();
            wh.setName(DEFAULT_WAREHOUSE_NAME);
            wh.setIsDefault(true);
            wh.setSort(1);
            warehouseMapper.insert(wh);
            return wh.getId();
        });
    }

    public Long resolveWarehouseId(Long warehouseId) {
        if (warehouseId == null || warehouseId <= 0) {
            return ensureDefaultWarehouseId();
        }
        BarStockWarehouseDO wh = warehouseMapper.selectById(warehouseId);
        if (wh == null) {
            throw invalidParamException("所选库房不存在");
        }
        return wh.getId();
    }

    public List<BarStockSupplierDO> listSuppliers() {
        requireStockAccess();
        return supplierMapper.selectList(new LambdaQueryWrapperX<BarStockSupplierDO>()
                .orderByAsc(BarStockSupplierDO::getSort)
                .orderByAsc(BarStockSupplierDO::getId));
    }

    @Transactional(rollbackFor = Exception.class)
    public Long saveSupplier(Long id, String name, String contact, String phone, String remark) {
        requireApproveStock();
        String nm = StrUtil.trim(name);
        if (StrUtil.isBlank(nm) || nm.length() > 64) {
            throw invalidParamException("供应商名称须在 1~64 个字");
        }
        if (id != null && id > 0) {
            BarStockSupplierDO old = supplierMapper.selectById(id);
            if (old == null) throw invalidParamException("供应商不存在");
            BarStockSupplierDO upd = new BarStockSupplierDO();
            upd.setId(id);
            upd.setName(nm);
            upd.setContact(StrUtil.trimToNull(contact));
            upd.setPhone(StrUtil.trimToNull(phone));
            upd.setRemark(StrUtil.trimToNull(remark));
            supplierMapper.updateById(upd);
            return id;
        }
        BarStockSupplierDO row = new BarStockSupplierDO();
        row.setName(nm);
        row.setContact(StrUtil.trimToNull(contact));
        row.setPhone(StrUtil.trimToNull(phone));
        row.setRemark(StrUtil.trimToNull(remark));
        row.setSort(1);
        supplierMapper.insert(row);
        return row.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteSupplier(Long id) {
        requireApproveStock();
        if (id == null || supplierMapper.selectById(id) == null) {
            throw invalidParamException("供应商不存在");
        }
        // 1.1.2 Helium P1-2：软删供应商时同步清空关联商品默认供应商，防止后续编辑/建单被已删供应商 ID 永久拦死
        productMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarProductDO>()
                .eq(BarProductDO::getSupplierId, id)
                .set(BarProductDO::getSupplierId, null));
        supplierMapper.deleteById(id);
    }

    // ========== 库存总览 + 流水穿透 + 一键进货草稿 ==========

    public StockOverviewVO overview(Long warehouseId, Long categoryId, String keyword,
                                    boolean onlyNegative, boolean onlyWarn) {
        requireStockAccess();
        Long whId = resolveWarehouseId(warehouseId);
        boolean seeCost = canSeeStockCost();
        List<BarProductDO> managed = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .eq(BarProductDO::getManageStock, true)
                .eqIfPresent(BarProductDO::getCategoryId, categoryId)
                .orderByAsc(BarProductDO::getSort)
                .orderByAsc(BarProductDO::getId));
        Map<Long, BarCategoryDO> catMap = categoryMapper.selectList().stream()
                .collect(Collectors.toMap(BarCategoryDO::getId, c -> c, (a, b) -> a));
        Map<Long, String> supNameMap = supplierMapper.selectList().stream()
                .collect(Collectors.toMap(BarStockSupplierDO::getId, BarStockSupplierDO::getName, (a, b) -> a));
        // 1.1.2 #8：分类总闸门（manageStockVisible == false 的分类下商品不进库存总览）
        managed = managed.stream()
                .filter(p -> {
                    BarCategoryDO c = p.getCategoryId() == null ? null : catMap.get(p.getCategoryId());
                    return c == null || !Boolean.FALSE.equals(c.getManageStockVisible());
                })
                .toList();
        Map<Long, BarStockBalanceDO> balMap = whId == null ? Map.of()
                : balanceMapper.selectList(new LambdaQueryWrapperX<BarStockBalanceDO>()
                        .eq(BarStockBalanceDO::getWarehouseId, whId))
                .stream().collect(Collectors.toMap(BarStockBalanceDO::getProductId, b -> b, (a, b) -> a));
        List<Long> prodIds = managed.stream().map(BarProductDO::getId).toList();
        Map<Long, List<BarProductSkuDO>> skuMap = prodIds.isEmpty() ? Map.of()
                : skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                        .in(BarProductSkuDO::getProductId, prodIds)
                        .orderByDesc(BarProductSkuDO::getIsDefault)
                        .orderByAsc(BarProductSkuDO::getSort)
                        .orderByAsc(BarProductSkuDO::getId))
                .stream().collect(Collectors.groupingBy(BarProductSkuDO::getProductId));

        String kw = StrUtil.trimToNull(keyword);
        String kwLow = kw == null ? null : kw.toLowerCase(Locale.ROOT);
        int negCnt = 0;
        int warnCnt = 0;
        long totalValueFen = 0;
        List<StockItemRow> rows = new ArrayList<>();
        for (BarProductDO p : managed) {
            BarStockBalanceDO bal = balMap.get(p.getId());
            long qty = bal != null && bal.getQty() != null ? bal.getQty() : 0L;
            int rawCost = bal != null && bal.getAvgCostFen() != null && bal.getAvgCostFen() > 0
                    ? bal.getAvgCostFen() : nz(p.getCostPrice());
            int avgCost = seeCost ? rawCost : 0;
            boolean isNeg = qty < 0;
            boolean isWarn = p.getStockWarnQty() != null && qty <= p.getStockWarnQty();
            if (isNeg) negCnt++;
            if (isWarn) warnCnt++;
            if (seeCost && qty > 0 && rawCost > 0) totalValueFen += qty * (long) rawCost;

            if (kwLow != null && !StrUtil.nullToEmpty(p.getName()).toLowerCase(Locale.ROOT).contains(kwLow)) {
                continue;
            }
            if (onlyNegative && !isNeg) continue;
            if (onlyWarn && !isWarn) continue;

            StockItemRow r = new StockItemRow();
            r.setProductId(p.getId());
            r.setProductName(p.getName());
            r.setCategoryId(p.getCategoryId());
            BarCategoryDO cat = catMap.get(p.getCategoryId());
            r.setCategoryName(cat != null ? cat.getName() : "未分类");
            r.setUnitName(StrUtil.blankToDefault(p.getUnitName(), "支"));
            r.setQty(qty);
            r.setStockWarnQty(p.getStockWarnQty());
            r.setAvgCostFen(avgCost);
            r.setCostPriceFen(seeCost ? nz(p.getCostPrice()) : 0);
            r.setSupplierId(p.getSupplierId());
            r.setSupplierName(p.getSupplierId() == null ? null : supNameMap.get(p.getSupplierId()));
            r.setRecycleCommFen(nz(p.getRecycleCommFen()));
            r.setNegative(isNeg);
            r.setWarning(isWarn);
            r.setStatus(p.getStatus());
            List<SkuUnitOption> units = new ArrayList<>();
            for (BarProductSkuDO sk : skuMap.getOrDefault(p.getId(), List.of())) {
                SkuUnitOption u = new SkuUnitOption();
                u.setSkuId(sk.getId());
                u.setName(StrUtil.blankToDefault(sk.getUnitName(), sk.getName()));
                u.setUnitRatio(sk.getUnitRatio() != null && sk.getUnitRatio() >= 1 ? sk.getUnitRatio() : 1);
                u.setIsDefault(Boolean.TRUE.equals(sk.getIsDefault()));
                units.add(u);
            }
            if (units.isEmpty()) {
                SkuUnitOption u = new SkuUnitOption();
                u.setName(r.getUnitName());
                u.setUnitRatio(1);
                u.setIsDefault(true);
                units.add(u);
            }
            r.setUnits(units);
            rows.add(r);
        }
        long pendingCheckCnt = docMapper.selectCount(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_PD)
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING));
        long pendingDocCnt = docMapper.selectCount(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING));

        StockOverviewVO vo = new StockOverviewVO();
        vo.setWarehouseId(whId);
        vo.setTotalSkuCount(managed.size());
        vo.setNegativeCount(negCnt);
        vo.setWarningCount(warnCnt);
        vo.setTotalValueFen(seeCost ? totalValueFen : 0L);
        vo.setPendingCheckCount((int) pendingCheckCnt);
        vo.setPendingDocCount((int) pendingDocCnt);
        vo.setCanApproveStock(canApproveStock());
        vo.setCanSeeCost(seeCost);
        vo.setCanEditCost(canEditStockCost());
        vo.setItems(rows);
        return vo;
    }

    public PageResult<StockLedgerVO> productLedger(Long productId, Long warehouseId, String docType,
                                                   LocalDate fromDate, LocalDate toDate, int pageNo, int pageSize) {
        requireStockAccess();
        if (productId == null) throw invalidParamException("请选择商品");
        Long whId = resolveWarehouseId(warehouseId);
        if (whId == null) return new PageResult<>(List.of(), 0L);
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        String cleanType = StrUtil.isBlank(docType) ? null : docType.trim().toUpperCase(Locale.ROOT);
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            return new PageResult<>(List.of(), 0L);
        }
        LocalDateTime startAt = fromDate == null ? null : fromDate.atStartOfDay();
        LocalDateTime endExclusive = toDate == null ? null : toDate.plusDays(1).atStartOfDay();
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getRequiredTenantId();
        Page<BarStockLedgerDO> page = ledgerMapper.selectPageByDocFilter(
                new Page<>(pNo, pSize), tenantId, whId, productId, cleanType, startAt, endExclusive);
        Set<Long> docIds = page.getRecords().stream().map(BarStockLedgerDO::getDocId)
                .filter(id -> id != null && id > 0).collect(Collectors.toSet());
        Map<Long, LocalDateTime> docTimeMap = docIds.isEmpty() ? Map.of()
                : docMapper.selectBatchIds(docIds).stream()
                .collect(Collectors.toMap(BarStockDocDO::getId,
                        d -> d.getDocTime() != null ? d.getDocTime() : d.getCreateTime(), (a, b) -> a));
        Map<Long, String> names = new HashMap<>();
        List<StockLedgerVO> list = page.getRecords().stream().map(lg -> {
            StockLedgerVO vo = new StockLedgerVO();
            vo.setId(lg.getId());
            vo.setProductId(lg.getProductId());
            vo.setProductName(lg.getProductName());
            vo.setBeforeQty(lg.getBeforeQty());
            vo.setDeltaQty(lg.getDeltaQty());
            vo.setAfterQty(lg.getAfterQty());
            vo.setDocId(lg.getDocId());
            vo.setDocNo(lg.getDocNo());
            vo.setDocType(lg.getDocType());
            vo.setDocTypeLabel(docTypeLabel(lg.getDocType()));
            vo.setRemark(lg.getRemark());
            vo.setOperatorName(lg.getOperatorId() == null ? "系统" : names.computeIfAbsent(lg.getOperatorId(), staffNameService::getNickname));
            vo.setOperatedAt(lg.getOperatedAt());
            vo.setDocTime(lg.getDocId() != null && docTimeMap.containsKey(lg.getDocId()) ? docTimeMap.get(lg.getDocId()) : lg.getOperatedAt());
            return vo;
        }).toList();
        return new PageResult<>(list, page.getTotal());
    }

    /** 一键进货：按当前预警缺口（warnQty - qty，至少 1）自动生成待审核 CG 采购入库草稿 */
    @Transactional(rollbackFor = Exception.class)
    public DocActionResult createRestockDraftFromWarn(Long warehouseId, String requestId) {
        requireStockModule("预警一键进货", "stock_in");
        Long whId = resolveWarehouseId(warehouseId);
        StockOverviewVO ov = overview(whId, null, null, false, true);
        List<DocItemCmd> cmds = new ArrayList<>();
        for (StockItemRow r : ov.getItems()) {
            long target = r.getStockWarnQty() != null ? r.getStockWarnQty() : 0L;
            long deficit = Math.min(MAX_DOC_ITEM_QTY, Math.max(1L, target - r.getQty()));
            cmds.add(new DocItemCmd(r.getProductId(), null, deficit, r.getAvgCostFen(), null));
        }
        if (cmds.isEmpty()) {
            throw invalidParamException("当前没有低于预警阈值的商品");
        }
        return createDoc(new CreateDocCmd(BarStockDocDO.TYPE_CG, whId, null, "预警一键进货草稿", requestId, false, null, cmds));
    }

    // ========== 11 前缀单据创建 / 审核 / 反审 / 作废 ==========

    @Transactional(rollbackFor = Exception.class)
    public DocActionResult createDoc(CreateDocCmd cmd) {
        if (cmd == null) throw invalidParamException("参数不能为空");
        String type = StrUtil.trim(cmd.docType()).toUpperCase(Locale.ROOT);
        boolean isCheck = BarStockDocDO.TYPE_PD.equals(type);
        if (!MANUAL_IN_TYPES.contains(type) && !MANUAL_OUT_TYPES.contains(type) && !isCheck) {
            throw invalidParamException("不支持的手工单据类型：" + type);
        }
        // Helium P1-5 & Carbon P1-3：严控单据创建权限，按入库(stock_in)/出库(stock_out)/盘点(stock_check)拆分，杜绝单勾只读 stock 越权建单或锁死日结
        if (isCheck) {
            BarPermService.Perms p = permService.current();
            boolean allowCheck = canApproveStock()
                    || (p.isCanShift() && (!BarPermService.hasExplicitWbModules(p) || BarPermService.hasWbModule(p, "stock_check")));
            if (!allowCheck) {
                throw exception(PERM_DENIED, "创建盘点单");
            }
        } else if (MANUAL_IN_TYPES.contains(type)) {
            requireStockModule("采购入库", "stock_in");
        } else {
            requireStockModule("商品出库", "stock_out");
        }
        String normRid = StrUtil.blankToDefault(StrUtil.trim(cmd.requestId()), null);
        if (normRid != null) {
            if (isReservedAutoRequestId(normRid)) {
                throw invalidParamException("请求号不可使用系统保留前缀");
            }
            // Helium 二轮 P1-2：插入前用普通快照读，禁止未插入行时加 LIMIT 1 FOR SHARE 触发 InnoDB supremum 间隙锁互锁；撞键后再用 FOR SHARE 当前读
            BarStockDocDO existed = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getRequestId, normRid).last("LIMIT 1"));
            if (existed != null) {
                if (type.equals(existed.getDocType())) {
                    return new DocActionResult(existed.getId(), existed.getDocNo(), existed.getStatus());
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (cmd.items() == null || cmd.items().isEmpty()) {
            throw invalidParamException("请至少添加 1 款商品明细");
        }
        Long whId = resolveWarehouseId(cmd.warehouseId());
        String supplierName = null;
        if (cmd.supplierId() != null && cmd.supplierId() > 0) {
            BarStockSupplierDO sup = supplierMapper.selectById(cmd.supplierId());
            if (sup == null) throw invalidParamException("所选供应商不存在");
            supplierName = sup.getName();
        }

        Set<Long> pids = cmd.items().stream().map(DocItemCmd::productId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (pids.isEmpty()) throw invalidParamException("商品明细不能为空");
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(pids).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        Set<Long> hiddenStockCats = categoryMapper.selectList().stream()
                .filter(c -> Boolean.FALSE.equals(c.getManageStockVisible()))
                .map(BarCategoryDO::getId)
                .collect(Collectors.toSet());
        Map<Long, BarProductSkuDO> skuById = new HashMap<>();
        for (BarProductSkuDO sk : skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>().in(BarProductSkuDO::getProductId, pids))) {
            skuById.put(sk.getId(), sk);
        }
        // 1.1.0 L3 P2-3：PD 盘点单在建单时刻固化各商品账面库存快照 book_qty，审核时按盈亏差量 delta 叠加，绝不吞掉盘点挂起期间合法出入库！
        Map<Long, Long> pdBookSnap = new HashMap<>();
        if (isCheck) {
            for (BarStockBalanceDO b : balanceMapper.selectList(new LambdaQueryWrapperX<BarStockBalanceDO>()
                    .eq(BarStockBalanceDO::getWarehouseId, whId)
                    .in(BarStockBalanceDO::getProductId, pids))) {
                pdBookSnap.put(b.getProductId(), b.getQty() == null ? 0L : b.getQty());
            }
        }

        List<BarStockDocItemDO> builtItems = new ArrayList<>();
        long docTotalFen = 0;
        Set<Long> pdSeenProds = new HashSet<>();
        for (DocItemCmd it : cmd.items()) {
            BarProductDO p = it.productId() == null ? null : prodMap.get(it.productId());
            if (p == null) throw invalidParamException("存在不存在的商品");
            if (!Boolean.TRUE.equals(p.getManageStock()) || (p.getCategoryId() != null && hiddenStockCats.contains(p.getCategoryId()))) {
                throw invalidParamException("商品「" + p.getName() + "」未开启库存管理，无法计入库存单据");
            }
            if (it.qty() == null || it.qty() > MAX_DOC_ITEM_QTY) {
                throw invalidParamException("商品「" + p.getName() + "」数量超出范围（最多 " + MAX_DOC_ITEM_QTY + "）");
            }
            if (isCheck) {
                if (!pdSeenProds.add(p.getId())) {
                    throw invalidParamException("盘点单中商品「" + p.getName() + "」重复，请合并录入实盘数");
                }
                if (it.qty() < 0) throw invalidParamException("实盘数量不能为负数");
            } else {
                if (it.qty() <= 0) throw invalidParamException("商品「" + p.getName() + "」数量须大于 0");
            }
            int ratio = 1;
            String unitName = StrUtil.blankToDefault(p.getUnitName(), "支");
            Long skuId = null;
            if (!isCheck && it.skuId() != null && it.skuId() > 0) {
                BarProductSkuDO sk = skuById.get(it.skuId());
                if (sk == null || !p.getId().equals(sk.getProductId())) {
                    throw invalidParamException("所选规格不属于商品「" + p.getName() + "」");
                }
                skuId = sk.getId();
                ratio = sk.getUnitRatio() != null && sk.getUnitRatio() >= 1 ? sk.getUnitRatio() : 1;
                unitName = StrUtil.blankToDefault(sk.getUnitName(), sk.getName());
            }
            long baseQty = Math.multiplyExact(it.qty(), (long) ratio);
            int unitPriceFen;
            long totalPriceFen;
            if (isCheck) {
                unitPriceFen = 0;
                totalPriceFen = 0;
            } else if (it.totalPriceFen() != null && it.totalPriceFen() >= 0 && (it.unitPriceFen() == null || it.unitPriceFen() <= 0)) {
                totalPriceFen = it.totalPriceFen();
                if (totalPriceFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单行金额过大");
                unitPriceFen = it.qty() > 0 ? (int) Math.min(Integer.MAX_VALUE, Math.round((double) totalPriceFen / it.qty())) : 0;
            } else {
                unitPriceFen = it.unitPriceFen() != null && it.unitPriceFen() > 0 ? it.unitPriceFen() : 0;
                if (unitPriceFen > 100_000_000) throw invalidParamException("单价超出允许上限");
                totalPriceFen = Math.multiplyExact((long) unitPriceFen, it.qty());
                if (totalPriceFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单行金额过大");
            }
            docTotalFen = Math.addExact(docTotalFen, totalPriceFen);
            if (docTotalFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单据总金额超出允许上限");

            BarStockDocItemDO row = new BarStockDocItemDO();
            row.setProductId(p.getId());
            row.setProductName(p.getName());
            row.setSkuId(skuId);
            row.setUnitName(unitName);
            row.setUnitRatio(ratio);
            row.setQty(it.qty());
            row.setBaseQty(baseQty);
            if (isCheck) {
                long snapBook = pdBookSnap.getOrDefault(p.getId(), 0L);
                row.setBookQty(snapBook);
                row.setDiffQty(baseQty - snapBook);
            }
            row.setUnitPriceFen(unitPriceFen);
            row.setTotalPriceFen(totalPriceFen);
            builtItems.add(row);
        }

        int dir = isCheck ? BarStockDocDO.DIR_CHECK : (IN_TYPES.contains(type) ? BarStockDocDO.DIR_IN : BarStockDocDO.DIR_OUT);
        InsertDocRes ins = insertDocWithUniqueNo(type, dir, whId, cmd.supplierId(), supplierName, null,
                docTotalFen, StrUtil.trimToNull(cmd.remark()), normRid, BarStockDocDO.STATUS_PENDING, cmd.docTime());
        if (ins.existed()) {
            // Helium P1-10：并发同 requestId 撞唯一键，若单据类型一致直接幂等返回，绝不重复插明细！
            if (type.equals(ins.doc().getDocType())) {
                return new DocActionResult(ins.doc().getId(), ins.doc().getDocNo(), ins.doc().getStatus());
            }
            throw exception(REQUEST_ID_REUSED);
        }
        BarStockDocDO doc = ins.doc();
        for (BarStockDocItemDO row : builtItems) {
            row.setDocId(doc.getId());
            docItemMapper.insert(row);
        }

        if (Boolean.TRUE.equals(cmd.approveImmediately()) && canApproveStock()) {
            approveDocInTx(doc.getId());
            return new DocActionResult(doc.getId(), doc.getDocNo(), BarStockDocDO.STATUS_APPROVED);
        }
        return new DocActionResult(doc.getId(), doc.getDocNo(), BarStockDocDO.STATUS_PENDING);
    }

    /** 1.1.3 #9：编辑待审核的采购入库 / 商品出库单据（锁单强验 STATUS_PENDING 且非系统自动单、不跨方向，原地替换明细与总金额） */
    @Transactional(rollbackFor = Exception.class)
    public DocActionResult updateDoc(UpdateDocCmd cmd) {
        if (cmd == null || cmd.docId() == null) throw invalidParamException("请指定要编辑的单据");
        requireStockAccess();
        BarStockDocDO doc = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getId, cmd.docId()).last("FOR UPDATE"));
        if (doc == null) throw invalidParamException("库存单据不存在");
        if (!Objects.equals(doc.getStatus(), BarStockDocDO.STATUS_PENDING)) {
            throw invalidParamException("仅待审核的单据支持编辑修改");
        }
        if (isSystemAutoDoc(doc) || BarStockDocDO.TYPE_PD.equals(doc.getDocType())) {
            throw invalidParamException("该类型单据不支持编辑");
        }
        String type = StrUtil.isBlank(cmd.docType()) ? doc.getDocType() : StrUtil.trim(cmd.docType()).toUpperCase(Locale.ROOT);
        boolean origIn = Objects.equals(doc.getDirection(), BarStockDocDO.DIR_IN);
        if (origIn) {
            requireStockModule("编辑入库单", "stock_in");
        } else {
            requireStockModule("编辑出库单", "stock_out");
        }
        if (origIn && !MANUAL_IN_TYPES.contains(type)) {
            throw invalidParamException("入库单仅支持切换为采购/退领/报溢入库类型");
        }
        if (!origIn && !MANUAL_OUT_TYPES.contains(type)) {
            throw invalidParamException("出库单仅支持切换为退货/报损/领用出库类型");
        }
        if (cmd.items() == null || cmd.items().isEmpty()) {
            throw invalidParamException("请至少保留 1 款商品明细");
        }
        Long supplierId;
        String supplierName;
        if (cmd.supplierId() != null && cmd.supplierId() > 0) {
            BarStockSupplierDO sup = supplierMapper.selectById(cmd.supplierId());
            if (sup == null) throw invalidParamException("所选供应商不存在");
            supplierId = sup.getId();
            supplierName = sup.getName();
        } else if (Boolean.TRUE.equals(cmd.clearSupplier()) || (!BarStockDocDO.TYPE_CG.equals(type) && !BarStockDocDO.TYPE_TH.equals(type))) {
            supplierId = null;
            supplierName = null;
        } else {
            supplierId = doc.getSupplierId();
            supplierName = doc.getSupplierName();
        }
        Set<Long> pids = cmd.items().stream().map(DocItemCmd::productId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (pids.isEmpty()) throw invalidParamException("商品明细不能为空");
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(pids).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        Set<Long> hiddenStockCats = categoryMapper.selectList().stream()
                .filter(c -> Boolean.FALSE.equals(c.getManageStockVisible()))
                .map(BarCategoryDO::getId)
                .collect(Collectors.toSet());
        Map<Long, BarProductSkuDO> skuById = new HashMap<>();
        for (BarProductSkuDO sk : skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>().in(BarProductSkuDO::getProductId, pids))) {
            skuById.put(sk.getId(), sk);
        }
        List<BarStockDocItemDO> builtItems = new ArrayList<>();
        long docTotalFen = 0;
        for (DocItemCmd it : cmd.items()) {
            BarProductDO p = it.productId() == null ? null : prodMap.get(it.productId());
            if (p == null) throw invalidParamException("存在不存在的商品");
            if (!Boolean.TRUE.equals(p.getManageStock()) || (p.getCategoryId() != null && hiddenStockCats.contains(p.getCategoryId()))) {
                throw invalidParamException("商品「" + p.getName() + "」未开启库存管理，无法计入库存单据");
            }
            if (it.qty() == null || it.qty() <= 0 || it.qty() > MAX_DOC_ITEM_QTY) {
                throw invalidParamException("商品「" + p.getName() + "」数量需在 1 到 " + MAX_DOC_ITEM_QTY + " 之间");
            }
            int ratio = 1;
            String unitName = StrUtil.blankToDefault(p.getUnitName(), "支");
            Long skuId = null;
            if (it.skuId() != null && it.skuId() > 0) {
                BarProductSkuDO sk = skuById.get(it.skuId());
                if (sk == null || !p.getId().equals(sk.getProductId())) {
                    throw invalidParamException("所选规格不属于商品「" + p.getName() + "」");
                }
                skuId = sk.getId();
                ratio = sk.getUnitRatio() != null && sk.getUnitRatio() >= 1 ? sk.getUnitRatio() : 1;
                unitName = StrUtil.blankToDefault(sk.getUnitName(), sk.getName());
            }
            long baseQty = Math.multiplyExact(it.qty(), (long) ratio);
            int unitPriceFen;
            long totalPriceFen;
            if (it.totalPriceFen() != null && it.totalPriceFen() >= 0 && (it.unitPriceFen() == null || it.unitPriceFen() <= 0)) {
                totalPriceFen = it.totalPriceFen();
                if (totalPriceFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单行金额过大");
                unitPriceFen = (int) Math.min(Integer.MAX_VALUE, Math.round((double) totalPriceFen / it.qty()));
            } else {
                unitPriceFen = it.unitPriceFen() != null && it.unitPriceFen() > 0 ? it.unitPriceFen() : 0;
                if (unitPriceFen > 100_000_000) throw invalidParamException("单价超出允许上限");
                totalPriceFen = Math.multiplyExact((long) unitPriceFen, it.qty());
                if (totalPriceFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单行金额过大");
            }
            docTotalFen = Math.addExact(docTotalFen, totalPriceFen);
            if (docTotalFen > MAX_DOC_AMOUNT_FEN) throw invalidParamException("单据总金额超出允许上限");

            BarStockDocItemDO row = new BarStockDocItemDO();
            row.setDocId(doc.getId());
            row.setProductId(p.getId());
            row.setProductName(p.getName());
            row.setSkuId(skuId);
            row.setUnitName(unitName);
            row.setUnitRatio(ratio);
            row.setQty(it.qty());
            row.setBaseQty(baseQty);
            row.setUnitPriceFen(unitPriceFen);
            row.setTotalPriceFen(totalPriceFen);
            builtItems.add(row);
        }
        docItemMapper.delete(new LambdaQueryWrapperX<BarStockDocItemDO>().eq(BarStockDocItemDO::getDocId, doc.getId()));
        for (BarStockDocItemDO row : builtItems) {
            docItemMapper.insert(row);
        }
        LambdaUpdateWrapper<BarStockDocDO> uw = new LambdaUpdateWrapper<BarStockDocDO>()
                .eq(BarStockDocDO::getId, doc.getId())
                .set(BarStockDocDO::getDocType, type)
                .set(BarStockDocDO::getSupplierId, supplierId)
                .set(BarStockDocDO::getSupplierName, supplierName)
                .set(BarStockDocDO::getTotalAmountFen, docTotalFen)
                .set(BarStockDocDO::getRemark, StrUtil.trimToNull(cmd.remark()));
        if (cmd.docTime() != null) {
            uw.set(BarStockDocDO::getDocTime, cmd.docTime());
        }
        docMapper.update(null, uw);
        if (Boolean.TRUE.equals(cmd.approveImmediately()) && canApproveStock()) {
            approveDocInTx(doc.getId());
            return new DocActionResult(doc.getId(), doc.getDocNo(), BarStockDocDO.STATUS_APPROVED);
        }
        return new DocActionResult(doc.getId(), doc.getDocNo(), BarStockDocDO.STATUS_PENDING);
    }

    /** 审核单据（FOR UPDATE 锁单据行 + product_id ASC 锁余额行，并发双审绝不加双倍库存；Helium P0-2 禁止直审系统联动单） */
    @Transactional(rollbackFor = Exception.class)
    public void approveDoc(Long docId) {
        requireApproveStock();
        approveDocInTx(docId);
    }

    /** Helium 二轮 P1-4 + 1.6.0 L3 P0-3/P1-6：识别所有系统联动单据（忽略大小写，防 MySQL CI 绕过；含日结 EOD:HS） */
    public static boolean isSystemAutoDoc(BarStockDocDO d) {
        if (d == null || d.getDocType() == null) return false;
        String t = d.getDocType();
        if (BarStockDocDO.TYPE_XS.equals(t) || BarStockDocDO.TYPE_CJ.equals(t) || BarStockDocDO.TYPE_QJ.equals(t)) {
            return true;
        }
        if (BarStockDocDO.TYPE_HS.equals(t)) {
            return StrUtil.startWithIgnoreCase(d.getRequestId(), "EOD:");
        }
        if (BarStockDocDO.TYPE_TL.equals(t)) {
            return d.getShiftId() != null
                    || StrUtil.startWithIgnoreCase(d.getRequestId(), "UQJ:")
                    || StrUtil.startWithIgnoreCase(d.getRequestId(), "RXS:")
                    || StrUtil.startWithIgnoreCase(d.getRequestId(), "EOD:");
        }
        return false;
    }

    private void approveDocInTx(Long docId) {
        BarStockDocDO doc = lockDoc(docId);
        // Helium P0-2 & 二轮 P1-4：严禁通过手工审核接口审核 HS / XS / CJ / QJ / 系统自动 TL 等系统联动单据
        if (!MANUAL_APPROVABLE_TYPES.contains(doc.getDocType()) || isSystemAutoDoc(doc)) {
            throw invalidParamException("系统联动单据「" + doc.getDocNo() + "」不支持手工审核");
        }
        if (!Objects.equals(doc.getStatus(), BarStockDocDO.STATUS_PENDING)) {
            throw invalidParamException("单据「" + doc.getDocNo() + "」状态不是待审核，无法重复审核");
        }
        List<BarStockDocItemDO> items = docItemMapper.selectList(
                new LambdaQueryWrapperX<BarStockDocItemDO>()
                        .eq(BarStockDocItemDO::getDocId, doc.getId())
                        .orderByAsc(BarStockDocItemDO::getId));
        if (items.isEmpty()) {
            throw invalidParamException("单据明细为空");
        }
        Set<Long> prodIds = items.stream().map(BarStockDocItemDO::getProductId).collect(Collectors.toCollection(TreeSet::new));
        Map<Long, BarStockBalanceDO> balMap = lockBalancesAscInTx(doc.getWarehouseId(), prodIds);

        Long opId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        boolean isCheck = BarStockDocDO.TYPE_PD.equals(doc.getDocType());

        for (BarStockDocItemDO it : items) {
            BarStockBalanceDO bal = balMap.get(it.getProductId());
            long before = bal.getQty() == null ? 0L : bal.getQty();
            int beforeCost = bal.getAvgCostFen() == null ? 0 : bal.getAvgCostFen();
            long delta;
            long after;
            if (isCheck) {
                // L3 P2-3：优先按建单时刻固化的账面快照 bookQty 计算盈亏差量 delta 并叠加到当前余额，保留挂起期合法出入库变动
                long refBook = it.getBookQty() != null ? it.getBookQty() : before;
                delta = it.getBaseQty() - refBook;
                after = before + delta;
                docItemMapper.update(null, new LambdaUpdateWrapper<BarStockDocItemDO>()
                        .eq(BarStockDocItemDO::getId, it.getId())
                        .set(BarStockDocItemDO::getBookQty, refBook)
                        .set(BarStockDocItemDO::getDiffQty, delta));
            } else {
                delta = doc.getDirection() >= 0 ? it.getBaseQty() : -it.getBaseQty();
                after = before + delta;
            }
            int nextAvgCost = beforeCost;
            if (BarStockDocDO.TYPE_CG.equals(doc.getDocType()) && it.getBaseQty() > 0 && it.getTotalPriceFen() > 0) {
                // Helium P2-15：快照审核前 avg_cost_fen，反审时精确还原成本均价
                docItemMapper.update(null, new LambdaUpdateWrapper<BarStockDocItemDO>()
                        .eq(BarStockDocItemDO::getId, it.getId())
                        .set(BarStockDocItemDO::getBeforeAvgCostFen, beforeCost));
                int baseUnitCost = (int) Math.min(Integer.MAX_VALUE, Math.round((double) it.getTotalPriceFen() / it.getBaseQty()));
                if (before > 0 && beforeCost > 0) {
                    nextAvgCost = (int) Math.min(Integer.MAX_VALUE, Math.round(((double) before * beforeCost + it.getTotalPriceFen()) / (before + it.getBaseQty())));
                } else {
                    nextAvgCost = baseUnitCost;
                }
            }
            bal.setQty(after);
            bal.setAvgCostFen(nextAvgCost);
            balanceMapper.update(null, new LambdaUpdateWrapper<BarStockBalanceDO>()
                    .eq(BarStockBalanceDO::getId, bal.getId())
                    .set(BarStockBalanceDO::getQty, after)
                    .set(BarStockBalanceDO::getAvgCostFen, nextAvgCost));

            writeLedger(doc.getWarehouseId(), it.getProductId(), it.getProductName(), before, delta, after,
                    doc.getId(), doc.getDocNo(), doc.getDocType(),
                    isCheck ? ("盘点校准（账面 " + before + " -> 实盘 " + after + "）") : docTypeLabel(doc.getDocType()),
                    opId, now);
        }

        docMapper.update(null, new LambdaUpdateWrapper<BarStockDocDO>()
                .eq(BarStockDocDO::getId, doc.getId())
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING)
                .set(BarStockDocDO::getStatus, BarStockDocDO.STATUS_APPROVED)
                .set(BarStockDocDO::getAuditedBy, opId)
                .set(BarStockDocDO::getAuditedAt, now));
        opLogService.record(BarStaffOpLogDO.ACT_STOCK, doc.getId(), "审核库存单「" + doc.getDocNo() + "」");
    }

    /** 撤销审核（Helium P0-2：HS 单反审直接作废 STATUS_CANCELED 杜绝二次审核双入；CG 单反审精确还原 beforeAvgCostFen） */
    @Transactional(rollbackFor = Exception.class)
    public void unapproveDoc(Long docId) {
        requireApproveStock();
        BarStockDocDO doc = lockDoc(docId);
        if (!Objects.equals(doc.getStatus(), BarStockDocDO.STATUS_APPROVED)) {
            throw invalidParamException("单据「" + doc.getDocNo() + "」不是已审核状态，无法撤销审核");
        }
        if (isSystemAutoDoc(doc)) {
            throw invalidParamException("系统联动单据「" + doc.getDocNo() + "」不支持直接反审");
        }
        boolean isHs = BarStockDocDO.TYPE_HS.equals(doc.getDocType());
        if (isHs) {
            // 严格遵守 doc -> recycle_item(id ASC) -> balance(product_id ASC)
            wineRecycleService.releaseInDocIdInTx(doc.getId());
        }
        // Helium 二轮 P1-5：逆序 id DESC 冲回明细与还原 beforeAvgCostFen，确保同一 CG 单包含同商品多行时精确落回审核前最初均价
        List<BarStockDocItemDO> items = docItemMapper.selectList(
                new LambdaQueryWrapperX<BarStockDocItemDO>()
                        .eq(BarStockDocItemDO::getDocId, doc.getId())
                        .orderByDesc(BarStockDocItemDO::getId));
        Set<Long> prodIds = items.stream().map(BarStockDocItemDO::getProductId).collect(Collectors.toCollection(TreeSet::new));
        Map<Long, BarStockBalanceDO> balMap = lockBalancesAscInTx(doc.getWarehouseId(), prodIds);

        Long opId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        boolean isCheck = BarStockDocDO.TYPE_PD.equals(doc.getDocType());
        boolean isCg = BarStockDocDO.TYPE_CG.equals(doc.getDocType());
        // 1.1.0 L3 P1-3：反审采购单 CG 前严格校验 LIFO——同库房同商品若存在更晚审核的已审 CG 单，硬拦截要求先按逆序反审较晚采购单，严防回写旧均价抹掉后续采购成本！
        if (isCg && !prodIds.isEmpty()) {
            LambdaQueryWrapperX<BarStockDocDO> laterQ = new LambdaQueryWrapperX<>();
            laterQ.eq(BarStockDocDO::getWarehouseId, doc.getWarehouseId())
                    .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_CG)
                    .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_APPROVED)
                    .ne(BarStockDocDO::getId, doc.getId());
            if (doc.getAuditedAt() != null) {
                LocalDateTime curAud = doc.getAuditedAt();
                Long curId = doc.getId();
                laterQ.and(w -> w.gt(BarStockDocDO::getAuditedAt, curAud)
                        .or(w2 -> w2.eq(BarStockDocDO::getAuditedAt, curAud).gt(BarStockDocDO::getId, curId)));
            } else {
                laterQ.gt(BarStockDocDO::getId, doc.getId());
            }
            List<BarStockDocDO> laterCgDocs = docMapper.selectList(laterQ);
            if (!laterCgDocs.isEmpty()) {
                Map<Long, String> laterNoMap = laterCgDocs.stream()
                        .collect(Collectors.toMap(BarStockDocDO::getId, BarStockDocDO::getDocNo, (a, b) -> a));
                BarStockDocItemDO conflict = docItemMapper.selectOne(new LambdaQueryWrapperX<BarStockDocItemDO>()
                        .in(BarStockDocItemDO::getDocId, laterNoMap.keySet())
                        .in(BarStockDocItemDO::getProductId, prodIds)
                        .last("LIMIT 1"));
                if (conflict != null) {
                    throw invalidParamException("商品「" + conflict.getProductName() + "」存在更晚审核的采购入库单「"
                            + laterNoMap.getOrDefault(conflict.getDocId(), "") + "」，请先按逆序撤销较晚采购单后再反审本单");
                }
            }
        }

        for (BarStockDocItemDO it : items) {
            BarStockBalanceDO bal = balMap.get(it.getProductId());
            long before = bal.getQty() == null ? 0L : bal.getQty();
            long origDelta = isCheck ? (it.getDiffQty() == null ? 0L : it.getDiffQty())
                    : (doc.getDirection() >= 0 ? it.getBaseQty() : -it.getBaseQty());
            long revDelta = -origDelta;
            long after = before + revDelta;
            bal.setQty(after);
            LambdaUpdateWrapper<BarStockBalanceDO> balUw = new LambdaUpdateWrapper<BarStockBalanceDO>()
                    .eq(BarStockBalanceDO::getId, bal.getId())
                    .set(BarStockBalanceDO::getQty, after);
            if (isCg && it.getBeforeAvgCostFen() != null) {
                bal.setAvgCostFen(it.getBeforeAvgCostFen());
                balUw.set(BarStockBalanceDO::getAvgCostFen, it.getBeforeAvgCostFen());
            }
            balanceMapper.update(null, balUw);
            writeLedger(doc.getWarehouseId(), it.getProductId(), it.getProductName(), before, revDelta, after,
                    doc.getId(), doc.getDocNo(), doc.getDocType(), "反审冲回 " + doc.getDocNo(), opId, now);
        }
        if (isHs) {
            // Helium P0-2：HS 反审直接作废（STATUS_CANCELED），不可再被手工审核导致回收酒水双入库
            docMapper.update(null, new LambdaUpdateWrapper<BarStockDocDO>()
                    .eq(BarStockDocDO::getId, doc.getId())
                    .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_APPROVED)
                    .set(BarStockDocDO::getStatus, BarStockDocDO.STATUS_CANCELED)
                    .set(BarStockDocDO::getCanceledBy, opId)
                    .set(BarStockDocDO::getCanceledAt, now));
        } else {
            docMapper.update(null, new LambdaUpdateWrapper<BarStockDocDO>()
                    .eq(BarStockDocDO::getId, doc.getId())
                    .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_APPROVED)
                    .set(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING)
                    .set(BarStockDocDO::getAuditedBy, null)
                    .set(BarStockDocDO::getAuditedAt, null));
        }
        opLogService.record(BarStaffOpLogDO.ACT_STOCK, doc.getId(), "反审库存单「" + doc.getDocNo() + "」");
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelDoc(Long docId) {
        BarStockDocDO doc = lockDoc(docId);
        if (!Objects.equals(doc.getStatus(), BarStockDocDO.STATUS_PENDING)) {
            throw invalidParamException("仅待审核单据可直接取消/作废，已审核单据请先撤销审核");
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        if (!canApproveStock() && !Objects.equals(doc.getCreatedBy(), meId)) {
            throw exception(PERM_DENIED, "取消他人待审单据");
        }
        docMapper.update(null, new LambdaUpdateWrapper<BarStockDocDO>()
                .eq(BarStockDocDO::getId, doc.getId())
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING)
                .set(BarStockDocDO::getStatus, BarStockDocDO.STATUS_CANCELED)
                .set(BarStockDocDO::getCanceledBy, meId)
                .set(BarStockDocDO::getCanceledAt, LocalDateTime.now()));
    }

    // ========== 日结（XS / CJ / HS）、取酒（QJ）、撤销取酒冲回联动入口 ==========

    /** 1.1.0 Batch 3：收银员日结交班前硬校验——存在待审 PD 盘点单必须拦截 */
    public void requireNoPendingCheckDoc() {
        long pending = docMapper.selectCount(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_PD)
                .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_PENDING));
        if (pending > 0) {
            throw invalidParamException("存在未审核盘点单，请先审核或取消盘点");
        }
    }

    /** 1.1.0 L3 rc3 P2：无班次时存酒/存酒审核通过立即生成幂等 CJ 入库单（与 QJ 严格对称，零 AB-BA 死锁） */
    public void recordWineStoreInTx(Map<Long, Long> productQtyMap, String remark, String reqKey) {
        if (productQtyMap == null || productQtyMap.isEmpty()) return;
        Map<Long, BarProductDO> managed = productMapper.selectBatchIds(productQtyMap.keySet()).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        if (managed.isEmpty()) return;
        Map<Long, Long> filtered = new TreeMap<>();
        for (Map.Entry<Long, Long> e : productQtyMap.entrySet()) {
            if (managed.containsKey(e.getKey()) && e.getValue() != null && e.getValue() > 0) {
                filtered.put(e.getKey(), e.getValue());
            }
        }
        if (filtered.isEmpty()) return;
        createAndApproveAutoDocInTx(BarStockDocDO.TYPE_CJ, BarStockDocDO.DIR_IN, null, null,
                filtered, managed, StrUtil.blankToDefault(remark, "存酒自动入库"), reqKey);
    }

    /** 1.1.0 Batch 3：BarWineService 整支取酒核销时自动生成已生效 QJ 出库单 */
    public void recordWineTakeOutInTx(Map<Long, Long> productQtyMap, String remark, String reqKey) {
        if (productQtyMap == null || productQtyMap.isEmpty()) return;
        Map<Long, BarProductDO> managed = productMapper.selectBatchIds(productQtyMap.keySet()).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        if (managed.isEmpty()) return;
        Map<Long, Long> filtered = new TreeMap<>();
        for (Map.Entry<Long, Long> e : productQtyMap.entrySet()) {
            if (managed.containsKey(e.getKey()) && e.getValue() != null && e.getValue() > 0) {
                filtered.put(e.getKey(), e.getValue());
            }
        }
        if (filtered.isEmpty()) return;
        createAndApproveAutoDocInTx(BarStockDocDO.TYPE_QJ, BarStockDocDO.DIR_OUT, null, null,
                filtered, managed, StrUtil.blankToDefault(remark, "存酒整支取出自动出库"), reqKey);
    }

    /** 1.1.4 #1：结账瞬间按库存快照（含 unitRatio 换算，如 1 打 = 12 支）实时幂等扣减 XS 销售出库（叶锁 bar_stock_balance ASC，零死锁） */
    public void recordSaleSettleInTx(BarOrderSettleDO settle) {
        if (settle == null || settle.getId() == null) return;
        Map<Long, Long> snap = parseStockSnapshot(settle.getStockSnapshotJson());
        if (snap.isEmpty()) return;
        Map<Long, BarProductDO> managed = productMapper.selectBatchIds(snap.keySet()).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        if (managed.isEmpty()) return;
        Map<Long, Long> xsOut = new TreeMap<>();
        for (Map.Entry<Long, Long> e : snap.entrySet()) {
            if (managed.containsKey(e.getKey()) && e.getValue() != null && e.getValue() > 0) {
                xsOut.put(e.getKey(), e.getValue());
            }
        }
        if (xsOut.isEmpty()) return;
        String label = StrUtil.isNotBlank(settle.getTableNo()) ? (settle.getTableNo() + "桌") : ("订单#" + settle.getOrderId());
        createAndApproveAutoDocInTx(BarStockDocDO.TYPE_XS, BarStockDocDO.DIR_OUT, null, null,
                xsOut, managed, "结账销售出库（" + label + " · 结清#" + settle.getId() + "）", "XS:" + settle.getId());
    }

    /**
     * 1.5.0 Slice 1（Carbon P0-1 锁序加固）：同一事务内连续结清多张订单前，先收集全部涉及管控库存商品并严格按 product_id ASC
     * 一次性预锁 bar_stock_balance，彻底消除 Order1(P200) -> Order2(P100) 与并发入库/结账的 AB-BA 死锁。
     */
    public void prelockSaleSettleOrdersInTx(Collection<Long> orderIds) {
        // 1.6.0 #16：结账不再实时过账库存，保留空操作签名兼容既有调用方
    }

    public record ReopenPair(BarOrderSettleDO reopenSettle, BarOrderSettleDO origSettle) {}

    private record PreparedReopenReturn(BarOrderSettleDO reopenSettle, String requestId, Map<Long, Long> tlIn,
                                        Map<Long, BarProductDO> prodMap) {}

    private static boolean isReservedAutoRequestId(String rid) {
        if (rid == null) return false;
        String u = rid.trim().toUpperCase(Locale.ROOT);
        return u.startsWith("XS:") || u.startsWith("RXS:") || u.startsWith("UQJ:")
                || u.startsWith("CJW:") || u.startsWith("HS:") || u.startsWith("QJ:") || u.startsWith("EOD:");
    }

    /** 1.1.4 P0-2 & P1-2：解析反结账待冲回快照与精确幂等键（兼容签单挂账回款后再反结账，以及历史班次 XS 按明细商品核验防虚增） */
    private PreparedReopenReturn prepareSaleReopenReturn(BarOrderSettleDO reopenSettle, BarOrderSettleDO origSettle) {
        if (reopenSettle == null || reopenSettle.getId() == null || origSettle == null || origSettle.getId() == null) {
            return null;
        }
        BarOrderSettleDO stockSource = origSettle;
        String reqKey = "RXS:" + reopenSettle.getId();
        Map<Long, Long> snap = parseStockSnapshot(
                reopenSettle.getStockSnapshotJson() != null ? reopenSettle.getStockSnapshotJson() : origSettle.getStockSnapshotJson());
        // 1.1.4 P0-2：签单回款补记结算行(origSettle)快照为"{}"，须回溯同一结清周期内最早的签单结清行(creditPending=true)
        if (snap.isEmpty() && origSettle.getOrderId() != null) {
            BarOrderSettleDO creditOrigin = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                    .eq(BarOrderSettleDO::getOrderId, origSettle.getOrderId())
                    .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                    .eq(BarOrderSettleDO::getCreditPending, true)
                    .lt(BarOrderSettleDO::getId, origSettle.getId())
                    .orderByDesc(BarOrderSettleDO::getId)
                    .last("LIMIT 1"));
            if (creditOrigin != null) {
                long reopenedBetween = settleMapper.selectCount(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .eq(BarOrderSettleDO::getOrderId, origSettle.getOrderId())
                        .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_REOPEN)
                        .gt(BarOrderSettleDO::getId, creditOrigin.getId())
                        .lt(BarOrderSettleDO::getId, origSettle.getId()));
                if (reopenedBetween == 0) {
                    Map<Long, Long> creditSnap = parseStockSnapshot(creditOrigin.getStockSnapshotJson());
                    if (!creditSnap.isEmpty()) {
                        stockSource = creditOrigin;
                        snap = creditSnap;
                        reqKey = "RXS:C:" + creditOrigin.getId();
                    }
                }
            }
        }
        if (snap.isEmpty()) return null;

        boolean hasRealtimeXs = findDocByRequestId("XS:" + stockSource.getId()) != null;
        Set<Long> allowedPids = null;
        if (!hasRealtimeXs) {
            if (stockSource.getShiftId() == null) return null;
            BarStockDocDO shiftXs = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getShiftId, stockSource.getShiftId())
                    .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_XS)
                    .last("LIMIT 1"));
            if (shiftXs == null) return null;
            // 1.1.4 P1-2：历史班次 XS 仅冲回原 XS 单据明细里实际扣过的商品，杜绝切换 manageStock 导致虚增库存
            allowedPids = docItemMapper.selectList(new LambdaQueryWrapperX<BarStockDocItemDO>()
                            .eq(BarStockDocItemDO::getDocId, shiftXs.getId())
                            .select(BarStockDocItemDO::getProductId))
                    .stream().map(BarStockDocItemDO::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (allowedPids.isEmpty()) return null;
        }
        Map<Long, Long> tlIn = new TreeMap<>();
        for (Map.Entry<Long, Long> e : snap.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0 && (allowedPids == null || allowedPids.contains(e.getKey()))) {
                tlIn.put(e.getKey(), e.getValue());
            }
        }
        if (tlIn.isEmpty()) return null;
        Map<Long, BarProductDO> prodMap = productMapper.selectBatchIds(tlIn.keySet()).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        return new PreparedReopenReturn(reopenSettle, reqKey, tlIn, prodMap);
    }

    /** 1.1.4 #1：反结账瞬间实时幂等生成 TL 冲回单 */
    public void recordSaleReopenInTx(BarOrderSettleDO reopenSettle, BarOrderSettleDO origSettle) {
        recordSaleReopensBatchInTx(List.of(new ReopenPair(reopenSettle, origSettle)));
    }

    /** 1.1.4 P1-1：转单涉及双已结清单同时反结账时，合并所有涉及商品按 product_id ASC 一次性预锁 bar_stock_balance，彻底杜绝 AB-BA 死锁 */
    public void recordSaleReopensBatchInTx(List<ReopenPair> pairs) {
        if (pairs == null || pairs.isEmpty()) return;
        List<PreparedReopenReturn> ready = new ArrayList<>();
        Set<Long> allPids = new TreeSet<>();
        for (ReopenPair pair : pairs) {
            if (pair == null) continue;
            PreparedReopenReturn prep = prepareSaleReopenReturn(pair.reopenSettle(), pair.origSettle());
            if (prep != null) {
                ready.add(prep);
                allPids.addAll(prep.tlIn().keySet());
            }
        }
        if (ready.isEmpty()) return;
        if (ready.size() > 1 && !allPids.isEmpty()) {
            Long whId = resolveWarehouseId(null);
            if (whId != null) {
                lockBalancesAscInTx(whId, allPids);
            }
        }
        for (PreparedReopenReturn prep : ready) {
            BarOrderSettleDO rs = prep.reopenSettle();
            String label = StrUtil.isNotBlank(rs.getTableNo()) ? (rs.getTableNo() + "桌") : ("订单#" + rs.getOrderId());
            createAndApproveAutoDocInTx(BarStockDocDO.TYPE_TL, BarStockDocDO.DIR_IN, null, null,
                    prep.tlIn(), prep.prodMap(), "反结账销售冲回（" + label + " · 反结#" + rs.getId() + "）", prep.requestId());
        }
    }

    /** 1.1.0 Batch 3 Helium P1-8：撤销整支取酒（undoTake）时按原取酒日志 ID 幂等加回库存，严防再次取出双扣 */
    public void recordWineUndoTakeInTx(Long productId, Long takeLogId, String remark) {
        if (productId == null || takeLogId == null) return;
        BarProductDO p = productMapper.selectById(productId);
        if (p == null || !Boolean.TRUE.equals(p.getManageStock())) return;
        createAndApproveAutoDocInTx(BarStockDocDO.TYPE_TL, BarStockDocDO.DIR_IN, null, null,
                Map.of(productId, 1L), Map.of(productId, p),
                StrUtil.blankToDefault(remark, "撤销整支取酒库存冲回"), "UQJ:" + takeLogId);
    }

    /** 1.6.0 #16（Carbon P2-1 修复）：下推 SQL GROUP BY biz_date 查询区间内有库存业务的营业日，消除全表对象拉取 */
    public Set<LocalDate> findStockActiveBizDates(LocalDate from, LocalDate to) {
        Set<LocalDate> out = new TreeSet<>();
        if (from == null || to == null || from.isAfter(to)) {
            return out;
        }
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BarOrderSettleDO> sq =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        sq.select("biz_date").ge("biz_date", from).le("biz_date", to).groupBy("biz_date");
        for (BarOrderSettleDO st : settleMapper.selectList(sq)) {
            if (st != null && st.getBizDate() != null) {
                out.add(st.getBizDate());
            }
        }
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BarWineLogDO> wq =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        wq.select("biz_date")
                .ge("biz_date", from).le("biz_date", to)
                .in("type", BarWineLogDO.TYPE_STORE, BarWineLogDO.TYPE_TAKE,
                        BarWineLogDO.TYPE_EDIT, BarWineLogDO.TYPE_UNDO_TAKE)
                .groupBy("biz_date");
        for (BarWineLogDO wl : wineLogMapper.selectList(wq)) {
            if (wl != null && wl.getBizDate() != null) {
                out.add(wl.getBizDate());
            }
        }
        return out;
    }

    /** 1.6.0 #16：单日日结统一生成库存单据（HS / XS / TL / CJ / QJ / 跨日撤销取酒 UQJ） */
    public void onDailyCloseInTx(LocalDate bizDate) {
        if (bizDate == null) return;
        onDailyCloseRangeInTx(List.of(bizDate), bizDate);
    }

    private record DailyCloseDayPlan(LocalDate bizDate, Map<Long, Long> xsOut, Map<Long, Long> tlIn,
                                     Map<Long, Long> cjQty, Map<Long, Long> qjQty, Map<Long, Long> uqjIn,
                                     List<Long> cjLogIds, List<Long> qjLogIds, List<Long> uqjLogIds) {}

    /**
     * 1.6.0 #16（L3 双红队全量加固）：单日日结与多日一键补日结统一入口。
     * 1. 先锁 bar_wine_recycle(id ASC) -> bar_wine_recycle_item(id ASC) 准备 HS；
     * 2. 按区间批量预取 bar_order_settle / bar_wine_log / 已存在 EOD 单据（0 按天 N+1），
     *    锚点日 recycleBizDate 始终独立兜底未落账跨日 UQJ（绝不因 lastCloseDate 已日结被过滤吞单，无 30 天截断）；
     * 3. 严格证明 CJ 真实入账后才允许对称出库 QJ（杜绝开关切换与旧开关 OR 导致的虚扣），同时覆盖整支破封（100% -> <100%）与回存破封；
     * 4. 一次性按 product_id ASC 预锁全部 bar_stock_balance，原子建单并回填 bar_wine_log.stock_doc_id（跳过无需生单的撤取标 0L 保持索引常小）。
     */
    public void onDailyCloseRangeInTx(List<LocalDate> bizDates, LocalDate recycleBizDate) {
        List<LocalDate> sortedDays = bizDates == null ? List.of() : bizDates.stream()
                .filter(Objects::nonNull).distinct().sorted().toList();
        if (sortedDays.isEmpty() && recycleBizDate == null) {
            return;
        }

        // 1) 必须最先准备 HS（锁 bar_wine_recycle -> bar_wine_recycle_item，严格位于 bar_stock_balance 之前）
        BarWineRecycleService.PreparedRecycleStockIn hsPrep = null;
        if (recycleBizDate != null && findDocByRequestId("EOD:HS:" + recycleBizDate) == null) {
            hsPrep = wineRecycleService.prepareRemainingForDailyCloseInTx();
        }

        // 2) 批量预取区间内业务数据与全量未落账撤取日志（零按天 N+1，零 30 天截断）
        LocalDate maxUqjDate = recycleBizDate;
        if (!sortedDays.isEmpty()) {
            LocalDate lastSorted = sortedDays.get(sortedDays.size() - 1);
            if (maxUqjDate == null || lastSorted.isAfter(maxUqjDate)) {
                maxUqjDate = lastSorted;
            }
        }
        List<BarWineLogDO> allUnpostedUndos = maxUqjDate == null ? List.of()
                : wineLogMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                        .eq(BarWineLogDO::getType, BarWineLogDO.TYPE_UNDO_TAKE)
                        .isNull(BarWineLogDO::getStockDocId)
                        .le(BarWineLogDO::getBizDate, maxUqjDate)
                        .orderByAsc(BarWineLogDO::getId));

        Set<LocalDate> planDaysSet = new TreeSet<>(sortedDays);
        boolean anchorUqjOnly = false;
        if (recycleBizDate != null && !planDaysSet.contains(recycleBizDate) && !allUnpostedUndos.isEmpty()) {
            planDaysSet.add(recycleBizDate);
            anchorUqjOnly = true;
        }
        List<LocalDate> effectiveDays = new ArrayList<>(planDaysSet);

        Set<String> existingEodKeys = new HashSet<>();
        if (!effectiveDays.isEmpty()) {
            List<String> eodKeyList = new ArrayList<>(effectiveDays.size() * 5);
            for (LocalDate d : effectiveDays) {
                eodKeyList.add("EOD:XS:" + d);
                eodKeyList.add("EOD:TL:" + d);
                eodKeyList.add("EOD:CJ:" + d);
                eodKeyList.add("EOD:QJ:" + d);
                eodKeyList.add("EOD:UQJ:" + d);
            }
            for (int fromIdx = 0; fromIdx < eodKeyList.size(); fromIdx += 500) {
                List<String> chunk = eodKeyList.subList(fromIdx, Math.min(fromIdx + 500, eodKeyList.size()));
                for (BarStockDocDO doc : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getRequestId)
                        .in(BarStockDocDO::getRequestId, chunk))) {
                    if (doc != null && doc.getRequestId() != null) {
                        existingEodKeys.add(doc.getRequestId().toUpperCase(Locale.ROOT));
                    }
                }
            }
        }

        Map<LocalDate, List<BarOrderSettleDO>> settlesByDay = new HashMap<>();
        Map<LocalDate, List<BarWineLogDO>> wineLogsByDay = new HashMap<>();
        if (!sortedDays.isEmpty()) {
            for (int fromIdx = 0; fromIdx < sortedDays.size(); fromIdx += 200) {
                List<LocalDate> dayChunk = sortedDays.subList(fromIdx, Math.min(fromIdx + 200, sortedDays.size()));
                for (BarOrderSettleDO st : settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .in(BarOrderSettleDO::getBizDate, dayChunk)
                        .orderByAsc(BarOrderSettleDO::getId))) {
                    if (st != null && st.getBizDate() != null) {
                        settlesByDay.computeIfAbsent(st.getBizDate(), k -> new ArrayList<>()).add(st);
                    }
                }
                for (BarWineLogDO wl : wineLogMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                        .in(BarWineLogDO::getBizDate, dayChunk)
                        .in(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE, BarWineLogDO.TYPE_TAKE, BarWineLogDO.TYPE_EDIT)
                        .isNull(BarWineLogDO::getStockDocId)
                        .orderByAsc(BarWineLogDO::getId))) {
                    if (wl != null && wl.getBizDate() != null) {
                        wineLogsByDay.computeIfAbsent(wl.getBizDate(), k -> new ArrayList<>()).add(wl);
                    }
                }
            }
        }

        // 3) 纯查询汇总每个营业日的销售净出库/冲回（XS/TL）与整支存取酒（CJ/QJ/跨日UQJ）
        List<DailyCloseDayPlan> plans = new ArrayList<>();
        Set<Long> allPids = new TreeSet<>();
        if (hsPrep != null) {
            allPids.addAll(hsPrep.qtyByProd().keySet());
        }
        Set<Long> claimedUqjLogIds = new HashSet<>();
        Set<Long> postedCjWineIdsInRun = new HashSet<>();
        List<Long> skippedWineLogIds = new ArrayList<>();
        for (LocalDate d : effectiveDays) {
            boolean uqjOnlyDay = anchorUqjOnly && d.equals(recycleBizDate);
            Map<Long, Long> xsOut = new TreeMap<>();
            Map<Long, Long> tlIn = new TreeMap<>();
            if (!uqjOnlyDay) {
                prepareDailyCloseSalesForDay(d, settlesByDay.getOrDefault(d, List.of()), existingEodKeys, xsOut, tlIn);
            }

            Map<Long, Long> cjQty = new TreeMap<>();
            Map<Long, Long> qjQty = new TreeMap<>();
            Map<Long, Long> uqjIn = new TreeMap<>();
            List<Long> cjLogIds = new ArrayList<>();
            List<Long> qjLogIds = new ArrayList<>();
            List<Long> uqjLogIds = new ArrayList<>();
            List<BarWineLogDO> dayWineLogs = uqjOnlyDay ? List.of() : wineLogsByDay.getOrDefault(d, List.of());
            List<BarWineLogDO> dayUndos = allUnpostedUndos.stream()
                    .filter(u -> u.getId() != null && !claimedUqjLogIds.contains(u.getId())
                            && u.getBizDate() != null && !u.getBizDate().isAfter(d))
                    .toList();
            prepareDailyCloseWineForDay(d, dayWineLogs, dayUndos, existingEodKeys, !uqjOnlyDay,
                    cjQty, qjQty, uqjIn, cjLogIds, qjLogIds, uqjLogIds,
                    claimedUqjLogIds, postedCjWineIdsInRun, skippedWineLogIds);

            if (!xsOut.isEmpty() || !tlIn.isEmpty() || !cjQty.isEmpty() || !qjQty.isEmpty() || !uqjIn.isEmpty()) {
                plans.add(new DailyCloseDayPlan(d, xsOut, tlIn, cjQty, qjQty, uqjIn, cjLogIds, qjLogIds, uqjLogIds));
                allPids.addAll(xsOut.keySet());
                allPids.addAll(tlIn.keySet());
                allPids.addAll(cjQty.keySet());
                allPids.addAll(qjQty.keySet());
                allPids.addAll(uqjIn.keySet());
            }
        }
        if (hsPrep == null && plans.isEmpty()) {
            if (!skippedWineLogIds.isEmpty()) {
                stampWineLogStockDocIdInTx(skippedWineLogIds, 0L);
            }
            return;
        }

        Long whId = resolveWarehouseId(null);
        if (whId == null) {
            return;
        }
        Map<Long, BarProductDO> prodMap = allPids.isEmpty() ? Map.of()
                : productMapper.selectBatchIds(allPids).stream()
                .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));

        // 4) 跨单据、跨多日一次性按 product_id ASC 预锁全部 bar_stock_balance，彻底杜绝 AB-BA 死锁
        if (!allPids.isEmpty()) {
            lockBalancesAscInTx(whId, allPids);
        }

        // 5) 原子生成并过账各类日结统一库存单
        if (hsPrep != null && recycleBizDate != null) {
            AutoDocResult hsRes = createAndApproveAutoDocWithFlagInTx(
                    BarStockDocDO.TYPE_HS, BarStockDocDO.DIR_IN, whId, null,
                    hsPrep.qtyByProd(), hsPrep.prodMap(),
                    "日结统一回收入库（" + recycleBizDate + "）", "EOD:HS:" + recycleBizDate, recycleBizDate);
            if (hsRes != null && !hsRes.existed()) {
                wineRecycleService.stampInDocIdInTx(hsPrep.items(), hsRes.doc().getId(), hsRes.doc().getDocNo());
            }
        }
        for (DailyCloseDayPlan plan : plans) {
            LocalDate d = plan.bizDate();
            if (!plan.xsOut().isEmpty()) {
                createAndApproveAutoDocWithFlagInTx(
                        BarStockDocDO.TYPE_XS, BarStockDocDO.DIR_OUT, whId, null,
                        plan.xsOut(), prodMap, "日结销售出库（" + d + "）", "EOD:XS:" + d, d);
            }
            if (!plan.tlIn().isEmpty()) {
                createAndApproveAutoDocWithFlagInTx(
                        BarStockDocDO.TYPE_TL, BarStockDocDO.DIR_IN, whId, null,
                        plan.tlIn(), prodMap, "日结反结账冲回（" + d + "）", "EOD:TL:" + d, d);
            }
            if (!plan.cjQty().isEmpty()) {
                AutoDocResult cjRes = createAndApproveAutoDocWithFlagInTx(
                        BarStockDocDO.TYPE_CJ, BarStockDocDO.DIR_IN, whId, null,
                        plan.cjQty(), prodMap, "日结存酒入库（" + d + "）", "EOD:CJ:" + d, d);
                if (cjRes != null && !cjRes.existed() && cjRes.doc() != null) {
                    stampWineLogStockDocIdInTx(plan.cjLogIds(), cjRes.doc().getId());
                }
            }
            if (!plan.qjQty().isEmpty()) {
                AutoDocResult qjRes = createAndApproveAutoDocWithFlagInTx(
                        BarStockDocDO.TYPE_QJ, BarStockDocDO.DIR_OUT, whId, null,
                        plan.qjQty(), prodMap, "日结取酒出库（" + d + "）", "EOD:QJ:" + d, d);
                if (qjRes != null && !qjRes.existed() && qjRes.doc() != null) {
                    stampWineLogStockDocIdInTx(plan.qjLogIds(), qjRes.doc().getId());
                }
            }
            if (!plan.uqjIn().isEmpty()) {
                AutoDocResult uqjRes = createAndApproveAutoDocWithFlagInTx(
                        BarStockDocDO.TYPE_TL, BarStockDocDO.DIR_IN, whId, null,
                        plan.uqjIn(), prodMap, "日结跨日撤销取酒冲回（" + d + "）", "EOD:UQJ:" + d, d);
                if (uqjRes != null && !uqjRes.existed() && uqjRes.doc() != null) {
                    stampWineLogStockDocIdInTx(plan.uqjLogIds(), uqjRes.doc().getId());
                }
            }
        }
        if (!skippedWineLogIds.isEmpty()) {
            stampWineLogStockDocIdInTx(skippedWineLogIds, 0L);
        }
    }

    private void stampWineLogStockDocIdInTx(List<Long> logIds, Long docId) {
        if (logIds == null || logIds.isEmpty() || docId == null) return;
        List<Long> sorted = logIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (sorted.isEmpty()) return;
        wineLogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarWineLogDO>()
                .in(BarWineLogDO::getId, sorted)
                .isNull(BarWineLogDO::getStockDocId)
                .set(BarWineLogDO::getStockDocId, docId));
    }

    private void prepareDailyCloseSalesForDay(LocalDate bizDate, List<BarOrderSettleDO> settles,
                                              Set<String> existingEodKeys,
                                              Map<Long, Long> xsOut, Map<Long, Long> tlIn) {
        boolean needXs = !existingEodKeys.contains(("EOD:XS:" + bizDate).toUpperCase(Locale.ROOT));
        boolean needTl = !existingEodKeys.contains(("EOD:TL:" + bizDate).toUpperCase(Locale.ROOT));
        if ((!needXs && !needTl) || settles == null || settles.isEmpty()) {
            return;
        }
        Set<String> rtKeys = new HashSet<>();
        Set<Long> shiftIds = new HashSet<>();
        for (BarOrderSettleDO st : settles) {
            if (st.getId() != null) {
                if (BarSettleService.isSettle(st)) rtKeys.add("XS:" + st.getId());
                else if (BarSettleService.isReopen(st)) rtKeys.add("RXS:" + st.getId());
            }
            if (st.getShiftId() != null) {
                shiftIds.add(st.getShiftId());
            }
        }
        Set<String> postedRtKeys = rtKeys.isEmpty() ? Set.of()
                : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getRequestId)
                        .in(BarStockDocDO::getRequestId, rtKeys))
                .stream().map(BarStockDocDO::getRequestId).filter(Objects::nonNull)
                .map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        Set<Long> postedLegacyShiftXs = shiftIds.isEmpty() ? Set.of()
                : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getShiftId)
                        .in(BarStockDocDO::getShiftId, shiftIds)
                        .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_XS))
                .stream().map(BarStockDocDO::getShiftId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, Long> netOutByProd = new TreeMap<>();
        List<BarOrderSettleDO> legacyFallback = new ArrayList<>();
        for (BarOrderSettleDO st : settles) {
            boolean isSettle = BarSettleService.isSettle(st);
            boolean isReopen = BarSettleService.isReopen(st);
            if (!isSettle && !isReopen) continue;
            if (isSettle && st.getId() != null && postedRtKeys.contains("XS:" + st.getId())) continue;
            if (isReopen && st.getId() != null && postedRtKeys.contains("RXS:" + st.getId())) continue;
            if (st.getShiftId() != null && postedLegacyShiftXs.contains(st.getShiftId())) continue;
            int sign = isSettle ? 1 : -1;
            if (st.getStockSnapshotJson() != null) {
                Map<Long, Long> snap = parseStockSnapshot(st.getStockSnapshotJson());
                // 兼容签单回款补记结算行（stockSnapshotJson="{}"）被反结账：回溯同一结清周期内最早的签单首结行 S_credit 冲回净额
                if (isReopen && snap.isEmpty() && st.getRefId() != null) {
                    snap = resolveCreditRepaidReopenSnapshot(st);
                }
                for (Map.Entry<Long, Long> e : snap.entrySet()) {
                    netOutByProd.merge(e.getKey(), sign * e.getValue(), Long::sum);
                }
            } else {
                legacyFallback.add(st);
            }
        }
        if (!legacyFallback.isEmpty()) {
            accumulateLegacySettles(legacyFallback, netOutByProd);
        }
        if (netOutByProd.isEmpty()) {
            return;
        }
        Set<Long> candPids = netOutByProd.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue() != 0L)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        if (candPids.isEmpty()) {
            return;
        }
        Set<Long> managedIds = productMapper.selectBatchIds(candPids).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .map(BarProductDO::getId).collect(Collectors.toSet());
        for (Map.Entry<Long, Long> e : netOutByProd.entrySet()) {
            long v = e.getValue() == null ? 0L : e.getValue();
            if (v == 0L || !managedIds.contains(e.getKey())) continue;
            if (v > 0 && needXs) {
                xsOut.put(e.getKey(), v);
            } else if (v < 0 && needTl) {
                tlIn.put(e.getKey(), -v);
            }
        }
    }

    private Map<Long, Long> resolveCreditRepaidReopenSnapshot(BarOrderSettleDO reopenSettle) {
        BarOrderSettleDO origSettle = settleMapper.selectById(reopenSettle.getRefId());
        if (origSettle == null || origSettle.getOrderId() == null || Boolean.TRUE.equals(origSettle.getCreditPending())) {
            return Map.of();
        }
        BarOrderSettleDO creditOrigin = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, origSettle.getOrderId())
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                .eq(BarOrderSettleDO::getCreditPending, true)
                .lt(BarOrderSettleDO::getId, origSettle.getId())
                .orderByDesc(BarOrderSettleDO::getId)
                .last("LIMIT 1"));
        if (creditOrigin == null) {
            return Map.of();
        }
        long reopenedBetween = settleMapper.selectCount(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getOrderId, origSettle.getOrderId())
                .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_REOPEN)
                .gt(BarOrderSettleDO::getId, creditOrigin.getId())
                .lt(BarOrderSettleDO::getId, origSettle.getId()));
        if (reopenedBetween > 0) {
            return Map.of();
        }
        if (findDocByRequestId("RXS:C:" + creditOrigin.getId()) != null) {
            return Map.of();
        }
        // 1.6.0 L3 Helium P1-3：跨日回溯必须确认原签单首结日已真实产生 XS 扣减（同日则正在本次日结汇总中自然抵消），绝不凭空虚增库存
        boolean sameDay = Objects.equals(creditOrigin.getBizDate(), reopenSettle.getBizDate());
        if (!sameDay) {
            boolean deducted = (creditOrigin.getId() != null && findDocByRequestId("XS:" + creditOrigin.getId()) != null)
                    || (creditOrigin.getBizDate() != null && findDocByRequestId("EOD:XS:" + creditOrigin.getBizDate()) != null)
                    || (creditOrigin.getShiftId() != null && docMapper.selectCount(new LambdaQueryWrapperX<BarStockDocDO>()
                            .eq(BarStockDocDO::getShiftId, creditOrigin.getShiftId())
                            .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_XS)) > 0);
            if (!deducted) {
                return Map.of();
            }
        }
        return parseStockSnapshot(creditOrigin.getStockSnapshotJson());
    }

    private void prepareDailyCloseWineForDay(LocalDate bizDate, List<BarWineLogDO> dayLogs,
                                             List<BarWineLogDO> undoLogs, Set<String> existingEodKeys,
                                             boolean includeCjQj,
                                             Map<Long, Long> cjQty, Map<Long, Long> qjQty, Map<Long, Long> uqjIn,
                                             List<Long> cjLogIds, List<Long> qjLogIds, List<Long> uqjLogIds,
                                             Set<Long> claimedUqjLogIds, Set<Long> postedCjWineIdsInRun,
                                             List<Long> skippedWineLogIds) {
        boolean needCj = includeCjQj && !existingEodKeys.contains(("EOD:CJ:" + bizDate).toUpperCase(Locale.ROOT));
        boolean needQj = includeCjQj && !existingEodKeys.contains(("EOD:QJ:" + bizDate).toUpperCase(Locale.ROOT));
        boolean needUqj = !existingEodKeys.contains(("EOD:UQJ:" + bizDate).toUpperCase(Locale.ROOT));
        if (!needCj && !needQj && !needUqj) {
            return;
        }
        List<BarWineLogDO> effDayLogs = (needCj || needQj) ? dayLogs : List.of();
        List<BarWineLogDO> effUndoLogs = needUqj ? undoLogs : List.of();
        if (effDayLogs.isEmpty() && effUndoLogs.isEmpty()) {
            return;
        }

        // 预取可能已存在旧版班次 CJ 单，防升级过渡期双入
        Set<Long> shiftIds = effDayLogs.stream().map(BarWineLogDO::getShiftId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> postedLegacyShiftCj = shiftIds.isEmpty() ? Set.of()
                : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getShiftId)
                        .in(BarStockDocDO::getShiftId, shiftIds)
                        .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_CJ))
                .stream().map(BarStockDocDO::getShiftId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, Long> cjLogByWine = new LinkedHashMap<>();
        List<BarWineLogDO> takeLogs = new ArrayList<>();
        for (BarWineLogDO lg : effDayLogs) {
            int t = lg.getType() == null ? 0 : lg.getType();
            if (needCj && lg.getUndoneAt() == null && lg.getWineId() != null) {
                boolean isDirectStore = t == BarWineLogDO.TYPE_STORE
                        && (lg.getNote() == null || !"待入库审核".equals(lg.getNote()));
                boolean isAuditPass = t == BarWineLogDO.TYPE_EDIT && StrUtil.startWith(lg.getNote(), "入库审核通过");
                if ((isDirectStore || isAuditPass)
                        && (lg.getShiftId() == null || !postedLegacyShiftCj.contains(lg.getShiftId()))) {
                    cjLogByWine.putIfAbsent(lg.getWineId(), lg.getId());
                }
            }
            if (needQj && lg.getUndoneAt() == null && lg.getWineId() != null
                    && lg.getRemainBefore() != null && lg.getRemainBefore() >= 100
                    && lg.getRemainAfter() != null && lg.getRemainAfter() < 100) {
                // 1.6.0 L3 Carbon P0-3：整支取出（100->0）、分次破封取用（100->50）及桌台饮用回存破封均视为整支离开库房（对称出库 QJ-1）
                boolean isTakeBreak = t == BarWineLogDO.TYPE_TAKE;
                boolean isReturnBreak = t == BarWineLogDO.TYPE_EDIT && StrUtil.startWith(lg.getNote(), "桌台饮用回存原柜");
                if (isTakeBreak || isReturnBreak) {
                    takeLogs.add(lg);
                }
            }
        }

        Set<Long> allWineIds = new LinkedHashSet<>(cjLogByWine.keySet());
        takeLogs.forEach(l -> allWineIds.add(l.getWineId()));
        effUndoLogs.forEach(l -> { if (l.getWineId() != null) allWineIds.add(l.getWineId()); });
        if (allWineIds.isEmpty()) {
            return;
        }
        Map<Long, BarWineDO> wineMap = wineMapper.selectBatchIds(allWineIds).stream()
                .collect(Collectors.toMap(BarWineDO::getId, w -> w, (a, b) -> a));
        Set<Long> prodIds = new HashSet<>();
        wineMap.values().stream().map(BarWineDO::getProductId).filter(Objects::nonNull).forEach(prodIds::add);
        takeLogs.stream().map(BarWineLogDO::getProductIdSnap).filter(Objects::nonNull).forEach(prodIds::add);
        effUndoLogs.stream().map(BarWineLogDO::getProductIdSnap).filter(Objects::nonNull).forEach(prodIds::add);
        Set<Long> managedProdIds = prodIds.isEmpty() ? Set.of()
                : productMapper.selectBatchIds(prodIds).stream()
                .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                .map(BarProductDO::getId).collect(Collectors.toSet());

        // A) CJ：排除升级前实时 CJW:<wineId>，成功规划的 wineId 加入 postedCjWineIdsInRun 供同日/后续 QJ 核验对称
        if (!cjLogByWine.isEmpty() && !managedProdIds.isEmpty()) {
            List<String> cjwKeys = cjLogByWine.keySet().stream().map(id -> "CJW:" + id).toList();
            Set<String> postedCjw = docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                            .select(BarStockDocDO::getRequestId)
                            .in(BarStockDocDO::getRequestId, cjwKeys))
                    .stream().map(BarStockDocDO::getRequestId).filter(Objects::nonNull)
                    .map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            for (Map.Entry<Long, Long> entry : cjLogByWine.entrySet()) {
                Long wid = entry.getKey();
                if (postedCjw.contains("CJW:" + wid)) continue;
                BarWineDO w = wineMap.get(wid);
                if (w == null || w.getProductId() == null || !managedProdIds.contains(w.getProductId())) continue;
                if (!Boolean.TRUE.equals(w.getAutoStockIn())) continue;
                if (!Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)
                        && !Objects.equals(w.getStatus(), BarWineDO.STATUS_TAKEN)) {
                    continue;
                }
                cjQty.merge(w.getProductId(), 1L, Long::sum);
                postedCjWineIdsInRun.add(wid);
                if (entry.getValue() != null) cjLogIds.add(entry.getValue());
            }
        }

        // B) QJ：排除升级前实时 QJ:<rid>，且严格核验该瓶已真实入账 CJ（杜绝开关切换/旧开关 OR 导致的漏入虚扣）
        if (!takeLogs.isEmpty() && !managedProdIds.isEmpty()) {
            Set<String> legacyQjKeys = new HashSet<>();
            Set<Long> takeWineIds = new HashSet<>();
            for (BarWineLogDO tl : takeLogs) {
                collectLegacyQjKeys(tl.getRequestId(), legacyQjKeys);
                if (tl.getWineId() != null) takeWineIds.add(tl.getWineId());
            }
            Set<String> postedQj = legacyQjKeys.isEmpty() ? Set.of()
                    : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                            .select(BarStockDocDO::getRequestId)
                            .in(BarStockDocDO::getRequestId, legacyQjKeys))
                    .stream().map(BarStockDocDO::getRequestId).filter(Objects::nonNull)
                    .map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            Set<Long> cjProvenWineIds = resolveCjProvenWineIds(takeWineIds, postedCjWineIdsInRun);
            for (BarWineLogDO tl : takeLogs) {
                if (isLegacyQjPosted(tl.getRequestId(), postedQj)) {
                    if (tl.getId() != null) skippedWineLogIds.add(tl.getId());
                    continue;
                }
                BarWineDO w = wineMap.get(tl.getWineId());
                Long pid = tl.getProductIdSnap() != null ? tl.getProductIdSnap() : (w != null ? w.getProductId() : null);
                if (w == null || pid == null || !managedProdIds.contains(pid)) continue;
                if (!Boolean.TRUE.equals(w.getAutoStockIn()) || !cjProvenWineIds.contains(tl.getWineId())) {
                    if (tl.getId() != null) skippedWineLogIds.add(tl.getId());
                    continue;
                }
                qjQty.merge(pid, 1L, Long::sum);
                if (tl.getId() != null) qjLogIds.add(tl.getId());
            }
        }

        // C) 跨日 UQJ：优先按 ref_take_log_id 精确匹配原取酒日志，并以 product_id_snap 还原商品 ID（防改酒款错冲），
        //    严格以 stock_doc_id > 0 或历史实时 QJ: 证明已真实扣减，未扣减的撤取标 0L 保持索引常小
        if (!effUndoLogs.isEmpty()) {
            Set<Long> undoWineIds = effUndoLogs.stream().map(BarWineLogDO::getWineId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, List<BarWineLogDO>> undoneTakesByWine = wineLogMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                            .in(BarWineLogDO::getWineId, undoWineIds)
                            .eq(BarWineLogDO::getType, BarWineLogDO.TYPE_TAKE)
                            .isNotNull(BarWineLogDO::getUndoneAt)
                            .orderByDesc(BarWineLogDO::getId))
                    .stream().collect(Collectors.groupingBy(BarWineLogDO::getWineId));
            Map<Long, BarWineLogDO> undoneTakeById = new HashMap<>();
            undoneTakesByWine.values().forEach(list -> list.forEach(t -> {
                if (t.getId() != null) undoneTakeById.put(t.getId(), t);
            }));
            // 补充可能来自 matched.productIdSnap 的管控商品判断
            Set<Long> extraPids = undoneTakeById.values().stream()
                    .map(BarWineLogDO::getProductIdSnap)
                    .filter(p -> p != null && !prodIds.contains(p))
                    .collect(Collectors.toSet());
            if (!extraPids.isEmpty()) {
                Set<Long> mergedManaged = new HashSet<>(managedProdIds);
                productMapper.selectBatchIds(extraPids).stream()
                        .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                        .map(BarProductDO::getId).forEach(mergedManaged::add);
                managedProdIds = mergedManaged;
            }

            Set<Long> matchedTakeIds = new HashSet<>();
            for (BarWineLogDO ul : effUndoLogs) {
                BarWineDO w = wineMap.get(ul.getWineId());
                if (w == null) {
                    if (ul.getId() != null) { skippedWineLogIds.add(ul.getId()); claimedUqjLogIds.add(ul.getId()); }
                    continue;
                }
                BarWineLogDO matched = null;
                if (ul.getRefTakeLogId() != null) {
                    BarWineLogDO exact = undoneTakeById.get(ul.getRefTakeLogId());
                    if (exact != null && !matchedTakeIds.contains(exact.getId())) {
                        matched = exact;
                    }
                }
                if (matched == null) {
                    List<BarWineLogDO> cands = undoneTakesByWine.getOrDefault(ul.getWineId(), List.of());
                    matched = cands.stream()
                            .filter(t -> t.getId() != null && !matchedTakeIds.contains(t.getId())
                                    && ul.getId() != null && t.getId() < ul.getId()
                                    && Objects.equals(t.getUndoneAt(), ul.getOperatedAt()))
                            .findFirst()
                            .orElseGet(() -> cands.stream()
                                    .filter(t -> t.getId() != null && !matchedTakeIds.contains(t.getId())
                                            && ul.getId() != null && t.getId() < ul.getId())
                                    .findFirst().orElse(null));
                }
                if (matched == null) {
                    if (ul.getId() != null) { skippedWineLogIds.add(ul.getId()); claimedUqjLogIds.add(ul.getId()); }
                    continue;
                }
                matchedTakeIds.add(matched.getId());
                if (matched.getBizDate() == null || matched.getBizDate().isAfter(bizDate)) {
                    continue;
                }
                Long pid = ul.getProductIdSnap() != null ? ul.getProductIdSnap()
                        : (matched.getProductIdSnap() != null ? matched.getProductIdSnap() : w.getProductId());
                boolean breakSeal = matched.getRemainBefore() != null && matched.getRemainBefore() >= 100
                        && matched.getRemainAfter() != null && matched.getRemainAfter() < 100;
                if (pid == null || !managedProdIds.contains(pid) || !breakSeal
                        || findDocByRequestId("UQJ:" + matched.getId()) != null) {
                    if (ul.getId() != null) { skippedWineLogIds.add(ul.getId()); claimedUqjLogIds.add(ul.getId()); }
                    continue;
                }
                boolean prevDeducted = matched.getStockDocId() != null && matched.getStockDocId() > 0L;
                if (!prevDeducted && StrUtil.isNotBlank(matched.getRequestId())) {
                    Set<String> ks = new HashSet<>();
                    collectLegacyQjKeys(matched.getRequestId(), ks);
                    for (String k : ks) {
                        if (findDocByRequestId(k) != null) {
                            prevDeducted = true;
                            break;
                        }
                    }
                }
                if (prevDeducted) {
                    uqjIn.merge(pid, 1L, Long::sum);
                    if (ul.getId() != null) {
                        uqjLogIds.add(ul.getId());
                        claimedUqjLogIds.add(ul.getId());
                    }
                } else {
                    if (ul.getId() != null) {
                        skippedWineLogIds.add(ul.getId());
                        claimedUqjLogIds.add(ul.getId());
                    }
                }
            }
        }
    }

    /** 1.6.0 L3（Helium P1-1 / Carbon P0-3）：核验指定酒瓶集合是否已真实入账 CJ（本轮规划 / stock_doc_id>0 / 历史 CJW:<id> / 旧班次 CJ） */
    private Set<Long> resolveCjProvenWineIds(Set<Long> wineIds, Set<Long> postedCjWineIdsInRun) {
        Set<Long> proven = new HashSet<>();
        if (wineIds == null || wineIds.isEmpty()) return proven;
        Set<Long> needCheck = new HashSet<>();
        for (Long wid : wineIds) {
            if (postedCjWineIdsInRun.contains(wid)) proven.add(wid);
            else needCheck.add(wid);
        }
        if (needCheck.isEmpty()) return proven;

        // 1) 已通过新版 EOD:CJ 落账（bar_wine_log.stock_doc_id > 0）
        List<BarWineLogDO> storeOrAuditLogs = wineLogMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .in(BarWineLogDO::getWineId, needCheck)
                .in(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE, BarWineLogDO.TYPE_EDIT));
        Set<Long> candShiftIds = new HashSet<>();
        Map<Long, Set<Long>> shiftIdsByWine = new HashMap<>();
        for (BarWineLogDO lg : storeOrAuditLogs) {
            if (lg == null || lg.getWineId() == null) continue;
            boolean isDirectStore = Objects.equals(lg.getType(), BarWineLogDO.TYPE_STORE)
                    && (lg.getNote() == null || !"待入库审核".equals(lg.getNote()));
            boolean isAuditPass = Objects.equals(lg.getType(), BarWineLogDO.TYPE_EDIT)
                    && StrUtil.startWith(lg.getNote(), "入库审核通过");
            if (!isDirectStore && !isAuditPass) continue;
            if (lg.getStockDocId() != null && lg.getStockDocId() > 0L) {
                proven.add(lg.getWineId());
            } else if (lg.getShiftId() != null) {
                candShiftIds.add(lg.getShiftId());
                shiftIdsByWine.computeIfAbsent(lg.getWineId(), k -> new HashSet<>()).add(lg.getShiftId());
            }
        }
        needCheck.removeAll(proven);
        if (needCheck.isEmpty()) return proven;

        // 2) 升级前实时 CJW:<wineId>
        List<String> cjwKeys = needCheck.stream().map(id -> "CJW:" + id).toList();
        Set<String> foundCjw = docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getRequestId)
                        .in(BarStockDocDO::getRequestId, cjwKeys))
                .stream().map(BarStockDocDO::getRequestId).filter(Objects::nonNull)
                .map(s -> s.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        for (Long wid : new ArrayList<>(needCheck)) {
            if (foundCjw.contains("CJW:" + wid)) {
                proven.add(wid);
                needCheck.remove(wid);
            }
        }
        if (needCheck.isEmpty() || candShiftIds.isEmpty()) return proven;

        // 3) 升级前旧版班次 CJ
        Set<Long> shiftWithCj = docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                        .select(BarStockDocDO::getShiftId)
                        .in(BarStockDocDO::getShiftId, candShiftIds)
                        .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_CJ))
                .stream().map(BarStockDocDO::getShiftId).filter(Objects::nonNull).collect(Collectors.toSet());
        for (Long wid : needCheck) {
            for (Long sid : shiftIdsByWine.getOrDefault(wid, Set.of())) {
                if (shiftWithCj.contains(sid)) {
                    proven.add(wid);
                    break;
                }
            }
        }
        return proven;
    }

    private static void collectLegacyQjKeys(String wineLogRid, Set<String> out) {
        if (StrUtil.isBlank(wineLogRid)) return;
        String clean = wineLogRid.trim();
        out.add(legacyQjKeyOf(clean));
        int lastColon = clean.lastIndexOf(':');
        if (lastColon > 0 && clean.substring(lastColon + 1).matches("\\d+")) {
            out.add(legacyQjKeyOf(clean.substring(0, lastColon)));
        }
    }

    private static boolean isLegacyQjPosted(String wineLogRid, Set<String> postedQj) {
        if (postedQj.isEmpty() || StrUtil.isBlank(wineLogRid)) return false;
        Set<String> ks = new HashSet<>();
        collectLegacyQjKeys(wineLogRid, ks);
        for (String k : ks) {
            if (postedQj.contains(k.toUpperCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static String legacyQjKeyOf(String clean) {
        return "QJ:" + (clean.length() <= 30 ? clean : cn.hutool.crypto.digest.DigestUtil.sha256Hex(clean).substring(0, 24));
    }

    /**
     * 1.1.0 Batch 3（Helium P0-1 / P0-4 / P1-7 / P1-12 全量加固）：
     * 严格遵守全局锁序：先执行 HS 锁 bar_wine_recycle(id ASC) -> bar_wine_recycle_item(id ASC)，
     * 随后执行 XS（含跨班反结账净额冲回！）与 CJ（仅 STATUS_STORED/STATUS_TAKEN 白名单）锁 bar_stock_balance(product_id ASC)，彻底杜绝 AB-BA 死锁！
     */
    public void onShiftClosedInTx(BarShiftDO shift) {
        if (shift == null || shift.getId() == null) return;
        Long shiftId = shift.getId();

        // 1) 必须最先执行 HS（确保 bar_wine_recycle -> bar_wine_recycle_item 在 bar_stock_balance 之前加锁，彻底消除 P0-4 AB-BA 死锁！）
        wineRecycleService.stockInRemainingForShiftInTx(shiftId);

        // 2) XS 销售出库（1.1.4 #1：结账与反结账已实时过账的按 XS:<id>/RXS:<id> 批量跳过，仅对历史未实时扣减单兜底汇总，绝不双扣！）
        List<BarOrderSettleDO> settles = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                .eq(BarOrderSettleDO::getShiftId, shiftId));
        if (!settles.isEmpty()) {
            Set<String> rtKeys = new HashSet<>();
            for (BarOrderSettleDO st : settles) {
                if (st.getId() == null) continue;
                if (BarSettleService.isSettle(st)) rtKeys.add("XS:" + st.getId());
                else if (BarSettleService.isReopen(st)) rtKeys.add("RXS:" + st.getId());
            }
            Set<String> postedRtKeys = rtKeys.isEmpty() ? Set.of()
                    : docMapper.selectList(new LambdaQueryWrapperX<BarStockDocDO>()
                            .select(BarStockDocDO::getRequestId)
                            .in(BarStockDocDO::getRequestId, rtKeys))
                    .stream().map(BarStockDocDO::getRequestId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, Long> netOutByProd = new TreeMap<>();
            List<BarOrderSettleDO> legacyFallback = new ArrayList<>();
            for (BarOrderSettleDO st : settles) {
                boolean isSettle = BarSettleService.isSettle(st);
                boolean isReopen = BarSettleService.isReopen(st);
                if (!isSettle && !isReopen) continue;
                if (isSettle && st.getId() != null && postedRtKeys.contains("XS:" + st.getId())) continue;
                if (isReopen && st.getId() != null && postedRtKeys.contains("RXS:" + st.getId())) continue;
                int sign = isSettle ? 1 : -1;
                if (st.getStockSnapshotJson() != null) {
                    Map<Long, Long> snap = parseStockSnapshot(st.getStockSnapshotJson());
                    for (Map.Entry<Long, Long> e : snap.entrySet()) {
                        netOutByProd.merge(e.getKey(), sign * e.getValue(), Long::sum);
                    }
                } else {
                    legacyFallback.add(st);
                }
            }
            if (!legacyFallback.isEmpty()) {
                accumulateLegacySettles(legacyFallback, netOutByProd);
            }
            Map<Long, Long> xsOut = new TreeMap<>();
            Map<Long, Long> reopenReturnIn = new TreeMap<>();
            for (Map.Entry<Long, Long> e : netOutByProd.entrySet()) {
                long v = e.getValue() == null ? 0L : e.getValue();
                if (v > 0) xsOut.put(e.getKey(), v);
                else if (v < 0) reopenReturnIn.put(e.getKey(), -v);
            }
            Set<Long> allPids = new HashSet<>();
            allPids.addAll(xsOut.keySet());
            allPids.addAll(reopenReturnIn.keySet());
            if (!allPids.isEmpty()) {
                Map<Long, BarProductDO> managed = productMapper.selectBatchIds(allPids).stream()
                        .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                        .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
                xsOut.keySet().retainAll(managed.keySet());
                reopenReturnIn.keySet().retainAll(managed.keySet());
                if (!xsOut.isEmpty()) {
                    createAndApproveAutoDocInTx(BarStockDocDO.TYPE_XS, BarStockDocDO.DIR_OUT, null, shiftId,
                            xsOut, managed, "日结销售自动出库（班次#" + shiftId + "）", null);
                }
                if (!reopenReturnIn.isEmpty()) {
                    // 跨班反结账退品/撤单产生的净回库：生成同班幂等 TL 退领入库单精准冲回！
                    createAndApproveAutoDocInTx(BarStockDocDO.TYPE_TL, BarStockDocDO.DIR_IN, null, shiftId,
                            reopenReturnIn, managed, "日结跨班反结账退品回库（班次#" + shiftId + "）", null);
                }
            }
        }

        // 3) CJ 存酒自动入库（Helium P1-7 + L3 P1-1 + rc3 P2：覆盖「本班免审直存」与「跨班待审存酒在本班审核通过」，零 bar_wine 加锁防 AB-BA 死锁！）
        List<BarWineLogDO> cjLogs = wineLogMapper.selectList(new LambdaQueryWrapperX<BarWineLogDO>()
                .eq(BarWineLogDO::getShiftId, shiftId)
                .isNull(BarWineLogDO::getUndoneAt)
                .and(w -> w
                        .and(w1 -> w1.eq(BarWineLogDO::getType, BarWineLogDO.TYPE_STORE)
                                .and(wn -> wn.isNull(BarWineLogDO::getNote).or().ne(BarWineLogDO::getNote, "待入库审核")))
                        .or(w2 -> w2.eq(BarWineLogDO::getType, BarWineLogDO.TYPE_EDIT)
                                .likeRight(BarWineLogDO::getNote, "入库审核通过"))));
        Set<Long> wineIds = cjLogs.stream().map(BarWineLogDO::getWineId).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (!wineIds.isEmpty()) {
            List<BarWineDO> wines = wineMapper.selectBatchIds(wineIds);
            Set<Long> pids = wines.stream().map(BarWineDO::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarProductDO> managed = pids.isEmpty() ? Map.of()
                    : productMapper.selectBatchIds(pids).stream()
                    .filter(p -> Boolean.TRUE.equals(p.getManageStock()))
                    .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
            Map<Long, BarWineDO> wineMap = wines.stream().collect(Collectors.toMap(BarWineDO::getId, w -> w, (a, b) -> a));
            Map<Long, Long> cjQty = new TreeMap<>();
            for (Long wid : wineIds) {
                BarWineDO w = wineMap.get(wid);
                if (w == null || w.getProductId() == null || !managed.containsKey(w.getProductId())) continue;
                if (!Boolean.TRUE.equals(w.getAutoStockIn())) continue;
                if (!Objects.equals(w.getStatus(), BarWineDO.STATUS_STORED)
                        && !Objects.equals(w.getStatus(), BarWineDO.STATUS_TAKEN)) {
                    continue;
                }
                cjQty.merge(w.getProductId(), 1L, Long::sum);
            }
            if (!cjQty.isEmpty()) {
                createAndApproveAutoDocInTx(BarStockDocDO.TYPE_CJ, BarStockDocDO.DIR_IN, null, shiftId,
                        cjQty, managed, "日结存酒自动入库（班次#" + shiftId + "）", null);
            }
        }
    }

    private void accumulateLegacySettles(List<BarOrderSettleDO> legacy, Map<Long, Long> netOutByProd) {
        Set<Long> orderIds = legacy.stream().map(BarOrderSettleDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (orderIds.isEmpty()) return;
        Map<Long, List<BarOrderItemDO>> byOrd = orderItemMapper.selectList(
                        new LambdaQueryWrapperX<BarOrderItemDO>().in(BarOrderItemDO::getOrderId, orderIds))
                .stream().collect(Collectors.groupingBy(BarOrderItemDO::getOrderId));
        Set<Long> sids = byOrd.values().stream().flatMap(List::stream)
                .map(BarOrderItemDO::getSkuId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BarProductSkuDO> skuMap = sids.isEmpty() ? Map.of()
                : skuMapper.selectBatchIds(sids).stream().collect(Collectors.toMap(BarProductSkuDO::getId, s -> s, (a, b) -> a));
        for (BarOrderSettleDO st : legacy) {
            int sign = BarSettleService.isSettle(st) ? 1 : -1;
            for (BarOrderItemDO oi : byOrd.getOrDefault(st.getOrderId(), List.of())) {
                if (oi.getProductId() == null || oi.getProductId() <= 0) continue;
                if (BarOrderItemDO.kindOf(oi.getKind()) == BarOrderItemDO.KIND_SET || Boolean.TRUE.equals(oi.getIsCombo())) continue;
                int netQty = Math.max(0, nz(oi.getQuantity()) - nz(oi.getVoidQuantity()));
                if (netQty <= 0) continue;
                int ratio = oi.getUnitRatio() != null && oi.getUnitRatio() >= 1 ? oi.getUnitRatio()
                        : (oi.getSkuId() != null && skuMap.containsKey(oi.getSkuId()) && skuMap.get(oi.getSkuId()).getUnitRatio() != null
                        ? Math.max(1, skuMap.get(oi.getSkuId()).getUnitRatio()) : 1);
                netOutByProd.merge(oi.getProductId(), (long) sign * netQty * ratio, Long::sum);
            }
        }
    }

    private static Map<Long, Long> parseStockSnapshot(String json) {
        if (StrUtil.isBlank(json) || "{}".equals(json.trim())) return Map.of();
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = JsonUtils.parseObject(json, Map.class);
            if (raw == null || raw.isEmpty()) return Map.of();
            Map<Long, Long> out = new TreeMap<>();
            for (Map.Entry<String, Object> e : raw.entrySet()) {
                long pid = Long.parseLong(e.getKey());
                long qty = ((Number) e.getValue()).longValue();
                if (pid > 0 && qty > 0) out.put(pid, qty);
            }
            return out;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    public record AutoDocResult(BarStockDocDO doc, boolean existed) {}

    public BarStockDocDO findDocByRequestId(String requestId) {
        String normRid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (normRid == null) return null;
        return docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                .eq(BarStockDocDO::getRequestId, normRid).last("LIMIT 1"));
    }

    /** 供系统自动单（XS/CJ/QJ/HS/TL）在事务内原子建单并直接过账库存 */
    public BarStockDocDO createAndApproveAutoDocInTx(String docType, int direction, Long warehouseId, Long shiftId,
                                                     Map<Long, Long> qtyByProd, Map<Long, BarProductDO> prodMap,
                                                     String remark, String requestId) {
        AutoDocResult r = createAndApproveAutoDocWithFlagInTx(docType, direction, warehouseId, shiftId, qtyByProd, prodMap, remark, requestId);
        return r == null ? null : r.doc();
    }

    /** Helium 二轮 P1-1 / P1-2：无间隙锁预检 + 撞键强校验 docType 一致性 + 返回 existed 标志防外部误盖 in_doc_id */
    public AutoDocResult createAndApproveAutoDocWithFlagInTx(String docType, int direction, Long warehouseId, Long shiftId,
                                                             Map<Long, Long> qtyByProd, Map<Long, BarProductDO> prodMap,
                                                             String remark, String requestId) {
        return createAndApproveAutoDocWithFlagInTx(docType, direction, warehouseId, shiftId, qtyByProd, prodMap, remark, requestId, null);
    }

    /** 1.6.0 #16：支持显式指定归属营业日 overrideBizDate，确保日结/补日结统一单据的 biz_date 与单号前缀精确落在该营业日 */
    public AutoDocResult createAndApproveAutoDocWithFlagInTx(String docType, int direction, Long warehouseId, Long shiftId,
                                                             Map<Long, Long> qtyByProd, Map<Long, BarProductDO> prodMap,
                                                             String remark, String requestId, LocalDate overrideBizDate) {
        if (qtyByProd == null || qtyByProd.isEmpty()) return null;
        if (shiftId != null) {
            BarStockDocDO existed = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getShiftId, shiftId)
                    .eq(BarStockDocDO::getDocType, docType)
                    .last("LIMIT 1"));
            if (existed != null) return new AutoDocResult(existed, true);
        }
        String normRid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        if (normRid != null) {
            BarStockDocDO existed = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getRequestId, normRid).last("LIMIT 1"));
            if (existed != null) {
                if (!docType.equals(existed.getDocType())) {
                    throw exception(REQUEST_ID_REUSED);
                }
                return new AutoDocResult(existed, true);
            }
        }
        Long whId = resolveWarehouseId(warehouseId);
        if (whId == null) return null;
        InsertDocRes ins = insertDocWithUniqueNo(docType, direction, whId, null, null, shiftId,
                0L, remark, normRid, BarStockDocDO.STATUS_APPROVED, null, overrideBizDate);
        if (ins.existed()) {
            // Helium P1-10 & 二轮 P1-1：并发撞唯一键时强校验 docType 一致，防止复用他类单据 requestId 静默误返！
            if (!docType.equals(ins.doc().getDocType())) {
                throw exception(REQUEST_ID_REUSED);
            }
            return new AutoDocResult(ins.doc(), true);
        }
        BarStockDocDO doc = ins.doc();
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        docMapper.update(null, new LambdaUpdateWrapper<BarStockDocDO>()
                .eq(BarStockDocDO::getId, doc.getId())
                .set(BarStockDocDO::getAuditedBy, opId)
                .set(BarStockDocDO::getAuditedAt, now));

        TreeMap<Long, Long> sorted = new TreeMap<>(qtyByProd);
        Map<Long, BarStockBalanceDO> balMap = lockBalancesAscInTx(whId, sorted.keySet());
        for (Map.Entry<Long, Long> e : sorted.entrySet()) {
            Long pid = e.getKey();
            long baseQty = e.getValue() == null ? 0L : e.getValue();
            if (baseQty <= 0) continue;
            BarProductDO p = prodMap != null ? prodMap.get(pid) : productMapper.selectById(pid);
            String pName = p != null ? p.getName() : ("商品#" + pid);
            String uName = p != null ? StrUtil.blankToDefault(p.getUnitName(), "支") : "支";

            BarStockDocItemDO item = new BarStockDocItemDO();
            item.setDocId(doc.getId());
            item.setProductId(pid);
            item.setProductName(pName);
            item.setUnitName(uName);
            item.setUnitRatio(1);
            item.setQty(baseQty);
            item.setBaseQty(baseQty);
            item.setUnitPriceFen(0);
            item.setTotalPriceFen(0L);
            docItemMapper.insert(item);

            BarStockBalanceDO bal = balMap.get(pid);
            long before = bal.getQty() == null ? 0L : bal.getQty();
            long delta = direction >= 0 ? baseQty : -baseQty;
            long after = before + delta;
            bal.setQty(after);
            balanceMapper.update(null, new LambdaUpdateWrapper<BarStockBalanceDO>()
                    .eq(BarStockBalanceDO::getId, bal.getId())
                    .set(BarStockBalanceDO::getQty, after));
            writeLedger(whId, pid, pName, before, delta, after, doc.getId(), doc.getDocNo(), docType, remark, opId, now);
        }
        return new AutoDocResult(doc, false);
    }

    // ========== 单据查询 + 盘亏盘盈自动分析查询表 ==========

    public PageResult<StockDocVO> pageDocs(String docType, Integer direction, Integer status, int pageNo, int pageSize) {
        requireStockAccess();
        boolean seeCost = canSeeStockCost();
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        LambdaQueryWrapperX<BarStockDocDO> q = new LambdaQueryWrapperX<BarStockDocDO>()
                .eqIfPresent(BarStockDocDO::getDocType, StrUtil.blankToDefault(StrUtil.trim(docType), null))
                .eqIfPresent(BarStockDocDO::getDirection, direction)
                .eqIfPresent(BarStockDocDO::getStatus, status)
                .orderByDesc(BarStockDocDO::getId);
        Page<BarStockDocDO> page = docMapper.selectPage(new Page<>(pNo, pSize), q);
        List<Long> docIds = page.getRecords().stream().map(BarStockDocDO::getId).toList();
        Map<Long, List<BarStockDocItemDO>> itemMap = docIds.isEmpty() ? Map.of()
                : docItemMapper.selectList(new LambdaQueryWrapperX<BarStockDocItemDO>()
                        .in(BarStockDocItemDO::getDocId, docIds)
                        .orderByAsc(BarStockDocItemDO::getId))
                .stream().collect(Collectors.groupingBy(BarStockDocItemDO::getDocId));
        Map<Long, String> names = new HashMap<>();
        List<StockDocVO> out = page.getRecords().stream().map(d -> {
            List<BarStockDocItemDO> its = itemMap.getOrDefault(d.getId(), List.of());
            if (!seeCost) {
                its.forEach(x -> { x.setUnitPriceFen(0); x.setTotalPriceFen(0L); x.setBeforeAvgCostFen(null); });
            }
            StockDocVO vo = toDocVO(d, its, names);
            if (!seeCost) vo.setTotalAmountFen(0L);
            return vo;
        }).toList();
        return new PageResult<>(out, page.getTotal());
    }

    public CheckVarianceReportVO checkVarianceAnalysis(Long docId, LocalDate fromDate, LocalDate toDate,
                                                       String varianceType, Long categoryId) {
        requireStockModule("盘点盈亏分析", "stock_check", "stock");
        boolean seeCost = canSeeStockCost();
        List<BarStockDocDO> docs;
        if (docId != null && docId > 0) {
            BarStockDocDO one = docMapper.selectById(docId);
            docs = (one != null && BarStockDocDO.TYPE_PD.equals(one.getDocType())
                    && Objects.equals(one.getStatus(), BarStockDocDO.STATUS_APPROVED))
                    ? List.of(one) : List.of();
        } else {
            LambdaQueryWrapperX<BarStockDocDO> q = new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getDocType, BarStockDocDO.TYPE_PD)
                    .eq(BarStockDocDO::getStatus, BarStockDocDO.STATUS_APPROVED)
                    .geIfPresent(BarStockDocDO::getBizDate, fromDate)
                    .leIfPresent(BarStockDocDO::getBizDate, toDate)
                    .orderByDesc(BarStockDocDO::getAuditedAt)
                    .orderByDesc(BarStockDocDO::getId)
                    .last("LIMIT 50");
            docs = docMapper.selectList(q);
        }
        CheckVarianceReportVO report = new CheckVarianceReportVO();
        report.setRows(new ArrayList<>());
        if (docs.isEmpty()) return report;

        Map<Long, BarStockDocDO> docMap = docs.stream().collect(Collectors.toMap(BarStockDocDO::getId, d -> d));
        List<BarStockDocItemDO> items = docItemMapper.selectList(new LambdaQueryWrapperX<BarStockDocItemDO>()
                .in(BarStockDocItemDO::getDocId, docMap.keySet())
                .orderByDesc(BarStockDocItemDO::getId));
        Set<Long> pids = items.stream().map(BarStockDocItemDO::getProductId).collect(Collectors.toSet());
        Long whId = docs.get(0).getWarehouseId();
        Map<Long, BarStockBalanceDO> balMap = pids.isEmpty() ? Map.of()
                : balanceMapper.selectList(new LambdaQueryWrapperX<BarStockBalanceDO>()
                        .eq(BarStockBalanceDO::getWarehouseId, whId)
                        .in(BarStockBalanceDO::getProductId, pids))
                .stream().collect(Collectors.toMap(BarStockBalanceDO::getProductId, b -> b, (a, b) -> a));
        Map<Long, BarProductDO> prodMap = pids.isEmpty() ? Map.of()
                : productMapper.selectBatchIds(pids).stream().collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        Map<Long, BarCategoryDO> catMap = categoryMapper.selectList().stream()
                .collect(Collectors.toMap(BarCategoryDO::getId, c -> c, (a, b) -> a));
        String vType = StrUtil.isBlank(varianceType) ? "all" : varianceType.trim().toLowerCase(Locale.ROOT);

        long gainQty = 0, lossQty = 0, netCostDiff = 0;
        for (BarStockDocItemDO it : items) {
            BarStockDocDO d = docMap.get(it.getDocId());
            long book = it.getBookQty() == null ? 0L : it.getBookQty();
            long actual = it.getBaseQty() == null ? 0L : it.getBaseQty();
            long diff = it.getDiffQty() == null ? (actual - book) : it.getDiffQty();
            BarStockBalanceDO b = balMap.get(it.getProductId());
            BarProductDO p = prodMap.get(it.getProductId());
            Long pCatId = p != null ? p.getCategoryId() : null;
            if (categoryId != null && categoryId > 0 && !Objects.equals(pCatId, categoryId)) {
                continue;
            }
            if ("loss".equals(vType) && diff >= 0) {
                continue;
            }
            if ("gain".equals(vType) && diff <= 0) {
                continue;
            }
            int rawUnitCost = (b != null && b.getAvgCostFen() != null && b.getAvgCostFen() > 0)
                    ? b.getAvgCostFen() : (p != null ? nz(p.getCostPrice()) : 0);
            int unitCost = seeCost ? rawUnitCost : 0;
            long costDiff = seeCost ? diff * (long) rawUnitCost : 0L;
            if (diff > 0) gainQty += diff;
            if (diff < 0) lossQty += Math.abs(diff);
            netCostDiff += costDiff;

            CheckVarianceRow row = new CheckVarianceRow();
            row.setDocId(it.getDocId());
            row.setDocNo(d != null ? d.getDocNo() : "");
            row.setBizDate(d != null && d.getBizDate() != null ? d.getBizDate().toString() : "");
            row.setProductId(it.getProductId());
            row.setProductName(it.getProductName());
            row.setCategoryId(pCatId);
            BarCategoryDO c = pCatId == null ? null : catMap.get(pCatId);
            row.setCategoryName(c != null ? c.getName() : "未分类");
            row.setUnitName(it.getUnitName());
            row.setBookQty(book);
            row.setActualQty(actual);
            row.setDiffQty(diff);
            row.setUnitCostFen(unitCost);
            row.setCostDiffFen(costDiff);
            report.getRows().add(row);
        }
        report.setTotalGainQty(gainQty);
        report.setTotalLossQty(lossQty);
        report.setNetCostDiffFen(netCostDiff);
        return report;
    }

    // ========== 内部锁与工具 ==========

    private BarStockDocDO lockDoc(Long docId) {
        BarStockDocDO doc = docId == null ? null : docMapper.selectOne(
                new LambdaQueryWrapperX<BarStockDocDO>().eq(BarStockDocDO::getId, docId).last("FOR UPDATE"));
        if (doc == null) throw invalidParamException("库存单据不存在");
        return doc;
    }

    /** 严格按 product_id ASC 加 FOR UPDATE 锁；先无锁探缺并在任何 FOR UPDATE 间隙锁之前用 REQUIRES_NEW 预插缺失行，彻底杜绝 InnoDB 间隙锁自死锁 */
    private Map<Long, BarStockBalanceDO> lockBalancesAscInTx(Long warehouseId, Set<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) return Map.of();
        List<Long> sortedIds = new ArrayList<>(new TreeSet<>(productIds));
        List<BarStockBalanceDO> peek = balanceMapper.selectList(new LambdaQueryWrapperX<BarStockBalanceDO>()
                .eq(BarStockBalanceDO::getWarehouseId, warehouseId)
                .in(BarStockBalanceDO::getProductId, sortedIds)
                .select(BarStockBalanceDO::getProductId));
        if (peek.size() < sortedIds.size()) {
            Set<Long> have = peek.stream().map(BarStockBalanceDO::getProductId).collect(Collectors.toSet());
            List<Long> missing = sortedIds.stream().filter(id -> !have.contains(id)).toList();
            seedMissingBalancesRequiresNew(warehouseId, missing);
        }
        List<BarStockBalanceDO> rows = balanceMapper.selectList(new LambdaQueryWrapperX<BarStockBalanceDO>()
                .eq(BarStockBalanceDO::getWarehouseId, warehouseId)
                .in(BarStockBalanceDO::getProductId, sortedIds)
                .orderByAsc(BarStockBalanceDO::getProductId)
                .last("FOR UPDATE"));
        Map<Long, BarStockBalanceDO> map = new LinkedHashMap<>();
        for (BarStockBalanceDO r : rows) {
            map.put(r.getProductId(), r);
        }
        return map;
    }

    private void seedMissingBalancesRequiresNew(Long warehouseId, List<Long> productIds) {
        if (productIds.isEmpty()) return;
        TransactionTemplate reqNew = new TransactionTemplate(transactionTemplate.getTransactionManager());
        reqNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        for (Long pid : productIds) {
            try {
                reqNew.executeWithoutResult(tx -> {
                    BarStockBalanceDO b = new BarStockBalanceDO();
                    b.setWarehouseId(warehouseId);
                    b.setProductId(pid);
                    b.setQty(0L);
                    b.setAvgCostFen(0);
                    balanceMapper.insert(b);
                });
            } catch (DuplicateKeyException ignored) {
                // 并发线程已插入同一余额行，安全跳过
            }
        }
    }

    private record InsertDocRes(BarStockDocDO doc, boolean existed) {}

    private InsertDocRes insertDocWithUniqueNo(String docType, int direction, Long whId, Long supplierId, String supplierName,
                                               Long shiftId, long totalAmountFen, String remark, String requestId, int initStatus) {
        return insertDocWithUniqueNo(docType, direction, whId, supplierId, supplierName, shiftId, totalAmountFen, remark, requestId, initStatus, null);
    }

    private InsertDocRes insertDocWithUniqueNo(String docType, int direction, Long whId, Long supplierId, String supplierName,
                                               Long shiftId, long totalAmountFen, String remark, String requestId, int initStatus,
                                               LocalDateTime docTime) {
        return insertDocWithUniqueNo(docType, direction, whId, supplierId, supplierName, shiftId, totalAmountFen, remark, requestId, initStatus, docTime, null);
    }

    private InsertDocRes insertDocWithUniqueNo(String docType, int direction, Long whId, Long supplierId, String supplierName,
                                               Long shiftId, long totalAmountFen, String remark, String requestId, int initStatus,
                                               LocalDateTime docTime, LocalDate overrideBizDate) {
        // 1.5.0 Slice 4（Carbon P1-2）+ 1.6.0 #16：优先采用显式 overrideBizDate，其次取班次营业日，最后兜底 today()
        LocalDate bizDate = overrideBizDate;
        if (bizDate == null && shiftId != null) {
            BarShiftDO shift = shiftMapper.selectById(shiftId);
            if (shift != null) {
                bizDate = BarBizDayService.bizDateOf(shift);
            }
        }
        if (bizDate == null) {
            bizDate = bizDayService.today();
        }
        LocalDateTime resolvedDocTime = docTime != null ? docTime : LocalDateTime.now();
        String datePart = bizDate.format(YMD);
        String prefix = docType + datePart;
        Long opId = SecurityFrameworkUtils.getLoginUserId();

        // 1.1.4 P0-1 + 1.6.0 #16：系统联动单据使用确定性唯一单号，彻底避免高并发抢号与间隙锁死锁
        String deterministicDocNo = null;
        if (shiftId == null && requestId != null && isReservedAutoRequestId(requestId)) {
            if (StrUtil.startWithIgnoreCase(requestId, "EOD:")) {
                deterministicDocNo = StrUtil.startWithIgnoreCase(requestId, "EOD:UQJ:") ? (prefix + "EODUQJ") : (prefix + "EOD");
            } else {
                String safeSuffix = requestId.replaceAll("[^A-Za-z0-9]", "");
                if (safeSuffix.length() > 18) {
                    safeSuffix = cn.hutool.crypto.digest.DigestUtil.md5Hex(requestId).substring(0, 14).toUpperCase(Locale.ROOT);
                }
                deterministicDocNo = prefix + safeSuffix;
            }
        }
        int baseSeq = 1;
        if (deterministicDocNo == null) {
            BarStockDocDO last = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                    .eq(BarStockDocDO::getDocType, docType)
                    .likeRight(BarStockDocDO::getDocNo, prefix)
                    .orderByDesc(BarStockDocDO::getDocNo)
                    .last("LIMIT 1"));
            if (last != null && last.getDocNo() != null && last.getDocNo().length() >= prefix.length() + 4) {
                try {
                    baseSeq = Integer.parseInt(last.getDocNo().substring(prefix.length(), prefix.length() + 4)) + 1;
                } catch (NumberFormatException ignored) {
                    baseSeq = 1;
                }
            }
        }
        for (int attempt = 0; attempt < 8; attempt++) {
            String candNo;
            if (deterministicDocNo != null && attempt == 0) {
                candNo = deterministicDocNo;
            } else {
                String seqStr = attempt < 4
                        ? String.format("%04d", baseSeq + attempt)
                        : String.format("%04d%02d", baseSeq + attempt, ThreadLocalRandom.current().nextInt(10, 99));
                candNo = prefix + seqStr;
            }
            BarStockDocDO doc = new BarStockDocDO();
            doc.setDocNo(candNo);
            doc.setDocType(docType);
            doc.setDirection(direction);
            doc.setWarehouseId(whId);
            doc.setSupplierId(supplierId);
            doc.setSupplierName(supplierName);
            doc.setShiftId(shiftId);
            doc.setBizDate(bizDate);
            doc.setDocTime(resolvedDocTime);
            doc.setStatus(initStatus);
            doc.setTotalAmountFen(totalAmountFen);
            doc.setRemark(remark);
            doc.setRequestId(requestId);
            doc.setCreatedBy(opId);
            try {
                docMapper.insert(doc);
                return new InsertDocRes(doc, false);
            } catch (DuplicateKeyException e) {
                // 1.1.4 P0-1：仅在命中 uk_bsd_req / uk_bsd_shift_type 时执行 FOR SHARE 当前读；
                // 若明确撞的是 uk_bsd_no（并发单号冲突），严禁对不存在的 request_id 加 FOR SHARE 触发 InnoDB supremum 间隙锁死锁！
                Throwable root = e.getMostSpecificCause();
                String causeMsg = root != null && root.getMessage() != null ? root.getMessage() : e.getMessage();
                boolean hitDocNoKey = causeMsg != null && causeMsg.contains("uk_bsd_no");
                if (!hitDocNoKey) {
                    if (requestId != null) {
                        BarStockDocDO existedReq = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                                .eq(BarStockDocDO::getRequestId, requestId).last("LIMIT 1 FOR SHARE"));
                        if (existedReq != null) return new InsertDocRes(existedReq, true);
                    }
                    if (shiftId != null) {
                        BarStockDocDO existedShift = docMapper.selectOne(new LambdaQueryWrapperX<BarStockDocDO>()
                                .eq(BarStockDocDO::getShiftId, shiftId).eq(BarStockDocDO::getDocType, docType).last("LIMIT 1 FOR SHARE"));
                        if (existedShift != null) return new InsertDocRes(existedShift, true);
                    }
                }
                if (attempt == 7) throw e;
            }
        }
        throw invalidParamException("生成单据号失败，请重试");
    }

    private void writeLedger(Long whId, Long pid, String pName, long before, long delta, long after,
                             Long docId, String docNo, String docType, String remark, Long opId, LocalDateTime now) {
        BarStockLedgerDO lg = new BarStockLedgerDO();
        lg.setWarehouseId(whId);
        lg.setProductId(pid);
        lg.setProductName(pName);
        lg.setBeforeQty(before);
        lg.setDeltaQty(delta);
        lg.setAfterQty(after);
        lg.setDocId(docId);
        lg.setDocNo(docNo);
        lg.setDocType(docType);
        lg.setRemark(StrUtil.maxLength(StrUtil.nullToEmpty(remark), 240));
        lg.setOperatorId(opId);
        lg.setOperatedAt(now);
        ledgerMapper.insert(lg);
    }

    private StockDocVO toDocVO(BarStockDocDO d, List<BarStockDocItemDO> items, Map<Long, String> names) {
        StockDocVO vo = new StockDocVO();
        vo.setId(d.getId());
        vo.setDocNo(d.getDocNo());
        vo.setDocType(d.getDocType());
        vo.setDocTypeLabel(docTypeLabel(d.getDocType()));
        vo.setDirection(d.getDirection());
        vo.setWarehouseId(d.getWarehouseId());
        vo.setSupplierId(d.getSupplierId());
        vo.setSupplierName(d.getSupplierName());
        vo.setShiftId(d.getShiftId());
        vo.setBizDate(d.getBizDate() == null ? null : d.getBizDate().toString());
        vo.setDocTime(d.getDocTime() != null ? d.getDocTime() : d.getCreateTime());
        vo.setStatus(d.getStatus());
        vo.setSystemAuto(isSystemAutoDoc(d));
        vo.setTotalAmountFen(d.getTotalAmountFen());
        vo.setRemark(d.getRemark());
        vo.setCreatedByName(d.getCreatedBy() == null ? "系统" : names.computeIfAbsent(d.getCreatedBy(), staffNameService::getNickname));
        vo.setAuditedByName(d.getAuditedBy() == null ? null : names.computeIfAbsent(d.getAuditedBy(), staffNameService::getNickname));
        vo.setAuditedAt(d.getAuditedAt());
        vo.setCreateTime(d.getCreateTime());
        vo.setItems(items);
        return vo;
    }

    public static String docTypeLabel(String type) {
        if (type == null) return "库存单";
        return switch (type) {
            case BarStockDocDO.TYPE_CG -> "采购入库";
            case BarStockDocDO.TYPE_TL -> "退领入库";
            case BarStockDocDO.TYPE_BY -> "报溢入库";
            case BarStockDocDO.TYPE_HS -> "回收入库";
            case BarStockDocDO.TYPE_CJ -> "存酒入库";
            case BarStockDocDO.TYPE_TH -> "退货出库";
            case BarStockDocDO.TYPE_BS -> "报损出库";
            case BarStockDocDO.TYPE_LY -> "领用出库";
            case BarStockDocDO.TYPE_XS -> "销售出库";
            case BarStockDocDO.TYPE_QJ -> "取酒出库";
            case BarStockDocDO.TYPE_PD -> "库存盘点";
            default -> type;
        };
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ========== DTO / Record ==========

    public record DocItemCmd(Long productId, Long skuId, Long qty, Integer unitPriceFen, Long totalPriceFen) {}

    public record CreateDocCmd(String docType, Long warehouseId, Long supplierId, String remark,
                               String requestId, Boolean approveImmediately, LocalDateTime docTime, List<DocItemCmd> items) {}

    public record UpdateDocCmd(Long docId, String docType, Long supplierId, Boolean clearSupplier, String remark,
                               Boolean approveImmediately, LocalDateTime docTime, List<DocItemCmd> items) {}

    public record DocActionResult(Long id, String docNo, Integer status) {}

    @Data
    public static class SkuUnitOption {
        private Long skuId;
        private String name;
        private Integer unitRatio;
        private Boolean isDefault;
    }

    @Data
    public static class StockItemRow {
        private Long productId;
        private String productName;
        private Long categoryId;
        private String categoryName;
        private String unitName;
        private Long qty;
        private Integer stockWarnQty;
        private Integer avgCostFen;
        private Integer costPriceFen;
        private Long supplierId;
        private String supplierName;
        private Integer recycleCommFen;
        private Boolean negative;
        private Boolean warning;
        private Integer status;
        private List<SkuUnitOption> units;
    }

    @Data
    public static class StockOverviewVO {
        private Long warehouseId;
        private Integer totalSkuCount;
        private Integer negativeCount;
        private Integer warningCount;
        private Long totalValueFen;
        private Integer pendingCheckCount;
        private Integer pendingDocCount;
        private Boolean canApproveStock;
        private Boolean canSeeCost;
        private Boolean canEditCost;
        private List<StockItemRow> items;
    }

    @Data
    public static class StockLedgerVO {
        private Long id;
        private Long productId;
        private String productName;
        private Long beforeQty;
        private Long deltaQty;
        private Long afterQty;
        private Long docId;
        private String docNo;
        private String docType;
        private String docTypeLabel;
        private String remark;
        private String operatorName;
        private LocalDateTime operatedAt;
        private LocalDateTime docTime;
    }

    @Data
    public static class StockDocVO {
        private Long id;
        private String docNo;
        private String docType;
        private String docTypeLabel;
        private Integer direction;
        private Long warehouseId;
        private Long supplierId;
        private String supplierName;
        private Long shiftId;
        private String bizDate;
        private LocalDateTime docTime;
        private Integer status;
        private Boolean systemAuto;
        private Long totalAmountFen;
        private String remark;
        private String createdByName;
        private String auditedByName;
        private LocalDateTime auditedAt;
        private LocalDateTime createTime;
        private List<BarStockDocItemDO> items;
    }

    @Data
    public static class CheckVarianceRow {
        private Long docId;
        private String docNo;
        private String bizDate;
        private Long productId;
        private String productName;
        private Long categoryId;
        private String categoryName;
        private String unitName;
        private Long bookQty;
        private Long actualQty;
        private Long diffQty;
        private Integer unitCostFen;
        private Long costDiffFen;
    }

    @Data
    public static class CheckVarianceReportVO {
        private Long totalGainQty = 0L;
        private Long totalLossQty = 0L;
        private Long netCostDiffFen = 0L;
        private List<CheckVarianceRow> rows;
    }
}
