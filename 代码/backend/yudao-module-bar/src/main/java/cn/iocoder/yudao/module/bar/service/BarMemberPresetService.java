package cn.iocoder.yudao.module.bar.service;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCouponTemplateDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberPresetDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCouponTemplateMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberPresetMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 会员充卡的快捷档位（0.6.6，"更多 → 门店管理 → 提成与充卡档"；0.9.2 #3 支持每档附赠系统商品券）。
 */
@Service
public class BarMemberPresetService {

    /** 老接口最多几档（兼容老测试） */
    public static final int MAX_COUNT = 6;
    /** 1.0.6 #5c 新充值方案不限添加数量（防刷合理封顶 50 档） */
    public static final int MAX_PLAN_COUNT = 50;
    /** 每档最多附赠几种商品券/礼券 */
    public static final int MAX_COUPON_KINDS = 12;
    /** 本金最少 1 元、本金和赠送最多 10 万元，单位：分（跟 BarMemberService 充值收的范围一样） */
    private static final int MIN_PRINCIPAL = 100;
    private static final int MAX_AMOUNT = 10_000_000;
    /** 从没存过时的默认四档本金，单位：分；都不送 */
    private static final int[] DEFAULT_PRINCIPALS = {20000, 50000, 100000, 200000};

    @Resource
    private BarMemberPresetMapper presetMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarCouponTemplateMapper couponTemplateMapper;

    /** 短标最多几个字 */
    public static final int TAG_MAX = 6;

    /** 0.9.2 #3 充值方案附赠商品券定义：酒水商品 + 张数 + 有效天数（0=长期有效） */
    public record CouponDef(Long productId, String productName, int quantity, int validDays) {}

    /** 1.0.6 #5h 充值方案关联赠送礼品券模板定义 */
    public record TemplateDef(Long templateId, String templateName, int couponType, int quantity) {}

    /** 1.0.6 #5 完整充值方案（支持按方案固定赠送 & 按比例区间赠送 + 赠积分 + 端可见开关 + 赠礼券） */
    public record Plan(
            Long id,
            String name,
            int presetType,
            int principal,
            int gift,
            int minAmount,
            Integer maxAmount,
            int giftRateBp,
            int giftPoints,
            int pointsRateBp,
            boolean allowCashier,
            boolean allowWaiter,
            boolean allowMember,
            String tag,
            List<CouponDef> giftCoupons,
            List<TemplateDef> giftTemplates
    ) {}

    public record MatchResult(int expectedGift, int expectedPoints, List<CouponDef> giftCoupons, List<TemplateDef> giftTemplates) {}

    /** 一档：本金、赠送，单位：分；短标没有是空串；附赠商品券列表 */
    public record Preset(int principal, int gift, String tag, List<CouponDef> giftCoupons) {
        public Preset(int principal, int gift) {
            this(principal, gift, "", List.of());
        }
        public Preset(int principal, int gift, String tag) {
            this(principal, gift, tag, List.of());
        }
    }

