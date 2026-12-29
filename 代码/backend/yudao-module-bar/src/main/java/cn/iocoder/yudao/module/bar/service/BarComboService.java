package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarComboGroupDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarComboItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductSkuDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarSkuSoldoutDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarComboGroupMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarComboItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.5 Batch 4B：店内商品套餐与换品组核心引擎。
 * - 防套餐套娃：组件仅允许 product_type=0 普通单品，绝不允许引用其他套餐；
 * - 6A 会员卡策略预警：用 2 位掩码（0=11, 1=01, 2=10, 3=00）精确检测 (comboMask & ~itemMask) != 0；
 * - 下单后端强校验：固定组从库展开，换品组验全组覆盖、归属合法、qty>=0、sum(qty)==pickQty；
 * - 估清容错：固定项缺货封套餐；换品组默认项缺货但其余项够选时不断货，返回 defaultSoldOut=true 引导弹抽屉选品。
 */
@Service
public class BarComboService {

    @Resource
    private BarComboGroupMapper groupMapper;
    @Resource
    private BarComboItemMapper itemMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarProductSkuMapper skuMapper;
    @Resource
    private BarSoldoutService soldoutService;

    /** 2 位限卡权限掩码：bit0=本金可用, bit1=赠金可用（0全卡=11, 1仅本金=01, 2仅赠金=10, 3禁卡=00） */
    public static int policyMask(Integer policy) {
        int p = BarMemberPricingService.clampPolicy(policy);
        return switch (p) {
            case BarProductDO.MEMBER_PAY_ALL -> 0b11;
            case BarProductDO.MEMBER_PAY_PRINCIPAL_ONLY -> 0b01;
            case BarProductDO.MEMBER_PAY_GIFT_ONLY -> 0b10;
            default -> 0b00;
        };
    }

    public static String policyLabel(Integer policy) {
        int p = BarMemberPricingService.clampPolicy(policy);
        return switch (p) {
            case BarProductDO.MEMBER_PAY_PRINCIPAL_ONLY -> "仅本金";
            case BarProductDO.MEMBER_PAY_GIFT_ONLY -> "仅赠金";
            case BarProductDO.MEMBER_PAY_FORBIDDEN -> "禁止会员卡";
            default -> "全卡可用";
        };
    }

    /** 6A 掩码比对：组件是否存在比套餐更严格或互斥的限卡规则 */
    public static boolean isComponentStricter(Integer comboPolicy, Integer compPolicy) {
        int cm = policyMask(comboPolicy);
        int im = policyMask(compPolicy);
        return (cm & ~im) != 0;
    }

    // ========== 后台配置保存与校验 ==========

