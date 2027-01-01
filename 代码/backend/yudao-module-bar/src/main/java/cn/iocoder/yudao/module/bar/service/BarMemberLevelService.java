package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberLevelMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPromoMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 1.0.6 #9 会员等级配置与自动升级服务（V0..V9，默认内置 V0-V5 可扩展至 V9）。
 */
@Service
public class BarMemberLevelService {

    @Resource
    private BarMemberLevelMapper levelMapper;
    @Resource
    private BarMemberCardMapper cardMapper;
    @Resource
    private BarPromoMapper promoMapper;

    public record LevelItem(
            Long id,
            String levelCode,
            String name,
            int sort,
            int upgradeMode,
            int upgradeThreshold,
            int priceType,
            int discountRate,
            int discountMode,
            Long discountPromoId,
            String discountPromoName,
            Integer discountPromoRate,
            Boolean discountPromoEnabled,
            int deductMode,
            boolean enabled
    ) {
        public LevelItem(Long id, String levelCode, String name, int sort, int upgradeMode,
                         int upgradeThreshold, int priceType, int discountRate, int deductMode, boolean enabled) {
            this(id, levelCode, name, sort, upgradeMode, upgradeThreshold, priceType, discountRate,
                    BarMemberLevelDO.DISCOUNT_MODE_RATE, null, null, null, null, deductMode, enabled);
        }

        public LevelItem(Long id, String levelCode, String name, int sort, int upgradeMode,
                         int upgradeThreshold, int priceType, int discountRate, boolean enabled) {
            this(id, levelCode, name, sort, upgradeMode, upgradeThreshold, priceType, discountRate,
                    BarMemberLevelDO.DISCOUNT_MODE_RATE, null, null, null, null,
                    BarMemberLevelDO.DEDUCT_PRINCIPAL_FIRST, enabled);
        }
    }

    public static int normalizeDiscountMode(Integer v) {
        return Integer.valueOf(BarMemberLevelDO.DISCOUNT_MODE_PROMO).equals(v)
                ? BarMemberLevelDO.DISCOUNT_MODE_PROMO
                : BarMemberLevelDO.DISCOUNT_MODE_RATE;
    }

    public static int normalizeDeductMode(Integer v) {
        if (v != null && v >= BarMemberLevelDO.DEDUCT_PRINCIPAL_FIRST && v <= BarMemberLevelDO.DEDUCT_PROPORTIONAL) {
            return v;
        }
        return BarMemberLevelDO.DEDUCT_PRINCIPAL_FIRST;
    }

    public static int resolveDeductMode(String levelCode, Map<String, Integer> modeByCode) {
        if (modeByCode == null || modeByCode.isEmpty()) {
            return BarMemberLevelDO.DEDUCT_PRINCIPAL_FIRST;
        }
        String norm = (levelCode == null || levelCode.isBlank()) ? "V0" : levelCode.trim().toUpperCase(Locale.ROOT);
        Integer mode = modeByCode.get(norm);
        return normalizeDeductMode(mode);
    }

