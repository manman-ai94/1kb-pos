package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopModuleDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberCardMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopModuleMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarWineMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MODULE_OFF;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MODULE_UNKNOWN;

/**
 * 增值模块的开关。每家店各开各的，默认都没开。
 * 1.0.0 Batch 2（3A）：
 * - 商业订阅门店（bar_shop_sub 有记录）的 5 天免费试用 / ¥99 月订 / 流水达标免单 / 年费买断由本服务动态合并判定，
 *   绝不往 bar_shop_module 预插行污染 everOn；
 * - 平台显式在 bar_shop_module 置为关闭（enabled=false）的模块始终优先拦截；
 * - 试用/订阅到期后：有在存存酒的门店放行存酒只读/取酒（everOn）；有正余额会员卡的门店放行查卡/扣卡消费/退卡（requireMemberReadOrSpend），仅禁新开卡与新充值。
 */
@Service
public class BarModuleService {

    @Resource
    private BarShopModuleMapper moduleMapper;
    @Resource
    @Lazy
    private BarSubscriptionService subscriptionService;
    @Resource
    private BarMemberCardMapper memberCardMapper;
    @Resource
    private BarWineMapper wineMapper;

    /** 这家店开了哪些模块（商业订阅门店动态合并试用/有效订阅模块；无订阅记录的存量店严格保持原表行为） */
    public List<String> getEnabledList() {
        List<BarShopModuleDO> rows = moduleMapper.selectList();
        Map<String, Boolean> explicit = new HashMap<>();
        for (BarShopModuleDO r : rows) {
            explicit.put(r.getModule(), Boolean.TRUE.equals(r.getEnabled()));
        }
        Long tid = TenantContextHolder.getTenantId();
        cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSubDO sub = subscriptionService == null ? null : subscriptionService.getSub(tid);
        boolean hasSub = sub != null;
        List<String> out = new ArrayList<>();
        for (String mod : BarModules.NAMES.keySet()) {
            Boolean ex = explicit.get(mod);
            if (ex != null) {
                if (ex) out.add(mod);
            } else if (hasSub && subscriptionService.isModuleUnlockedBySub(sub, mod)) {
                out.add(mod);
            }
        }
        Collections.sort(out);
        return out;
    }

    /** 这家店开通过、现在关着的模块。3A：商业订阅到期且尚有在存存酒时把 wine 放入 modulesOff 保持只读取酒入口 */
    public List<String> getDisabledList() {
        List<BarShopModuleDO> rows = moduleMapper.selectList();
        Set<String> disabled = new TreeSet<>();
        Map<String, Boolean> explicit = new HashMap<>();
        for (BarShopModuleDO r : rows) {
            boolean on = Boolean.TRUE.equals(r.getEnabled());
            explicit.put(r.getModule(), on);
            if (!on) {
                disabled.add(r.getModule());
            }
        }
        Long tid = TenantContextHolder.getTenantId();
        if (!Boolean.TRUE.equals(explicit.get(BarModules.WINE))
                && !disabled.contains(BarModules.WINE)
                && subscriptionService != null && subscriptionService.hasSubRow(tid)
                && !subscriptionService.isModuleUnlockedBySub(tid, BarModules.WINE)
                && wineMapper.countStored() > 0) {
            disabled.add(BarModules.WINE);
        }
        return new ArrayList<>(disabled);
    }

    public boolean isOn(String module) {
        BarShopModuleDO row = moduleMapper.selectOne(BarShopModuleDO::getModule, module);
        if (row != null) {
            return Boolean.TRUE.equals(row.getEnabled());
        }
        Long tid = TenantContextHolder.getTenantId();
        return subscriptionService != null && subscriptionService.isModuleUnlockedBySub(tid, module);
    }

