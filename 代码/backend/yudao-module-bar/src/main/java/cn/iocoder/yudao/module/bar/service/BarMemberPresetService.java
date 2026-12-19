package cn.iocoder.yudao.module.bar.service;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberPresetDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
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

    /** 一家店最多几档 */
    public static final int MAX_COUNT = 6;
    /** 每档最多附赠几种商品券 */
    public static final int MAX_COUPON_KINDS = 6;
    /** 本金最少 1 元、本金和赠送最多 10 万元，单位：分（跟 BarMemberService 充值收的范围一样） */
    private static final int MIN_PRINCIPAL = 100;
    private static final int MAX_AMOUNT = 10_000_000;
    /** 从没存过时的默认四档本金，单位：分；都不送 */
    private static final int[] DEFAULT_PRINCIPALS = {20000, 50000, 100000, 200000};

    @Resource
    private BarMemberPresetMapper presetMapper;
    @Resource
    private BarProductMapper productMapper;

    /** 短标最多几个字 */
    public static final int TAG_MAX = 6;

    /** 0.9.2 #3 充值方案附赠商品券定义：酒水商品 + 张数 + 有效天数（0=长期有效） */
    public record CouponDef(Long productId, String productName, int quantity, int validDays) {}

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
            list.add(new Preset(row.getPrincipal(), row.getGift(), row.getTag() == null ? "" : row.getTag(), parseCoupons(row.getGiftCoupons())));
        }
        return list;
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
        List<BarMemberPresetDO> old = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>().last("FOR UPDATE"));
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

}