    /**
     * 在调用方事务内保存套餐分组与组件（调用前须已锁 bar_product 行防并发重复写入）。
     * 返回 6A 限卡预警提示列表（不阻断保存，供界面明确提醒老板核对）。
     */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public List<String> saveComboGroupsInTx(Long comboProductId, Integer comboMemberPayPolicy, List<ComboGroupSaveReq> groups) {
        if (comboProductId == null) {
            throw invalidParamException("套餐编号不能为空");
        }
        if (CollUtil.isEmpty(groups)) {
            throw exception(COMBO_GROUPS_EMPTY);
        }
        if (groups.size() > 20) {
            throw invalidParamException("单个套餐最多配置 20 个分组");
        }

        // 1) 收集涉及的所有组件商品 ID 一次性校验（防 N+1 且严格同租户隔离）
        Set<Long> compProdIds = new TreeSet<>();
        for (ComboGroupSaveReq g : groups) {
            if (g == null || CollUtil.isEmpty(g.getItems())) {
                throw invalidParamException("套餐分组内至少需要添加 1 款商品");
            }
            if (g.getItems().size() > 100) {
                throw invalidParamException("单个套餐分组最多添加 100 款商品");
            }
            if (g.getGroupType() == null || (g.getGroupType() != BarComboGroupDO.TYPE_FIXED
                    && g.getGroupType() != BarComboGroupDO.TYPE_SWAP
                    && g.getGroupType() != BarComboGroupDO.TYPE_PICK)) {
                throw invalidParamException("套餐分组类型只能是固定商品组(1)、换品组(2)或单选组(3)");
            }
            for (ComboItemSaveReq it : g.getItems()) {
                if (it == null || it.getProductId() == null) {
                    throw invalidParamException("套餐组件商品不能为空");
                }
                if (comboProductId.equals(it.getProductId())) {
                    throw exception(COMBO_NESTING_FORBIDDEN);
                }
                compProdIds.add(it.getProductId());
            }
        }

        // 2) 严格 DAG 锁序防删品/删SKU并发竞态（combos -> singles id ASC）：
        // productType 建后不可变，先无锁拦套娃，随后仅对单品按 id ASC 加 FOR UPDATE 锁，数学上零死锁环
        Map<Long, BarProductDO> prodMap = new HashMap<>();
        if (!compProdIds.isEmpty()) {
            List<BarProductDO> preProds = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, compProdIds));
            for (BarProductDO p : preProds) {
                if (Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO)) {
                    throw exception(COMBO_NESTING_FORBIDDEN);
                }
            }
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                            .in(BarProductDO::getId, compProdIds)
                            .orderByAsc(BarProductDO::getId)
                            .last("FOR UPDATE"))
                    .forEach(p -> prodMap.put(p.getId(), p));
        }
        Map<Long, List<BarProductSkuDO>> skusByProd = new HashMap<>();
        Map<Long, BarProductSkuDO> skuById = new HashMap<>();
        if (!compProdIds.isEmpty()) {
            skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                            .in(BarProductSkuDO::getProductId, compProdIds)
                            .orderByDesc(BarProductSkuDO::getIsDefault)
                            .orderByAsc(BarProductSkuDO::getSort)
                            .orderByAsc(BarProductSkuDO::getId))
                    .forEach(s -> {
                        skusByProd.computeIfAbsent(s.getProductId(), k -> new ArrayList<>()).add(s);
                        skuById.put(s.getId(), s);
                    });
        }

        // 3) 先全量校验并构建待写对象，全部合法后再删旧写新（杜绝校验失败清空原套餐数据）
        record PreparedGroup(BarComboGroupDO row, List<BarComboItemDO> items) {}
        List<PreparedGroup> prepared = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<Long> warnedCompProds = new HashSet<>();

        for (int gi = 0; gi < groups.size(); gi++) {
            ComboGroupSaveReq gReq = groups.get(gi);
            int gType = gReq.getGroupType();
            boolean isSwap = gType == BarComboGroupDO.TYPE_SWAP;
            boolean isPick = gType == BarComboGroupDO.TYPE_PICK;
            String gName = StrUtil.isBlank(gReq.getName())
                    ? (isSwap ? "换品组" + (gi + 1) : isPick ? "单选组" + (gi + 1) : "固定商品")
                    : gReq.getName().trim();
            if (gName.length() > 64) {
                gName = gName.substring(0, 64);
            }
            int pickQty = 0;
            if (isSwap) {
                if (gReq.getPickQty() == null || gReq.getPickQty() < 1 || gReq.getPickQty() > 99) {
                    throw exception(COMBO_PICK_INVALID, "换品组「" + gName + "」必选数量须在 1 到 99 之间");
                }
                pickQty = gReq.getPickQty();
            } else if (isPick) {
                int maxKinds = Math.min(99, gReq.getItems().size());
                if (gReq.getPickQty() == null || gReq.getPickQty() < 1 || gReq.getPickQty() > maxKinds) {
                    throw exception(COMBO_PICK_INVALID, "单选组「" + gName + "」任选种数须在 1 到 " + maxKinds + " 之间");
                }
                pickQty = gReq.getPickQty();
            }

            BarComboGroupDO gDo = new BarComboGroupDO();
            gDo.setProductId(comboProductId);
            gDo.setName(gName);
            gDo.setGroupType(gType);
            gDo.setPickQty(pickQty);
            gDo.setSort(gReq.getSort() != null ? gReq.getSort() : gi);

            List<BarComboItemDO> pItems = new ArrayList<>();
            Set<Long> seenSkus = new HashSet<>();
            int swapDefaultSum = 0;
            int pickDefaultCount = 0;
            for (int ii = 0; ii < gReq.getItems().size(); ii++) {
                ComboItemSaveReq iReq = gReq.getItems().get(ii);
                BarProductDO compProd = prodMap.get(iReq.getProductId());
                if (compProd == null) {
                    throw exception(PRODUCT_NOT_EXISTS);
                }
                if (Objects.equals(compProd.getProductType(), BarProductDO.TYPE_COMBO)) {
                    throw exception(COMBO_NESTING_FORBIDDEN);
                }
                BarProductSkuDO compSku;
                if (iReq.getSkuId() != null) {
                    compSku = skuById.get(iReq.getSkuId());
                    if (compSku == null || !compProd.getId().equals(compSku.getProductId())) {
                        throw invalidParamException("套餐组件规格不存在或与商品不匹配");
                    }
                } else {
                    List<BarProductSkuDO> pSkus = skusByProd.get(compProd.getId());
                    if (CollUtil.isEmpty(pSkus)) {
                        throw invalidParamException("商品「" + compProd.getName() + "」缺少可用规格");
                    }
                    compSku = pSkus.stream()
                            .filter(s -> Objects.equals(s.getStatus(), BarProductSkuDO.STATUS_ON_SALE))
                            .findFirst()
                            .orElse(pSkus.get(0));
                }
                if (!seenSkus.add(compSku.getId())) {
                    throw invalidParamException("同一分组「" + gName + "」内不能重复添加相同规格商品");
                }

                int qty = iReq.getQty() == null ? 0 : iReq.getQty();
                boolean itemDefault = false;
                if (gType == BarComboGroupDO.TYPE_FIXED) {
                    if (qty < 1 || qty > 99) {
                        throw invalidParamException("固定商品「" + compProd.getName() + "」数量须在 1 到 99 之间");
                    }
                } else if (isSwap) {
                    if (qty < 0 || qty > pickQty) {
                        throw exception(COMBO_PICK_INVALID, "换品组「" + gName + "」默认数量须在 0 到 " + pickQty + " 之间");
                    }
                    swapDefaultSum = Math.addExact(swapDefaultSum, qty);
                } else {
                    if (qty < 1 || qty > 99) {
                        throw exception(COMBO_PICK_INVALID, "单选组「" + gName + "」内「" + compProd.getName() + "」出品数量须在 1 到 99 之间");
                    }
                    itemDefault = Boolean.TRUE.equals(iReq.getIsDefault());
                    if (itemDefault) {
                        pickDefaultCount++;
                    }
                }

                BarComboItemDO iDo = new BarComboItemDO();
                iDo.setComboProductId(comboProductId);
                iDo.setProductId(compProd.getId());
                iDo.setSkuId(compSku.getId());
                iDo.setQty(qty);
                iDo.setIsDefault(itemDefault);
                iDo.setSort(iReq.getSort() != null ? iReq.getSort() : ii);
                pItems.add(iDo);

                if (isComponentStricter(comboMemberPayPolicy, compProd.getMemberPayPolicy())
                        && warnedCompProds.add(compProd.getId())) {
                    warnings.add("组件「" + compProd.getName() + "」设为" + policyLabel(compProd.getMemberPayPolicy())
                            + "，比当前套餐(" + policyLabel(comboMemberPayPolicy) + ")更严格，请确认会员卡结账设置");
                }
            }
            if (isSwap && swapDefaultSum != pickQty) {
                throw exception(COMBO_PICK_INVALID,
                        "换品组「" + gName + "」默认选中数量合计(" + swapDefaultSum + ")必须等于可选总数(" + pickQty + ")");
            }
            if (isPick && pickDefaultCount != pickQty) {
                throw exception(COMBO_PICK_INVALID,
                        "单选组「" + gName + "」默认勾选种数(" + pickDefaultCount + ")必须等于任选种数(" + pickQty + ")");
            }
            prepared.add(new PreparedGroup(gDo, pItems));
        }

        // 4) 全部校验通过后，原子删除旧分组与旧组件并写入新结构（逻辑删除；无 UNIQUE(group_id, sku_id) 冲突）
        itemMapper.delete(new LambdaQueryWrapperX<BarComboItemDO>().eq(BarComboItemDO::getComboProductId, comboProductId));
        groupMapper.delete(new LambdaQueryWrapperX<BarComboGroupDO>().eq(BarComboGroupDO::getProductId, comboProductId));
        for (PreparedGroup pg : prepared) {
            groupMapper.insert(pg.row());
            for (BarComboItemDO iDo : pg.items()) {
                iDo.setGroupId(pg.row().getId());
                itemMapper.insert(iDo);
            }
        }
        return warnings;
    }

    /** 删除套餐时同步清理分组与组件 */
    public void deleteByComboProductId(Long comboProductId) {
        if (comboProductId == null) return;
        itemMapper.delete(new LambdaQueryWrapperX<BarComboItemDO>().eq(BarComboItemDO::getComboProductId, comboProductId));
        groupMapper.delete(new LambdaQueryWrapperX<BarComboGroupDO>().eq(BarComboGroupDO::getProductId, comboProductId));
    }

    /** 查询哪些在用店内套餐引用了指定单品（防误删单品导致套餐缺组件） */
    public List<BarProductDO> combosUsing(Long singleProductId) {
        if (singleProductId == null) return List.of();
        List<BarComboItemDO> refs = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .eq(BarComboItemDO::getProductId, singleProductId));
        if (refs.isEmpty()) return List.of();
        Set<Long> comboIds = refs.stream().map(BarComboItemDO::getComboProductId).collect(Collectors.toCollection(LinkedHashSet::new));
        return productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, comboIds));
    }

    /** 查询哪些在用店内套餐引用了指定 SKU 集合（防编辑单品删掉仍被套餐引用的规格） */
    public List<BarProductDO> combosUsingSkus(Collection<Long> skuIds) {
        if (CollUtil.isEmpty(skuIds)) return List.of();
        List<BarComboItemDO> refs = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .in(BarComboItemDO::getSkuId, skuIds));
        if (refs.isEmpty()) return List.of();
        Set<Long> comboIds = refs.stream().map(BarComboItemDO::getComboProductId).collect(Collectors.toCollection(LinkedHashSet::new));
        return productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, comboIds));
    }

    /** 归一化可选组（换品组 + 单选组）选品指纹（供 placeOrder 幂等判重 samePlace 使用，防复用 requestId 改选吞单） */
    public String canonicalPicksSigForCompare(Long comboProductId, List<ComboPickGroupReq> clientPicks) {
        if (comboProductId == null) return "";
        List<BarComboGroupDO> optGroups = groupMapper.selectList(new LambdaQueryWrapperX<BarComboGroupDO>()
                .eq(BarComboGroupDO::getProductId, comboProductId)
                .in(BarComboGroupDO::getGroupType, BarComboGroupDO.TYPE_SWAP, BarComboGroupDO.TYPE_PICK)
                .orderByAsc(BarComboGroupDO::getId));
        if (optGroups.isEmpty()) {
            return CollUtil.isNotEmpty(clientPicks) ? null : "";
        }
        Set<Long> optIds = optGroups.stream().map(BarComboGroupDO::getId).collect(Collectors.toSet());
        List<BarComboItemDO> items = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .eq(BarComboItemDO::getComboProductId, comboProductId)
                .orderByAsc(BarComboItemDO::getSkuId));
        Map<Long, List<BarComboItemDO>> byG = items.stream()
                .collect(Collectors.groupingBy(BarComboItemDO::getGroupId));
        Map<Long, ComboPickGroupReq> clientByG = new HashMap<>();
        if (CollUtil.isNotEmpty(clientPicks)) {
            for (ComboPickGroupReq pg : clientPicks) {
                if (pg == null || pg.getGroupId() == null || !optIds.contains(pg.getGroupId())) return null;
                if (clientByG.put(pg.getGroupId(), pg) != null) return null;
            }
        }
        List<String> parts = new ArrayList<>();
        for (BarComboGroupDO g : optGroups) {
            boolean isPick = Objects.equals(g.getGroupType(), BarComboGroupDO.TYPE_PICK);
            List<BarComboItemDO> gList = byG.getOrDefault(g.getId(), List.of());
            Map<Long, BarComboItemDO> dbBySku = gList.stream()
                    .collect(Collectors.toMap(BarComboItemDO::getSkuId, x -> x, (a, b) -> a));
            TreeMap<Long, Integer> chosen = new TreeMap<>();
            ComboPickGroupReq cg = clientByG.get(g.getId());
            if (cg == null) {
                for (BarComboItemDO ci : gList) {
                    if (isPick) {
                        if (Boolean.TRUE.equals(ci.getIsDefault()) && nz(ci.getQty()) > 0) {
                            chosen.put(ci.getSkuId(), ci.getQty());
                        }
                    } else if (nz(ci.getQty()) > 0) {
                        chosen.put(ci.getSkuId(), ci.getQty());
                    }
                }
            } else {
                if (CollUtil.isEmpty(cg.getItems())) return null;
                Set<Long> seenSkus = new HashSet<>();
                for (ComboPickItemReq pi : cg.getItems()) {
                    if (pi == null || pi.getSkuId() == null) return null;
                    BarComboItemDO dbItem = dbBySku.get(pi.getSkuId());
                    if (dbItem == null || !seenSkus.add(pi.getSkuId())) return null;
                    if (isPick) {
                        if (pi.getQty() != null && pi.getQty() <= 0) return null;
                        int q = Math.max(1, nz(dbItem.getQty()));
                        chosen.put(pi.getSkuId(), q);
                    } else {
                        if (nz(pi.getQty()) < 0) return null;
                        if (nz(pi.getQty()) > 0) chosen.put(pi.getSkuId(), pi.getQty());
                    }
                }
            }
            String s = chosen.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
            parts.add(g.getId() + "=" + s);
        }
        return String.join(";", parts);
    }

    /** 从订单明细已落库的 comboSnapshot 提取可选组（换品组 + 单选组）选品指纹（与 canonicalPicksSigForCompare 同格式） */
    public static String snapshotSwapSig(String comboSnapshot) {
        if (StrUtil.isBlank(comboSnapshot)) return "";
        try {
            cn.hutool.json.JSONArray arr = JSONUtil.parseArray(comboSnapshot);
            TreeMap<Long, String> byG = new TreeMap<>();
            for (int i = 0; i < arr.size(); i++) {
                cn.hutool.json.JSONObject g = arr.getJSONObject(i);
                Integer gt = g == null ? null : g.getInt("groupType");
                if (gt == null || (gt != BarComboGroupDO.TYPE_SWAP && gt != BarComboGroupDO.TYPE_PICK)) continue;
                Long gid = g.getLong("groupId");
                cn.hutool.json.JSONArray its = g.getJSONArray("items");
                TreeMap<Long, Integer> chosen = new TreeMap<>();
                if (its != null) {
                    for (int j = 0; j < its.size(); j++) {
                        cn.hutool.json.JSONObject it = its.getJSONObject(j);
                        if (it != null && it.getLong("skuId") != null && it.getInt("qty", 0) > 0) {
                            chosen.put(it.getLong("skuId"), it.getInt("qty"));
                        }
                    }
                }
                String s = chosen.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
                if (gid != null) byG.put(gid, s);
            }
            return byG.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(";"));
        } catch (Exception ignored) {
            return "";
        }
    }

    /** 单品改严限卡策略或下架时，反查引用了它的套餐并生成提醒（零 JOIN，走 idx_bar_combo_item_sku / product_id） */
    public List<String> warningsForSingleProductPolicy(Long singleProductId, Integer newPolicy) {
        if (singleProductId == null) return List.of();
        List<BarComboItemDO> refs = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .eq(BarComboItemDO::getProductId, singleProductId));
        if (refs.isEmpty()) return List.of();
        Set<Long> comboIds = refs.stream().map(BarComboItemDO::getComboProductId).collect(Collectors.toCollection(LinkedHashSet::new));
        List<BarProductDO> combos = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, comboIds));
        List<String> out = new ArrayList<>();
        for (BarProductDO c : combos) {
            if (isComponentStricter(c.getMemberPayPolicy(), newPolicy)) {
                out.add("套餐「" + c.getName() + "」当前为" + policyLabel(c.getMemberPayPolicy())
                        + "，包含本商品(" + policyLabel(newPolicy) + ")，建议同步复核该套餐限卡策略");
            }
        }
        return out;
    }

    // ========== 批量回显与实时估清可用性计算 ==========

    /**
     * 为商品列表中的店内套餐批量装配分组、实时估清状态与 6A 预警（4 次批量查询，零 N+1）。
     */
    public Map<Long, ComboMeta> hydrateCombos(Collection<BarProductDO> products) {
        Map<Long, ComboMeta> result = new HashMap<>();
        if (CollUtil.isEmpty(products)) {
            return result;
        }
        List<BarProductDO> combos = products.stream()
                .filter(p -> p != null && Objects.equals(p.getProductType(), BarProductDO.TYPE_COMBO))
                .toList();
        if (combos.isEmpty()) {
            return result;
        }
        List<Long> comboIds = combos.stream().map(BarProductDO::getId).toList();
        List<BarComboGroupDO> allGroups = groupMapper.selectList(new LambdaQueryWrapperX<BarComboGroupDO>()
                .in(BarComboGroupDO::getProductId, comboIds)
                .orderByAsc(BarComboGroupDO::getSort)
                .orderByAsc(BarComboGroupDO::getId));
        List<BarComboItemDO> allItems = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .in(BarComboItemDO::getComboProductId, comboIds)
                .orderByAsc(BarComboItemDO::getSort)
                .orderByAsc(BarComboItemDO::getId));

        Set<Long> compProdIds = allItems.stream().map(BarComboItemDO::getProductId).collect(Collectors.toSet());
        Set<Long> compSkuIds = allItems.stream().map(BarComboItemDO::getSkuId).collect(Collectors.toSet());

        Map<Long, BarProductDO> compProdMap = new HashMap<>();
        if (!compProdIds.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, compProdIds))
                    .forEach(p -> compProdMap.put(p.getId(), p));
        }
        Map<Long, BarProductSkuDO> compSkuMap = new HashMap<>();
        if (!compSkuIds.isEmpty()) {
            skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>().in(BarProductSkuDO::getId, compSkuIds))
                    .forEach(s -> compSkuMap.put(s.getId(), s));
        }
        Map<Long, BarSoldoutService.EffectiveState> effBySku = compSkuMap.isEmpty()
                ? Map.of()
                : soldoutService.effectiveMap(compSkuMap.values(), compProdMap);

        Map<Long, List<BarComboGroupDO>> groupsByCombo = allGroups.stream()
                .collect(Collectors.groupingBy(BarComboGroupDO::getProductId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<BarComboItemDO>> itemsByGroup = allItems.stream()
                .collect(Collectors.groupingBy(BarComboItemDO::getGroupId, LinkedHashMap::new, Collectors.toList()));

        for (BarProductDO combo : combos) {
            ComboMeta meta = new ComboMeta();
            List<BarComboGroupDO> gs = groupsByCombo.getOrDefault(combo.getId(), List.of());
            List<ComboGroupResp> gResps = new ArrayList<>(gs.size());
            List<String> warnings = new ArrayList<>();
            Set<Long> warnedProds = new HashSet<>();
            boolean available = !gs.isEmpty();
            boolean defaultSoldOut = false;
            String unavailReason = gs.isEmpty() ? "套餐尚未配置商品明细" : null;

            // 先汇总全部固定组对各 SKU 的必占份数 + 全套餐默认组合对各 SKU 的合计占数（防跨组同 SKU 穿透）
            Map<Long, Integer> fixedUsedBySku = new HashMap<>();
            Map<Long, Integer> defaultUsedBySku = new HashMap<>();
            for (BarComboGroupDO g : gs) {
                int gt = nz(g.getGroupType());
                for (BarComboItemDO ci : itemsByGroup.getOrDefault(g.getId(), List.of())) {
                    if (gt == BarComboGroupDO.TYPE_FIXED) {
                        int q = Math.max(1, nz(ci.getQty()));
                        fixedUsedBySku.merge(ci.getSkuId(), q, Integer::sum);
                        defaultUsedBySku.merge(ci.getSkuId(), q, Integer::sum);
                    } else if (gt == BarComboGroupDO.TYPE_SWAP) {
                        if (nz(ci.getQty()) > 0) {
                            defaultUsedBySku.merge(ci.getSkuId(), ci.getQty(), Integer::sum);
                        }
                    } else if (gt == BarComboGroupDO.TYPE_PICK) {
                        if (Boolean.TRUE.equals(ci.getIsDefault()) && nz(ci.getQty()) > 0) {
                            defaultUsedBySku.merge(ci.getSkuId(), ci.getQty(), Integer::sum);
                        }
                    }
                }
            }

            Map<Long, Integer> minRequiredBySku = new HashMap<>(fixedUsedBySku);
            for (BarComboGroupDO g : gs) {
                ComboGroupResp gr = new ComboGroupResp();
                gr.setId(g.getId());
                gr.setName(g.getName());
                gr.setGroupType(g.getGroupType());
                gr.setPickQty(g.getPickQty());
                gr.setSort(g.getSort());

                List<BarComboItemDO> gItems = itemsByGroup.getOrDefault(g.getId(), List.of());
                List<ComboItemResp> iResps = new ArrayList<>(gItems.size());
                int gt = nz(g.getGroupType());
                boolean isSwap = gt == BarComboGroupDO.TYPE_SWAP;
                boolean isPick = gt == BarComboGroupDO.TYPE_PICK;
                boolean swapHasInfinite = false;
                long swapTotalAvailQty = 0;
                int pickAvailCount = 0;
                int swapAvailOptionCount = 0;
                Long onlySwapAvailSkuId = null;

                for (BarComboItemDO ci : gItems) {
                    BarProductDO cp = compProdMap.get(ci.getProductId());
                    BarProductSkuDO cs = compSkuMap.get(ci.getSkuId());
                    BarSoldoutService.EffectiveState est = cs == null ? null : effBySku.get(cs.getId());

                    boolean prodActive = cp != null
                            && !Objects.equals(cp.getProductType(), BarProductDO.TYPE_COMBO)
                            && Objects.equals(cp.getStatus(), BarProductDO.STATUS_ON_SALE)
                            && !Boolean.FALSE.equals(cp.getAllowSale());
                    boolean skuActive = cs != null && Objects.equals(cs.getStatus(), BarProductSkuDO.STATUS_ON_SALE);
                    boolean soldOut = est != null && est.isSoldOut();
                    Integer rem = (est != null && est.getMode() == BarSkuSoldoutDO.MODE_QTY) ? est.getRemainQty() : null;
                    boolean itemOk = prodActive && skuActive && !soldOut;

                    ComboItemResp ir = new ComboItemResp();
                    ir.setId(ci.getId());
                    ir.setProductId(ci.getProductId());
                    ir.setSkuId(ci.getSkuId());
                    ir.setProductName(cp != null ? cp.getName() : "已删除商品");
                    ir.setSkuName(cs != null ? cs.getName() : "");
                    ir.setPicUrl(cp != null ? cp.getPicUrl() : null);
                    ir.setStationId(cp != null && cp.getStationId() != null ? cp.getStationId() : BarProductDO.STATION_BAR);
                    ir.setMemberPayPolicy(cp != null ? BarMemberPricingService.clampPolicy(cp.getMemberPayPolicy()) : 0);
                    ir.setQty(ci.getQty());
                    ir.setIsDefault(isPick && Boolean.TRUE.equals(ci.getIsDefault()));
                    ir.setSort(ci.getSort());
                    ir.setAvailable(itemOk);
                    ir.setSoldOut(soldOut || !prodActive || !skuActive);
                    ir.setRemainQty(rem);
                    ir.setSoldOutReason(!prodActive || !skuActive ? "OFF" : (est != null ? est.getReason() : null));
                    iResps.add(ir);

                    if (cp != null && isComponentStricter(combo.getMemberPayPolicy(), cp.getMemberPayPolicy())
                            && warnedProds.add(cp.getId())) {
                        warnings.add("组件「" + cp.getName() + "」为" + policyLabel(cp.getMemberPayPolicy())
                                + "，比套餐(" + policyLabel(combo.getMemberPayPolicy()) + ")更严格");
                    }

                    if (gt == BarComboGroupDO.TYPE_FIXED) {
                        int needTotal = fixedUsedBySku.getOrDefault(ci.getSkuId(), Math.max(1, nz(ci.getQty())));
                        if (!itemOk || (rem != null && rem < needTotal)) {
                            available = false;
                            if (unavailReason == null) {
                                unavailReason = "固定品「" + ir.getProductName() + "」暂不可售或余量不足";
                            }
                        }
                    } else if (isSwap) {
                        Integer effRem = rem == null ? null : Math.max(0, rem - fixedUsedBySku.getOrDefault(ci.getSkuId(), 0));
                        boolean swapItemOk = itemOk && (effRem == null || effRem > 0);
                        ir.setRemainQty(effRem);
                        ir.setAvailable(swapItemOk);
                        if (!swapItemOk) {
                            ir.setSoldOut(true);
                        }
                        if (swapItemOk) {
                            swapAvailOptionCount++;
                            onlySwapAvailSkuId = ci.getSkuId();
                            if (effRem == null) {
                                swapHasInfinite = true;
                            } else {
                                swapTotalAvailQty += effRem;
                            }
                        }
                        if (nz(ci.getQty()) > 0 && (!swapItemOk || (effRem != null && effRem < ci.getQty()))) {
                            defaultSoldOut = true;
                        }
                    } else if (isPick) {
                        Integer effRem = rem == null ? null : Math.max(0, rem - fixedUsedBySku.getOrDefault(ci.getSkuId(), 0));
                        int needPerPick = Math.max(1, nz(ci.getQty()));
                        boolean pickItemOk = itemOk && (effRem == null || effRem >= needPerPick);
                        ir.setRemainQty(effRem);
                        ir.setAvailable(pickItemOk);
                        if (!pickItemOk) {
                            ir.setSoldOut(true);
                        } else {
                            pickAvailCount++;
                        }
                        if (Boolean.TRUE.equals(ci.getIsDefault()) && !pickItemOk) {
                            defaultSoldOut = true;
                        }
                    }
                }
                if (isSwap && !swapHasInfinite && swapTotalAvailQty < Math.max(1, nz(g.getPickQty()))) {
                    available = false;
                    if (unavailReason == null) {
                        unavailReason = "换品组「" + g.getName() + "」可选库存不足 " + g.getPickQty() + " 份";
                    }
                } else if (isSwap && swapAvailOptionCount == 1 && onlySwapAvailSkuId != null) {
                    minRequiredBySku.merge(onlySwapAvailSkuId, Math.max(1, nz(g.getPickQty())), Integer::sum);
                }
                if (isPick && pickAvailCount < Math.max(1, nz(g.getPickQty()))) {
                    available = false;
                    if (unavailReason == null) {
                        unavailReason = "单选组「" + g.getName() + "」可选商品不足 " + g.getPickQty() + " 种";
                    }
                } else if (isPick && pickAvailCount == Math.max(1, nz(g.getPickQty()))) {
                    for (ComboItemResp ir : iResps) {
                        if (ir.isAvailable() && ir.getSkuId() != null) {
                            minRequiredBySku.merge(ir.getSkuId(), Math.max(1, nz(ir.getQty())), Integer::sum);
                        }
                    }
                }
                gr.setItems(iResps);
                gResps.add(gr);
            }
            if (available) {
                for (Map.Entry<Long, Integer> me : minRequiredBySku.entrySet()) {
                    BarSoldoutService.EffectiveState est = effBySku.get(me.getKey());
                    if (est != null && est.getMode() == BarSkuSoldoutDO.MODE_QTY
                            && est.getRemainQty() != null && me.getValue() > est.getRemainQty()) {
                        available = false;
                        if (unavailReason == null) {
                            unavailReason = "组合内限量商品余量不足，暂不可售";
                        }
                        break;
                    }
                }
            }
            if (available && !defaultSoldOut) {
                for (Map.Entry<Long, Integer> de : defaultUsedBySku.entrySet()) {
                    BarSoldoutService.EffectiveState est = effBySku.get(de.getKey());
                    if (est != null && est.getMode() == BarSkuSoldoutDO.MODE_QTY
                            && est.getRemainQty() != null && de.getValue() > est.getRemainQty()) {
                        defaultSoldOut = true;
                        break;
                    }
                }
            }

            meta.setGroups(gResps);
            meta.setWarnings(warnings);
            meta.setAvailable(available);
            meta.setDefaultSoldOut(available && defaultSoldOut);
            meta.setUnavailableReason(available ? null : unavailReason);
            result.put(combo.getId(), meta);
        }
        return result;
    }

    // ========== 下单服务端强校验与子杯展开 ==========

    /**
     * 下单时展开店内套餐并做严格服务端校验（绝不信任前端传入的固定组/单价/名称）。
     * - 固定组：直接从库展开；
     * - 换品组：clientPicks 为空时按默认数量展开；非空时强校验 groupId 全覆盖且不重复、skuId 归属合法且不重复、qty>=0、sum(qty)==pickQty；
     * - 全部实选组件强校：productType==0、STATUS_ON_SALE、allowSale==true、SKU 在售且归属匹配；
     * - 估清扣减统一交由外层 BarSoldoutService.deductForItemsInTx 按 skuId ASC 原子加锁扣减。
     */
    public ResolvedCombo resolveOrderCombo(BarProductDO comboProd, int comboQty, List<ComboPickGroupReq> clientPicks, boolean isGuest) {
        if (comboProd == null || !Objects.equals(comboProd.getProductType(), BarProductDO.TYPE_COMBO)) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        if (comboQty < 1 || comboQty > BarOrderService.MAX_ITEM_QUANTITY) {
            throw invalidParamException("套餐下单份数须在 1 到 " + BarOrderService.MAX_ITEM_QUANTITY + " 之间");
        }
        if (!Objects.equals(comboProd.getStatus(), BarProductDO.STATUS_ON_SALE)
                || Boolean.FALSE.equals(comboProd.getAllowSale())
                || (isGuest && Boolean.FALSE.equals(comboProd.getAllowQrOrder()))) {
            throw exception(PRODUCT_NOT_ON_SALE, comboProd.getName());
        }

        List<BarComboGroupDO> groups = groupMapper.selectList(new LambdaQueryWrapperX<BarComboGroupDO>()
                .eq(BarComboGroupDO::getProductId, comboProd.getId())
                .orderByAsc(BarComboGroupDO::getSort)
                .orderByAsc(BarComboGroupDO::getId));
        if (groups.isEmpty()) {
            throw exception(COMBO_GROUPS_EMPTY);
        }
        List<BarComboItemDO> allItems = itemMapper.selectList(new LambdaQueryWrapperX<BarComboItemDO>()
                .eq(BarComboItemDO::getComboProductId, comboProd.getId())
                .orderByAsc(BarComboItemDO::getSort)
                .orderByAsc(BarComboItemDO::getId));
        Map<Long, List<BarComboItemDO>> itemsByGroup = allItems.stream()
                .collect(Collectors.groupingBy(BarComboItemDO::getGroupId, LinkedHashMap::new, Collectors.toList()));

        // 解析客户端传入的换品组选品（若有）
        Map<Long, ComboPickGroupReq> clientByGroup = new HashMap<>();
        if (CollUtil.isNotEmpty(clientPicks)) {
            for (ComboPickGroupReq pg : clientPicks) {
                if (pg == null || pg.getGroupId() == null) {
                    throw exception(COMBO_PICK_INVALID, "分组编号不能为空");
                }
                if (clientByGroup.put(pg.getGroupId(), pg) != null) {
                    throw exception(COMBO_PICK_INVALID, "换品组不能重复提交");
                }
            }
        }
        Set<Long> selectableGroupIds = groups.stream()
                .filter(g -> g.getGroupType() == BarComboGroupDO.TYPE_SWAP || g.getGroupType() == BarComboGroupDO.TYPE_PICK)
                .map(BarComboGroupDO::getId)
                .collect(Collectors.toSet());
        for (Long gid : clientByGroup.keySet()) {
            if (!selectableGroupIds.contains(gid)) {
                throw exception(COMBO_PICK_INVALID, "套餐分组已更新，请刷新酒单后重新选品");
            }
        }

        // 加载全部可能用到的组件商品与 SKU
        Set<Long> compProdIds = allItems.stream().map(BarComboItemDO::getProductId).collect(Collectors.toSet());
        Set<Long> compSkuIds = allItems.stream().map(BarComboItemDO::getSkuId).collect(Collectors.toSet());
        Map<Long, BarProductDO> prodMap = new HashMap<>();
        if (!compProdIds.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>().in(BarProductDO::getId, compProdIds))
                    .forEach(p -> prodMap.put(p.getId(), p));
        }
        Map<Long, BarProductSkuDO> skuMap = new HashMap<>();
        if (!compSkuIds.isEmpty()) {
            skuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>().in(BarProductSkuDO::getId, compSkuIds))
                    .forEach(s -> skuMap.put(s.getId(), s));
        }

        // 合并相同 skuId（跨固定组与换品组时累加每份套餐杯数），同时生成规范快照
        Map<Long, ResolvedChild> mergedBySku = new LinkedHashMap<>();
        List<Map<String, Object>> snapGroups = new ArrayList<>();
        List<String> summaryParts = new ArrayList<>();

        for (BarComboGroupDO g : groups) {
            List<BarComboItemDO> gItems = itemsByGroup.getOrDefault(g.getId(), List.of());
            Map<Long, BarComboItemDO> bySkuInGroup = gItems.stream()
                    .collect(Collectors.toMap(BarComboItemDO::getSkuId, x -> x, (a, b) -> a, LinkedHashMap::new));

            Map<Long, Integer> chosenSkuQty = new LinkedHashMap<>();
            if (g.getGroupType() == BarComboGroupDO.TYPE_FIXED) {
                for (BarComboItemDO ci : gItems) {
                    if (nz(ci.getQty()) > 0) {
                        chosenSkuQty.put(ci.getSkuId(), ci.getQty());
                    }
                }
            } else if (g.getGroupType() == BarComboGroupDO.TYPE_PICK) {
                int pickKinds = nz(g.getPickQty());
                if (pickKinds < 1) {
                    throw exception(COMBO_PICK_INVALID, "单选组「" + g.getName() + "」配置异常，请联系店长修改");
                }
                ComboPickGroupReq reqG = clientByGroup.get(g.getId());
                if (reqG == null) {
                    for (BarComboItemDO ci : gItems) {
                        if (Boolean.TRUE.equals(ci.getIsDefault())) {
                            int q = nz(ci.getQty());
                            if (q < 1) {
                                throw exception(COMBO_PICK_INVALID, "单选组「" + g.getName() + "」默认商品数量异常");
                            }
                            chosenSkuQty.put(ci.getSkuId(), q);
                        }
                    }
                    if (chosenSkuQty.size() != pickKinds) {
                        throw exception(COMBO_PICK_INVALID, "单选组「" + g.getName() + "」须选满 " + pickKinds + " 种商品");
                    }
                } else {
                    if (CollUtil.isEmpty(reqG.getItems())) {
                        throw exception(COMBO_PICK_INVALID, "单选组「" + g.getName() + "」尚未选品");
                    }
                    Set<Long> dupSku = new HashSet<>();
                    for (ComboPickItemReq pi : reqG.getItems()) {
                        if (pi == null || pi.getSkuId() == null) {
                            throw exception(COMBO_PICK_INVALID, "单选组选品规格不能为空");
                        }
                        if (pi.getQty() != null && pi.getQty() <= 0) {
                            throw exception(COMBO_PICK_INVALID, "单选组选品数量须大于 0");
                        }
                        if (!dupSku.add(pi.getSkuId())) {
                            throw exception(COMBO_PICK_INVALID, "单选组「" + g.getName() + "」不能重复选择同一商品");
                        }
                        BarComboItemDO dbItem = bySkuInGroup.get(pi.getSkuId());
                        if (dbItem == null) {
                            throw exception(COMBO_PICK_INVALID, "所选商品不属于单选组「" + g.getName() + "」");
                        }
                        int q = Math.max(1, nz(dbItem.getQty()));
                        chosenSkuQty.put(pi.getSkuId(), q);
                    }
                    if (chosenSkuQty.size() != pickKinds) {
                        throw exception(COMBO_PICK_INVALID,
                                "单选组「" + g.getName() + "」须选满 " + pickKinds + " 种商品，当前已选 " + chosenSkuQty.size() + " 种");
                    }
                }
            } else {
                ComboPickGroupReq reqG = clientByGroup.get(g.getId());
                if (reqG == null) {
                    for (BarComboItemDO ci : gItems) {
                        if (nz(ci.getQty()) > 0) {
                            chosenSkuQty.put(ci.getSkuId(), ci.getQty());
                        }
                    }
                } else {
                    if (CollUtil.isEmpty(reqG.getItems())) {
                        throw exception(COMBO_PICK_INVALID, "换品组「" + g.getName() + "」尚未选品");
                    }
                    int sum = 0;
                    Set<Long> dupSku = new HashSet<>();
                    for (ComboPickItemReq pi : reqG.getItems()) {
                        if (pi == null || pi.getSkuId() == null) {
                            throw exception(COMBO_PICK_INVALID, "换品组选品规格不能为空");
                        }
                        if (!dupSku.add(pi.getSkuId())) {
                            throw exception(COMBO_PICK_INVALID, "换品组「" + g.getName() + "」不能重复提交同一商品");
                        }
                        if (!bySkuInGroup.containsKey(pi.getSkuId())) {
                            throw exception(COMBO_PICK_INVALID, "所选商品不属于换品组「" + g.getName() + "」");
                        }
                        int q = pi.getQty() == null ? 0 : pi.getQty();
                        if (q < 0) {
                            throw exception(COMBO_PICK_INVALID, "选品数量不能为负数");
                        }
                        sum = Math.addExact(sum, q);
                        if (q > 0) {
                            chosenSkuQty.put(pi.getSkuId(), q);
                        }
                    }
                    if (sum != Math.max(1, nz(g.getPickQty()))) {
                        throw exception(COMBO_PICK_INVALID,
                                "换品组「" + g.getName() + "」须选满 " + g.getPickQty() + " 份，当前已选 " + sum + " 份");
                    }
                }
                int finalSum = chosenSkuQty.values().stream().mapToInt(Integer::intValue).sum();
                if (finalSum != Math.max(1, nz(g.getPickQty()))) {
                    throw exception(COMBO_PICK_INVALID, "换品组「" + g.getName() + "」选品总数须为 " + g.getPickQty() + " 份");
                }
            }

            List<Map<String, Object>> snapItems = new ArrayList<>();
            // 按 skuId 排序写入快照，确保相同选品产生 100% 一致的规范 JSON
            List<Map.Entry<Long, Integer>> sortedChosen = new ArrayList<>(chosenSkuQty.entrySet());
            sortedChosen.sort(Map.Entry.comparingByKey());
            for (Map.Entry<Long, Integer> e : sortedChosen) {
                BarComboItemDO ci = bySkuInGroup.get(e.getKey());
                int perComboQty = e.getValue();
                BarProductDO cp = prodMap.get(ci.getProductId());
                BarProductSkuDO cs = skuMap.get(ci.getSkuId());
                if (cp == null || cs == null || !cp.getId().equals(cs.getProductId())) {
                    throw exception(COMBO_COMPONENT_UNAVAILABLE, "套餐组件");
                }
                if (Objects.equals(cp.getProductType(), BarProductDO.TYPE_COMBO)) {
                    throw exception(COMBO_NESTING_FORBIDDEN);
                }
                if (!Objects.equals(cp.getStatus(), BarProductDO.STATUS_ON_SALE)
                        || Boolean.FALSE.equals(cp.getAllowSale())
                        || !Objects.equals(cs.getStatus(), BarProductSkuDO.STATUS_ON_SALE)) {
                    throw exception(COMBO_COMPONENT_UNAVAILABLE, cp.getName());
                }
                String dispName = (StrUtil.isNotBlank(cs.getName()) && !"份".equals(cs.getName()))
                        ? cp.getName() + "(" + cs.getName() + ")" : cp.getName();
                summaryParts.add(dispName + "×" + perComboQty);

                Map<String, Object> si = new LinkedHashMap<>();
                si.put("productId", cp.getId());
                si.put("skuId", cs.getId());
                si.put("productName", cp.getName());
                si.put("skuName", cs.getName());
                si.put("qty", perComboQty);
                snapItems.add(si);

                ResolvedChild existing = mergedBySku.get(cs.getId());
                if (existing == null) {
                    ResolvedChild rc = new ResolvedChild();
                    rc.setProductId(cp.getId());
                    rc.setSkuId(cs.getId());
                    rc.setProductName(cp.getName());
                    rc.setSkuName(cs.getName());
                    rc.setUnitRatio(cs.getUnitRatio() != null && cs.getUnitRatio() >= 1 ? cs.getUnitRatio() : 1);
                    rc.setPicUrl(cp.getPicUrl());
                    rc.setStationId(cp.getStationId() != null ? cp.getStationId() : BarProductDO.STATION_BAR);
                    rc.setSetQty(perComboQty);
                    mergedBySku.put(cs.getId(), rc);
                } else {
                    existing.setSetQty(Math.addExact(existing.getSetQty(), perComboQty));
                }
            }
            Map<String, Object> sg = new LinkedHashMap<>();
            sg.put("groupId", g.getId());
            sg.put("name", g.getName());
            sg.put("groupType", g.getGroupType());
            sg.put("items", snapItems);
            snapGroups.add(sg);
        }

        ResolvedCombo out = new ResolvedCombo();
        out.setChildren(new ArrayList<>(mergedBySku.values()));
        out.setSnapshotJson(JSONUtil.toJsonStr(snapGroups));
        String summary = String.join(" + ", summaryParts);
        out.setSpecText(summary.length() > 120 ? summary.substring(0, 117) + "..." : summary);
        return out;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ========== DTO / VO ==========

    @Data
    public static class ComboGroupSaveReq {
        private String name;
        /** 1 固定商品组 2 换品组 3 单选组（N选K种） */
        private Integer groupType;
        /** 换品组=必选总杯数(>=1)；单选组=任选种数(1..items.size())；固定组传 0 或 null */
        private Integer pickQty;
        private Integer sort;
        private List<ComboItemSaveReq> items;
    }

    @Data
    public static class ComboItemSaveReq {
        private Long productId;
        private Long skuId;
        /** 固定组=固定份数(>=1)；换品组=默认选数(>=0)；单选组=该品出品数(>=1) */
        private Integer qty;
        /** 单选组(groupType=3)是否默认选中 */
        private Boolean isDefault;
        private Integer sort;
    }

    @Data
    public static class ComboPickGroupReq {
        private Long groupId;
        private List<ComboPickItemReq> items;
    }

    @Data
    public static class ComboPickItemReq {
        private Long skuId;
        private Integer qty;
    }

    @Data
    public static class ComboMeta {
        private List<ComboGroupResp> groups = List.of();
        private List<String> warnings = List.of();
        private boolean available = true;
        private boolean defaultSoldOut = false;
        private String unavailableReason;
    }

    @Data
    public static class ComboGroupResp {
        private Long id;
        private String name;
        private Integer groupType;
        private Integer pickQty;
        private Integer sort;
        private List<ComboItemResp> items;
    }

    @Data
    public static class ComboItemResp {
        private Long id;
        private Long productId;
        private Long skuId;
        private String productName;
        private String skuName;
        private String picUrl;
        private Integer stationId;
        private Integer memberPayPolicy;
        private Integer qty;
        private Boolean isDefault;
        private Integer sort;
        private boolean available;
        private boolean soldOut;
        private Integer remainQty;
        private String soldOutReason;
    }

    @Data
    public static class ResolvedCombo {
        private List<ResolvedChild> children;
        private String snapshotJson;
        private String specText;
    }

    @Data
    public static class ResolvedChild {
        private Long productId;
        private Long skuId;
        private Integer unitRatio;
        private String productName;
        private String skuName;
        private String picUrl;
        private Integer stationId;
        private Integer setQty;
    }
}
