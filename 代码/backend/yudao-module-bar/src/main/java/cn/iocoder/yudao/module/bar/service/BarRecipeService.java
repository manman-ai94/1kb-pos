package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import jakarta.annotation.Resource;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 商品做法管理核心服务（1.0.5 Batch 3 · 1A 老板拍板）：
 * - 做法组（必选 / 多选）+ 组内做法（名称 / 整数分加价 / 默认选中）+ 按分组批量关联商品；
 * - 严禁伪造“小料商品分类”污染商品库：做法加价在下单瞬间写入不可变快照（recipe_snapshot + recipe_extra_unit），
 *   按「商品份数 × 单份做法加价」整数分算账，后续改价绝不漂移历史老账；
 * - 销量统计按快照内 optionId 实时聚合，同样满足“统计加价做法销量”诉求。
 */
@Service
public class BarRecipeService {

    public static final int MAX_OPTIONS_PER_GROUP = 30;
    public static final int MAX_EXTRA_PRICE = 1_000_000; // ¥10,000
    public static final int MAX_STATS_DAYS = 93;

    @Resource
    private BarRecipeGroupMapper groupMapper;
    @Resource
    private BarRecipeOptionMapper optionMapper;
    @Resource
    private BarProductRecipeRelMapper relMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarPermService permService;

    // ==================== 1. 查询（0 N+1） ====================