    /** 1.5.0 #3（K3 锁序 bar_member_level -> bar_member_card）：事务内共享锁当前读全店等级扣款顺序 */
    public Map<String, Integer> lockAllDeductModes() {
        List<BarMemberLevelDO> persisted = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId)
                .last("FOR SHARE"));
        return toDeductModeMap(persisted);
    }

    /** 1.5.0 #3 只读查询全店等级扣款顺序（用于结账预览） */
    public Map<String, Integer> readAllDeductModes() {
        List<BarMemberLevelDO> persisted = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId));
        return toDeductModeMap(persisted);
    }

    private static Map<String, Integer> toDeductModeMap(List<BarMemberLevelDO> rows) {
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> map = new HashMap<>(rows.size() * 2);
        for (BarMemberLevelDO r : rows) {
            if (r.getLevelCode() != null && !r.getLevelCode().isBlank()) {
                map.put(r.getLevelCode().trim().toUpperCase(Locale.ROOT), normalizeDeductMode(r.getDeductMode()));
            }
        }
        return map;
    }

    public List<LevelItem> list() {
        List<BarMemberLevelDO> rows = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId));
        if (rows.isEmpty()) {
            return defaultLevels();
        }
        return toItems(rows);
    }

    private List<LevelItem> toItems(List<BarMemberLevelDO> rows) {
        Set<Long> promoIds = new HashSet<>();
        for (BarMemberLevelDO r : rows) {
            if (normalizeDiscountMode(r.getDiscountMode()) == BarMemberLevelDO.DISCOUNT_MODE_PROMO
                    && r.getDiscountPromoId() != null && r.getDiscountPromoId() > 0) {
                promoIds.add(r.getDiscountPromoId());
            }
        }
        Map<Long, BarPromoDO> promoMap = new HashMap<>();
        if (!promoIds.isEmpty()) {
            for (BarPromoDO p : promoMapper.selectBatchIds(promoIds)) {
                if (p != null && p.getId() != null) {
                    promoMap.put(p.getId(), p);
                }
            }
        }
        return rows.stream().map(r -> {
            int dMode = normalizeDiscountMode(r.getDiscountMode());
            Long pId = dMode == BarMemberLevelDO.DISCOUNT_MODE_PROMO ? r.getDiscountPromoId() : null;
            BarPromoDO p = pId == null ? null : promoMap.get(pId);
            return new LevelItem(
                    r.getId(),
                    r.getLevelCode(),
                    r.getName(),
                    r.getSort() == null ? 0 : r.getSort(),
                    r.getUpgradeMode() == null ? 1 : r.getUpgradeMode(),
                    r.getUpgradeThreshold() == null ? 0 : r.getUpgradeThreshold(),
                    r.getPriceType() == null ? 0 : r.getPriceType(),
                    r.getDiscountRate() == null ? 100 : r.getDiscountRate(),
                    dMode,
                    pId,
                    p == null ? null : p.getName(),
                    p == null ? null : p.getRate(),
                    p == null ? null : Boolean.TRUE.equals(p.getEnabled()),
                    normalizeDeductMode(r.getDeductMode()),
                    r.getEnabled() == null || r.getEnabled()
            );
        }).toList();
    }

    /** Helium P1-10：默认未配置店铺采用安全中性值（零售价/100无折），避免老店升级后静默赠送85折 */
    private static List<LevelItem> defaultLevels() {
        return List.of(
                new LevelItem(null, "V0", "普通会员", 0, 1, 0, 0, 100, true),
                new LevelItem(null, "V1", "银卡会员", 1, 1, 100000, 0, 100, true),
                new LevelItem(null, "V2", "金卡会员", 2, 1, 300000, 0, 100, true),
                new LevelItem(null, "V3", "铂金会员", 3, 1, 600000, 0, 100, true),
                new LevelItem(null, "V4", "黑钻会员", 4, 1, 1500000, 0, 100, true),
                new LevelItem(null, "V5", "黑金殿堂", 5, 1, 3000000, 0, 100, true)
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(List<LevelItem> items) {
        if (items == null || items.isEmpty() || items.size() > 10) {
            throw invalidParamException("会员等级需配置 1 到 10 级（V0–V9）");
        }
        Set<String> seen = new HashSet<>();
        List<LevelItem> clean = new ArrayList<>();
        for (LevelItem it : items) {
            String code = StrUtil.trim(it.levelCode()).toUpperCase(Locale.ROOT);
            if (!code.matches("^V[0-9]$")) {
                throw invalidParamException("等级编码只能为 V0 到 V9");
            }
            if (!seen.add(code)) {
                throw invalidParamException("等级编码重复：" + code);
            }
            String nm = StrUtil.trim(it.name());
            if (StrUtil.isEmpty(nm) || nm.length() > 32) {
                throw invalidParamException("请填写等级名称（1-32字）");
            }
            int sort = Integer.parseInt(code.substring(1));
            int uMode = it.upgradeMode() >= 0 && it.upgradeMode() <= 2 ? it.upgradeMode() : 1;
            int threshold = Math.max(0, Math.min(100_000_000, it.upgradeThreshold()));
            int pType = it.priceType() == 1 ? 1 : 0;
            int discMode = normalizeDiscountMode(it.discountMode());
            Long discPromoId = null;
            int dRate;
            if (discMode == BarMemberLevelDO.DISCOUNT_MODE_PROMO) {
                if (it.discountPromoId() == null || it.discountPromoId() <= 0) {
                    throw invalidParamException("等级 " + code + " 已选方案折扣，请选择一条活动折扣");
                }
                BarPromoDO promo = promoMapper.selectById(it.discountPromoId());
                if (promo == null) {
                    throw invalidParamException("等级 " + code + " 关联的活动折扣不存在或已删除");
                }
                if (!Integer.valueOf(BarPromoDO.TYPE_DISCOUNT).equals(promo.getType())) {
                    throw invalidParamException("等级 " + code + " 仅支持关联打折类活动折扣");
                }
                discPromoId = promo.getId();
                // Carbon P0-1 + Helium P2-1：方案折扣模式强制归零固定折扣率为 100，杜绝残留脏值污染新卡或停用复活
                dRate = 100;
            } else {
                if (it.discountRate() < 10 || it.discountRate() > 100) {
                    throw invalidParamException("折扣须填 10~100（如 8.5 折请填 85）");
                }
                dRate = it.discountRate();
            }
            int dMode = it.deductMode();
            if (dMode < BarMemberLevelDO.DEDUCT_PRINCIPAL_FIRST || dMode > BarMemberLevelDO.DEDUCT_PROPORTIONAL) {
                throw invalidParamException("扣款顺序仅支持 1=优先本金 2=优先赠金 3=按余额比例");
            }
            clean.add(new LevelItem(null, code, nm, sort, uMode, threshold, pType, dRate,
                    discMode, discPromoId, null, null, null, dMode, it.enabled()));
        }
        clean.sort(Comparator.comparingInt(LevelItem::sort));
        if (!seen.contains("V0")) {
            throw invalidParamException("基础等级 V0 不可删除");
        }
        List<BarMemberLevelDO> old = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>().last("FOR UPDATE"));
        // 1.0.10 昨日-23 & Helium P2-12：删除等级前采用当前读（FOR UPDATE）强校验是否有在用会员，杜绝并发悬空等级
        for (BarMemberLevelDO oldRow : old) {
            if (oldRow.getLevelCode() != null && !seen.contains(oldRow.getLevelCode().toUpperCase(Locale.ROOT))) {
                List<BarMemberCardDO> used = cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getLevelCode, oldRow.getLevelCode()).last("LIMIT 1 FOR UPDATE"));
                if (!used.isEmpty()) {
                    throw invalidParamException("等级 " + oldRow.getLevelCode() + " 当前仍有会员正在使用，请先调整会员等级后再删除");
                }
            }
        }
        Map<String, BarMemberLevelDO> oldByCode = new HashMap<>();
        for (BarMemberLevelDO oldRow : old) {
            if (oldRow.getLevelCode() != null) {
                oldByCode.put(oldRow.getLevelCode().trim().toUpperCase(Locale.ROOT), oldRow);
            }
        }
        if (!old.isEmpty()) {
            levelMapper.deleteByIds(old.stream().map(BarMemberLevelDO::getId).toList());
        }
        for (LevelItem it : clean) {
            BarMemberLevelDO row = new BarMemberLevelDO();
            row.setLevelCode(it.levelCode());
            row.setName(it.name());
            row.setSort(it.sort());
            row.setUpgradeMode(it.upgradeMode());
            row.setUpgradeThreshold(it.upgradeThreshold());
            row.setPriceType(it.priceType());
            row.setDiscountRate(it.discountRate());
            row.setDiscountMode(it.discountMode());
            row.setDiscountPromoId(it.discountPromoId());
            row.setDeductMode(it.deductMode());
            row.setEnabled(it.enabled());
            levelMapper.insert(row);

            // Carbon P0-1：严守全局锁序 bar_member_level(FOR UPDATE) -> bar_member_card，同步随等级走的存量卡固定折扣率（保留单卡手工特调）
            BarMemberLevelDO prev = oldByCode.get(it.levelCode());
            int prevMode = prev == null ? BarMemberLevelDO.DISCOUNT_MODE_RATE : normalizeDiscountMode(prev.getDiscountMode());
            int prevRate = prev == null || prev.getDiscountRate() == null ? 100 : prev.getDiscountRate();
            int nextMode = it.discountMode();
            int nextRate = nextMode == BarMemberLevelDO.DISCOUNT_MODE_PROMO ? 100 : it.discountRate();
            if (prevMode != nextMode || prevRate != nextRate) {
                int matchOldRate = (prevMode == BarMemberLevelDO.DISCOUNT_MODE_PROMO) ? 100 : prevRate;
                cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getLevelCode, it.levelCode())
                        .eq(BarMemberCardDO::getDiscountRate, matchOldRate)
                        .set(BarMemberCardDO::getDiscountRate, nextRate));
            }
        }
    }

    /** 1.0.10 昨日-23：删除单个会员等级（禁删 V0 与已有会员占用的等级） */
    @Transactional(rollbackFor = Exception.class)
    public void deleteLevel(String levelCode) {
        String code = StrUtil.trim(levelCode).toUpperCase(Locale.ROOT);
        if (!code.matches("^V[0-9]$")) {
            throw invalidParamException("等级编码无效");
        }
        if ("V0".equals(code)) {
            throw invalidParamException("基础等级 V0 不可删除");
        }
        List<BarMemberLevelDO> existing = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>().last("FOR UPDATE"));
        List<BarMemberCardDO> used = cardMapper.selectList(new LambdaQueryWrapperX<BarMemberCardDO>()
                .eq(BarMemberCardDO::getLevelCode, code).last("LIMIT 1 FOR UPDATE"));
        if (!used.isEmpty()) {
            throw invalidParamException("等级 " + code + " 当前仍有会员正在使用，请先调整会员等级后再删除");
        }
        if (existing.isEmpty()) {
            // 尚未落库的默认内置等级先初始化再移除目标等级
            List<LevelItem> kept = list().stream().filter(x -> !code.equalsIgnoreCase(x.levelCode())).toList();
            save(kept);
            return;
        }
        BarMemberLevelDO target = existing.stream().filter(x -> code.equalsIgnoreCase(x.getLevelCode())).findFirst().orElse(null);
        if (target != null) {
            levelMapper.deleteById(target.getId());
        }
    }

    /** 1.0.10-rc2 P1-6 / rc3：事务内共享锁当前读(FOR SHARE)复核目标等级存在性（跨卡并发完全兼容、打断 AB-BA 死锁，同时与 deleteLevel/save 的 FOR UPDATE 严格互斥防悬空等级） */
    public LevelItem lockAndFindByCode(String code) {
        if (StrUtil.isBlank(code)) return null;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        List<BarMemberLevelDO> persisted = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId)
                .last("FOR SHARE"));
        if (persisted.isEmpty()) {
            return defaultLevels().stream().filter(x -> x.levelCode().equalsIgnoreCase(upper)).findFirst().orElse(null);
        }
        return toItems(persisted).stream().filter(x -> x.levelCode().equalsIgnoreCase(upper)).findFirst().orElse(null);
    }

    /** 充值或消费后自动评估是否满足更高会员等级（仅当门店已配置过等级表时自动生效，防未配店老卡被静默改价） */
    public void evaluateAutoUpgrade(Long cardId, int totalTopup, int totalSpend, String currentCode) {
        if (cardId == null) {
            return;
        }
        // 1.0.10-rc2 P1-6 / rc3：使用共享锁当前读(FOR SHARE)读取等级表，兼容全店跨卡并发充值/扣款且与并发 deleteLevel(FOR UPDATE) 严格互斥防悬空等级
        List<BarMemberLevelDO> persisted = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId)
                .last("FOR SHARE"));
        if (persisted.isEmpty()) {
            return;
        }
        List<LevelItem> levels = toItems(persisted).stream().filter(LevelItem::enabled).toList();
        int curRank = parseRank(currentCode);
        LevelItem best = null;
        for (LevelItem lv : levels) {
            if (lv.sort() <= curRank || lv.upgradeMode() == BarMemberLevelDO.UPGRADE_MANUAL) {
                continue;
            }
            boolean hit = (lv.upgradeMode() == BarMemberLevelDO.UPGRADE_BY_TOPUP && totalTopup >= lv.upgradeThreshold())
                    || (lv.upgradeMode() == BarMemberLevelDO.UPGRADE_BY_SPEND && totalSpend >= lv.upgradeThreshold());
            if (hit && (best == null || lv.sort() > best.sort())) {
                best = lv;
            }
        }
        if (best != null) {
            // 1.0.8 必改 11：加行锁重读当前会员卡等级，严防并发手工调级/更高自动升级被旧快照回退覆盖
            BarMemberCardDO locked = cardMapper.selectOne(new LambdaQueryWrapperX<BarMemberCardDO>()
                    .eq(BarMemberCardDO::getId, cardId).last("FOR UPDATE"));
            if (locked == null) {
                return;
            }
            String liveCode = locked.getLevelCode();
            LevelItem liveLv = liveCode == null ? null : levels.stream()
                    .filter(x -> x.levelCode().equalsIgnoreCase(liveCode)).findFirst().orElse(null);
            if (liveLv != null && liveLv.upgradeMode() == BarMemberLevelDO.UPGRADE_MANUAL) {
                return;
            }
            if (parseRank(liveCode) >= best.sort()) {
                return;
            }
            int nextCardRate = best.discountMode() == BarMemberLevelDO.DISCOUNT_MODE_PROMO ? 100 : best.discountRate();
            cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                    .eq(BarMemberCardDO::getId, cardId)
                    .set(BarMemberCardDO::getLevelCode, best.levelCode())
                    .set(BarMemberCardDO::getPriceType, best.priceType())
                    .set(BarMemberCardDO::getDiscountRate, nextCardRate));
        }
    }

    /** Helium P1-10：撤回充值后按剩余累计充值/消费重算自动等级，杜绝“充3万升V5再撤充白嫖永久85折” */
    public void reevaluateAfterUndo(Long cardId, int totalTopup, int totalSpend, String currentCode) {
        if (cardId == null) {
            return;
        }
        // 1.5.0 Carbon P1-1：共享锁当前读(FOR SHARE)，与并发 deleteLevel(FOR UPDATE) 严格互斥防悬空等级 Write Skew
        List<BarMemberLevelDO> persisted = levelMapper.selectList(new LambdaQueryWrapperX<BarMemberLevelDO>()
                .orderByAsc(BarMemberLevelDO::getSort).orderByAsc(BarMemberLevelDO::getId)
                .last("FOR SHARE"));
        if (persisted.isEmpty()) {
            return;
        }
        List<LevelItem> levels = toItems(persisted).stream().filter(LevelItem::enabled).toList();
        if (levels.isEmpty()) {
            return;
        }
        LevelItem curLv = levels.stream().filter(x -> x.levelCode().equalsIgnoreCase(currentCode)).findFirst().orElse(null);
        // 若当前等级本来就是仅手工等级，不自动降级
        if (curLv != null && curLv.upgradeMode() == BarMemberLevelDO.UPGRADE_MANUAL) {
            return;
        }
        // Carbon P1-4：严禁默认 levels.get(0) 保底；未命中任何启用等级门槛时一律回退安全中性基线（V0/零售价/100无折）
        LevelItem qualified = null;
        for (LevelItem lv : levels) {
            if (lv.upgradeMode() == BarMemberLevelDO.UPGRADE_MANUAL) {
                continue;
            }
            boolean hit = (lv.upgradeMode() == BarMemberLevelDO.UPGRADE_BY_TOPUP && totalTopup >= lv.upgradeThreshold())
                    || (lv.upgradeMode() == BarMemberLevelDO.UPGRADE_BY_SPEND && totalSpend >= lv.upgradeThreshold());
            if (hit && (qualified == null || lv.sort() >= qualified.sort())) {
                qualified = lv;
            }
        }
        if (qualified == null) {
            if (parseRank(currentCode) > 0) {
                cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                        .eq(BarMemberCardDO::getId, cardId)
                        .set(BarMemberCardDO::getLevelCode, "V0")
                        .set(BarMemberCardDO::getPriceType, 0)
                        .set(BarMemberCardDO::getDiscountRate, 100));
            }
            return;
        }
        if (qualified.sort() < parseRank(currentCode)) {
            int nextCardRate = qualified.discountMode() == BarMemberLevelDO.DISCOUNT_MODE_PROMO ? 100 : qualified.discountRate();
            cardMapper.update(null, new LambdaUpdateWrapper<BarMemberCardDO>()
                    .eq(BarMemberCardDO::getId, cardId)
                    .set(BarMemberCardDO::getLevelCode, qualified.levelCode())
                    .set(BarMemberCardDO::getPriceType, qualified.priceType())
                    .set(BarMemberCardDO::getDiscountRate, nextCardRate));
        }
    }

    public LevelItem findByCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String norm = code.trim().toUpperCase(Locale.ROOT);
        return list().stream().filter(x -> x.levelCode().equals(norm)).findFirst().orElse(null);
    }

    private static int parseRank(String code) {
        if (code == null || !code.matches("^[vV][0-9]$")) {
            return 0;
        }
        return Integer.parseInt(code.substring(1));
    }
}
