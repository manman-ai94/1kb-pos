package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCategoryDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO.TimeWindow;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSoldoutLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTimeWindowRuleDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCategoryMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarSkuSoldoutMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarSoldoutLogMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTimeWindowRuleMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.AllArgsConstructor;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 商品估清与时段品核心服务（1.0.5 Batch 2）：
 * 1. 热锁分离：并发扣减/回补严格按 sku_id ASC 锁 bar_sku_soldout，绝不锁 bar_product 大表；
 *    调用方（下单/退单/换品/先付取消）已先持 bar_order 锁，全局锁序 bar_order -> bar_sku_soldout(ASC) 零死锁。
 * 2. 7A 老板拍板口径：
 *    - 当日手动估清与数量估清按自然营业日（06:00 切日）自动复原，无需脆弱 cron；
 *    - 未出品撤单 / 先付取消 / 换品待补差撤回 自动回补；已出品退单默认不回补（店长勾选才补）；
 *    - 回补严格校验 biz_day == today && epoch == row.epoch && restored < deducted，杜绝幽灵库存；
 *    - 时段品采用“可售时段”正向配置（半开区间 [start, end)，支持跨午夜如 21:00–02:00），读/下单实时计算。
 */
@Service
public class BarSoldoutService {

    public static final int MAX_QTY_LIMIT = 99999;
    public static final int MAX_WINDOWS = 4;
    public static final int MAX_BATCH_SKUS = 200;
    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):([0-5]\\d)$");

    public static final String REASON_MANUAL = "MANUAL";
    public static final String REASON_QTY_ZERO = "QTY_ZERO";
    public static final String REASON_WINDOW = "WINDOW";

    @Resource
    private BarSkuSoldoutMapper soldoutMapper;
    @Resource
    private BarSoldoutLogMapper soldoutLogMapper;
    @Resource
    private BarTimeWindowRuleMapper timeWindowRuleMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarPermService permService;

    // ==================== 1. 纯计算：营业日与时段品有效状态 ====================

    /** 自然营业日（06:00 切日）：保证次日 06:00 准点自动解除昨日估清，不受忘交班影响 */
    public static LocalDate currentBizDay(LocalDateTime now) {
        return BarBizDayService.naturalDate(now);
    }

    public static LocalDate currentBizDay() {
        return currentBizDay(LocalDateTime.now());
    }

    /** 校验并规范化可售时段列表 */
    public static List<TimeWindow> validateAndNormalizeWindows(List<TimeWindow> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_WINDOWS) {
            throw exception(SOLDOUT_WINDOW_INVALID, "最多配置 " + MAX_WINDOWS + " 个可售时段");
        }
        List<TimeWindow> out = new ArrayList<>(raw.size());
        for (TimeWindow w : raw) {
            if (w == null || StrUtil.isBlank(w.getStart()) || StrUtil.isBlank(w.getEnd())) {
                throw exception(SOLDOUT_WINDOW_INVALID, "起止时间不能为空");
            }
            String s = w.getStart().trim();
            String e = w.getEnd().trim();
            int sm = parseMinutes(s);
            int em = parseMinutes(e);
            if (sm < 0 || em < 0) {
                throw exception(SOLDOUT_WINDOW_INVALID, "请按 HH:mm 填写（如 21:00）");
            }
            if (sm == em) {
                throw exception(SOLDOUT_WINDOW_INVALID, "开始和结束时间不能相同");
            }
            TimeWindow clean = new TimeWindow();
            clean.setStart(s);
            clean.setEnd(e);
            out.add(clean);
        }
        return out;
    }

    public static int parseMinutes(String hhmm) {
        if (hhmm == null) return -1;
        Matcher m = HH_MM.matcher(hhmm.trim());
        if (!m.matches()) return -1;
        return Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
    }

    /** 半开区间 [start, end) 判定；start > end 表示跨午夜（如 21:00–02:00） */
    public static boolean isInWindows(List<TimeWindow> windows, LocalTime nowTime) {
        if (windows == null || windows.isEmpty()) {
            return true;
        }
        int nowMin = nowTime.getHour() * 60 + nowTime.getMinute();
        for (TimeWindow w : windows) {
            int sm = parseMinutes(w.getStart());
            int em = parseMinutes(w.getEnd());
            if (sm < 0 || em < 0 || sm == em) continue;
            if (sm < em) {
                if (nowMin >= sm && nowMin < em) return true;
            } else {
                // 跨午夜：如 21:00 ~ 02:00
                if (nowMin >= sm || nowMin < em) return true;
            }
        }
        return false;
    }

    /** 翻译成人话给老板与客人看，如："每天 21:00–02:00 可售" */
    public static String formatWindowsText(List<TimeWindow> windows) {
        if (windows == null || windows.isEmpty()) {
            return null;
        }
        String joined = windows.stream()
                .map(w -> w.getStart() + "–" + w.getEnd())
                .collect(Collectors.joining("、"));
        return "每天 " + joined + " 可售";
    }

    /** 纯计算单个 SKU 当前有效估清态（兼容无记录的老商品与跨日自动失效） */
    public static EffectiveState effectiveState(BarSkuSoldoutDO row, boolean legacySoldOut, LocalDate today, LocalTime nowTime) {
        return effectiveState(row, legacySoldOut, today, nowTime, List.of());
    }

    /** 纯计算单个 SKU 当前有效估清态（合并 SKU 专属时段与 1.0.12 时段品规则：SKU 自配优先，否则继承匹配的分类/商品时段规则） */
    public static EffectiveState effectiveState(BarSkuSoldoutDO row, boolean legacySoldOut, LocalDate today, LocalTime nowTime,
                                                List<TimeWindow> ruleWindows) {
        int skuWm = (row == null || row.getWindowMode() == null) ? BarSkuSoldoutDO.WINDOW_OFF : row.getWindowMode();
        List<TimeWindow> skuWins = skuWm == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY && row != null ? row.parseWindows() : List.of();
        List<TimeWindow> wins = !skuWins.isEmpty() ? skuWins : (ruleWindows != null ? ruleWindows : List.of());
        int wm = !wins.isEmpty() ? BarSkuSoldoutDO.WINDOW_ALLOW_ONLY : BarSkuSoldoutDO.WINDOW_OFF;
        String winText = wins.isEmpty() ? null : formatWindowsText(wins);
        boolean inWindow = wins.isEmpty() || isInWindows(wins, nowTime);

        if (row == null) {
            if (legacySoldOut) {
                return new EffectiveState(BarSkuSoldoutDO.MODE_MANUAL, null, null,
                        wm, wins, winText, true, REASON_MANUAL);
            }
            if (wm == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY && !inWindow) {
                return new EffectiveState(BarSkuSoldoutDO.MODE_NORMAL, null, null,
                        wm, wins, winText, true, REASON_WINDOW);
            }
            if (wm == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY) {
                return new EffectiveState(BarSkuSoldoutDO.MODE_NORMAL, null, null,
                        wm, wins, winText, false, null);
            }
            return EffectiveState.NORMAL;
        }

        boolean sameDay = row.getBizDay() != null && row.getBizDay().equals(today);
        int rawMode = row.getMode() == null ? BarSkuSoldoutDO.MODE_NORMAL : row.getMode();
        int effMode = sameDay ? rawMode : BarSkuSoldoutDO.MODE_NORMAL;

        Integer effRemain = null;
        Integer effInit = null;
        boolean dailySoldOut = false;
        String dailyReason = null;
        if (effMode == BarSkuSoldoutDO.MODE_MANUAL) {
            dailySoldOut = true;
            dailyReason = REASON_MANUAL;
        } else if (effMode == BarSkuSoldoutDO.MODE_QTY) {
            effRemain = Math.max(0, nz(row.getRemainQty()));
            effInit = row.getInitQty();
            if (effRemain <= 0) {
                dailySoldOut = true;
                dailyReason = REASON_QTY_ZERO;
            }
        }

        if (dailySoldOut) {
            return new EffectiveState(effMode, effRemain, effInit, wm, wins, winText, true, dailyReason);
        }
        if (wm == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY && !wins.isEmpty() && !inWindow) {
            return new EffectiveState(effMode, effRemain, effInit, wm, wins, winText, true, REASON_WINDOW);
        }
        return new EffectiveState(effMode, effRemain, effInit, wm, wins, winText, false, null);
    }

    /** 读取本店已启用的全部时段品规则（单次轻查询，支持按分类自动覆盖未来新增商品） */
    private List<BarTimeWindowRuleDO> listEnabledWindowRules() {
        return timeWindowRuleMapper.selectList(new LambdaQueryWrapperX<BarTimeWindowRuleDO>()
                .eq(BarTimeWindowRuleDO::getEnabled, true)
                .orderByAsc(BarTimeWindowRuleDO::getSort)
                .orderByAsc(BarTimeWindowRuleDO::getId));
    }

    /** 归并某个商品命中的全部时段品规则窗口（命中任一绑定分类或绑定商品即生效，去重保序） */
    private static List<TimeWindow> resolveRuleWindowsFor(BarProductDO product, List<BarTimeWindowRuleDO> enabledRules) {
        if (product == null || CollUtil.isEmpty(enabledRules)) {
            return List.of();
        }
        Long pid = product.getId();
        Long cid = product.getCategoryId();
        List<TimeWindow> merged = null;
        Set<String> seen = null;
        for (BarTimeWindowRuleDO rule : enabledRules) {
            if (rule == null) continue;
            boolean hit = (cid != null && rule.parseCategoryIds().contains(cid))
                    || (pid != null && rule.parseProductIds().contains(pid));
            if (!hit) continue;
            for (TimeWindow w : rule.parseWindows()) {
                if (w == null || StrUtil.isBlank(w.getStart()) || StrUtil.isBlank(w.getEnd())) continue;
                String k = w.getStart().trim() + "|" + w.getEnd().trim();
                if (seen == null) {
                    seen = new LinkedHashSet<>();
                    merged = new ArrayList<>();
                }
                if (seen.add(k)) {
                    merged.add(w);
                }
            }
        }
        return merged == null ? List.of() : merged;
    }

    /** 批量读取多个 SKU 的原始估清配置（单次 IN 查询，0 N+1） */
    public Map<Long, BarSkuSoldoutDO> mapBySkuIds(Collection<Long> skuIds) {
        if (CollUtil.isEmpty(skuIds)) {
            return Map.of();
        }
        List<Long> clean = skuIds.stream().filter(Objects::nonNull).distinct().toList();
        if (clean.isEmpty()) {
            return Map.of();
        }
        return soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                        .in(BarSkuSoldoutDO::getSkuId, clean))
                .stream().collect(Collectors.toMap(BarSkuSoldoutDO::getSkuId, r -> r, (a, b) -> a));
    }

    /** 批量计算多个 SKU 当前有效估清态 */
    public Map<Long, EffectiveState> effectiveMap(Collection<BarProductSkuDO> skus, Map<Long, BarProductDO> productMap) {
        if (CollUtil.isEmpty(skus)) {
            return Map.of();
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = currentBizDay(now);
        LocalTime nowTime = now.toLocalTime();
        Map<Long, BarSkuSoldoutDO> raw = mapBySkuIds(skus.stream().map(BarProductSkuDO::getId).toList());
        List<BarTimeWindowRuleDO> enabledRules = listEnabledWindowRules();
        Map<Long, BarProductDO> prodLookup = productMap == null ? new HashMap<>() : new HashMap<>(productMap);
        if (!enabledRules.isEmpty()) {
            Set<Long> missingPids = skus.stream()
                    .filter(s -> s != null && s.getProductId() != null && !prodLookup.containsKey(s.getProductId()))
                    .map(BarProductSkuDO::getProductId)
                    .collect(Collectors.toSet());
            if (!missingPids.isEmpty()) {
                for (BarProductDO p : productMapper.selectBatchIds(missingPids)) {
                    if (p != null && p.getId() != null) prodLookup.put(p.getId(), p);
                }
            }
        }
        Map<Long, List<TimeWindow>> ruleWinByProd = new HashMap<>();
        Map<Long, EffectiveState> out = new HashMap<>(skus.size());
        for (BarProductSkuDO sku : skus) {
            if (sku == null || sku.getId() == null) continue;
            BarProductDO p = sku.getProductId() == null ? null : prodLookup.get(sku.getProductId());
            boolean legacySold = Objects.equals(sku.getStatus(), BarProductSkuDO.STATUS_SOLD_OUT)
                    || (p != null && Objects.equals(p.getStatus(), BarProductDO.STATUS_SOLD_OUT));
            List<TimeWindow> rWins = (p == null || enabledRules.isEmpty())
                    ? List.of()
                    : ruleWinByProd.computeIfAbsent(p.getId(), k -> resolveRuleWindowsFor(p, enabledRules));
            out.put(sku.getId(), effectiveState(raw.get(sku.getId()), legacySold, today, nowTime, rWins));
        }
        return out;
    }

    /** 判断单个 SKU 当前是否可下单（无锁快速预检，仅用于界面/前置校验；真实落单必须走 deductForItemsInTx） */
    public EffectiveState effectiveOfSku(BarProductSkuDO sku, BarProductDO product) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = currentBizDay(now);
        LocalTime nowTime = now.toLocalTime();
        List<BarTimeWindowRuleDO> enabledRules = listEnabledWindowRules();
        BarProductDO resolvedProd = product;
        if (resolvedProd == null && sku != null && sku.getProductId() != null && !enabledRules.isEmpty()) {
            resolvedProd = productMapper.selectById(sku.getProductId());
        }
        List<TimeWindow> rWins = resolveRuleWindowsFor(resolvedProd, enabledRules);
        if (sku == null || sku.getId() == null) {
            boolean leg = resolvedProd != null && Objects.equals(resolvedProd.getStatus(), BarProductDO.STATUS_SOLD_OUT);
            return effectiveState(null, leg, today, nowTime, rWins);
        }
        BarSkuSoldoutDO row = soldoutMapper.selectById(sku.getId());
        boolean legacySold = Objects.equals(sku.getStatus(), BarProductSkuDO.STATUS_SOLD_OUT)
                || (resolvedProd != null && Objects.equals(resolvedProd.getStatus(), BarProductDO.STATUS_SOLD_OUT));
        return effectiveState(row, legacySold, today, nowTime, rWins);
    }

    /** 计算单品整体实时状态：2 下架 > 全部启用 SKU 均估清返回 1 > 否则 0（兼容老接口读 status） */
    public int effectiveProductStatus(BarProductDO product) {
        if (product == null) {
            return BarProductDO.STATUS_OFF;
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)) {
            return BarProductDO.STATUS_OFF;
        }
        List<BarProductSkuDO> skus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, product.getId())
                .ne(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF));
        if (skus.isEmpty()) {
            return product.getStatus() == null ? BarProductDO.STATUS_ON_SALE : product.getStatus();
        }
        Map<Long, EffectiveState> stMap = effectiveMap(skus, Map.of(product.getId(), product));
        boolean allSold = skus.stream().allMatch(s -> stMap.getOrDefault(s.getId(), EffectiveState.NORMAL).isSoldOut());
        return allSold ? BarProductDO.STATUS_SOLD_OUT : BarProductDO.STATUS_ON_SALE;
    }

    // ==================== 2. 并发防超卖扣减（必须在订单事务内、锁 bar_order 后调用） ====================

    /**
     * 严格按 sku_id ASC 锁 bar_sku_soldout 并原子校验+扣减：
     * - 校验时段品窗口、当日手动估清、当日数量估清余量；
     * - 数量估清扣减后写回 bar_order_item 的 soldoutBizDay/soldoutEpoch/soldoutDeductedQty + 幂等流水 bar_soldout_log；
     * - 任意一件不足或售罄即抛业务异常，由外层订单事务整批回滚（零部分扣减）。
     */
    public void deductForItemsInTx(Long orderId, List<BarOrderItemDO> items) {
        if (CollUtil.isEmpty(items)) {
            return;
        }
        List<BarOrderItemDO> targets = items.stream()
                .filter(it -> it != null && it.getSkuId() != null && nz(it.getQuantity()) > 0
                        && BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_SET)
                .toList();
        if (targets.isEmpty()) {
            return;
        }
        // 严格按 sku_id 升序归并需求量，彻底杜绝 AB-BA 死锁
        TreeMap<Long, Integer> needBySku = new TreeMap<>();
        Map<Long, String> labelBySku = new HashMap<>();
        Map<Long, Long> prodIdBySku = new HashMap<>();
        for (BarOrderItemDO it : targets) {
            needBySku.merge(it.getSkuId(), it.getQuantity(), Integer::sum);
            labelBySku.putIfAbsent(it.getSkuId(), formatItemLabel(it));
            if (it.getProductId() != null) {
                prodIdBySku.putIfAbsent(it.getSkuId(), it.getProductId());
            }
        }
        List<Long> sortedSkuIds = new ArrayList<>(needBySku.keySet());
        List<BarSkuSoldoutDO> lockedRows = soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .in(BarSkuSoldoutDO::getSkuId, sortedSkuIds)
                .orderByAsc(BarSkuSoldoutDO::getSkuId)
                .last("FOR UPDATE"));
        List<BarTimeWindowRuleDO> enabledRules = listEnabledWindowRules();
        if (lockedRows.isEmpty() && enabledRules.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = currentBizDay(now);
        LocalTime nowTime = now.toLocalTime();
        Map<Long, BarSkuSoldoutDO> lockedMap = new LinkedHashMap<>();
        for (BarSkuSoldoutDO row : lockedRows) {
            lockedMap.put(row.getSkuId(), row);
        }
        Map<Long, BarProductDO> prodMap = Map.of();
        if (!enabledRules.isEmpty() && !prodIdBySku.isEmpty()) {
            prodMap = productMapper.selectBatchIds(new HashSet<>(prodIdBySku.values())).stream()
                    .filter(Objects::nonNull)
                    .collect(Collectors.toMap(BarProductDO::getId, p -> p, (a, b) -> a));
        }

        // 先对所有目标 SKU 校验 1.0.12 时段品规则（含无 bar_sku_soldout 行但命中分类/商品规则的 SKU）
        for (Long skuId : sortedSkuIds) {
            BarSkuSoldoutDO row = lockedMap.get(skuId);
            Long pid = prodIdBySku.get(skuId);
            List<TimeWindow> rWins = pid == null ? List.of() : resolveRuleWindowsFor(prodMap.get(pid), enabledRules);
            String label = labelBySku.getOrDefault(skuId, "该商品");
            EffectiveState st = effectiveState(row, false, today, nowTime, rWins);
            if (st.isSoldOut()) {
                if (REASON_WINDOW.equals(st.getReason())) {
                    throw exception(PRODUCT_SOLDOUT_WINDOW, label, st.getWindowText());
                }
                throw exception(PRODUCT_NOT_ON_SALE, label);
            }
            if (row != null && st.getMode() == BarSkuSoldoutDO.MODE_QTY) {
                int need = needBySku.getOrDefault(skuId, 0);
                int rem = nz(st.getRemainQty());
                if (rem < need) {
                    throw exception(PRODUCT_SOLDOUT_INSUFFICIENT, label, rem);
                }
            }
        }
        if (lockedMap.isEmpty()) {
            return;
        }

        // 真正扣减数量估清 + 落明细快照 + 幂等流水
        for (BarOrderItemDO it : targets) {
            BarSkuSoldoutDO row = lockedMap.get(it.getSkuId());
            if (row == null) continue;
            EffectiveState st = effectiveState(row, false, today, nowTime);
            if (st.getMode() != BarSkuSoldoutDO.MODE_QTY) continue;
            if (it.getId() == null) continue;

            String rid = "place:" + it.getId();
            if (logExists(rid)) {
                continue;
            }
            int qty = it.getQuantity();
            int nextRem = Math.max(0, nz(row.getRemainQty()) - qty);
            row.setRemainQty(nextRem);
            soldoutMapper.update(null, new LambdaUpdateWrapper<BarSkuSoldoutDO>()
                    .eq(BarSkuSoldoutDO::getSkuId, row.getSkuId())
                    .set(BarSkuSoldoutDO::getRemainQty, nextRem));

            int epoch = nz(row.getEpoch());
            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getId, it.getId())
                    .set(BarOrderItemDO::getSoldoutBizDay, today)
                    .set(BarOrderItemDO::getSoldoutEpoch, epoch)
                    .set(BarOrderItemDO::getSoldoutDeductedQty, qty)
                    .set(BarOrderItemDO::getSoldoutRestoredQty, 0));
            it.setSoldoutBizDay(today);
            it.setSoldoutEpoch(epoch);
            it.setSoldoutDeductedQty(qty);
            it.setSoldoutRestoredQty(0);

            insertLog(rid, row.getSkuId(), row.getProductId(), orderId, it.getId(),
                    -qty, nextRem, today, epoch, BarSoldoutLogDO.ACTION_DEDUCT);
        }
    }

    /**
     * 1.0.12-rc2 P1-2：按全局 sku_id ASC 一次性预锁一批 bar_sku_soldout 行，
     * 供 BarOrderService.open 同时执行开台例送与开台必点前对齐锁序，杜绝跨钩子/降级循环 AB-BA 死锁。
     */
    public void prelockSkusAscInTx(Collection<Long> skuIds) {
        if (CollUtil.isEmpty(skuIds)) return;
        List<Long> sorted = skuIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .sorted()
                .toList();
        if (sorted.isEmpty()) return;
        soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .in(BarSkuSoldoutDO::getSkuId, sorted)
                .orderByAsc(BarSkuSoldoutDO::getSkuId)
                .last("FOR UPDATE"));
    }

    /**
     * 开台例送安全尝试扣减（Carbon P1-4 & 1.0.12-rc2 P2-2）：
     * 若该例送商品今日已估清 / 命中 SKU 专属或分类/商品 bar_time_window_rule 非可售时段 / 余量不足，返回 false 优雅跳过而不阻断开台；
     * 扣减成功后同步往例送明细写回 soldoutBizDay/soldoutEpoch/soldoutDeductedQty，供误开台撤台时精准回补。
     */
    public boolean tryDeductOpenGiftInTx(Long orderId, Long skuId, Long productId, int qty, Supplier<BarOrderItemDO> insertAndReturnItem) {
        if (skuId == null || qty <= 0) {
            insertAndReturnItem.get();
            return true;
        }
        BarSkuSoldoutDO row = soldoutMapper.selectOne(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .eq(BarSkuSoldoutDO::getSkuId, skuId)
                .last("FOR UPDATE"));
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = currentBizDay(now);
        List<BarTimeWindowRuleDO> enabledRules = listEnabledWindowRules();
        BarProductDO prod = (!enabledRules.isEmpty() && productId != null) ? productMapper.selectById(productId) : null;
        List<TimeWindow> ruleWins = resolveRuleWindowsFor(prod, enabledRules);
        EffectiveState st = effectiveState(row, false, today, now.toLocalTime(), ruleWins);
        if (st.isSoldOut()) {
            return false;
        }
        if (row == null) {
            insertAndReturnItem.get();
            return true;
        }
        if (st.getMode() == BarSkuSoldoutDO.MODE_QTY && nz(st.getRemainQty()) < qty) {
            return false;
        }
        BarOrderItemDO inserted = insertAndReturnItem.get();
        if (st.getMode() == BarSkuSoldoutDO.MODE_QTY) {
            int nextRem = Math.max(0, nz(row.getRemainQty()) - qty);
            int epoch = nz(row.getEpoch());
            soldoutMapper.update(null, new LambdaUpdateWrapper<BarSkuSoldoutDO>()
                    .eq(BarSkuSoldoutDO::getSkuId, skuId)
                    .set(BarSkuSoldoutDO::getRemainQty, nextRem));
            Long itemId = inserted == null ? null : inserted.getId();
            if (itemId != null) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getId, itemId)
                        .set(BarOrderItemDO::getSoldoutBizDay, today)
                        .set(BarOrderItemDO::getSoldoutEpoch, epoch)
                        .set(BarOrderItemDO::getSoldoutDeductedQty, qty)
                        .set(BarOrderItemDO::getSoldoutRestoredQty, 0));
                inserted.setSoldoutBizDay(today);
                inserted.setSoldoutEpoch(epoch);
                inserted.setSoldoutDeductedQty(qty);
                inserted.setSoldoutRestoredQty(0);
            }
            insertLog(itemId != null ? "opengift:" + itemId : "opengift:" + orderId + ":" + skuId,
                    skuId, productId, orderId, itemId,
                    -qty, nextRem, today, epoch, BarSoldoutLogDO.ACTION_DEDUCT);
        }
        return true;
    }

    // ==================== 3. 条件回补（先付取消/换品撤回/退单） ====================

    public record RestoreTarget(BarOrderItemDO item, int qty) {}

    /**
     * 幂等条件回补数量估清：
     * 仅当 item 扣减过估清、仍在同一营业日、且 bar_sku_soldout 当前仍处于同 epoch 数量估清态时才回补；
     * 跨 06:00 切日或人工重设库存（epoch 递增）后静默跳过，彻底防止幽灵库存！
     */
    public int restoreItemsInTx(List<RestoreTarget> targets, String action, String ridPrefix) {
        if (CollUtil.isEmpty(targets)) {
            return 0;
        }
        LocalDate today = currentBizDay();
        List<RestoreTarget> eligible = new ArrayList<>();
        TreeSet<Long> skuIds = new TreeSet<>();
        for (RestoreTarget t : targets) {
            if (t == null || t.item() == null || t.qty() <= 0) continue;
            BarOrderItemDO it = t.item();
            if (it.getId() == null || it.getSkuId() == null) continue;
            if (nz(it.getSoldoutDeductedQty()) <= nz(it.getSoldoutRestoredQty())) continue;
            if (!today.equals(it.getSoldoutBizDay()) || it.getSoldoutEpoch() == null) continue;
            eligible.add(t);
            skuIds.add(it.getSkuId());
        }
        if (eligible.isEmpty()) {
            return 0;
        }
        // 严格按 sku_id ASC 锁估清行
        List<BarSkuSoldoutDO> locked = soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .in(BarSkuSoldoutDO::getSkuId, skuIds)
                .orderByAsc(BarSkuSoldoutDO::getSkuId)
                .last("FOR UPDATE"));
        Map<Long, BarSkuSoldoutDO> rowMap = locked.stream()
                .collect(Collectors.toMap(BarSkuSoldoutDO::getSkuId, r -> r, (a, b) -> a));

        int totalRestored = 0;
        for (RestoreTarget t : eligible) {
            BarOrderItemDO it = t.item();
            BarSkuSoldoutDO row = rowMap.get(it.getSkuId());
            if (row == null) continue;
            if (!Integer.valueOf(BarSkuSoldoutDO.MODE_QTY).equals(row.getMode())
                    || !today.equals(row.getBizDay())
                    || !Objects.equals(row.getEpoch(), it.getSoldoutEpoch())) {
                // 跨日、已解除估清、或店长已重置过数量(epoch变化)：绝不加幽灵库存
                continue;
            }
            String rid = trimRid(ridPrefix + ":" + it.getId());
            if (logExists(rid)) {
                continue;
            }
            // 重新读取防同事务内多次回补超额
            BarOrderItemDO latest = itemMapper.selectById(it.getId());
            int deducted = latest != null ? nz(latest.getSoldoutDeductedQty()) : nz(it.getSoldoutDeductedQty());
            int alreadyRestored = latest != null ? nz(latest.getSoldoutRestoredQty()) : nz(it.getSoldoutRestoredQty());
            int canRestore = Math.max(0, deducted - alreadyRestored);
            int delta = Math.min(t.qty(), canRestore);
            if (delta <= 0) {
                continue;
            }
            int nextRem = nz(row.getRemainQty()) + delta;
            row.setRemainQty(nextRem);
            soldoutMapper.update(null, new LambdaUpdateWrapper<BarSkuSoldoutDO>()
                    .eq(BarSkuSoldoutDO::getSkuId, row.getSkuId())
                    .set(BarSkuSoldoutDO::getRemainQty, nextRem));

            int nextRestored = alreadyRestored + delta;
            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getId, it.getId())
                    .set(BarOrderItemDO::getSoldoutRestoredQty, nextRestored));
            it.setSoldoutRestoredQty(nextRestored);

            insertLog(rid, row.getSkuId(), row.getProductId(), it.getOrderId(), it.getId(),
                    delta, nextRem, today, nz(row.getEpoch()), action);
            totalRestored += delta;
        }
        return totalRestored;
    }

    // ==================== 4. 门店管理端：单品设置 / 批量设置 / 一键取消 / 时段品 ====================

    /**
     * 兼容老接口 POST /bar/product/sold-out { id, soldOut }：
     * 锁序 bar_product -> bar_sku_soldout(ASC)，同步写全部在售 SKU 的当日手动估清，06:00 自动复原！
     */
    @Transactional(rollbackFor = Exception.class)
    public void setProductManualSoldout(Long productId, boolean soldOut) {
        BarProductDO product = productId == null ? null : productMapper.selectOne(
                new LambdaQueryWrapperX<BarProductDO>().eq(BarProductDO::getId, productId).last("FOR UPDATE"));
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)) {
            throw exception(PRODUCT_OFF_SHELF);
        }
        List<BarProductSkuDO> skus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, productId)
                .ne(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF)
                .orderByAsc(BarProductSkuDO::getId));
        LocalDate today = currentBizDay();
        int targetMode = soldOut ? BarSkuSoldoutDO.MODE_MANUAL : BarSkuSoldoutDO.MODE_NORMAL;
        upsertSoldoutRowsLocked(skus, targetMode, null, null, null, today);
        // 清理历史老 status=1 残留，使 bar_sku_soldout 成为唯一真相源（次日 06:00 才可自动复原）
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_SOLD_OUT)) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, productId)
                    .set(BarProductDO::getStatus, BarProductDO.STATUS_ON_SALE));
        }
        skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, productId)
                .eq(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_SOLD_OUT)
                .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
    }

    /**
     * 单 SKU 精细设置：支持 估清(mode=1) / 限量(mode=2, qty) / 恢复(mode=0) / 可售时段配置(windowMode + windows)。
     * 改时段品仅管理层(ADMIN)可操作；改当日估清/限量店里人人可点（暗场秒停售）。
     */
    @Transactional(rollbackFor = Exception.class)
    public EffectiveState setSkuSoldout(Long skuId, Integer mode, Integer qty,
                                        Integer windowMode, List<TimeWindow> windows) {
        if (skuId == null) {
            throw invalidParamException("请指定商品规格");
        }
        if (mode == null && windowMode == null) {
            throw invalidParamException("请指定估清方式或可售时段");
        }
        if (windowMode != null) {
            permService.requireModule("配置时段品", "time_window");
        }
        BarProductSkuDO sku = skuMapper.selectById(skuId);
        if (sku == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        BarProductDO product = productMapper.selectOne(new LambdaQueryWrapperX<BarProductDO>()
                .eq(BarProductDO::getId, sku.getProductId()).last("FOR UPDATE"));
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF)
                || Objects.equals(sku.getStatus(), BarProductSkuDO.STATUS_OFF)) {
            throw exception(PRODUCT_OFF_SHELF);
        }
        validateModeAndQty(mode, qty);
        List<TimeWindow> normalizedWins = null;
        if (windowMode != null) {
            if (windowMode != BarSkuSoldoutDO.WINDOW_OFF && windowMode != BarSkuSoldoutDO.WINDOW_ALLOW_ONLY) {
                throw exception(SOLDOUT_WINDOW_INVALID, "不支持的时段模式");
            }
            if (windowMode == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY) {
                normalizedWins = validateAndNormalizeWindows(windows);
                if (normalizedWins.isEmpty()) {
                    throw exception(SOLDOUT_WINDOW_INVALID, "开启时段品须至少配置 1 个可售时段");
                }
            } else {
                normalizedWins = List.of();
            }
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = currentBizDay(now);
        upsertSoldoutRowsLocked(List.of(sku), mode, qty, windowMode, normalizedWins, today);
        // 清理老表残留 status=1
        if (Objects.equals(sku.getStatus(), BarProductSkuDO.STATUS_SOLD_OUT)) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .eq(BarProductSkuDO::getId, sku.getId())
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_SOLD_OUT)) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .eq(BarProductDO::getId, product.getId())
                    .set(BarProductDO::getStatus, BarProductDO.STATUS_ON_SALE));
        }
        // 1.0.12-rc2 P2-2：同步合并分类/商品 bar_time_window_rule 规则时段，确保单点改估清回包与菜单/下单口径 100% 一致
        return effectiveOfSku(sku, product);
    }

    /**
     * 批量估清 / 批量限量 / 批量恢复（Carbon P0-3 + Helium P1-2 加固版）：
     * 严格遵守全局锁序 bar_product(id ASC) -> bar_product_sku -> bar_sku_soldout(sku_id ASC)，杜绝 AB-BA 死锁与全表间隙锁。
     */
    @Transactional(rollbackFor = Exception.class)
    public int batchSetSoldout(List<Long> skuIds, Integer mode, Integer qty) {
        if (CollUtil.isEmpty(skuIds)) {
            throw invalidParamException("请先选择商品");
        }
        if (mode == null) {
            throw invalidParamException("请指定估清方式");
        }
        validateModeAndQty(mode, qty);
        List<Long> cleanIds = skuIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (cleanIds.size() > MAX_BATCH_SKUS) {
            throw invalidParamException("单次最多批量调整 " + MAX_BATCH_SKUS + " 个规格");
        }
        List<BarProductSkuDO> preSkus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .in(BarProductSkuDO::getId, cleanIds)
                .ne(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF)
                .orderByAsc(BarProductSkuDO::getId));
        if (preSkus.isEmpty()) {
            return 0;
        }
        // 1) 按 product_id ASC 先锁 bar_product，与 updateProduct/deleteProduct/setSkuSoldout 全局锁序完全一致
        List<Long> sortedProdIds = preSkus.stream().map(BarProductSkuDO::getProductId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        List<BarProductDO> lockedProds = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .in(BarProductDO::getId, sortedProdIds)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        Set<Long> activeProdIds = lockedProds.stream()
                .filter(p -> !Objects.equals(p.getStatus(), BarProductDO.STATUS_OFF))
                .map(BarProductDO::getId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (activeProdIds.isEmpty()) {
            return 0;
        }
        // 锁后重查有效 SKU（防止并发改下架/删规格）
        List<BarProductSkuDO> activeSkus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .in(BarProductSkuDO::getId, cleanIds)
                .in(BarProductSkuDO::getProductId, activeProdIds)
                .ne(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF)
                .orderByAsc(BarProductSkuDO::getId));
        if (activeSkus.isEmpty()) {
            return 0;
        }
        // 2) 在锁 bar_sku_soldout 之前先用精确主键清理老 status=1 残留（零间隙锁、零反向锁序）
        List<Long> legacyProdIds = lockedProds.stream()
                .filter(p -> Objects.equals(p.getStatus(), BarProductDO.STATUS_SOLD_OUT))
                .map(BarProductDO::getId).toList();
        if (!legacyProdIds.isEmpty()) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .in(BarProductDO::getId, legacyProdIds)
                    .set(BarProductDO::getStatus, BarProductDO.STATUS_ON_SALE));
        }
        List<Long> legacySkuIds = activeSkus.stream()
                .filter(s -> Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_SOLD_OUT))
                .map(BarProductSkuDO::getId).toList();
        if (!legacySkuIds.isEmpty()) {
            skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .in(BarProductSkuDO::getId, legacySkuIds)
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
        }
        // 3) 最后按 sku_id ASC 精确主键锁 bar_sku_soldout 落盘
        LocalDate today = currentBizDay();
        upsertSoldoutRowsLocked(activeSkus, mode, qty, null, null, today);
        return activeSkus.size();
    }

    /**
     * 一键取消估清（Carbon P0-3 + Helium P1-2 加固版）：
     * 无锁预收集候选 ID → 严格按 bar_product(id ASC) → bar_product_sku(id ASC) → bar_sku_soldout(sku_id ASC) 精确主键点锁，
     * 彻底消除全店二级索引间隙锁放大与乱序 AB-BA 死锁；保留时段品配置不动。
     */
    @Transactional(rollbackFor = Exception.class)
    public int clearAllSoldout() {
        List<BarSkuSoldoutDO> candSoldouts = soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .in(BarSkuSoldoutDO::getMode, BarSkuSoldoutDO.MODE_MANUAL, BarSkuSoldoutDO.MODE_QTY)
                .orderByAsc(BarSkuSoldoutDO::getSkuId));
        List<BarProductDO> candLegacyProds = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .eq(BarProductDO::getStatus, BarProductDO.STATUS_SOLD_OUT)
                .orderByAsc(BarProductDO::getId));
        List<BarProductSkuDO> candLegacySkus = skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_SOLD_OUT)
                .orderByAsc(BarProductSkuDO::getId));
        if (candSoldouts.isEmpty() && candLegacyProds.isEmpty() && candLegacySkus.isEmpty()) {
            return 0;
        }
        TreeSet<Long> prodIdSet = new TreeSet<>();
        candSoldouts.forEach(r -> { if (r.getProductId() != null) prodIdSet.add(r.getProductId()); });
        candLegacyProds.forEach(p -> { if (p.getId() != null) prodIdSet.add(p.getId()); });
        candLegacySkus.forEach(s -> { if (s.getProductId() != null) prodIdSet.add(s.getProductId()); });

        // 1) 先按 id ASC 主键精确锁 bar_product 并清理历史 status=1
        int legacyCleared = 0;
        if (!prodIdSet.isEmpty()) {
            List<BarProductDO> lockedProds = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .in(BarProductDO::getId, prodIdSet)
                    .orderByAsc(BarProductDO::getId)
                    .last("FOR UPDATE"));
            List<Long> resetProdIds = lockedProds.stream()
                    .filter(p -> Objects.equals(p.getStatus(), BarProductDO.STATUS_SOLD_OUT))
                    .map(BarProductDO::getId).toList();
            if (!resetProdIds.isEmpty()) {
                productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                        .in(BarProductDO::getId, resetProdIds)
                        .set(BarProductDO::getStatus, BarProductDO.STATUS_ON_SALE));
            }
        }
        // 2) 主键精确清理历史 bar_product_sku.status=1
        List<Long> legacySkuIds = candLegacySkus.stream().map(BarProductSkuDO::getId).filter(Objects::nonNull).distinct().sorted().toList();
        if (!legacySkuIds.isEmpty()) {
            legacyCleared = skuMapper.update(null, new LambdaUpdateWrapper<BarProductSkuDO>()
                    .in(BarProductSkuDO::getId, legacySkuIds)
                    .eq(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_SOLD_OUT)
                    .set(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_ON_SALE));
        }
        // 3) 最后按 sku_id ASC 主键点锁 bar_sku_soldout 重置当日估清（保留时段品配置）
        int count = 0;
        List<Long> soldoutSkuIds = candSoldouts.stream().map(BarSkuSoldoutDO::getSkuId).filter(Objects::nonNull).distinct().sorted().toList();
        if (!soldoutSkuIds.isEmpty()) {
            List<BarSkuSoldoutDO> lockedRows = soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                    .in(BarSkuSoldoutDO::getSkuId, soldoutSkuIds)
                    .orderByAsc(BarSkuSoldoutDO::getSkuId)
                    .last("FOR UPDATE"));
            LocalDate today = currentBizDay();
            for (BarSkuSoldoutDO r : lockedRows) {
                if (!Integer.valueOf(BarSkuSoldoutDO.MODE_MANUAL).equals(r.getMode())
                        && !Integer.valueOf(BarSkuSoldoutDO.MODE_QTY).equals(r.getMode())) {
                    continue;
                }
                boolean wasActiveToday = today.equals(r.getBizDay());
                soldoutMapper.update(null, new LambdaUpdateWrapper<BarSkuSoldoutDO>()
                        .eq(BarSkuSoldoutDO::getSkuId, r.getSkuId())
                        .set(BarSkuSoldoutDO::getMode, BarSkuSoldoutDO.MODE_NORMAL)
                        .set(BarSkuSoldoutDO::getRemainQty, 0)
                        .set(BarSkuSoldoutDO::getInitQty, null)
                        .set(BarSkuSoldoutDO::getBizDay, null)
                        .set(BarSkuSoldoutDO::getEpoch, nz(r.getEpoch()) + 1));
                if (wasActiveToday) {
                    count++;
                }
            }
        }
        return Math.max(count, legacyCleared);
    }

    /** 删除商品或删除 SKU 时物理清理关联估清行（Carbon P2-2，避免 PK 冲突；调用方已持 bar_product 锁） */
    public void deleteByProductId(Long productId) {
        if (productId == null) return;
        soldoutMapper.physicalDeleteByProductId(productId);
    }

    public void deleteBySkuIds(Collection<Long> skuIds) {
        if (CollUtil.isEmpty(skuIds)) return;
        soldoutMapper.physicalDeleteBySkuIds(skuIds);
    }

    // ==================== 4. 1.0.12 Part A（新增#3）：独立「时段品」规则 CRUD ====================

    public List<TimeWindowRuleVO> listTimeWindowRules() {
        List<BarTimeWindowRuleDO> rows = timeWindowRuleMapper.selectList(new LambdaQueryWrapperX<BarTimeWindowRuleDO>()
                .orderByAsc(BarTimeWindowRuleDO::getSort)
                .orderByAsc(BarTimeWindowRuleDO::getId));
        return rows.stream().map(r -> {
            List<TimeWindow> wins = r.parseWindows();
            return new TimeWindowRuleVO(
                    r.getId(), r.getName(), wins, formatWindowsText(wins),
                    r.parseCategoryIds(), r.parseProductIds(),
                    !Boolean.FALSE.equals(r.getEnabled()), nz(r.getSort()));
        }).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Long saveTimeWindowRule(Long id, String name, List<TimeWindow> windows,
                                   List<Long> categoryIds, List<Long> productIds, Boolean enabled, Integer sort) {
        if (!permService.current().isCanAdmin()) {
            throw invalidParamException("时段品规则仅店长/老板可配置");
        }
        String nm = StrUtil.trim(name);
        if (StrUtil.isBlank(nm) || nm.length() > 64) {
            throw invalidParamException("时段名称请填写 1–64 字");
        }
        List<TimeWindow> cleanWins = validateAndNormalizeWindows(windows);
        if (cleanWins.isEmpty()) {
            throw exception(SOLDOUT_WINDOW_INVALID, "请至少配置 1 个可售时段");
        }
        List<Long> cleanCats = categoryIds == null ? List.of()
                : categoryIds.stream().filter(x -> x != null && x > 0).distinct().toList();
        List<Long> cleanProds = productIds == null ? List.of()
                : productIds.stream().filter(x -> x != null && x > 0).distinct().toList();
        if (cleanCats.isEmpty() && cleanProds.isEmpty()) {
            throw invalidParamException("请至少选择 1 个商品分类或具体商品");
        }
        if (cleanCats.size() > 100 || cleanProds.size() > 500) {
            throw invalidParamException("单条时段规则最多绑定 100 个分类和 500 款商品");
        }
        // 多租户归属校验：仅允许绑定本店真实存在的分类与商品
        if (!cleanCats.isEmpty()) {
            List<BarCategoryDO> foundCats = categoryMapper.selectBatchIds(cleanCats);
            Set<Long> validCatIds = foundCats.stream().filter(Objects::nonNull).map(BarCategoryDO::getId).collect(Collectors.toSet());
            cleanCats = cleanCats.stream().filter(validCatIds::contains).toList();
        }
        if (!cleanProds.isEmpty()) {
            List<BarProductDO> foundProds = productMapper.selectBatchIds(cleanProds);
            Set<Long> validProdIds = foundProds.stream().filter(Objects::nonNull).map(BarProductDO::getId).collect(Collectors.toSet());
            cleanProds = cleanProds.stream().filter(validProdIds::contains).toList();
        }
        if (cleanCats.isEmpty() && cleanProds.isEmpty()) {
            throw invalidParamException("所选分类或商品不存在，请刷新后重试");
        }
        boolean en = enabled == null || enabled;
        int st = sort == null ? 0 : Math.max(0, Math.min(9999, sort));
        if (id != null && id > 0) {
            BarTimeWindowRuleDO exist = timeWindowRuleMapper.selectById(id);
            if (exist == null) {
                throw invalidParamException("该时段规则不存在或已被删除");
            }
            timeWindowRuleMapper.update(null, new LambdaUpdateWrapper<BarTimeWindowRuleDO>()
                    .eq(BarTimeWindowRuleDO::getId, id)
                    .set(BarTimeWindowRuleDO::getName, nm)
                    .set(BarTimeWindowRuleDO::getWindows, JSONUtil.toJsonStr(cleanWins))
                    .set(BarTimeWindowRuleDO::getCategoryIds, JSONUtil.toJsonStr(cleanCats))
                    .set(BarTimeWindowRuleDO::getProductIds, JSONUtil.toJsonStr(cleanProds))
                    .set(BarTimeWindowRuleDO::getEnabled, en)
                    .set(BarTimeWindowRuleDO::getSort, st));
            return id;
        }
        BarTimeWindowRuleDO row = new BarTimeWindowRuleDO();
        row.setName(nm);
        row.setWindows(JSONUtil.toJsonStr(cleanWins));
        row.setCategoryIds(JSONUtil.toJsonStr(cleanCats));
        row.setProductIds(JSONUtil.toJsonStr(cleanProds));
        row.setEnabled(en);
        row.setSort(st);
        timeWindowRuleMapper.insert(row);
        return row.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggleTimeWindowRule(Long id, boolean enabled) {
        if (!permService.current().isCanAdmin()) {
            throw invalidParamException("时段品规则仅店长/老板可配置");
        }
        if (id == null || timeWindowRuleMapper.selectById(id) == null) {
            throw invalidParamException("该时段规则不存在");
        }
        timeWindowRuleMapper.update(null, new LambdaUpdateWrapper<BarTimeWindowRuleDO>()
                .eq(BarTimeWindowRuleDO::getId, id)
                .set(BarTimeWindowRuleDO::getEnabled, enabled));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTimeWindowRule(Long id) {
        if (!permService.current().isCanAdmin()) {
            throw invalidParamException("时段品规则仅店长/老板可配置");
        }
        if (id == null || timeWindowRuleMapper.selectById(id) == null) {
            throw invalidParamException("该时段规则不存在");
        }
        timeWindowRuleMapper.deleteById(id);
    }

    public record TimeWindowRuleVO(
            Long id,
            String name,
            List<TimeWindow> windows,
            String windowText,
            List<Long> categoryIds,
            List<Long> productIds,
            boolean enabled,
            int sort
    ) {}

    // ==================== 内部工具 ====================

    private void upsertSoldoutRowsLocked(List<BarProductSkuDO> sortedSkus, Integer mode, Integer qty,
                                         Integer windowMode, List<TimeWindow> normalizedWins, LocalDate today) {
        if (sortedSkus.isEmpty()) return;
        List<Long> skuIds = sortedSkus.stream().map(BarProductSkuDO::getId).toList();
        List<BarSkuSoldoutDO> existingList = soldoutMapper.selectList(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                .in(BarSkuSoldoutDO::getSkuId, skuIds)
                .orderByAsc(BarSkuSoldoutDO::getSkuId)
                .last("FOR UPDATE"));
        Map<Long, BarSkuSoldoutDO> existingMap = existingList.stream()
                .collect(Collectors.toMap(BarSkuSoldoutDO::getSkuId, r -> r, (a, b) -> a));

        for (BarProductSkuDO sku : sortedSkus) {
            BarSkuSoldoutDO ex = existingMap.get(sku.getId());
            if (ex == null) {
                BarSkuSoldoutDO row = new BarSkuSoldoutDO();
                row.setSkuId(sku.getId());
                row.setProductId(sku.getProductId());
                if (mode != null) {
                    applyModeToRow(row, mode, qty, today, 1);
                } else {
                    row.setMode(BarSkuSoldoutDO.MODE_NORMAL);
                    row.setRemainQty(0);
                    row.setInitQty(null);
                    row.setBizDay(null);
                    row.setEpoch(1);
                }
                if (windowMode != null) {
                    row.setWindowMode(windowMode);
                    row.setWindows(windowMode == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY ? JSONUtil.toJsonStr(normalizedWins) : null);
                } else {
                    row.setWindowMode(BarSkuSoldoutDO.WINDOW_OFF);
                    row.setWindows(null);
                }
                try {
                    soldoutMapper.insert(row);
                } catch (DuplicateKeyException dup) {
                    // 并发首次插入同一 SKU 估清行：复查加锁并按更新落盘
                    BarSkuSoldoutDO retry = soldoutMapper.selectOne(new LambdaQueryWrapperX<BarSkuSoldoutDO>()
                            .eq(BarSkuSoldoutDO::getSkuId, sku.getId()).last("FOR UPDATE"));
                    if (retry != null) {
                        updateExistingRow(retry, mode, qty, windowMode, normalizedWins, today);
                    }
                }
            } else {
                updateExistingRow(ex, mode, qty, windowMode, normalizedWins, today);
            }
        }
    }

    private void updateExistingRow(BarSkuSoldoutDO ex, Integer mode, Integer qty,
                                   Integer windowMode, List<TimeWindow> normalizedWins, LocalDate today) {
        LambdaUpdateWrapper<BarSkuSoldoutDO> uw = new LambdaUpdateWrapper<BarSkuSoldoutDO>()
                .eq(BarSkuSoldoutDO::getSkuId, ex.getSkuId());
        boolean changed = false;
        if (mode != null) {
            int nextEpoch = nz(ex.getEpoch()) + 1;
            uw.set(BarSkuSoldoutDO::getMode, mode)
                    .set(BarSkuSoldoutDO::getEpoch, nextEpoch);
            if (mode == BarSkuSoldoutDO.MODE_QTY) {
                uw.set(BarSkuSoldoutDO::getRemainQty, qty)
                        .set(BarSkuSoldoutDO::getInitQty, qty)
                        .set(BarSkuSoldoutDO::getBizDay, today);
            } else if (mode == BarSkuSoldoutDO.MODE_MANUAL) {
                uw.set(BarSkuSoldoutDO::getRemainQty, 0)
                        .set(BarSkuSoldoutDO::getInitQty, null)
                        .set(BarSkuSoldoutDO::getBizDay, today);
            } else {
                uw.set(BarSkuSoldoutDO::getRemainQty, 0)
                        .set(BarSkuSoldoutDO::getInitQty, null)
                        .set(BarSkuSoldoutDO::getBizDay, null);
            }
            changed = true;
        }
        if (windowMode != null) {
            uw.set(BarSkuSoldoutDO::getWindowMode, windowMode)
                    .set(BarSkuSoldoutDO::getWindows,
                            windowMode == BarSkuSoldoutDO.WINDOW_ALLOW_ONLY ? JSONUtil.toJsonStr(normalizedWins) : null);
            changed = true;
        }
        if (changed) {
            soldoutMapper.update(null, uw);
        }
    }

    private static void applyModeToRow(BarSkuSoldoutDO row, int mode, Integer qty, LocalDate today, int epoch) {
        row.setMode(mode);
        row.setEpoch(epoch);
        if (mode == BarSkuSoldoutDO.MODE_QTY) {
            row.setRemainQty(qty);
            row.setInitQty(qty);
            row.setBizDay(today);
        } else if (mode == BarSkuSoldoutDO.MODE_MANUAL) {
            row.setRemainQty(0);
            row.setInitQty(null);
            row.setBizDay(today);
        } else {
            row.setRemainQty(0);
            row.setInitQty(null);
            row.setBizDay(null);
        }
    }

    private static void validateModeAndQty(Integer mode, Integer qty) {
        if (mode == null) return;
        if (mode != BarSkuSoldoutDO.MODE_NORMAL
                && mode != BarSkuSoldoutDO.MODE_MANUAL
                && mode != BarSkuSoldoutDO.MODE_QTY) {
            throw invalidParamException("估清方式不对");
        }
        if (mode == BarSkuSoldoutDO.MODE_QTY) {
            if (qty == null || qty < 1 || qty > MAX_QTY_LIMIT) {
                throw invalidParamException("数量估清请填写 1–" + MAX_QTY_LIMIT + " 之间的整数");
            }
        }
    }

    private boolean logExists(String rid) {
        return soldoutLogMapper.selectCount(new LambdaQueryWrapperX<BarSoldoutLogDO>()
                .eq(BarSoldoutLogDO::getRid, rid)) > 0;
    }

    private void insertLog(String rid, Long skuId, Long productId, Long orderId, Long orderItemId,
                           int delta, int afterQty, LocalDate bizDay, int epoch, String action) {
        BarSoldoutLogDO log = new BarSoldoutLogDO();
        log.setRid(trimRid(rid));
        log.setSkuId(skuId);
        log.setProductId(productId);
        log.setOrderId(orderId);
        log.setOrderItemId(orderItemId);
        log.setDelta(delta);
        log.setAfterQty(afterQty);
        log.setBizDay(bizDay);
        log.setEpoch(epoch);
        log.setAction(action);
        try {
            soldoutLogMapper.insert(log);
        } catch (DuplicateKeyException ignored) {
            // 幂等兜底
        }
    }

    private static String trimRid(String rid) {
        return rid.length() <= 64 ? rid : rid.substring(0, 64);
    }

    private static String formatItemLabel(BarOrderItemDO it) {
        String name = StrUtil.blankToDefault(it.getProductName(), "该商品");
        if (StrUtil.isNotBlank(it.getSkuName()) && !"份".equals(it.getSkuName())) {
            return name + "（" + it.getSkuName() + "）";
        }
        return name;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    @Data
    @AllArgsConstructor
    public static class EffectiveState {
        public static final EffectiveState NORMAL = new EffectiveState(
                BarSkuSoldoutDO.MODE_NORMAL, null, null, BarSkuSoldoutDO.WINDOW_OFF, List.of(), null, false, null);

        /** 当日有效模式：0 正常 1 手动估清 2 数量估清 */
        private int mode;
        /** 数量估清剩余份数（mode=2 且当日有效时非空） */
        private Integer remainQty;
        /** 数量估清初始份数 */
        private Integer initQty;
        /** 时段品模式：0 关闭 1 仅所设时段可售 */
        private int windowMode;
        /** 可售时段列表 */
        private List<TimeWindow> windows;
        /** 人话回显，如 "每天 21:00–02:00 可售" */
        private String windowText;
        /** 当前时刻是否处于估清不可售态 */
        private boolean soldOut;
        /** 售罄原因：null / MANUAL / QTY_ZERO / WINDOW */
        private String reason;
    }

}
