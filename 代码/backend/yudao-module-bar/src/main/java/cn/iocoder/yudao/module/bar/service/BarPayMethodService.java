package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayMethodMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSettingMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.3.0 Slice 3：门店独立支付方式服务（#2、#3 a~e）。
 *
 * 核心规则：
 * 1. 系统内置 6 项不可删除（wx/ali/cash/member/meituan/douyin），首次读/写按租户幂等懒初始化，
 *    并自动把历史 bar_shop_setting.pay_commission_json 布尔开关无损迁移为 100 / 0。
 * 2. 自定义线下支付方式（legacyMethod = 90）硬锁禁止在客人扫码端开启（scanOrderOn=false, scanTopupOn=false），防客人假点逃单。
 * 3. 删除自定义项统一逻辑软删（deleted=1），绝不破坏历史订单/退款/报表对账。
 * 4. 业绩占比 perfRatio（0~100 整数%，#3c/#3e 同一字段 K1），会员卡另配 memberGiftPerfRatio（默认 0%）。
 */
@Service
public class BarPayMethodService {

    public static final int MAX_CUSTOM = 30;
    public static final int NAME_MAX = 20;

    @Resource
    private BarPayMethodMapper payMethodMapper;
    @Resource
    private BarShopSettingMapper shopSettingMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private PlatformTransactionManager transactionManager;

    /**
     * 幂等确保当前门店存在 6 条内置支付方式；首次初始化自动无损迁移历史 pay_commission_json。
     * 在独立 REQUIRES_NEW 短事务中插入缺失项，避免污染调用方收银事务或引发锁冲突。
     */
    public List<BarPayMethodDO> ensureBuiltins() {
        List<BarPayMethodDO> list = listRaw();
        Set<String> codes = new HashSet<>();
        for (BarPayMethodDO m : list) {
            if (m.getCode() != null) {
                codes.add(m.getCode());
            }
        }
        if (codes.contains(BarPayMethodDO.CODE_WX)
                && codes.contains(BarPayMethodDO.CODE_ALI)
                && codes.contains(BarPayMethodDO.CODE_CASH)
                && codes.contains(BarPayMethodDO.CODE_MEMBER)
                && codes.contains(BarPayMethodDO.CODE_MEITUAN)
                && codes.contains(BarPayMethodDO.CODE_DOUYIN)) {
            return list;
        }
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<BarPayMethodDO> seeded = requiresNew.execute(status -> {
            // Carbon P2-2：REQUIRES_NEW 内先以最新读视图二次核对缺失 code，避免外层 REPEATABLE READ 重复撞唯一键
            List<BarPayMethodDO> freshList = listRaw();
            Set<String> freshCodes = new HashSet<>();
            for (BarPayMethodDO m : freshList) {
                if (m.getCode() != null) {
                    freshCodes.add(m.getCode());
                }
            }
            if (freshCodes.contains(BarPayMethodDO.CODE_WX)
                    && freshCodes.contains(BarPayMethodDO.CODE_ALI)
                    && freshCodes.contains(BarPayMethodDO.CODE_CASH)
                    && freshCodes.contains(BarPayMethodDO.CODE_MEMBER)
                    && freshCodes.contains(BarPayMethodDO.CODE_MEITUAN)
                    && freshCodes.contains(BarPayMethodDO.CODE_DOUYIN)) {
                return freshList;
            }
            seedMissingBuiltins(freshCodes);
            return listRaw();
        });
        return seeded != null ? seeded : listRaw();
    }

    private void seedMissingBuiltins(Set<String> existingCodes) {
        BarShopSettingDO setting = shopSettingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>());
        BarEffectivePerf.Rules legacy = setting == null ? BarEffectivePerf.Rules.DEFAULT
                : BarEffectivePerf.Rules.parse(setting.getPayCommissionJson());

