package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopModuleDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopModuleMapper;
import cn.iocoder.yudao.module.bar.enums.BarModules;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MODULE_OFF;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.MODULE_UNKNOWN;

/**
 * 增值模块的开关。每家店各开各的，默认都没开。
 *
 * 模块里的每个接口，进门第一件事就是 require：没开通的店，一律拦在门外。
 * 现在只有平台能给一家店开关模块；老板自己付费开通放在第 5 批。
 *
 * 关掉的模块，自己决定关了以后还能做什么（比如存酒是客人的东西，关了以后只停新存、拍照，查、取照常）：
 * 那几个接口第一行用 requireEverOn（开通过就行，现在关着也放行），其余照旧 require。
 * 核心只告诉界面哪些开过、现在关着（getDisabledList，/bar/shop/me 的 modulesOff），不认识任何模块自己的数据。
 * "开通过" = 开关表里有这一行（开着或关着）。所以从没开过的模块点"关"不插行（见 set），
 * 免得以后平台把新店的模块统一点成"关"，店里凭空多出一个"已停用"的入口。
 */
@Service
public class BarModuleService {

    @Resource
    private BarShopModuleMapper moduleMapper;

    /** 这家店开了哪些模块 */
    public List<String> getEnabledList() {
        return moduleMapper.selectList(BarShopModuleDO::getEnabled, true).stream().map(BarShopModuleDO::getModule).sorted().toList();
    }

    /** 这家店开通过、现在关着的模块（开关表里有这一行，但是关着）。界面按它留着入口、标"已停用" */
    public List<String> getDisabledList() {
        return moduleMapper.selectList(BarShopModuleDO::getEnabled, false).stream().map(BarShopModuleDO::getModule).sorted().toList();
    }

    public boolean isOn(String module) {
        BarShopModuleDO row = moduleMapper.selectOne(BarShopModuleDO::getModule, module);
        return row != null && Boolean.TRUE.equals(row.getEnabled());
    }

    /**
     * 这家店开通过这个模块没有：开关表里有这一行就算，现在开着、关着都行。
     * 整改 E 之前，从没开过的模块点"关"也会插一行"关着"，那种行分不出是不是真开过，照算开过（只有测试店会有）
     */
    public boolean everOn(String module) {
        return moduleMapper.selectOne(BarShopModuleDO::getModule, module) != null;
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
                if (!enabled) {
                    // 从没开过，本来就是关的：不插"关着"那一行，免得 everOn 把它算成"开过"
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
