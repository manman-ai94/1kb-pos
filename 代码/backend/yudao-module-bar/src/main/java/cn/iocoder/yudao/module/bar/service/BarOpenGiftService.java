package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAreaDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOpenGiftRuleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.ChosenSpec;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAreaMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOpenGiftRuleMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 开台例送（0.6.7）：店里定一条规则，"开台就送一份果盘 / 一扎酒"。店员正式开台时命中规则，开台的同一个事务里自动往单上落一行这款酒。
 *
 * 一、规则（一家店一条）：开没开、送哪款酒、送几份（1 到 20）、哪些区域的桌才送（空 = 全店；"仅包厢"就是只勾包厢那个区域）。
 *   存的时候查：开着就必须选了酒、而且是本店在售的；区域都是本店的。能进门店管理的人（后台管理）读、改。
 *
 * 二、命中才送（{@link #onOpen}）：规则开着、这款酒现在在售（沽清、下架、删了都不送）、桌子所在的区域符合。
 *   不送、送不成（出了任何错）都不碍开台：这里自己兜住，开台照常成功。只有数据库判死锁、等锁超时照旧抛出去
 *   （那种情况整个开台事务已经保不住，交给接口上的死锁重做从头再来）。
 *   只有店员正式开台才送（BarOrderService.openOrder）：
 *   - 搭台（同桌再开子单）、已结清的桌上再点接出来的新单、爽约没收定金记的单：不走开台，不送；
 *   - 换桌、并台：例送那一行跟着单子走，不重复送、也不丢；
 *   - 预订到店转开台：是店员点的，照送；
 *   - 客人扫码在空台上自己开的"待认领"单：不送，店员认领时也不补（免得没人的空桌扫一下码就出一份酒；Claude 定，待核对）。
 *
 * 三、落在单上的样子：单开一轮（备注"开台例送"，下单就算出品，跟普通下单一样进吧台的出品），一行单点（kind 0）：
 *   单价 0、点了 n 份、送了 n 份（gift_quantity = quantity）、金额 0，带标记 open_gift。规格按每组第一个选项、加价记 0。
 *   为什么这么记（没有另造一套算钱的逻辑）：
 *   - 单价 0、金额 0：单上的合计不变，所以应收、实收、营业额、低消的已消费额都不含它；
 *   - 整行都算"送的"（收钱的份数是 0）：结清记录里这一行收钱的份数是 0、分到的钱是 0，
 *     所以不算任何人的业绩、单数、按比例的提成，指定酒款按份给的提成也不给（BarPerfService 要这一行分到钱才给）；
 *     预设优惠"送一杯"不会挑到它，按品分账、手动赠送也选不到它；
 *   - 不写赠送记录（bar_order_adjust）、不碰员工那一行的"这一班已送"：不占谁的赠送额度，
 *     看板、交班单、风控里的"赠送"（都从赠送记录数）也不含它。它是店里的规则送的，不是哪个员工送的。
 *   - 跟手动赠送怎么分：明细上 open_gift 是真（接口多回 openGift、giftSource "开台例送"）。
 *   客人不要这一份：照普通退单退（记一条退单记录，金额 0）。
 *
 * 四、撤台（{@link #liveQuantity}、{@link #clearOnCancel}）：单上只剩例送的那几份，照样能撤；撤的时候把它们标成退掉
 *   （不写退单记录，不算谁退的单），这一轮的份数清零，出品统计里不再算。只有例送那一轮的单撤台，不算交班单上的"整单作废"。
 */
@Service
@Slf4j
public class BarOpenGiftService {

    /** 例送那一轮的备注，也是接口上回的"来源" */
    public static final String SOURCE = "开台例送";
    public static final int QUANTITY_MAX = 20;
    private static final int SPEC_TEXT_MAX = 200;

    @Resource
    private BarOpenGiftRuleMapper ruleMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper productSkuMapper;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private PlatformTransactionManager transactionManager;

    // ========== 规则 ==========

    /** 规则给人看的样子。productStatus：0 在售 1 沽清 2 下架，酒删了、没选是空 */
    public record View(boolean enabled, Long productId, String productName, Integer productStatus, int quantity, List<Long> areaIds) {
    }

    /** 这家店的规则。从没存过：关着、没选酒、1 份、全店 */
    public View get() {
        BarOpenGiftRuleDO rule = ruleMapper.selectOne(new LambdaQueryWrapperX<BarOpenGiftRuleDO>().last("LIMIT 1"));
        if (rule == null) {
            return new View(false, null, null, null, 1, List.of());
        }
        BarProductDO product = rule.getProductId() == null ? null : productMapper.selectById(rule.getProductId());
        return new View(Boolean.TRUE.equals(rule.getEnabled()), rule.getProductId(),
                product == null ? null : product.getName(),
                product == null ? null : soldoutService.effectiveProductStatus(product),
                rule.getQuantity() == null ? 1 : rule.getQuantity(),
                rule.getAreaIds() == null ? List.of() : rule.getAreaIds());
    }

    /** 存规则（有就改、没有就建） */
    @Transactional(rollbackFor = Exception.class)
    public void save(Boolean enabled, Long productId, Integer quantity, List<Long> areaIds) {
        boolean on = Boolean.TRUE.equals(enabled);
        if (on && productId == null) {
            throw exception(OPEN_GIFT_PRODUCT_EMPTY);
        }
        if (productId != null) {
            // 别家店的编号、删掉的酒，在这里都查不到；开着的必须在售（沽清、下架的不行）
            BarProductDO product = productMapper.selectById(productId);
            if (product == null || (on && soldoutService.effectiveProductStatus(product) != BarProductDO.STATUS_ON_SALE)) {
                throw exception(OPEN_GIFT_PRODUCT_INVALID);
            }
            if (Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)) {
                throw exception(COMBO_NESTING_FORBIDDEN);
            }
        }
        int qty = quantity == null && !on ? 1 : quantity == null ? 0 : quantity;
        if (qty < 1 || qty > QUANTITY_MAX) {
            throw exception(OPEN_GIFT_QUANTITY_INVALID);
        }
        List<Long> areas = areaIds == null ? List.of() : areaIds.stream().distinct().toList();
        if (areas.stream().anyMatch(Objects::isNull)) {
            throw exception(OPEN_GIFT_AREA_INVALID);
        }
        if (!areas.isEmpty()) {
            Set<Long> mine = areaMapper.selectList(new LambdaQueryWrapperX<BarAreaDO>().in(BarAreaDO::getId, areas))
                    .stream().map(BarAreaDO::getId).collect(Collectors.toSet());
            if (!mine.containsAll(areas)) {
                throw exception(OPEN_GIFT_AREA_INVALID);
            }
        }
        BarOpenGiftRuleDO row = new BarOpenGiftRuleDO();
        row.setEnabled(on);
        row.setProductId(productId);
        row.setQuantity(qty);
        row.setAreaIds(new ArrayList<>(areas));
        BarOpenGiftRuleDO old = ruleMapper.selectOne(new LambdaQueryWrapperX<BarOpenGiftRuleDO>().last("LIMIT 1 FOR UPDATE"));
        if (old == null) {
            try {
                ruleMapper.insert(row);
                return;
            } catch (DuplicateKeyException e) {
                // 两个人同时第一次存：别人刚插了，改成更新那一行
                old = ruleMapper.selectOne(new LambdaQueryWrapperX<BarOpenGiftRuleDO>().last("LIMIT 1 FOR UPDATE"));
                if (old == null) {
                    throw e;
                }
            }
        }
        row.setId(old.getId());
        ruleMapper.updateById(row);
    }

    // ========== 开台时的钩子 ==========

    /**
     * 开台的钩子：BarOrderService.openOrder 在单子插好、班次按住之后调（同一个事务里）。命中规则就落一轮例送，回这一轮的编号；不送回空。
     * 这里出任何错都不让开台失败：落明细那几步放在一个"保存点"里，出错只退回到保存点（不会留下半截的一轮），开台照常提交。
     * 数据库判死锁、等锁超时照旧抛出去（整个事务已经保不住了）。事务里只写数据库
     */
    /**
     * 1.0.12-rc2 P1-2：只读预查本次开台可能命中的开台例送默认 SKU ID，供 BarOrderService.open
     * 与开台必点 SKU 合并后按全局 sku_id ASC 一次性预锁 bar_sku_soldout，彻底消除 AB-BA 死锁。
     */
    public Long previewOpenGiftSkuId(BarTableDO table) {
        if (table == null) return null;
        BarOpenGiftRuleDO rule = ruleMapper.selectOne(new LambdaQueryWrapperX<BarOpenGiftRuleDO>().last("LIMIT 1"));
        if (rule == null || !Boolean.TRUE.equals(rule.getEnabled()) || rule.getProductId() == null) {
            return null;
        }
        List<Long> areas = rule.getAreaIds() == null ? List.of() : rule.getAreaIds();
        if (!areas.isEmpty() && !areas.contains(table.getAreaId())) {
            return null;
        }
        BarProductDO product = productMapper.selectById(rule.getProductId());
        if (product == null || Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)
                || Boolean.FALSE.equals(product.getAllowSale())
                || Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)) {
            return null;
        }
        List<BarProductSkuDO> skus = productSkuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, product.getId())
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        BarProductSkuDO defSku = skus.stream()
                .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF))
                .findFirst().orElse(null);
        return defSku == null ? null : defSku.getId();
    }

    public Long onOpen(BarOrderDO order, BarTableDO table, BarShiftLock.Held held) {
        try {
            TransactionTemplate nested = new TransactionTemplate(transactionManager);
            nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
            return nested.execute(tx -> give(order, table, held));
        } catch (org.springframework.dao.DataAccessException e) {
            // 1.0.12-rc2 P1-2：凡数据库/锁/超时级 DataAccessException 一律原样抛出，绝不吞掉已污染事务的异常
            throw e;
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException e) {
            log.warn("[开台例送] 单 {}（{}）没送成，开台照常：{}", order.getId(), order.getTableNo(), e.getMessage());
            return null;
        }
    }

    /** 命中规则就落一轮例送，回这一轮的编号；不命中回空 */
    private Long give(BarOrderDO order, BarTableDO table, BarShiftLock.Held held) {
        BarOpenGiftRuleDO rule = ruleMapper.selectOne(new LambdaQueryWrapperX<BarOpenGiftRuleDO>().last("LIMIT 1"));
        if (rule == null || !Boolean.TRUE.equals(rule.getEnabled()) || rule.getProductId() == null) {
            return null;
        }
        List<Long> areas = rule.getAreaIds() == null ? List.of() : rule.getAreaIds();
        if (!areas.isEmpty() && !areas.contains(table.getAreaId())) {
            return null;
        }
        BarProductDO product = productMapper.selectById(rule.getProductId());
        if (product == null || Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)
                || Boolean.FALSE.equals(product.getAllowSale())) {
            return null;
        }
        List<BarProductSkuDO> skus = productSkuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, product.getId())
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        BarProductSkuDO defSku = skus.stream()
                .filter(s -> !Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_OFF))
                .findFirst().orElse(null);
        // 兜底拦截店内套餐，防止产生无子杯幽灵例送单
        if (Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)) {
            return null;
        }
        // Helium P2-4：若商品有 SKU 但全部 SKU 均已下架，严禁绕过下架继续落例送
        if ((!skus.isEmpty() && defSku == null) || (skus.isEmpty() && !Objects.equals(product.getStatus(), BarProductDO.STATUS_ON_SALE))) {
            return null;
        }
        if (defSku != null && soldoutService.effectiveOfSku(defSku, product).isSoldOut()) {
            return null;
        }
        int qty = Math.max(1, Math.min(QUANTITY_MAX, rule.getQuantity() == null ? 1 : rule.getQuantity()));
        final Long[] batchIdHolder = new Long[1];
        boolean ok = soldoutService.tryDeductOpenGiftInTx(order.getId(),
                defSku == null ? null : defSku.getId(), product.getId(), qty, () -> {
                    Long userId = SecurityFrameworkUtils.getLoginUserId();
                    LocalDateTime now = LocalDateTime.now();
                    BarOrderBatchDO batch = new BarOrderBatchDO();
                    batch.setOrderId(order.getId());
                    batch.setBatchNo(1);
                    batch.setRemark(SOURCE);
                    batch.setItemCount(qty);
                    batch.setAmount(0);
                    batch.setBackfill(false);
                    batch.setSelfOrder(false);
                    batch.setMade(true);
                    batch.setMadeBy(userId);
                    batch.setMadeAt(now);
                    batch.setOrderedBy(userId);
                    batch.setOrderedAt(now);
                    batch.setShiftId(held == null ? null : held.id());
                    batch.setBizDate(held == null ? bizDayService.today() : held.bizDate());
                    batchMapper.insert(batch);
                    List<ChosenSpec> chosen = new ArrayList<>();
                    if (product.getSpecs() != null) {
                        for (BarProductDO.SpecGroup group : product.getSpecs()) {
                            if (group.getOptions() == null || group.getOptions().isEmpty()) {
                                continue;
                            }
                            ChosenSpec spec = new ChosenSpec();
                            spec.setGroup(group.getName());
                            spec.setOption(group.getOptions().get(0).getName());
                            spec.setPriceDelta(0);
                            chosen.add(spec);
                        }
                    }
                    String specText = chosen.stream().map(ChosenSpec::getOption).collect(Collectors.joining(" · "));
                    BarOrderItemDO row = new BarOrderItemDO();
                    row.setOrderId(order.getId());
                    row.setBatchId(batch.getId());
                    row.setKind(BarOrderItemDO.KIND_NORMAL);
                    row.setProductId(product.getId());
                    if (defSku != null) {
                        row.setSkuId(defSku.getId());
                        row.setSkuName(defSku.getName());
                        row.setUnitRatio(defSku.getUnitRatio() != null && defSku.getUnitRatio() >= 1 ? defSku.getUnitRatio() : 1);
                    } else {
                        row.setUnitRatio(1);
                    }
                    row.setProductName(product.getName());
                    row.setPicUrl(product.getPicUrl());
                    row.setSpecs(chosen);
                    row.setSpecText(specText.length() <= SPEC_TEXT_MAX ? specText : specText.substring(0, SPEC_TEXT_MAX));
                    row.setUnitPrice(0);
                    row.setQuantity(qty);
                    row.setVoidQuantity(0);
                    row.setGiftQuantity(qty);
                    row.setAmount(0);
                    row.setOrderedBy(order.getStaffId() != null ? order.getStaffId() : userId);
                    row.setOpenGift(true);
                    row.setStationId(product.getStationId() != null ? product.getStationId() : BarProductDO.STATION_BAR);
                    itemMapper.insert(row);
                    batchIdHolder[0] = batch.getId();
                    // 1.3.0 Slice 6A（Carbon P1-2）：开台例送入库后，事务提交异步触发出品单+传菜单
                    printerService.dispatchOrderPlacedAfterCommit(order, batch, List.of(row));
                    return row;
                });
        return ok ? batchIdHolder[0] : null;
    }

    // ========== 撤台 ==========

    /** 这张单上例送的那几行（退没退掉的都在）。没有是空 */
    public List<BarOrderItemDO> rowsOf(Long orderId) {
        return itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId).eq(BarOrderItemDO::getOpenGift, true).orderByAsc(BarOrderItemDO::getId));
    }

    /** 这几行例送里还没退掉的一共几份（撤台时这几份不拦） */
    public static int liveQuantity(List<BarOrderItemDO> rows) {
        return rows.stream().mapToInt(r -> Math.max(0, nz(r.getQuantity()) - nz(r.getVoidQuantity()))).sum();
    }

    /**
     * 撤台时随单清掉：例送里还没退的几份标成退掉（不算出品后退、不写退单记录），这一轮的份数跟着减。
     * 调用前这张单已经锁住；batches 是这张单的各轮（撤台时已经查出来的）
     */
    public void clearOnCancel(List<BarOrderItemDO> rows, List<BarOrderBatchDO> batches) {
        Map<Long, Integer> lessByBatch = new HashMap<>();
        List<BarSoldoutService.RestoreTarget> restoreTargets = new ArrayList<>();
        for (BarOrderItemDO r : rows) {
            int live = Math.max(0, nz(r.getQuantity()) - nz(r.getVoidQuantity()));
            if (live <= 0) {
                continue;
            }
            BarOrderItemDO upd = new BarOrderItemDO();
            upd.setId(r.getId());
            upd.setVoidQuantity(nz(r.getQuantity()));
            upd.setGiftQuantity(0);
            upd.setAmount(0);
            itemMapper.updateById(upd);
            lessByBatch.merge(r.getBatchId(), live, Integer::sum);
            if (nz(r.getSoldoutDeductedQty()) > nz(r.getSoldoutRestoredQty())) {
                restoreTargets.add(new BarSoldoutService.RestoreTarget(r, live));
            }
        }
        // Carbon P1-4：误开台立即撤台时，自动回补开台例送扣减的同日同 epoch 数量估清
        if (!restoreTargets.isEmpty()) {
            soldoutService.restoreItemsInTx(
                    restoreTargets,
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarSoldoutLogDO.ACTION_RESTORE_VOID,
                    "cancel-opengift");
        }
        for (BarOrderBatchDO b : batches) {
            Integer less = lessByBatch.get(b.getId());
            if (less != null) {
                BarOrderBatchDO upd = new BarOrderBatchDO();
                upd.setId(b.getId());
                upd.setItemCount(Math.max(0, nz(b.getItemCount()) - less));
                batchMapper.updateById(upd);
            }
        }
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

}