    public List<RecipeGroupVO> listGroups() {
        List<BarRecipeGroupDO> groups = groupMapper.selectList(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                .orderByAsc(BarRecipeGroupDO::getSort).orderByAsc(BarRecipeGroupDO::getId));
        if (groups.isEmpty()) {
            return List.of();
        }
        List<Long> groupIds = groups.stream().map(BarRecipeGroupDO::getId).toList();
        Map<Long, List<BarRecipeOptionDO>> optMap = optionMapper.selectList(new LambdaQueryWrapperX<BarRecipeOptionDO>()
                        .in(BarRecipeOptionDO::getGroupId, groupIds)
                        .orderByAsc(BarRecipeOptionDO::getSort).orderByAsc(BarRecipeOptionDO::getId))
                .stream().collect(Collectors.groupingBy(BarRecipeOptionDO::getGroupId, LinkedHashMap::new, Collectors.toList()));
        List<BarProductRecipeRelDO> allRels = relMapper.selectList(new LambdaQueryWrapperX<BarProductRecipeRelDO>()
                .in(BarProductRecipeRelDO::getGroupId, groupIds)
                .orderByAsc(BarProductRecipeRelDO::getId));
        Set<Long> rawPids = allRels.stream().map(BarProductRecipeRelDO::getProductId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> livePids = rawPids.isEmpty() ? Set.of()
                : productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, rawPids))
                        .stream().map(BarProductDO::getId).collect(Collectors.toSet());
        Map<Long, List<Long>> prodMap = allRels.stream()
                .filter(r -> r.getProductId() != null && livePids.contains(r.getProductId()))
                .collect(Collectors.groupingBy(BarProductRecipeRelDO::getGroupId,
                        Collectors.mapping(BarProductRecipeRelDO::getProductId, Collectors.toList())));
        List<RecipeGroupVO> out = new ArrayList<>(groups.size());
        for (BarRecipeGroupDO g : groups) {
            RecipeGroupVO vo = toGroupVO(g, optMap.getOrDefault(g.getId(), List.of()), prodMap.getOrDefault(g.getId(), List.of()));
            out.add(vo);
        }
        return out;
    }

    /** 批量按商品 ID 查绑定的做法组及选项（供商品列表、点单、客人端共用，单次 IN 查询 0 N+1） */
    public Map<Long, List<RecipeGroupVO>> mapGroupsByProductIds(Collection<Long> productIds) {
        if (CollUtil.isEmpty(productIds)) {
            return Map.of();
        }
        List<Long> cleanPids = productIds.stream().filter(Objects::nonNull).distinct().toList();
        if (cleanPids.isEmpty()) {
            return Map.of();
        }
        List<BarProductRecipeRelDO> rels = relMapper.selectList(new LambdaQueryWrapperX<BarProductRecipeRelDO>()
                .in(BarProductRecipeRelDO::getProductId, cleanPids)
                .orderByAsc(BarProductRecipeRelDO::getSort).orderByAsc(BarProductRecipeRelDO::getId));
        if (rels.isEmpty()) {
            return Map.of();
        }
        Set<Long> groupIds = rels.stream().map(BarProductRecipeRelDO::getGroupId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (groupIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BarRecipeGroupDO> groupMap = groupMapper.selectList(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                        .in(BarRecipeGroupDO::getId, groupIds))
                .stream().collect(Collectors.toMap(BarRecipeGroupDO::getId, g -> g, (a, b) -> a));
        Map<Long, List<BarRecipeOptionDO>> optMap = optionMapper.selectList(new LambdaQueryWrapperX<BarRecipeOptionDO>()
                        .in(BarRecipeOptionDO::getGroupId, groupIds)
                        .orderByAsc(BarRecipeOptionDO::getSort).orderByAsc(BarRecipeOptionDO::getId))
                .stream().collect(Collectors.groupingBy(BarRecipeOptionDO::getGroupId, LinkedHashMap::new, Collectors.toList()));

        Map<Long, List<RecipeGroupVO>> result = new LinkedHashMap<>();
        for (BarProductRecipeRelDO rel : rels) {
            BarRecipeGroupDO g = groupMap.get(rel.getGroupId());
            if (g == null) continue;
            List<BarRecipeOptionDO> opts = optMap.getOrDefault(g.getId(), List.of());
            if (opts.isEmpty()) continue;
            result.computeIfAbsent(rel.getProductId(), k -> new ArrayList<>())
                    .add(toGroupVO(g, opts, null));
        }
        return result;
    }

    // ==================== 2. 增删改与按分组关联商品 ====================

    @Transactional(rollbackFor = Exception.class)
    public Long saveGroup(SaveGroupReq req) {
        if (req == null) {
            throw invalidParamException("参数不能为空");
        }
        String name = StrUtil.trimToNull(req.getName());
        if (name == null || name.length() > 32) {
            throw invalidParamException("做法组名称请填 1–32 个字");
        }
        boolean required = Boolean.TRUE.equals(req.getRequired());
        boolean multiSelect = Boolean.TRUE.equals(req.getMultiSelect());
        List<SaveOptionReq> cleanOpts = validateOptions(req.getOptions(), multiSelect);

        Long groupId;
        if (req.getId() == null) {
            checkGroupNameUnique(name, null);
            int sort = req.getSort() == null ? 0 : req.getSort();
            BarRecipeGroupDO row = new BarRecipeGroupDO();
            row.setName(name);
            row.setRequired(required);
            row.setMultiSelect(multiSelect);
            row.setSort(sort);
            groupMapper.insert(row);
            groupId = row.getId();
            for (int i = 0; i < cleanOpts.size(); i++) {
                SaveOptionReq o = cleanOpts.get(i);
                BarRecipeOptionDO opt = new BarRecipeOptionDO();
                opt.setGroupId(groupId);
                opt.setName(o.getName());
                opt.setExtraPrice(o.getExtraPrice());
                opt.setIsDefault(Boolean.TRUE.equals(o.getIsDefault()));
                opt.setSort(o.getSort() != null ? o.getSort() : i);
                optionMapper.insert(opt);
            }
        } else {
            BarRecipeGroupDO existing = groupMapper.selectOne(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                    .eq(BarRecipeGroupDO::getId, req.getId()).last("FOR UPDATE"));
            if (existing == null) {
                throw exception(RECIPE_GROUP_NOT_EXISTS);
            }
            checkGroupNameUnique(name, existing.getId());
            groupId = existing.getId();
            int sort = req.getSort() != null ? req.getSort() : (existing.getSort() == null ? 0 : existing.getSort());
            BarRecipeGroupDO upd = new BarRecipeGroupDO();
            upd.setId(groupId);
            upd.setName(name);
            upd.setRequired(required);
            upd.setMultiSelect(multiSelect);
            upd.setSort(sort);
            groupMapper.updateById(upd);

            List<BarRecipeOptionDO> oldOpts = optionMapper.selectList(new LambdaQueryWrapperX<BarRecipeOptionDO>()
                    .eq(BarRecipeOptionDO::getGroupId, groupId));
            Map<Long, BarRecipeOptionDO> oldById = oldOpts.stream()
                    .collect(Collectors.toMap(BarRecipeOptionDO::getId, x -> x, (a, b) -> a));
            Set<Long> keepIds = new HashSet<>();
            for (int i = 0; i < cleanOpts.size(); i++) {
                SaveOptionReq o = cleanOpts.get(i);
                int s = o.getSort() != null ? o.getSort() : i;
                BarRecipeOptionDO matched = o.getId() != null ? oldById.get(o.getId()) : null;
                if (matched != null) {
                    keepIds.add(matched.getId());
                    BarRecipeOptionDO ou = new BarRecipeOptionDO();
                    ou.setId(matched.getId());
                    ou.setName(o.getName());
                    ou.setExtraPrice(o.getExtraPrice());
                    ou.setIsDefault(Boolean.TRUE.equals(o.getIsDefault()));
                    ou.setSort(s);
                    optionMapper.updateById(ou);
                } else {
                    BarRecipeOptionDO ni = new BarRecipeOptionDO();
                    ni.setGroupId(groupId);
                    ni.setName(o.getName());
                    ni.setExtraPrice(o.getExtraPrice());
                    ni.setIsDefault(Boolean.TRUE.equals(o.getIsDefault()));
                    ni.setSort(s);
                    optionMapper.insert(ni);
                }
            }
            List<Long> dropIds = oldOpts.stream().map(BarRecipeOptionDO::getId)
                    .filter(id -> !keepIds.contains(id)).toList();
            if (!dropIds.isEmpty()) {
                optionMapper.deleteBatchIds(dropIds);
            }
        }

        if (req.getProductIds() != null) {
            replaceGroupProductsInTx(groupId, req.getProductIds());
        }
        return groupId;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteGroup(Long groupId) {
        BarRecipeGroupDO existing = groupId == null ? null : groupMapper.selectOne(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                .eq(BarRecipeGroupDO::getId, groupId).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(RECIPE_GROUP_NOT_EXISTS);
        }
        relMapper.delete(new LambdaQueryWrapperX<BarProductRecipeRelDO>().eq(BarProductRecipeRelDO::getGroupId, groupId));
        optionMapper.delete(new LambdaQueryWrapperX<BarRecipeOptionDO>().eq(BarRecipeOptionDO::getGroupId, groupId));
        groupMapper.deleteById(groupId);
    }

    /** 按做法组批量关联商品（PM #5：左下角“按分组关联商品”） */
    @Transactional(rollbackFor = Exception.class)
    public int bindGroupProducts(Long groupId, List<Long> productIds) {
        BarRecipeGroupDO existing = groupId == null ? null : groupMapper.selectOne(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                .eq(BarRecipeGroupDO::getId, groupId).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(RECIPE_GROUP_NOT_EXISTS);
        }
        return replaceGroupProductsInTx(groupId, productIds == null ? List.of() : productIds);
    }

    /** 商品保存时更新其关联的做法组（调用方已持 bar_product 锁，绝不反锁 bar_recipe_group 防死锁） */
    public void bindProductGroupsInTx(Long productId, List<Long> groupIds) {
        if (productId == null) return;
        List<Long> cleanGids = groupIds == null ? List.of()
                : groupIds.stream().filter(Objects::nonNull).distinct().toList();
        if (!cleanGids.isEmpty()) {
            Set<Long> mine = groupMapper.selectList(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                            .in(BarRecipeGroupDO::getId, cleanGids))
                    .stream().map(BarRecipeGroupDO::getId).collect(Collectors.toSet());
            if (!mine.containsAll(cleanGids)) {
                throw exception(RECIPE_GROUP_NOT_EXISTS);
            }
        }
        // 增量 diff 更新：保留未变行减少锁竞争与间隙锁死锁风险，仅按需同步 sort
        List<BarProductRecipeRelDO> existingRels = relMapper.selectList(new LambdaQueryWrapperX<BarProductRecipeRelDO>()
                .eq(BarProductRecipeRelDO::getProductId, productId));
        Map<Long, BarProductRecipeRelDO> existingByGid = existingRels.stream()
                .collect(Collectors.toMap(BarProductRecipeRelDO::getGroupId, r -> r, (a, b) -> a));
        Set<Long> wantSet = new HashSet<>(cleanGids);
        List<Long> dropIds = existingRels.stream()
                .filter(r -> !wantSet.contains(r.getGroupId()))
                .map(BarProductRecipeRelDO::getId).toList();
        if (!dropIds.isEmpty()) {
            relMapper.deleteBatchIds(dropIds);
        }
        int sort = 0;
        for (Long gid : cleanGids) {
            BarProductRecipeRelDO cur = existingByGid.get(gid);
            if (cur == null) {
                BarProductRecipeRelDO rel = new BarProductRecipeRelDO();
                rel.setProductId(productId);
                rel.setGroupId(gid);
                rel.setSort(sort);
                relMapper.insert(rel);
            } else if (!Objects.equals(cur.getSort(), sort)) {
                BarProductRecipeRelDO upd = new BarProductRecipeRelDO();
                upd.setId(cur.getId());
                upd.setSort(sort);
                relMapper.updateById(upd);
            }
            sort++;
        }
    }

    public void deleteRelByProductId(Long productId) {
        if (productId == null) return;
        relMapper.delete(new LambdaQueryWrapperX<BarProductRecipeRelDO>().eq(BarProductRecipeRelDO::getProductId, productId));
    }

    // ==================== 3. 下单权威校验 + 暗场默认项填充 + 不可变快照 ====================

    /**
     * 下单解析商品关联做法：
     * - requestedOptionIds == null：暗场快捷 1 秒加单 / 老端未传做法时，自动带入各关联组标了 isDefault=true 的默认做法；
     * - requestedOptionIds != null：严格按前端提交校验（非必选组允许用户取消默认项，必选组至少选 1 项）；
     * - 任何越权/非本品关联做法、单选组多选、必选组漏选均由后端硬拦截；
     * - 金额全部整数分 Math.addExact 计算。
     */
    public ResolvedRecipes resolveForOrder(BarProductDO product, List<Long> requestedOptionIds) {
        if (product == null || product.getId() == null) {
            return ResolvedRecipes.EMPTY;
        }
        List<RecipeGroupVO> groups = mapGroupsByProductIds(List.of(product.getId()))
                .getOrDefault(product.getId(), List.of());
        if (groups.isEmpty()) {
            if (requestedOptionIds != null && !requestedOptionIds.isEmpty()) {
                throw exception(RECIPE_INVALID, product.getName() + " 未配置做法");
            }
            return ResolvedRecipes.EMPTY;
        }

        Map<Long, RecipeGroupVO> groupById = new LinkedHashMap<>();
        Map<Long, RecipeOptionVO> optById = new HashMap<>();
        Map<Long, Long> optToGroup = new HashMap<>();
        for (RecipeGroupVO g : groups) {
            groupById.put(g.getId(), g);
            for (RecipeOptionVO o : g.getOptions()) {
                optById.put(o.getId(), o);
                optToGroup.put(o.getId(), g.getId());
            }
        }

        Map<Long, List<RecipeOptionVO>> pickedByGroup = new LinkedHashMap<>();
        if (requestedOptionIds == null) {
            // 暗场默认项自动填充
            for (RecipeGroupVO g : groups) {
                List<RecipeOptionVO> defs = g.getOptions().stream()
                        .filter(o -> Boolean.TRUE.equals(o.getIsDefault()))
                        .toList();
                if (!defs.isEmpty()) {
                    pickedByGroup.put(g.getId(), Boolean.TRUE.equals(g.getMultiSelect()) ? defs : List.of(defs.get(0)));
                }
            }
        } else {
            LinkedHashSet<Long> seen = new LinkedHashSet<>();
            for (Long oid : requestedOptionIds) {
                if (oid == null) {
                    throw exception(RECIPE_INVALID, "做法编号不能为空");
                }
                if (!seen.add(oid)) continue;
                RecipeOptionVO opt = optById.get(oid);
                Long gid = optToGroup.get(oid);
                if (opt == null || gid == null) {
                    throw exception(RECIPE_INVALID, "所选做法不属于「" + product.getName() + "」或已失效");
                }
                pickedByGroup.computeIfAbsent(gid, k -> new ArrayList<>()).add(opt);
            }
        }

        List<RecipeSnap> snaps = new ArrayList<>();
        List<Long> canonicalIds = new ArrayList<>();
        int extraUnit = 0;
        for (RecipeGroupVO g : groups) {
            List<RecipeOptionVO> chosen = pickedByGroup.getOrDefault(g.getId(), List.of());
            if (!Boolean.TRUE.equals(g.getMultiSelect()) && chosen.size() > 1) {
                throw exception(RECIPE_INVALID, "「" + g.getName() + "」为单选做法，只能选 1 项");
            }
            if (Boolean.TRUE.equals(g.getRequired()) && chosen.isEmpty()) {
                throw exception(RECIPE_REQUIRED, product.getName(), g.getName());
            }
            for (RecipeOptionVO o : chosen) {
                int ep = o.getExtraPrice() == null ? 0 : Math.max(0, o.getExtraPrice());
                extraUnit = Math.addExact(extraUnit, ep);
                snaps.add(new RecipeSnap(g.getId(), g.getName(), o.getId(), o.getName(), ep));
                canonicalIds.add(o.getId());
            }
        }
        String label = snaps.stream().map(RecipeSnap::getOptionName).collect(Collectors.joining(" · "));
        return new ResolvedRecipes(snaps, extraUnit, label, canonicalIds);
    }

    /**
     * 供下单幂等指纹 samePlace 归一化做法 ID 列表：
     * - requestedOptionIds != null：若含 null 元素返回 null（哨兵，令 samePlace=false 交由正常校验拦错）；否则去重排序；
     * - requestedOptionIds == null：按商品当前默认做法解析（与 resolveForOrder 暗场自动填充语义完全一致），消除同批混点/重试失配。
     */
    public static List<Long> canonicalOptionIdsForCompare(
            Map<Long, List<RecipeGroupVO>> groupsByProd, Long productId, List<Long> requestedOptionIds) {
        if (requestedOptionIds != null) {
            for (Long oid : requestedOptionIds) {
                if (oid == null) return null;
            }
            return requestedOptionIds.stream().distinct().sorted().toList();
        }
        if (productId == null || groupsByProd == null) {
            return List.of();
        }
        List<RecipeGroupVO> groups = groupsByProd.getOrDefault(productId, List.of());
        if (groups.isEmpty()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (RecipeGroupVO g : groups) {
            List<RecipeOptionVO> defs = g.getOptions().stream()
                    .filter(o -> Boolean.TRUE.equals(o.getIsDefault()))
                    .toList();
            if (!defs.isEmpty()) {
                if (Boolean.TRUE.equals(g.getMultiSelect())) {
                    defs.forEach(o -> ids.add(o.getId()));
                } else {
                    ids.add(defs.get(0).getId());
                }
            }
        }
        return ids.stream().distinct().sorted().toList();
    }

    /**
     * 供会员商品券核销等无做法选择器入口使用：有默认项取默认项；必选组无默认项时兜底取该组最低加价（优先免费）的首选项，
     * 避免有效会员券被必选无默认做法组卡死无法核销。
     */
    public List<Long> defaultOrFallbackOptionIds(Long productId) {
        if (productId == null) {
            return List.of();
        }
        List<RecipeGroupVO> groups = mapGroupsByProductIds(List.of(productId))
                .getOrDefault(productId, List.of());
        if (groups.isEmpty()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (RecipeGroupVO g : groups) {
            List<RecipeOptionVO> defs = g.getOptions().stream()
                    .filter(o -> Boolean.TRUE.equals(o.getIsDefault()))
                    .toList();
            if (!defs.isEmpty()) {
                if (Boolean.TRUE.equals(g.getMultiSelect())) {
                    defs.forEach(o -> ids.add(o.getId()));
                } else {
                    ids.add(defs.get(0).getId());
                }
            } else if (Boolean.TRUE.equals(g.getRequired()) && !g.getOptions().isEmpty()) {
                RecipeOptionVO fallback = g.getOptions().stream()
                        .min(Comparator.comparingInt(o -> o.getExtraPrice() == null ? 0 : o.getExtraPrice()))
                        .orElse(g.getOptions().get(0));
                ids.add(fallback.getId());
            }
        }
        return ids;
    }

    public static List<RecipeSnap> parseSnapshot(String json) {
        if (StrUtil.isBlank(json)) {
            return List.of();
        }
        try {
            List<RecipeSnap> list = JSONUtil.toList(json, RecipeSnap.class);
            return list == null ? List.of() : list;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    // ==================== 4. 做法加价销量统计（1A：按快照聚合，绝不污染商品库） ====================

    public List<RecipeSalesStatVO> salesStats(LocalDate from, LocalDate to, Boolean paidOnly) {
        return salesStats(from, to, paidOnly, null);
    }

    public List<RecipeSalesStatVO> salesStats(LocalDate from, LocalDate to, Boolean paidOnly, Integer days) {
        permService.requireReportModule("做法加价统计", "recipe", "rpt_goods");
        LocalDate anchor = resolveActiveBizDate();
        LocalDate start;
        LocalDate end;
        if (from == null && to == null && days != null && days >= 1) {
            int span = Math.min(days, MAX_STATS_DAYS);
            end = anchor;
            start = anchor.minusDays(span - 1L);
        } else {
            start = from == null ? anchor : from;
            end = to == null ? start : to;
        }
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > MAX_STATS_DAYS) {
            throw invalidParamException("统计日期范围最多 " + MAX_STATS_DAYS + " 天");
        }
        // 同时兼容「已出票（made=true）」与「已收款结清但尚未清台/补单」批次，排除未付待撤与已撤批次
        List<BarOrderBatchDO> batches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .ge(BarOrderBatchDO::getBizDate, start)
                .le(BarOrderBatchDO::getBizDate, end)
                .eq(BarOrderBatchDO::getPrepayPending, false)
                .eq(BarOrderBatchDO::getPrepayCanceled, false));
        if (batches.isEmpty()) {
            return List.of();
        }
        // 排除已撤台作废订单（STATUS_CANCELED），对齐全仓实售口径
        Set<Long> orderIds = batches.stream().map(BarOrderBatchDO::getOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> validOrderIds = new HashSet<>();
        for (List<Long> chunk : CollUtil.split(new ArrayList<>(orderIds), 500)) {
            for (BarOrderDO o : orderMapper.selectBatchIds(chunk)) {
                if (o != null && !Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(o.getStatus())) {
                    validOrderIds.add(o.getId());
                }
            }
        }
        List<Long> validBatchIds = batches.stream()
                .filter(b -> b.getOrderId() != null && validOrderIds.contains(b.getOrderId()))
                .map(BarOrderBatchDO::getId).sorted().toList();
        if (validBatchIds.isEmpty()) {
            return List.of();
        }
        boolean onlyPaid = Boolean.TRUE.equals(paidOnly);
        Map<Long, RecipeSalesStatVO> agg = new LinkedHashMap<>();
        // 分片查询防 93 天高单量门店超大 IN 包与堆内存暴涨
        for (List<Long> batchChunk : CollUtil.split(validBatchIds, 500)) {
            List<BarOrderItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .in(BarOrderItemDO::getBatchId, batchChunk)
                    .isNotNull(BarOrderItemDO::getRecipeSnapshot)
                    .orderByAsc(BarOrderItemDO::getId));
            for (BarOrderItemDO it : items) {
                if (Boolean.TRUE.equals(it.getOpenGift())) continue;
                int qty = it.getQuantity() == null ? 0 : it.getQuantity();
                int voidQty = it.getVoidQuantity() == null ? 0 : it.getVoidQuantity();
                int giftQty = it.getGiftQuantity() == null ? 0 : it.getGiftQuantity();
                // 扣除退品与赠酒（含商品券核销转赠），严禁 ¥0 赠饮虚增实售加价总额
                int effQty = Math.max(0, qty - voidQty - giftQty);
                if (effQty <= 0) continue;
                List<RecipeSnap> snaps = parseSnapshot(it.getRecipeSnapshot());
                for (RecipeSnap s : snaps) {
                    if (s == null || s.getOptionId() == null) continue;
                    int ep = s.getExtraPrice() == null ? 0 : s.getExtraPrice();
                    if (onlyPaid && ep <= 0) continue;
                    RecipeSalesStatVO row = agg.computeIfAbsent(s.getOptionId(), k -> {
                        RecipeSalesStatVO v = new RecipeSalesStatVO();
                        v.setOptionId(s.getOptionId());
                        v.setGroupId(s.getGroupId());
                        v.setGroupName(s.getGroupName());
                        v.setOptionName(s.getOptionName());
                        v.setSalesQty(0L);
                        v.setSalesAmount(0L);
                        return v;
                    });
                    // 按 ID 升序迭代，取最新快照名称避免改名后展示随机
                    if (StrUtil.isNotBlank(s.getGroupName())) row.setGroupName(s.getGroupName());
                    if (StrUtil.isNotBlank(s.getOptionName())) row.setOptionName(s.getOptionName());
                    row.setSalesQty(Math.addExact(row.getSalesQty(), (long) effQty));
                    row.setSalesAmount(Math.addExact(row.getSalesAmount(), Math.multiplyExact((long) ep, (long) effQty)));
                }
            }
        }
        return agg.values().stream()
                .sorted(Comparator.comparingLong(RecipeSalesStatVO::getSalesAmount).reversed()
                        .thenComparing(Comparator.comparingLong(RecipeSalesStatVO::getSalesQty).reversed()))
                .toList();
    }

    /** 对齐收银台/看板营业日：当前有进行中班次时以其 bizDate 为基准，避免跨自然日未交班查不到本班销量 */
    private LocalDate resolveActiveBizDate() {
        BarShiftDO open = shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN)
                .orderByDesc(BarShiftDO::getId)
                .last("LIMIT 1"));
        if (open != null && open.getBizDate() != null) {
            return open.getBizDate();
        }
        return bizDayService.today();
    }

    // ==================== 内部校验与工具 ====================

    private void checkGroupNameUnique(String name, Long excludeId) {
        List<BarRecipeGroupDO> sameNamed = groupMapper.selectList(new LambdaQueryWrapperX<BarRecipeGroupDO>()
                .eq(BarRecipeGroupDO::getName, name));
        for (BarRecipeGroupDO dup : sameNamed) {
            if (excludeId == null || !excludeId.equals(dup.getId())) {
                throw exception(RECIPE_GROUP_NAME_DUPLICATE);
            }
        }
    }

    private int replaceGroupProductsInTx(Long groupId, List<Long> rawProductIds) {
        List<Long> cleanPids = rawProductIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (!cleanPids.isEmpty()) {
            Set<Long> mine = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                            .in(BarProductDO::getId, cleanPids))
                    .stream().map(BarProductDO::getId).collect(Collectors.toSet());
            if (!mine.containsAll(cleanPids)) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
        }
        // 增量 diff 仅删移除项、仅插新增项，保留未变关联的 sort 并大幅降低与商品保存并发时的锁冲突
        List<BarProductRecipeRelDO> existingRels = relMapper.selectList(new LambdaQueryWrapperX<BarProductRecipeRelDO>()
                .eq(BarProductRecipeRelDO::getGroupId, groupId));
        Set<Long> existingPids = existingRels.stream().map(BarProductRecipeRelDO::getProductId).collect(Collectors.toSet());
        Set<Long> wantPids = new HashSet<>(cleanPids);
        List<Long> dropIds = existingRels.stream()
                .filter(r -> !wantPids.contains(r.getProductId()))
                .map(BarProductRecipeRelDO::getId).toList();
        if (!dropIds.isEmpty()) {
            relMapper.deleteBatchIds(dropIds);
        }
        for (Long pid : cleanPids) {
            if (!existingPids.contains(pid)) {
                BarProductRecipeRelDO rel = new BarProductRecipeRelDO();
                rel.setProductId(pid);
                rel.setGroupId(groupId);
                rel.setSort(0);
                relMapper.insert(rel);
            }
        }
        return cleanPids.size();
    }

    private static List<SaveOptionReq> validateOptions(List<SaveOptionReq> raw, boolean multiSelect) {
        if (CollUtil.isEmpty(raw)) {
            throw invalidParamException("请至少添加 1 个做法选项");
        }
        if (raw.size() > MAX_OPTIONS_PER_GROUP) {
            throw invalidParamException("每组最多添加 " + MAX_OPTIONS_PER_GROUP + " 个做法");
        }
        List<SaveOptionReq> out = new ArrayList<>(raw.size());
        Set<String> names = new HashSet<>();
        int defCount = 0;
        for (int i = 0; i < raw.size(); i++) {
            SaveOptionReq o = raw.get(i);
            if (o == null) continue;
            String nm = StrUtil.trimToNull(o.getName());
            if (nm == null || nm.length() > 32) {
                throw invalidParamException("做法名称请填 1–32 个字");
            }
            if (!names.add(nm)) {
                throw invalidParamException("组内做法名称不能重复：" + nm);
            }
            int ep = o.getExtraPrice() == null ? 0 : o.getExtraPrice();
            if (ep < 0 || ep > MAX_EXTRA_PRICE) {
                throw invalidParamException("做法加价请填 0–" + (MAX_EXTRA_PRICE / 100) + " 元");
            }
            boolean isDef = Boolean.TRUE.equals(o.getIsDefault());
            if (isDef) defCount++;
            SaveOptionReq clean = new SaveOptionReq();
            clean.setId(o.getId());
            clean.setName(nm);
            clean.setExtraPrice(ep);
            clean.setIsDefault(isDef);
            clean.setSort(o.getSort() != null ? o.getSort() : i);
            out.add(clean);
        }
        if (out.isEmpty()) {
            throw invalidParamException("请至少添加 1 个做法选项");
        }
        if (!multiSelect && defCount > 1) {
            throw invalidParamException("单选做法组最多只能设 1 个默认做法");
        }
        return out;
    }

    private static RecipeGroupVO toGroupVO(BarRecipeGroupDO g, List<BarRecipeOptionDO> opts, List<Long> productIds) {
        RecipeGroupVO vo = new RecipeGroupVO();
        vo.setId(g.getId());
        vo.setName(g.getName());
        vo.setRequired(Boolean.TRUE.equals(g.getRequired()));
        vo.setMultiSelect(Boolean.TRUE.equals(g.getMultiSelect()));
        vo.setSort(g.getSort() == null ? 0 : g.getSort());
        vo.setOptions(opts.stream().map(o -> {
            RecipeOptionVO ov = new RecipeOptionVO();
            ov.setId(o.getId());
            ov.setGroupId(o.getGroupId());
            ov.setName(o.getName());
            ov.setExtraPrice(o.getExtraPrice() == null ? 0 : o.getExtraPrice());
            ov.setIsDefault(Boolean.TRUE.equals(o.getIsDefault()));
            ov.setSort(o.getSort() == null ? 0 : o.getSort());
            return ov;
        }).toList());
        vo.setProductIds(productIds);
        return vo;
    }

    // ==================== DTO / Snapshot ====================

    @Data
    public static class SaveGroupReq {
        private Long id;
        private String name;
        private Boolean required;
        private Boolean multiSelect;
        private Integer sort;
        private List<SaveOptionReq> options;
        /** 可选：保存时一并覆盖本做法组关联的商品列表 */
        private List<Long> productIds;
    }

    @Data
    public static class SaveOptionReq {
        private Long id;
        private String name;
        private Integer extraPrice;
        private Boolean isDefault;
        private Integer sort;
    }

    @Data
    public static class RecipeGroupVO {
        private Long id;
        private String name;
        private Boolean required;
        private Boolean multiSelect;
        private Integer sort;
        private List<RecipeOptionVO> options;
        private List<Long> productIds;
    }

    @Data
    public static class RecipeOptionVO {
        private Long id;
        private Long groupId;
        private String name;
        /** 加价（分） */
        private Integer extraPrice;
        private Boolean isDefault;
        private Integer sort;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RecipeSnap {
        private Long groupId;
        private String groupName;
        private Long optionId;
        private String optionName;
        /** 下单时刻冻结的加价（分） */
        private Integer extraPrice;
    }

    @Data
    @AllArgsConstructor
    public static class ResolvedRecipes {
        public static final ResolvedRecipes EMPTY = new ResolvedRecipes(List.of(), 0, "", List.of());

        private List<RecipeSnap> snaps;
        private int extraUnit;
        private String labelText;
        private List<Long> canonicalOptionIds;
    }

    @Data
    public static class RecipeSalesStatVO {
        private Long optionId;
        private Long groupId;
        private String groupName;
        private String optionName;
        private long salesQty;
        /** 实售加价总额（分） */
        private long salesAmount;
    }

}
