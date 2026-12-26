package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCouponTemplateDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCouponTemplateMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 1.0.6 #6 礼品券模板管理服务（商品券 + 代金券）。
 * 财务红线：代金券核销固定计优惠抵扣、绝不计入实收现金流。
 */
@Service
public class BarCouponTemplateService {

    public static final int MAX_STOCK = 9_999_999;
    public static final int MAX_FACE_VALUE = 10_000_000;

    @Resource
    private BarCouponTemplateMapper templateMapper;
    @Resource
    private BarProductMapper productMapper;

    public List<BarCouponTemplateDO> list(boolean onlyEnabled) {
        LambdaQueryWrapperX<BarCouponTemplateDO> q = new LambdaQueryWrapperX<>();
        if (onlyEnabled) {
            q.eq(BarCouponTemplateDO::getEnabled, true);
        }
        return templateMapper.selectList(q.orderByDesc(BarCouponTemplateDO::getId));
    }

    public BarCouponTemplateDO get(Long id) {
        return id == null ? null : templateMapper.selectById(id);
    }

    public record TemplateItem(Long productId, String productName, int quantity) {}

    /** 1.1.3 #12（3A）：商品券单品自选组（组名 + 任选 K 种 + 候选单品清单） */
    public record TemplateGroup(String name, int pickQty, List<TemplateItem> items) {}

    public static List<TemplateGroup> parseGroups(String groupsJson) {
        if (StrUtil.isBlank(groupsJson)) {
            return List.of();
        }
        cn.hutool.json.JSONArray arr;
        try {
            arr = JSONUtil.parseArray(groupsJson);
        } catch (Exception e) {
            return List.of();
        }
        List<TemplateGroup> out = new ArrayList<>();
        for (int i = 0; i < arr.size(); i++) {
            cn.hutool.json.JSONObject g = arr.getJSONObject(i);
            if (g == null) continue;
            String gName = StrUtil.blankToDefault(StrUtil.trim(g.getStr("name")), "单品组" + (i + 1));
            cn.hutool.json.JSONArray itemsArr = g.getJSONArray("items");
            List<TemplateItem> items = new ArrayList<>();
            if (itemsArr != null) {
                for (int j = 0; j < itemsArr.size(); j++) {
                    cn.hutool.json.JSONObject io = itemsArr.getJSONObject(j);
                    if (io == null) continue;
                    Long pid = io.getLong("productId");
                    if (pid == null || pid <= 0) continue;
                    String pName = StrUtil.blankToDefault(io.getStr("productName"), "");
                    Integer qty = io.getInt("quantity");
                    items.add(new TemplateItem(pid, pName, qty == null || qty <= 0 ? 1 : qty));
                }
            }
            if (items.isEmpty()) continue;
            Integer pk = g.getInt("pickQty");
            int pickQty = pk == null || pk < 1 ? 1 : Math.min(pk, items.size());
            out.add(new TemplateGroup(gName, pickQty, items));
        }
        return out;
    }

    public static List<TemplateItem> parseItems(String itemsJson, Long fallbackProductId, String fallbackProductName, Integer fallbackQty) {
        if (StrUtil.isNotBlank(itemsJson)) {
            cn.hutool.json.JSONArray arr;
            try {
                arr = JSONUtil.parseArray(itemsJson);
            } catch (Exception e) {
                throw invalidParamException("商品券关联明细格式异常，请联系管理员重新保存模板");
            }
            List<TemplateItem> clean = new ArrayList<>();
            for (int i = 0; i < arr.size(); i++) {
                cn.hutool.json.JSONObject obj = arr.getJSONObject(i);
                if (obj == null) continue;
                Long pid = obj.getLong("productId");
                if (pid == null || pid <= 0) continue;
                String pName = StrUtil.blankToDefault(obj.getStr("productName"), "");
                Integer qty = obj.getInt("quantity");
                clean.add(new TemplateItem(pid, pName, qty == null || qty <= 0 ? 1 : qty));
            }
            return clean;
        }
        if (fallbackProductId != null && fallbackProductId > 0) {
            int q = fallbackQty == null || fallbackQty <= 0 ? 1 : fallbackQty;
            return List.of(new TemplateItem(fallbackProductId, StrUtil.blankToDefault(fallbackProductName, ""), q));
        }
        return List.of();
    }