    /** 这家店的档位，按本金从小到大。从没存过回默认四档 */
    public List<Preset> list() {
        List<BarMemberPresetDO> rows = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>()
                .orderByAsc(BarMemberPresetDO::getPrincipal).orderByAsc(BarMemberPresetDO::getId));
        List<Preset> list = new ArrayList<>();
        if (rows.isEmpty()) {
            for (int principal : DEFAULT_PRINCIPALS) {
                list.add(new Preset(principal, 0));
            }
            return list;
        }
        for (BarMemberPresetDO row : rows) {
            if (row.getPresetType() != null && row.getPresetType() == 2) {
                continue;
            }
            list.add(new Preset(row.getPrincipal(), row.getGift(), row.getTag() == null ? "" : row.getTag(), parseCoupons(row.getGiftCoupons())));
        }
        return list;
    }

    /** 1.0.6 #5 读取全部充值方案（按方案固定 + 按比例赠送，不限 6 档） */
    public List<Plan> listPlans() {
        List<BarMemberPresetDO> rows = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>()
                .orderByAsc(BarMemberPresetDO::getPresetType)
                .orderByAsc(BarMemberPresetDO::getPrincipal)
                .orderByAsc(BarMemberPresetDO::getMinAmount)
                .orderByAsc(BarMemberPresetDO::getId));
        List<Plan> out = new ArrayList<>();
        if (rows.isEmpty()) {
            for (int principal : DEFAULT_PRINCIPALS) {
                out.add(new Plan(null, "充" + (principal / 100) + "元", 1, principal, 0, 0, null, 0, 0, 0,
                        true, true, true, "", List.of(), List.of()));
            }
            return out;
        }
        for (BarMemberPresetDO r : rows) {
            int pType = r.getPresetType() != null && r.getPresetType() == 2 ? 2 : 1;
            out.add(new Plan(
                    r.getId(),
                    r.getName() == null ? "" : r.getName(),
                    pType,
                    r.getPrincipal() == null ? 0 : r.getPrincipal(),
                    r.getGift() == null ? 0 : r.getGift(),
                    r.getMinAmount() == null ? 0 : r.getMinAmount(),
                    r.getMaxAmount(),
                    r.getGiftRateBp() == null ? 0 : r.getGiftRateBp(),
                    r.getGiftPoints() == null ? 0 : r.getGiftPoints(),
                    r.getPointsRateBp() == null ? 0 : r.getPointsRateBp(),
                    r.getAllowCashier() == null || r.getAllowCashier(),
                    r.getAllowWaiter() == null || r.getAllowWaiter(),
                    r.getAllowMember() == null || r.getAllowMember(),
                    r.getTag() == null ? "" : r.getTag(),
                    parseCoupons(r.getGiftCoupons()),
                    parseTemplates(r.getGiftTemplates())
            ));
        }
        return out;
    }

    /** 1.0.6 #5 充值时精确匹配固定档位或按比例区间方案，按渠道强校验 allowCashier/allowWaiter/allowMember */
    public MatchResult matchForTopup(int principal, Integer rawGift) {
        return matchForTopup(principal, rawGift, "cashier");
    }

    public MatchResult matchForTopup(int principal, Integer rawGift, String channel) {
        return matchForTopup(principal, rawGift, channel, null);
    }

    /** 1.1.3 #7：允许多个充值方案配置相同充值金额，传入 presetId 时优先按方案 ID 精确匹配（防同金额多方案错发礼券） */
    public MatchResult matchForTopup(int principal, Integer rawGift, String channel, Long presetId) {
        int g = rawGift == null ? 0 : rawGift;
        boolean giftOmitted = rawGift == null || rawGift == 0;
        List<Plan> plans = listPlans();
        if (presetId != null && presetId > 0) {
            for (Plan p : plans) {
                if (!presetId.equals(p.id())) continue;
                if (!channelAllowed(p, channel)) return null;
                if (p.presetType() == 1 && p.principal() == principal && (giftOmitted || p.gift() == g)) {
                    return new MatchResult(p.gift(), Math.max(0, p.giftPoints()), p.giftCoupons(), p.giftTemplates());
                }
                if (p.presetType() == 2 && principal >= p.minAmount() && (p.maxAmount() == null || principal <= p.maxAmount())) {
                    int expectedGift = (int) ((long) principal * p.giftRateBp() / 10000L);
                    if (giftOmitted || g == expectedGift) {
                        int expectedPoints = p.pointsRateBp() > 0 ? (int) ((long) principal * p.pointsRateBp() / 1_000_000L) : 0;
                        return new MatchResult(expectedGift, Math.max(0, expectedPoints), p.giftCoupons(), p.giftTemplates());
                    }
                }
                return null;
            }
            // Helium Red-Team P1-1：显式传了 presetId 但未命中时绝不静默回退到其他同本金方案，防发错礼券或绕过渠道开关
            return null;
        }
        for (Plan p : plans) {
            if (!channelAllowed(p, channel)) continue;
            if (p.presetType() == 1 && p.principal() == principal && p.gift() == g) {
                return new MatchResult(p.gift(), Math.max(0, p.giftPoints()), p.giftCoupons(), p.giftTemplates());
            }
        }
        for (Plan p : plans) {
            if (!channelAllowed(p, channel)) continue;
            if (p.presetType() != 2) continue;
            if (principal < p.minAmount()) continue;
            if (p.maxAmount() != null && principal > p.maxAmount()) continue;
            int expectedGift = (int) ((long) principal * p.giftRateBp() / 10000L);
            // Helium P0-2：未手填赠金（null/0）或与比例计算值一致时均命中并由后端下发权威比例赠金与权益
            if (giftOmitted || g == expectedGift) {
                int expectedPoints = p.pointsRateBp() > 0 ? (int) ((long) principal * p.pointsRateBp() / 1_000_000L) : 0;
                return new MatchResult(expectedGift, Math.max(0, expectedPoints), p.giftCoupons(), p.giftTemplates());
            }
        }
        return null;
    }

    private static boolean channelAllowed(Plan p, String channel) {
        if ("member".equals(channel)) return p.allowMember();
        if ("waiter".equals(channel)) return p.allowWaiter();
        if ("cashier".equals(channel)) return p.allowCashier();
        return false;
    }

    /** 1.0.6 #5 整表保存升级版充值方案（支持不限数量、按方案/按比例、赠积分、三端开关、礼券模板） */
    @Transactional(rollbackFor = Exception.class)
    public void savePlans(List<Plan> plans) {
        if (plans == null || plans.isEmpty() || plans.size() > MAX_PLAN_COUNT) {
            throw exception(MEMBER_PRESET_COUNT_INVALID);
        }
        Set<Integer> seenFixed = new HashSet<>();
        List<Plan> normalized = new ArrayList<>();
        for (Plan p : plans) {
            int pType = p.presetType() == 2 ? 2 : 1;
            String nm = p.name() == null ? "" : p.name().trim();
            if (nm.length() > 40) nm = nm.substring(0, 40);
            String tag = p.tag() == null ? "" : p.tag().trim();
            if (tag.codePointCount(0, tag.length()) > TAG_MAX) {
                throw exception(MEMBER_PRESET_TAG_TOO_LONG);
            }
            int pri = 0, gif = 0, minAmt = 0, giftRateBp = 0, giftPts = 0, ptsRateBp = 0;
            Integer maxAmt = null;
            if (pType == 1) {
                pri = p.principal();
                gif = p.gift();
                if (pri < MIN_PRINCIPAL || pri > MAX_AMOUNT || gif < 0 || gif > MAX_AMOUNT) {
                    throw exception(MEMBER_PRESET_AMOUNT_INVALID);
                }
                // 1.1.3 #7：允许保存多个本金相同的固定充值方案（通过方案名称与 presetId 精确区分）
                giftPts = Math.max(0, Math.min(1_000_000, p.giftPoints()));
            } else {
                minAmt = Math.max(0, p.minAmount());
                maxAmt = p.maxAmount() != null && p.maxAmount() > 0 ? p.maxAmount() : null;
                if (maxAmt != null && maxAmt < minAmt) {
                    throw exception(MEMBER_PRESET_AMOUNT_INVALID);
                }
                giftRateBp = p.giftRateBp();
                if (giftRateBp < 0 || giftRateBp > 10000) {
                    throw exception(MEMBER_PRESET_AMOUNT_INVALID);
                }
                ptsRateBp = Math.max(0, Math.min(1_000_000, p.pointsRateBp()));
                pri = Math.max(MIN_PRINCIPAL, minAmt);
            }
            List<CouponDef> cleanCoupons = new ArrayList<>();
            if (p.giftCoupons() != null) {
                for (CouponDef cd : p.giftCoupons()) {
                    if (cd == null || cd.productId() == null || cd.quantity() <= 0) continue;
                    if (cleanCoupons.size() >= MAX_COUPON_KINDS) break;
                    BarProductDO prod = productMapper.selectById(cd.productId());
                    if (prod == null) throw exception(PRODUCT_NOT_EXISTS);
                    if (java.util.Objects.equals(prod.getProductType(), BarProductDO.TYPE_COMBO)) throw exception(COMBO_NESTING_FORBIDDEN);
                    cleanCoupons.add(new CouponDef(prod.getId(), prod.getName(), Math.min(20, Math.max(1, cd.quantity())), Math.min(3650, Math.max(0, cd.validDays()))));
                }
            }
            List<TemplateDef> cleanTpls = new ArrayList<>();
            if (p.giftTemplates() != null) {
                for (TemplateDef td : p.giftTemplates()) {
                    if (td == null || td.templateId() == null || td.quantity() <= 0) continue;
                    if (cleanTpls.size() >= MAX_COUPON_KINDS) break;
                    BarCouponTemplateDO tpl = couponTemplateMapper.selectById(td.templateId());
                    if (tpl == null) continue;
                    cleanTpls.add(new TemplateDef(tpl.getId(), tpl.getName(), tpl.getCouponType() == null ? 1 : tpl.getCouponType(), Math.min(50, Math.max(1, td.quantity()))));
                }
            }
            normalized.add(new Plan(p.id(), nm, pType, pri, gif, minAmt, maxAmt, giftRateBp, giftPts, ptsRateBp,
                    p.allowCashier(), p.allowWaiter(), p.allowMember(), tag, cleanCoupons, cleanTpls));
        }
        // Helium Red-Team P1-1：按既有主键原地 UPSERT 保留未删除方案 ID，杜绝保存方案导致在途订单/前端 presetId 漂移失效
        List<BarMemberPresetDO> old = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>().last("FOR UPDATE"));
        java.util.Map<Long, BarMemberPresetDO> oldById = new java.util.HashMap<>();
        for (BarMemberPresetDO r : old) {
            if (r.getId() != null) oldById.put(r.getId(), r);
        }
        Set<Long> keptIds = new HashSet<>();
        normalized.sort(Comparator.comparingInt(Plan::presetType).thenComparingInt(Plan::principal).thenComparingInt(Plan::minAmount));
        for (Plan p : normalized) {
            boolean reuse = p.id() != null && oldById.containsKey(p.id()) && keptIds.add(p.id());
            if (reuse) {
                presetMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<BarMemberPresetDO>()
                        .eq(BarMemberPresetDO::getId, p.id())
                        .set(BarMemberPresetDO::getName, p.name().isEmpty() ? null : p.name())
                        .set(BarMemberPresetDO::getPresetType, p.presetType())
                        .set(BarMemberPresetDO::getPrincipal, p.principal())
                        .set(BarMemberPresetDO::getGift, p.gift())
                        .set(BarMemberPresetDO::getMinAmount, p.minAmount())
                        .set(BarMemberPresetDO::getMaxAmount, p.maxAmount())
                        .set(BarMemberPresetDO::getGiftRateBp, p.giftRateBp())
                        .set(BarMemberPresetDO::getGiftPoints, p.giftPoints())
                        .set(BarMemberPresetDO::getPointsRateBp, p.pointsRateBp())
                        .set(BarMemberPresetDO::getAllowCashier, p.allowCashier())
                        .set(BarMemberPresetDO::getAllowWaiter, p.allowWaiter())
                        .set(BarMemberPresetDO::getAllowMember, p.allowMember())
                        .set(BarMemberPresetDO::getTag, p.tag().isEmpty() ? null : p.tag())
                        .set(BarMemberPresetDO::getGiftCoupons, p.giftCoupons().isEmpty() ? null : JSONUtil.toJsonStr(p.giftCoupons()))
                        .set(BarMemberPresetDO::getGiftTemplates, p.giftTemplates().isEmpty() ? null : JSONUtil.toJsonStr(p.giftTemplates())));
            } else {
                BarMemberPresetDO row = new BarMemberPresetDO();
                row.setName(p.name().isEmpty() ? null : p.name());
                row.setPresetType(p.presetType());
                row.setPrincipal(p.principal());
                row.setGift(p.gift());
                row.setMinAmount(p.minAmount());
                row.setMaxAmount(p.maxAmount());
                row.setGiftRateBp(p.giftRateBp());
                row.setGiftPoints(p.giftPoints());
                row.setPointsRateBp(p.pointsRateBp());
                row.setAllowCashier(p.allowCashier());
                row.setAllowWaiter(p.allowWaiter());
                row.setAllowMember(p.allowMember());
                row.setTag(p.tag().isEmpty() ? null : p.tag());
                row.setGiftCoupons(p.giftCoupons().isEmpty() ? null : JSONUtil.toJsonStr(p.giftCoupons()));
                row.setGiftTemplates(p.giftTemplates().isEmpty() ? null : JSONUtil.toJsonStr(p.giftTemplates()));
                presetMapper.insert(row);
            }
        }
        List<Long> toDelete = old.stream().map(BarMemberPresetDO::getId).filter(id -> id != null && !keptIds.contains(id)).toList();
        if (!toDelete.isEmpty()) {
            presetMapper.deleteByIds(toDelete);
        }
    }

    /** 整表替换成这几档。presets 里的本金、赠送可以是空（当成不对，报错） */
    @Transactional(rollbackFor = Exception.class)
    public void save(List<Preset> presets) {
        if (presets == null || presets.isEmpty() || presets.size() > MAX_COUNT) {
            throw exception(MEMBER_PRESET_COUNT_INVALID);
        }
        Set<Integer> seen = new HashSet<>();
        List<Preset> normalized = new ArrayList<>();
        for (Preset p : presets) {
            if (p.principal() < MIN_PRINCIPAL || p.principal() > MAX_AMOUNT || p.gift() < 0 || p.gift() > MAX_AMOUNT) {
                throw exception(MEMBER_PRESET_AMOUNT_INVALID);
            }
            if (!seen.add(p.principal())) {
                throw exception(MEMBER_PRESET_DUPLICATE);
            }
            String tag = p.tag() == null ? "" : p.tag().trim();
            if (tag.codePointCount(0, tag.length()) > TAG_MAX) {
                throw exception(MEMBER_PRESET_TAG_TOO_LONG);
            }
            List<CouponDef> cleanCoupons = new ArrayList<>();
            if (p.giftCoupons() != null) {
                for (CouponDef cd : p.giftCoupons()) {
                    if (cd == null || cd.productId() == null || cd.quantity() <= 0) continue;
                    if (cleanCoupons.size() >= MAX_COUPON_KINDS) break;
                    BarProductDO prod = productMapper.selectById(cd.productId());
                    if (prod == null) {
                        throw exception(PRODUCT_NOT_EXISTS);
                    }
                    if (java.util.Objects.equals(prod.getProductType(), BarProductDO.TYPE_COMBO)) {
                        throw exception(COMBO_NESTING_FORBIDDEN);
                    }
                    int qty = Math.min(20, Math.max(1, cd.quantity()));
                    int days = Math.min(3650, Math.max(0, cd.validDays()));
                    cleanCoupons.add(new CouponDef(prod.getId(), prod.getName(), qty, days));
                }
            }
            normalized.add(new Preset(p.principal(), p.gift(), tag, cleanCoupons));
        }
        // Helium P1-12：老接口仅替换 preset_type=1 固定档，绝不误删按比例方案
        List<BarMemberPresetDO> old = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>()
                .eq(BarMemberPresetDO::getPresetType, 1).last("FOR UPDATE"));
        if (!old.isEmpty()) {
            presetMapper.deleteByIds(old.stream().map(BarMemberPresetDO::getId).toList());
        }
        normalized.sort(Comparator.comparingInt(Preset::principal));
        for (Preset p : normalized) {
            BarMemberPresetDO row = new BarMemberPresetDO();
            row.setPrincipal(p.principal());
            row.setGift(p.gift());
            row.setTag(p.tag().isEmpty() ? null : p.tag());
            row.setGiftCoupons(p.giftCoupons().isEmpty() ? null : JSONUtil.toJsonStr(p.giftCoupons()));
            presetMapper.insert(row);
        }
    }

    private static List<CouponDef> parseCoupons(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSONUtil.toList(json, CouponDef.class);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<TemplateDef> parseTemplates(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSONUtil.toList(json, TemplateDef.class);
        } catch (Exception e) {
            return List.of();
        }
    }

}