        List<BarPayMethodDO> defaults = List.of(
                builtin(BarPayMethodDO.CODE_WX, "微信支付", BarPaymentDO.METHOD_WECHAT, null,
                        legacy.wx() ? 100 : 0, 0, true, true, true, true, true, true, 10),
                builtin(BarPayMethodDO.CODE_ALI, "支付宝", BarPaymentDO.METHOD_ALIPAY, null,
                        legacy.ali() ? 100 : 0, 0, true, true, true, true, true, true, 20),
                builtin(BarPayMethodDO.CODE_CASH, "现金", BarPaymentDO.METHOD_CASH, null,
                        legacy.cash() ? 100 : 0, 0, true, true, true, true, false, false, 30),
                builtin(BarPayMethodDO.CODE_MEMBER, "会员卡", BarPaymentDO.METHOD_MEMBER, null,
                        legacy.memberPrincipal() ? 100 : 0, legacy.memberGift() ? 100 : 0,
                        true, false, true, false, false, false, 40),
                builtin(BarPayMethodDO.CODE_MEITUAN, "美团券", BarPaymentDO.METHOD_GROUPON, BarGrouponDO.PLATFORM_MEITUAN,
                        legacy.groupon() ? 100 : 0, 0, true, true, true, false, false, false, 50),
                builtin(BarPayMethodDO.CODE_DOUYIN, "抖音券", BarPaymentDO.METHOD_GROUPON, BarGrouponDO.PLATFORM_DOUYIN,
                        legacy.groupon() ? 100 : 0, 0, true, true, true, false, false, false, 60)
        );
        for (BarPayMethodDO row : defaults) {
            if (existingCodes.contains(row.getCode())) {
                continue;
            }
            try {
                payMethodMapper.insert(row);
            } catch (DuplicateKeyException ignored) {
                // 并发初始化时后到者静默跳过
            }
        }
    }

    private static BarPayMethodDO builtin(String code, String name, int legacyMethod, Integer grouponPlatform,
                                          int perfRatio, int memberGiftPerfRatio,
                                          boolean allowRefund, boolean countInRev,
                                          boolean posOrderOn, boolean posTopupOn,
                                          boolean scanOrderOn, boolean scanTopupOn, int sort) {
        BarPayMethodDO m = new BarPayMethodDO();
        m.setCode(code);
        m.setName(name);
        m.setBuiltin(true);
        m.setLegacyMethod(legacyMethod);
        m.setGrouponPlatform(grouponPlatform);
        m.setPerfRatio(perfRatio);
        m.setMemberGiftPerfRatio(memberGiftPerfRatio);
        m.setAllowRefund(allowRefund);
        m.setCountInRev(countInRev);
        m.setPosOrderOn(posOrderOn);
        m.setPosTopupOn(posTopupOn);
        m.setScanOrderOn(scanOrderOn);
        m.setScanTopupOn(scanTopupOn);
        m.setEnabled(true);
        m.setSort(sort);
        return m;
    }

    private List<BarPayMethodDO> listRaw() {
        return payMethodMapper.selectList(new LambdaQueryWrapperX<BarPayMethodDO>()
                .orderByAsc(BarPayMethodDO::getSort)
                .orderByAsc(BarPayMethodDO::getId));
    }

    /** 列出门店全部支付方式（可选按 scene 过滤：pos_order / pos_topup / scan_order / scan_topup） */
    public List<BarPayMethodDO> list(String scene) {
        List<BarPayMethodDO> all = ensureBuiltins();
        if (StrUtil.isBlank(scene)) {
            return all;
        }
        String sc = scene.trim().toLowerCase(Locale.ROOT);
        return all.stream()
                .filter(m -> Boolean.TRUE.equals(m.getEnabled()))
                .filter(m -> switch (sc) {
                    case "pos_order" -> Boolean.TRUE.equals(m.getPosOrderOn());
                    case "pos_topup" -> Boolean.TRUE.equals(m.getPosTopupOn())
                            && !Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(m.getLegacyMethod())
                            && !Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(m.getLegacyMethod());
                    case "scan_order" -> Boolean.TRUE.equals(m.getScanOrderOn()) && canScanOrder(m.getLegacyMethod());
                    case "scan_topup" -> Boolean.TRUE.equals(m.getScanTopupOn()) && canScanTopup(m.getLegacyMethod());
                    default -> true;
                })
                .toList();
    }

    public BarPayMethodDO get(Long id) {
        if (id == null) {
            return null;
        }
        List<BarPayMethodDO> all = ensureBuiltins();
        return findByIdIn(all, id);
    }

    /** 按 ID 查询（含已软删除记录），严格隔离当前租户 */
    public BarPayMethodDO getIncludeDeleted(Long id) {
        if (id == null) {
            return null;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        BarPayMethodDO found = tenantId == null
                ? payMethodMapper.selectById(id)
                : payMethodMapper.selectByIdIncludeDeleted(id, tenantId);
        if (found != null) {
            return found;
        }
        // 外层 REPEATABLE READ 事务若刚经 REQUIRES_NEW 懒初始化内置方式，兜底从当前最新列表命中
        return findByIdIn(ensureBuiltins(), id);
    }

    /** 新增自定义支付方式（legacyMethod=90，强锁禁止扫码端开启；非实收方式禁开会员充卡） */
    @Transactional(rollbackFor = Exception.class)
    public Long create(SaveCmd cmd) {
        shopSettingService.lockShopSettingForUpdate();
        List<BarPayMethodDO> all = ensureBuiltins();
        long customCount = all.stream().filter(m -> !Boolean.TRUE.equals(m.getBuiltin())).count();
        if (customCount >= MAX_CUSTOM) {
            throw exception(PAY_METHOD_TOO_MANY);
        }
        String name = normalizeName(cmd.name());
        checkNameUnique(all, name, null);
        int perfRatio = validateRatio(cmd.perfRatio(), 100);
        if (Boolean.TRUE.equals(cmd.scanOrderOn()) || Boolean.TRUE.equals(cmd.scanTopupOn())) {
            throw exception(PAY_METHOD_SCAN_FORBIDDEN);
        }
        boolean countInRev = cmd.countInRev() == null || cmd.countInRev();
        // Helium P1-3 / Carbon P1-2：非实收方式严禁开启会员充卡，避免非真金白银虚增落袋总收款与充值业绩
        boolean posTopupOn = countInRev && Boolean.TRUE.equals(cmd.posTopupOn());
        BarPayMethodDO row = new BarPayMethodDO();
        row.setCode("custom_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        row.setName(name);
        row.setBuiltin(false);
        row.setLegacyMethod(BarPayMethodDO.LEGACY_CUSTOM);
        row.setGrouponPlatform(null);
        row.setPerfRatio(perfRatio);
        row.setMemberGiftPerfRatio(0);
        row.setAllowRefund(cmd.allowRefund() == null || cmd.allowRefund());
        row.setCountInRev(countInRev);
        row.setPosOrderOn(cmd.posOrderOn() == null || cmd.posOrderOn());
        row.setPosTopupOn(posTopupOn);
        row.setScanOrderOn(false);
        row.setScanTopupOn(false);
        row.setEnabled(cmd.enabled() == null || cmd.enabled());
        row.setSort(cmd.sort() == null ? 100 + (int) customCount * 10 : Math.max(0, Math.min(9999, cmd.sort())));
        payMethodMapper.insert(row);
        return row.getId();
    }

    /** 编辑支付方式（内置 6 项或自定义项） */
    @Transactional(rollbackFor = Exception.class)
    public BarPayMethodDO update(Long id, SaveCmd cmd) {
        shopSettingService.lockShopSettingForUpdate();
        List<BarPayMethodDO> all = ensureBuiltins();
        BarPayMethodDO cur = id == null ? null : findByIdIn(all, id);
        if (cur == null) {
            throw exception(PAY_METHOD_NOT_EXISTS);
        }
        boolean isBuiltin = Boolean.TRUE.equals(cur.getBuiltin());
        int legacyMethod = cur.getLegacyMethod() == null ? BarPayMethodDO.LEGACY_CUSTOM : cur.getLegacyMethod();
        String name = isBuiltin ? cur.getName() : (cmd.name() == null ? cur.getName() : normalizeName(cmd.name()));
        if (!isBuiltin) {
            checkNameUnique(all, name, id);
        }
        int perfRatio = cmd.perfRatio() == null ? nz(cur.getPerfRatio(), 100) : validateRatio(cmd.perfRatio(), 100);
        int giftRatio = legacyMethod == BarPaymentDO.METHOD_MEMBER
                ? (cmd.memberGiftPerfRatio() == null ? nz(cur.getMemberGiftPerfRatio(), 0) : validateRatio(cmd.memberGiftPerfRatio(), 0))
                : 0;
        boolean allowRefund = cmd.allowRefund() == null ? !Boolean.FALSE.equals(cur.getAllowRefund()) : cmd.allowRefund();
        boolean countInRev = legacyMethod == BarPaymentDO.METHOD_MEMBER
                ? false
                : (cmd.countInRev() == null ? !Boolean.FALSE.equals(cur.getCountInRev()) : cmd.countInRev());
        boolean posOrderOn = cmd.posOrderOn() == null ? !Boolean.FALSE.equals(cur.getPosOrderOn()) : cmd.posOrderOn();
        boolean posTopupOn = cmd.posTopupOn() == null ? Boolean.TRUE.equals(cur.getPosTopupOn()) : cmd.posTopupOn();
        if (legacyMethod == BarPaymentDO.METHOD_MEMBER || legacyMethod == BarPaymentDO.METHOD_GROUPON || !countInRev) {
            posTopupOn = false;
        }
        boolean scanOrderOn = cmd.scanOrderOn() == null ? Boolean.TRUE.equals(cur.getScanOrderOn()) : cmd.scanOrderOn();
        boolean scanTopupOn = cmd.scanTopupOn() == null ? Boolean.TRUE.equals(cur.getScanTopupOn()) : cmd.scanTopupOn();
        if (scanOrderOn && !canScanOrder(legacyMethod)) {
            throw exception(PAY_METHOD_SCAN_FORBIDDEN);
        }
        if (scanTopupOn && !canScanTopup(legacyMethod)) {
            throw exception(PAY_METHOD_SCAN_FORBIDDEN);
        }
        boolean enabled = cmd.enabled() == null ? !Boolean.FALSE.equals(cur.getEnabled()) : cmd.enabled();
        int sort = cmd.sort() == null ? nz(cur.getSort(), 100) : Math.max(0, Math.min(9999, cmd.sort()));

        payMethodMapper.update(null, new LambdaUpdateWrapper<BarPayMethodDO>()
                .eq(BarPayMethodDO::getId, id)
                .set(BarPayMethodDO::getName, name)
                .set(BarPayMethodDO::getPerfRatio, perfRatio)
                .set(BarPayMethodDO::getMemberGiftPerfRatio, giftRatio)
                .set(BarPayMethodDO::getAllowRefund, allowRefund)
                .set(BarPayMethodDO::getCountInRev, countInRev)
                .set(BarPayMethodDO::getPosOrderOn, posOrderOn)
                .set(BarPayMethodDO::getPosTopupOn, posTopupOn)
                .set(BarPayMethodDO::getScanOrderOn, scanOrderOn)
                .set(BarPayMethodDO::getScanTopupOn, scanTopupOn)
                .set(BarPayMethodDO::getEnabled, enabled)
                .set(BarPayMethodDO::getSort, sort));

        cur.setName(name);
        cur.setPerfRatio(perfRatio);
        cur.setMemberGiftPerfRatio(giftRatio);
        cur.setAllowRefund(allowRefund);
        cur.setCountInRev(countInRev);
        cur.setPosOrderOn(posOrderOn);
        cur.setPosTopupOn(posTopupOn);
        cur.setScanOrderOn(scanOrderOn);
        cur.setScanTopupOn(scanTopupOn);
        cur.setEnabled(enabled);
        cur.setSort(sort);

        if (isBuiltin) {
            syncLegacyPayCommissionJson(all);
        }
        BarPayMethodDO fresh = payMethodMapper.selectById(id);
        return fresh != null ? fresh : cur;
    }

    /** 快捷启停总开关 */
    @Transactional(rollbackFor = Exception.class)
    public void toggleEnabled(Long id, boolean enabled) {
        List<BarPayMethodDO> all = ensureBuiltins();
        BarPayMethodDO cur = id == null ? null : findByIdIn(all, id);
        if (cur == null) {
            throw exception(PAY_METHOD_NOT_EXISTS);
        }
        payMethodMapper.update(null, new LambdaUpdateWrapper<BarPayMethodDO>()
                .eq(BarPayMethodDO::getId, id)
                .set(BarPayMethodDO::getEnabled, enabled));
    }

    /** 删除自定义支付方式（系统内置 6 项禁止删除；自定义项统一软删除 deleted=1，绝不破坏历史单） */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        List<BarPayMethodDO> all = ensureBuiltins();
        BarPayMethodDO cur = id == null ? null : findByIdIn(all, id);
        if (cur == null) {
            throw exception(PAY_METHOD_NOT_EXISTS);
        }
        if (Boolean.TRUE.equals(cur.getBuiltin())) {
            throw exception(PAY_METHOD_BUILTIN_LOCKED);
        }
        payMethodMapper.deleteById(id);
    }

    /** 兼容旧版 /bar/shop/pay-commission 保存接口：把六个布尔开关同步到内置 6 项支付方式的 perfRatio（100 / 0） */
    @Transactional(rollbackFor = Exception.class)
    public void syncFromLegacyRules(BarEffectivePerf.Rules rules) {
        List<BarPayMethodDO> all = ensureBuiltins();
        for (BarPayMethodDO m : all) {
            if (!Boolean.TRUE.equals(m.getBuiltin()) || m.getCode() == null) {
                continue;
            }
            Integer targetRatio = switch (m.getCode()) {
                case BarPayMethodDO.CODE_WX -> rules.wx() ? 100 : 0;
                case BarPayMethodDO.CODE_ALI -> rules.ali() ? 100 : 0;
                case BarPayMethodDO.CODE_CASH -> rules.cash() ? 100 : 0;
                case BarPayMethodDO.CODE_MEITUAN, BarPayMethodDO.CODE_DOUYIN -> rules.groupon() ? 100 : 0;
                case BarPayMethodDO.CODE_MEMBER -> rules.memberPrincipal() ? 100 : 0;
                default -> null;
            };
            if (targetRatio == null) {
                continue;
            }
            LambdaUpdateWrapper<BarPayMethodDO> uw = new LambdaUpdateWrapper<BarPayMethodDO>()
                    .eq(BarPayMethodDO::getId, m.getId())
                    .set(BarPayMethodDO::getPerfRatio, targetRatio);
            if (BarPayMethodDO.CODE_MEMBER.equals(m.getCode())) {
                uw.set(BarPayMethodDO::getMemberGiftPerfRatio, rules.memberGift() ? 100 : 0);
            }
            payMethodMapper.update(null, uw);
        }
    }

    /** 将内置 6 项的 perfRatio>0 回写到 bar_shop_setting.pay_commission_json 保持兼容 */
    private void syncLegacyPayCommissionJson(List<BarPayMethodDO> all) {
        BarEffectivePerf.Rules r = legacyRulesFrom(all);
        BarShopSettingDO row = shopSettingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>());
        if (row != null) {
            shopSettingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                    .eq(BarShopSettingDO::getId, row.getId())
                    .set(BarShopSettingDO::getPayCommissionJson, r.toJson()));
        }
    }

    /** 按内置支付方式汇总兼容旧版 Rules（perfRatio > 0 为 true） */
    public BarEffectivePerf.Rules currentLegacyRules() {
        return legacyRulesFrom(ensureBuiltins());
    }

    private static BarEffectivePerf.Rules legacyRulesFrom(List<BarPayMethodDO> all) {
        Map<String, BarPayMethodDO> byCode = new HashMap<>();
        all.forEach(m -> byCode.put(m.getCode(), m));
        boolean wx = nz(byCode.get(BarPayMethodDO.CODE_WX) == null ? null : byCode.get(BarPayMethodDO.CODE_WX).getPerfRatio(), 100) > 0;
        boolean ali = nz(byCode.get(BarPayMethodDO.CODE_ALI) == null ? null : byCode.get(BarPayMethodDO.CODE_ALI).getPerfRatio(), 100) > 0;
        boolean cash = nz(byCode.get(BarPayMethodDO.CODE_CASH) == null ? null : byCode.get(BarPayMethodDO.CODE_CASH).getPerfRatio(), 100) > 0;
        boolean mt = nz(byCode.get(BarPayMethodDO.CODE_MEITUAN) == null ? null : byCode.get(BarPayMethodDO.CODE_MEITUAN).getPerfRatio(), 100) > 0;
        boolean dy = nz(byCode.get(BarPayMethodDO.CODE_DOUYIN) == null ? null : byCode.get(BarPayMethodDO.CODE_DOUYIN).getPerfRatio(), 100) > 0;
        BarPayMethodDO mem = byCode.get(BarPayMethodDO.CODE_MEMBER);
        boolean mp = nz(mem == null ? null : mem.getPerfRatio(), 0) > 0;
        boolean mg = nz(mem == null ? null : mem.getMemberGiftPerfRatio(), 0) > 0;
        return new BarEffectivePerf.Rules(wx, ali, cash, mt || dy, mp, mg);
    }

    // ========== 业务解析与强校验（收银点单 / 团购券 / 会员充值 / 扫码点单 / 原位改方式 / 退款） ==========

    /** 收银端点单收款解析与校验（兼容旧传 method 或新传 payMethodId） */
    public BarPayMethodDO resolveForPosOrder(Integer method, Long payMethodId) {
        BarPayMethodDO pm = findByIdOrLegacy(payMethodId, method, null);
        if (pm == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(pm.getLegacyMethod())) {
            throw exception(GROUPON_USE_PANEL);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getPosOrderOn())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 团购券核销按平台（1 美团 / 2 抖音）解析并校验独立开关 */
    public BarPayMethodDO resolveForGroupon(Integer platform) {
        List<BarPayMethodDO> all = ensureBuiltins();
        String code = Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(platform)
                ? BarPayMethodDO.CODE_DOUYIN : BarPayMethodDO.CODE_MEITUAN;
        BarPayMethodDO pm = all.stream().filter(m -> code.equals(m.getCode())).findFirst().orElse(null);
        if (pm == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getPosOrderOn())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 收银端会员充值解析并校验（禁止用会员卡/团购券充卡；允许微信/支付宝/现金及启用了 posTopupOn 的自定义方式） */
    public BarPayMethodDO resolveForPosTopup(Integer method, Long payMethodId) {
        BarPayMethodDO pm = findByIdOrLegacy(payMethodId, method, null);
        if (pm == null) {
            throw exception(MEMBER_METHOD_INVALID);
        }
        int lm = pm.getLegacyMethod() == null ? BarPayMethodDO.LEGACY_CUSTOM : pm.getLegacyMethod();
        if (lm == BarPaymentDO.METHOD_MEMBER || lm == BarPaymentDO.METHOD_GROUPON) {
            throw exception(MEMBER_METHOD_INVALID);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getPosTopupOn()) || !Boolean.TRUE.equals(pm.getCountInRev())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 1.3.0 Slice 3：查询指定内置方式是否已在客人扫码点单端启用（供 BarGuestService.menu 判定 canOrder） */
    public boolean isScanOrderEnabled(int legacyMethod) {
        if (!canScanOrder(legacyMethod)) {
            return false;
        }
        BarPayMethodDO pm = findByLegacy(legacyMethod, null);
        return pm != null && Boolean.TRUE.equals(pm.getEnabled()) && Boolean.TRUE.equals(pm.getScanOrderOn());
    }

    /** 1.3.0 Slice 3：查询指定团购平台（1 美团 / 2 抖音）收银端核销开关是否启用 */
    public boolean isGrouponEnabled(Integer platform) {
        List<BarPayMethodDO> all = ensureBuiltins();
        String code = Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(platform)
                ? BarPayMethodDO.CODE_DOUYIN : BarPayMethodDO.CODE_MEITUAN;
        BarPayMethodDO pm = all.stream().filter(m -> code.equals(m.getCode())).findFirst().orElse(null);
        return pm != null && Boolean.TRUE.equals(pm.getEnabled()) && Boolean.TRUE.equals(pm.getPosOrderOn());
    }

    /** 客人扫码点单支付强校验（K2：绝对拦死自定义线下方式，校验 enabled && scanOrderOn） */
    public BarPayMethodDO resolveForScanOrder(Integer method, Long payMethodId) {
        BarPayMethodDO pm = findByIdOrLegacy(payMethodId, method, null);
        if (pm == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (!canScanOrder(pm.getLegacyMethod())) {
            throw exception(PAY_METHOD_SCAN_FORBIDDEN);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getScanOrderOn())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 原位改收款方式目标解析（禁止改为团购券/会员卡；校验 enabled && posOrderOn） */
    public BarPayMethodDO resolveForChangeMethod(Integer method, Long payMethodId) {
        BarPayMethodDO pm = findByIdOrLegacy(payMethodId, method, null);
        if (pm == null) {
            throw exception(INPLACE_METHOD_INVALID);
        }
        int lm = pm.getLegacyMethod() == null ? BarPayMethodDO.LEGACY_CUSTOM : pm.getLegacyMethod();
        if (lm == BarPaymentDO.METHOD_GROUPON || lm == BarPaymentDO.METHOD_MEMBER) {
            throw exception(INPLACE_METHOD_INVALID);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getPosOrderOn())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 签单回款解析（允许微信/支付宝/现金/自定义，禁止团购券/会员卡，校验 enabled && posOrderOn） */
    public BarPayMethodDO resolveForCreditRepay(Integer method, Long payMethodId) {
        BarPayMethodDO pm = findByIdOrLegacy(payMethodId, method, null);
        if (pm == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        int lm = pm.getLegacyMethod() == null ? BarPayMethodDO.LEGACY_CUSTOM : pm.getLegacyMethod();
        if (lm == BarPaymentDO.METHOD_GROUPON || lm == BarPaymentDO.METHOD_MEMBER) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (!Boolean.TRUE.equals(pm.getEnabled()) || !Boolean.TRUE.equals(pm.getPosOrderOn())) {
            throw exception(PAY_METHOD_DISABLED, pm.getName());
        }
        return pm;
    }

    /** 校验某笔收款对应的支付方式是否允许退款（若配置已关闭 allowRefund 则抛 PAY_METHOD_REFUND_FORBIDDEN） */
    public void requireRefundAllowed(BarPaymentDO payment) {
        if (payment == null) {
            return;
        }
        BarPayMethodDO pm = null;
        if (payment.getPayMethodId() != null) {
            pm = getIncludeDeleted(payment.getPayMethodId());
        }
        if (pm == null) {
            pm = findByLegacy(payment.getMethod(), payment.getGrouponPlatform());
        }
        if (pm != null && Boolean.FALSE.equals(pm.getAllowRefund())) {
            String label = StrUtil.blankToDefault(payment.getPayMethodName(), pm.getName());
            throw exception(PAY_METHOD_REFUND_FORBIDDEN, label);
        }
    }

    /** 校验某笔充值流水对应的支付方式是否允许撤回/退款 */
    public void requireRefundAllowedByMethod(Long payMethodId, Integer legacyMethod, String fallbackName) {
        BarPayMethodDO pm = payMethodId != null ? getIncludeDeleted(payMethodId) : findByLegacy(legacyMethod, null);
        if (pm != null && Boolean.FALSE.equals(pm.getAllowRefund())) {
            String label = StrUtil.blankToDefault(fallbackName, pm.getName());
            throw exception(PAY_METHOD_REFUND_FORBIDDEN, label);
        }
    }

    /** 按内置方式查（用于扫码到账切换微信/支付宝、历史单回退、会员卡本/赠比例查询等） */
    public BarPayMethodDO findByLegacy(Integer legacyMethod, Integer grouponPlatform) {
        return findByLegacyIn(ensureBuiltins(), legacyMethod, grouponPlatform);
    }

    private BarPayMethodDO findByLegacyIn(List<BarPayMethodDO> all, Integer legacyMethod, Integer grouponPlatform) {
        if (legacyMethod == null) {
            return null;
        }
        String code = switch (legacyMethod) {
            case BarPaymentDO.METHOD_WECHAT -> BarPayMethodDO.CODE_WX;
            case BarPaymentDO.METHOD_ALIPAY -> BarPayMethodDO.CODE_ALI;
            case BarPaymentDO.METHOD_CASH -> BarPayMethodDO.CODE_CASH;
            case BarPaymentDO.METHOD_MEMBER -> BarPayMethodDO.CODE_MEMBER;
            case BarPaymentDO.METHOD_GROUPON -> Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(grouponPlatform)
                    ? BarPayMethodDO.CODE_DOUYIN : BarPayMethodDO.CODE_MEITUAN;
            default -> null;
        };
        if (code == null) {
            return null;
        }
        return all.stream().filter(m -> code.equals(m.getCode())).findFirst().orElse(null);
    }

    private BarPayMethodDO findByIdIn(List<BarPayMethodDO> all, Long id) {
        if (id == null) {
            return null;
        }
        for (BarPayMethodDO m : all) {
            if (id.equals(m.getId())) {
                return m;
            }
        }
        return payMethodMapper.selectById(id);
    }

    /** 展示名称工具（优先冻结名称，次选平台细分名称，最后兜底旧码中文） */
    public static String displayName(String frozenName, Integer legacyMethod, Integer grouponPlatform) {
        if (StrUtil.isNotBlank(frozenName)) {
            return frozenName.trim();
        }
        if (legacyMethod == null) {
            return "其他";
        }
        return switch (legacyMethod) {
            case BarPaymentDO.METHOD_WECHAT -> "微信支付";
            case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
            case BarPaymentDO.METHOD_CASH -> "现金";
            case BarPaymentDO.METHOD_GROUPON -> Integer.valueOf(BarGrouponDO.PLATFORM_MEITUAN).equals(grouponPlatform) ? "美团券"
                    : Integer.valueOf(BarGrouponDO.PLATFORM_DOUYIN).equals(grouponPlatform) ? "抖音券" : "团购券";
            case BarPaymentDO.METHOD_MEMBER -> "会员卡";
            case BarPaymentDO.METHOD_CUSTOM -> "其他方式";
            default -> "其他";
        };
    }

    private BarPayMethodDO findByIdOrLegacy(Long payMethodId, Integer method, Integer grouponPlatform) {
        List<BarPayMethodDO> all = ensureBuiltins();
        if (payMethodId != null) {
            BarPayMethodDO byId = findByIdIn(all, payMethodId);
            if (byId == null) {
                throw exception(PAY_METHOD_NOT_EXISTS);
            }
            if (method != null && byId.getLegacyMethod() != null && !byId.getLegacyMethod().equals(method)) {
                throw exception(PAY_METHOD_INVALID);
            }
            return byId;
        }
        if (Integer.valueOf(BarPaymentDO.METHOD_CUSTOM).equals(method)) {
            throw exception(PAY_METHOD_INVALID);
        }
        return findByLegacyIn(all, method, grouponPlatform);
    }

    public static boolean canScanOrder(Integer legacyMethod) {
        return legacyMethod != null && (legacyMethod == BarPaymentDO.METHOD_WECHAT
                || legacyMethod == BarPaymentDO.METHOD_ALIPAY
                || legacyMethod == BarPaymentDO.METHOD_MEMBER);
    }

    public static boolean canScanTopup(Integer legacyMethod) {
        return legacyMethod != null && (legacyMethod == BarPaymentDO.METHOD_WECHAT
                || legacyMethod == BarPaymentDO.METHOD_ALIPAY);
    }

    private String normalizeName(String raw) {
        String s = StrUtil.trim(raw);
        if (StrUtil.isBlank(s) || s.codePointCount(0, s.length()) > NAME_MAX) {
            throw invalidParamException("支付方式名称须为 1 到 " + NAME_MAX + " 个字");
        }
        return s;
    }

    private void checkNameUnique(List<BarPayMethodDO> all, String name, Long excludeId) {
        for (BarPayMethodDO m : all) {
            if (name.equals(m.getName()) && (excludeId == null || !excludeId.equals(m.getId()))) {
                throw exception(PAY_METHOD_NAME_DUPLICATE);
            }
        }
        LambdaQueryWrapperX<BarPayMethodDO> w = new LambdaQueryWrapperX<BarPayMethodDO>()
                .eq(BarPayMethodDO::getName, name);
        if (excludeId != null) {
            w.ne(BarPayMethodDO::getId, excludeId);
        }
        if (payMethodMapper.selectCount(w) > 0) {
            throw exception(PAY_METHOD_NAME_DUPLICATE);
        }
    }

    private static int validateRatio(Integer v, int def) {
        int val = v == null ? def : v;
        if (val < 0 || val > 100) {
            throw exception(PAY_METHOD_RATIO_INVALID);
        }
        return val;
    }

    private static int nz(Integer v, int def) {
        return v == null ? def : v;
    }

    public record SaveCmd(
            String name,
            Integer perfRatio,
            Integer memberGiftPerfRatio,
            Boolean allowRefund,
            Boolean countInRev,
            Boolean posOrderOn,
            Boolean posTopupOn,
            Boolean scanOrderOn,
            Boolean scanTopupOn,
            Boolean enabled,
            Integer sort
    ) {}

}