    public record SaveCmd(
            Long id,
            String name,
            Integer couponType,
            Integer totalStock,
            Integer faceValue,
            Long productId,
            List<TemplateItem> items,
            List<TemplateGroup> groups,
            Integer itemLimitMode,
            String itemLimitJson,
            Integer validMode,
            LocalDate validStart,
            LocalDate validEnd,
            Integer delayValue,
            Integer delayUnit,
            Integer validDays,
            Integer thresholdMode,
            Integer thresholdAmount,
            Integer maxPerTable,
            Integer areaMode,
            List<Long> areaIds,
            Boolean allowScan,
            Boolean allowWaiter,
            Boolean allowCashier,
            String usageNote,
            Boolean enabled
    ) {}

    @Transactional(rollbackFor = Exception.class)
    public Long save(SaveCmd cmd) {
        String nm = StrUtil.trim(cmd.name());
        if (StrUtil.isEmpty(nm) || nm.length() > 48) {
            throw invalidParamException("请填写礼品券名称（1-48字）");
        }
        int cType = cmd.couponType() != null && cmd.couponType() == BarCouponTemplateDO.TYPE_VOUCHER
                ? BarCouponTemplateDO.TYPE_VOUCHER : BarCouponTemplateDO.TYPE_PRODUCT;
        int stock = cmd.totalStock() == null ? 999999 : cmd.totalStock();
        if (stock < 1 || stock > MAX_STOCK) {
            throw invalidParamException("总券数需在 1 到 9999999 之间");
        }

        Long prodId = null;
        String prodName = null;
        String itemsJson = null;
        String groupsJson = null;
        int faceVal = 0;
        if (cType == BarCouponTemplateDO.TYPE_PRODUCT) {
            List<TemplateItem> rawItems = (cmd.items() != null && !cmd.items().isEmpty())
                    ? cmd.items()
                    : (cmd.productId() != null && cmd.productId() > 0 && (cmd.groups() == null || cmd.groups().isEmpty())
                            ? List.of(new TemplateItem(cmd.productId(), "", 1)) : List.of());
            List<TemplateGroup> rawGroups = cmd.groups() == null ? List.of() : cmd.groups();
            if (rawItems.isEmpty() && rawGroups.isEmpty()) {
                throw invalidParamException("商品券必须至少选择一款固定商品或添加一个单品组");
            }
            if (rawItems.size() > 20) {
                throw invalidParamException("单张商品券最多关联 20 款固定商品");
            }
            if (rawGroups.size() > 10) {
                throw invalidParamException("单张商品券最多配置 10 个单品组");
            }
            Map<Long, Integer> mergedQty = new LinkedHashMap<>();
            for (TemplateItem it : rawItems) {
                if (it == null || it.productId() == null) {
                    continue;
                }
                int q = Math.max(1, Math.min(20, it.quantity() <= 0 ? 1 : it.quantity()));
                mergedQty.merge(it.productId(), q, (a, b) -> Math.min(20, a + b));
            }
            List<TemplateItem> resolved = new ArrayList<>(mergedQty.size());
            for (Map.Entry<Long, Integer> e : mergedQty.entrySet()) {
                BarProductDO prod = productMapper.selectById(e.getKey());
                if (prod == null) {
                    throw invalidParamException("所选商品不存在");
                }
                resolved.add(new TemplateItem(prod.getId(), prod.getName(), e.getValue()));
            }
            // 1.1.3 #12（3A）：校验并规范化单品自选组
            List<TemplateGroup> resolvedGroups = new ArrayList<>(rawGroups.size());
            for (int gi = 0; gi < rawGroups.size(); gi++) {
                TemplateGroup g = rawGroups.get(gi);
                if (g == null) continue;
                String gName = StrUtil.trim(g.name());
                if (StrUtil.isEmpty(gName)) gName = "单品组" + (gi + 1);
                if (gName.length() > 24) gName = gName.substring(0, 24);
                List<TemplateItem> gRaw = g.items() == null ? List.of() : g.items();
                if (gRaw.isEmpty()) {
                    throw invalidParamException("单品组「" + gName + "」请至少添加 1 款单品");
                }
                if (gRaw.size() > 50) {
                    throw invalidParamException("单品组「" + gName + "」最多包含 50 款单品");
                }
                Map<Long, Integer> gMerged = new LinkedHashMap<>();
                for (TemplateItem git : gRaw) {
                    if (git == null || git.productId() == null) continue;
                    int q = Math.max(1, Math.min(20, git.quantity() <= 0 ? 1 : git.quantity()));
                    gMerged.putIfAbsent(git.productId(), q);
                }
                if (gMerged.isEmpty()) {
                    throw invalidParamException("单品组「" + gName + "」请至少添加 1 款有效单品");
                }
                List<TemplateItem> gResolved = new ArrayList<>(gMerged.size());
                for (Map.Entry<Long, Integer> e : gMerged.entrySet()) {
                    BarProductDO prod = productMapper.selectById(e.getKey());
                    if (prod == null) {
                        throw invalidParamException("单品组「" + gName + "」内存在已删除商品");
                    }
                    if (Objects.equals(prod.getProductType(), BarProductDO.TYPE_COMBO)) {
                        throw invalidParamException("单品组「" + gName + "」仅支持添加单品，不可嵌套套餐");
                    }
                    gResolved.add(new TemplateItem(prod.getId(), prod.getName(), e.getValue()));
                }
                int pickQty = g.pickQty() <= 0 ? 1 : g.pickQty();
                if (pickQty > gResolved.size()) {
                    throw invalidParamException("单品组「" + gName + "」任选种数不能超过组内商品数（" + gResolved.size() + "）");
                }
                resolvedGroups.add(new TemplateGroup(gName, pickQty, gResolved));
            }
            if (resolved.isEmpty() && resolvedGroups.isEmpty()) {
                throw invalidParamException("商品券必须至少选择一款固定商品或添加一个单品组");
            }
            prodId = !resolved.isEmpty() ? resolved.get(0).productId() : resolvedGroups.get(0).items().get(0).productId();
            List<String> nameSegs = new ArrayList<>();
            for (TemplateItem x : resolved) {
                nameSegs.add(x.quantity() > 1 ? (x.productName() + "×" + x.quantity()) : x.productName());
            }
            for (TemplateGroup g : resolvedGroups) {
                nameSegs.add(g.name() + "(任选" + g.pickQty() + "种)");
            }
            prodName = String.join(" + ", nameSegs);
            if (prodName.length() > 64) {
                prodName = prodName.substring(0, 61) + "...";
            }
            itemsJson = resolved.isEmpty() ? "[]" : JSONUtil.toJsonStr(resolved);
            groupsJson = resolvedGroups.isEmpty() ? null : JSONUtil.toJsonStr(resolvedGroups);
        } else {
            faceVal = cmd.faceValue() == null ? 0 : cmd.faceValue();
            if (faceVal < 100 || faceVal > MAX_FACE_VALUE) {
                throw invalidParamException("代金券面值需在 ¥1 到 ¥100,000 之间");
            }
        }

        int vMode = cmd.validMode() == null ? BarCouponTemplateDO.VALID_REL_DAYS : cmd.validMode();
        if (vMode < 1 || vMode > 3) {
            throw invalidParamException("无效的有效期模式");
        }
        if (vMode == BarCouponTemplateDO.VALID_FIXED) {
            if (cmd.validStart() == null || cmd.validEnd() == null || cmd.validStart().isAfter(cmd.validEnd())) {
                throw invalidParamException("固定日期模式下请正确选择起止日期");
            }
        } else if (vMode == BarCouponTemplateDO.VALID_REL_UNTIL) {
            if (cmd.validEnd() == null) {
                throw invalidParamException("请选择固定结束日期");
            }
        }
        int delayVal = Math.max(0, Math.min(3650, cmd.delayValue() == null ? 0 : cmd.delayValue()));
        int delayUnit = cmd.delayUnit() != null && cmd.delayUnit() == BarCouponTemplateDO.DELAY_HOURS
                ? BarCouponTemplateDO.DELAY_HOURS : BarCouponTemplateDO.DELAY_DAYS;
        int vDays = Math.max(1, Math.min(3650, cmd.validDays() == null ? 90 : cmd.validDays()));

        int thMode = cmd.thresholdMode() == null ? 0 : cmd.thresholdMode();
        if (thMode < 0 || thMode > 2) {
            thMode = 0;
        }
        int thAmt = thMode == 0 ? 0 : Math.max(100, cmd.thresholdAmount() == null ? 0 : cmd.thresholdAmount());
        int maxPer = Math.max(1, Math.min(999, cmd.maxPerTable() == null ? 99 : cmd.maxPerTable()));

        int aMode = cmd.areaMode() != null && cmd.areaMode() == 1 ? 1 : 0;
        String areaJson = aMode == 1 && cmd.areaIds() != null && !cmd.areaIds().isEmpty()
                ? JSONUtil.toJsonStr(cmd.areaIds().stream().filter(Objects::nonNull).distinct().toList())
                : null;
        if (aMode == 1 && areaJson == null) {
            throw invalidParamException("选择部分区域时请至少勾选一个桌台区域");
        }

        int itemLimMode = cmd.itemLimitMode() == null ? 0 : Math.max(0, Math.min(2, cmd.itemLimitMode()));
        String note = StrUtil.trim(cmd.usageNote());
        if (note != null && note.length() > 300) {
            note = note.substring(0, 300);
        }

        BarCouponTemplateDO row = cmd.id() != null
                ? templateMapper.selectOne(new LambdaQueryWrapperX<BarCouponTemplateDO>()
                        .eq(BarCouponTemplateDO::getId, cmd.id()).last("FOR UPDATE"))
                : null;
        if (cmd.id() != null && row == null) {
            throw invalidParamException("礼品券模板不存在");
        }
        if (row != null && stock < (row.getIssuedCount() == null ? 0 : row.getIssuedCount())) {
            throw invalidParamException("总券数不能小于已发放数（" + row.getIssuedCount() + "）");
        }
        boolean isNew = row == null;
        if (isNew) {
            row = new BarCouponTemplateDO();
            row.setIssuedCount(0);
            row.setName(nm);
            row.setCouponType(cType);
            row.setTotalStock(stock);
            row.setFaceValue(faceVal);
            row.setProductId(prodId);
            row.setProductName(prodName);
            row.setItemsJson(itemsJson);
            row.setGroupsJson(groupsJson);
            row.setItemLimitMode(itemLimMode);
            row.setItemLimitJson(itemLimMode == 0 ? null : StrUtil.emptyToNull(StrUtil.trim(cmd.itemLimitJson())));
            row.setValidMode(vMode);
            row.setValidStart(vMode == BarCouponTemplateDO.VALID_FIXED ? cmd.validStart() : null);
            row.setValidEnd(vMode == BarCouponTemplateDO.VALID_FIXED || vMode == BarCouponTemplateDO.VALID_REL_UNTIL ? cmd.validEnd() : null);
            row.setDelayValue(delayVal);
            row.setDelayUnit(delayUnit);
            row.setValidDays(vDays);
            row.setThresholdMode(thMode);
            row.setThresholdAmount(thAmt);
            row.setMaxPerTable(maxPer);
            row.setAreaMode(aMode);
            row.setAreaIdsJson(areaJson);
            row.setAllowScan(cmd.allowScan() == null || cmd.allowScan());
            row.setAllowWaiter(cmd.allowWaiter() == null || cmd.allowWaiter());
            row.setAllowCashier(cmd.allowCashier() == null || cmd.allowCashier());
            row.setUsageNote(StrUtil.emptyToNull(note));
            row.setEnabled(cmd.enabled() == null || cmd.enabled());
            templateMapper.insert(row);
        } else {
            // Helium P1-11：显式更新业务字段，严禁覆写并发递增中的 issued_count
            templateMapper.update(null, new LambdaUpdateWrapper<BarCouponTemplateDO>()
                    .eq(BarCouponTemplateDO::getId, row.getId())
                    .set(BarCouponTemplateDO::getName, nm)
                    .set(BarCouponTemplateDO::getCouponType, cType)
                    .set(BarCouponTemplateDO::getTotalStock, stock)
                    .set(BarCouponTemplateDO::getFaceValue, faceVal)
                    .set(BarCouponTemplateDO::getProductId, prodId)
                    .set(BarCouponTemplateDO::getProductName, prodName)
                    .set(BarCouponTemplateDO::getItemsJson, itemsJson)
                    .set(BarCouponTemplateDO::getGroupsJson, groupsJson)
                    .set(BarCouponTemplateDO::getItemLimitMode, itemLimMode)
                    .set(BarCouponTemplateDO::getItemLimitJson, itemLimMode == 0 ? null : StrUtil.emptyToNull(StrUtil.trim(cmd.itemLimitJson())))
                    .set(BarCouponTemplateDO::getValidMode, vMode)
                    .set(BarCouponTemplateDO::getValidStart, vMode == BarCouponTemplateDO.VALID_FIXED ? cmd.validStart() : null)
                    .set(BarCouponTemplateDO::getValidEnd, vMode == BarCouponTemplateDO.VALID_FIXED || vMode == BarCouponTemplateDO.VALID_REL_UNTIL ? cmd.validEnd() : null)
                    .set(BarCouponTemplateDO::getDelayValue, delayVal)
                    .set(BarCouponTemplateDO::getDelayUnit, delayUnit)
                    .set(BarCouponTemplateDO::getValidDays, vDays)
                    .set(BarCouponTemplateDO::getThresholdMode, thMode)
                    .set(BarCouponTemplateDO::getThresholdAmount, thAmt)
                    .set(BarCouponTemplateDO::getMaxPerTable, maxPer)
                    .set(BarCouponTemplateDO::getAreaMode, aMode)
                    .set(BarCouponTemplateDO::getAreaIdsJson, areaJson)
                    .set(BarCouponTemplateDO::getAllowScan, cmd.allowScan() == null || cmd.allowScan())
                    .set(BarCouponTemplateDO::getAllowWaiter, cmd.allowWaiter() == null || cmd.allowWaiter())
                    .set(BarCouponTemplateDO::getAllowCashier, cmd.allowCashier() == null || cmd.allowCashier())
                    .set(BarCouponTemplateDO::getUsageNote, StrUtil.emptyToNull(note))
                    .set(BarCouponTemplateDO::getEnabled, cmd.enabled() == null || cmd.enabled()));
        }
        return row.getId();
    }