    /**
     * 这家店开通过这个模块没有：开关表里有这一行就算；
     * 1.0.0 Batch 2（3A）：商业订阅到期且未显式关死时，若本店尚有在存存酒（WINE），仍放行存酒只读与取酒，绝不扣押客人存酒。
     */
    public boolean everOn(String module) {
        if (moduleMapper.selectOne(BarShopModuleDO::getModule, module) != null) {
            return true;
        }
        Long tid = TenantContextHolder.getTenantId();
        if (subscriptionService != null && subscriptionService.hasSubRow(tid)) {
            if (subscriptionService.isModuleUnlockedBySub(tid, module)) {
                return true;
            }
            if (BarModules.WINE.equals(module) && wineMapper.countStored() > 0) {
                return true;
            }
        }
        return false;
    }

    /** 1.0.0 Batch 2（3A）：会员模块是否处于“订阅到期但仍有正余额老会员卡”的保护放行期（仅放行查/消费/退卡，禁新开卡与新充值） */
    public boolean isMemberBalanceGrace() {
        BarShopModuleDO row = moduleMapper.selectOne(BarShopModuleDO::getModule, BarModules.MEMBER);
        if (row != null) {
            // 平台显式开关优先（关停即严格拦截，兼容既有开关语义）
            return false;
        }
        Long tid = TenantContextHolder.getTenantId();
        if (subscriptionService == null || !subscriptionService.hasSubRow(tid)) {
            return false;
        }
        if (subscriptionService.isModuleUnlockedBySub(tid, BarModules.MEMBER)) {
            return false;
        }
        return memberCardMapper.countPositiveBalance() > 0;
    }

    /** 1.0.0 Batch 2（3A）：查卡/扣卡消费/撤回退卡/用券校验——正常开通或处于老会员余额保护期均放行 */
    public void requireMemberReadOrSpend() {
        if (isOn(BarModules.MEMBER) || isMemberBalanceGrace()) {
            return;
        }
        throw exception(MODULE_OFF, BarModules.NAMES.getOrDefault(BarModules.MEMBER, BarModules.MEMBER));
    }

    /** 这家店没开这个模块就拦住 */
    public void require(String module) {
        if (!isOn(module)) {
            throw exception(MODULE_OFF, BarModules.NAMES.getOrDefault(module, module));
        }
    }

    /**
     * 这家店从没开通过这个模块就拦住（跟 require 同一个错误码）；开通过、现在关着的放行。
     * 只给"模块关了以后还得能用"的接口用，比如存酒的查、取、延期、作废（客人的酒，店里不续费也得让客人取走）
     */
    public void requireEverOn(String module) {
        if (!everOn(module)) {
            throw exception(MODULE_OFF, BarModules.NAMES.getOrDefault(module, module));
        }
    }

    /** 平台给某一家店开或关一个模块。从没开过的模块点"关"，什么都不插（见类开头的注释） */
    public void set(Long tenantId, String module, boolean enabled) {
        if (!BarModules.NAMES.containsKey(module)) {
            throw exception(MODULE_UNKNOWN);
        }
        TenantUtils.execute(tenantId, () -> {
            BarShopModuleDO row = moduleMapper.selectOne(BarShopModuleDO::getModule, module);
            if (row == null) {
                boolean hasSub = subscriptionService != null && subscriptionService.hasSubRow(tenantId);
                // Helium P1-6：商业订阅门店即使 bar_shop_module 无行，平台显式关停也必须写入 enabled=false 覆盖订阅解锁；纯老店照旧不插空行防污染 everOn
                if (!enabled && !hasSub && !BarModules.AI.equals(module)) {
                    return;
                }
                row = new BarShopModuleDO();
                row.setModule(module);
                row.setEnabled(enabled);
                try {
                    moduleMapper.insert(row);
                    return;
                } catch (DuplicateKeyException e) {
                    row = moduleMapper.selectOne(BarShopModuleDO::getModule, module);
                }
            }
            BarShopModuleDO update = new BarShopModuleDO();
            update.setId(row.getId());
            update.setEnabled(enabled);
            moduleMapper.updateById(update);
        });
    }

    /** 某一家店开了哪些模块（平台看） */
    public List<String> getEnabledList(Long tenantId) {
        return TenantUtils.execute(tenantId, () -> {
            return getEnabledList();
        });
    }

}