    public void toggle(Long id, boolean enabled) {
        BarCouponTemplateDO row = id == null ? null : templateMapper.selectById(id);
        if (row == null) {
            throw invalidParamException("礼品券模板不存在");
        }
        templateMapper.update(null, new LambdaUpdateWrapper<BarCouponTemplateDO>()
                .eq(BarCouponTemplateDO::getId, id)
                .set(BarCouponTemplateDO::getEnabled, enabled));
    }

    public void delete(Long id) {
        if (id == null) {
            return;
        }
        templateMapper.deleteById(id);
    }

    /** Helium P0-4：撤回充值作废未用模板券时，按 templateId 升序锁行原子回补库存 */
    public void releaseStock(java.util.Map<Long, Integer> countByTemplateId) {
        if (countByTemplateId == null || countByTemplateId.isEmpty()) {
            return;
        }
        List<Long> sortedIds = countByTemplateId.keySet().stream().filter(Objects::nonNull).sorted().toList();
        for (Long tplId : sortedIds) {
            int cnt = countByTemplateId.getOrDefault(tplId, 0);
            if (cnt <= 0) {
                continue;
            }
            BarCouponTemplateDO row = templateMapper.selectOne(new LambdaQueryWrapperX<BarCouponTemplateDO>()
                    .eq(BarCouponTemplateDO::getId, tplId).last("FOR UPDATE"));
            if (row == null) {
                continue;
            }
            int cur = row.getIssuedCount() == null ? 0 : row.getIssuedCount();
            templateMapper.update(null, new LambdaUpdateWrapper<BarCouponTemplateDO>()
                    .eq(BarCouponTemplateDO::getId, tplId)
                    .set(BarCouponTemplateDO::getIssuedCount, Math.max(0, cur - cnt)));
        }
    }

    /** 事务内原子锁行扣减券库存，防超发与负数溢出 */
    public BarCouponTemplateDO lockAndConsumeStock(Long templateId, int count) {
        if (count <= 0) {
            throw invalidParamException("发券数量须大于 0");
        }
        BarCouponTemplateDO tpl = templateId == null ? null : templateMapper.selectOne(
                new LambdaQueryWrapperX<BarCouponTemplateDO>()
                        .eq(BarCouponTemplateDO::getId, templateId)
                        .last("FOR UPDATE"));
        if (tpl == null || !Boolean.TRUE.equals(tpl.getEnabled())) {
            throw invalidParamException("礼品券模板不存在或已停用");
        }
        int issued = tpl.getIssuedCount() == null ? 0 : tpl.getIssuedCount();
        int total = tpl.getTotalStock() == null ? 0 : tpl.getTotalStock();
        if ((long) issued + (long) count > (long) total) {
            throw invalidParamException("礼品券「" + tpl.getName() + "」库存不足");
        }
        int nextIssued = Math.addExact(issued, count);
        templateMapper.update(null, new LambdaUpdateWrapper<BarCouponTemplateDO>()
                .eq(BarCouponTemplateDO::getId, tpl.getId())
                .set(BarCouponTemplateDO::getIssuedCount, nextIssued));
        tpl.setIssuedCount(nextIssued);
        return tpl;
    }
}
